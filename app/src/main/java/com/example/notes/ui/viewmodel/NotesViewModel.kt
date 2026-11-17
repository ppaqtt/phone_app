package com.example.notes.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.notes.data.AttachmentItem
import com.example.notes.data.CategoryEntity
import com.example.notes.data.DEFAULT_COLOR
import com.example.notes.data.NoteEntity
import com.example.notes.data.NoteWithCategory
import com.example.notes.data.NoteWithCategoryAndImages
import com.example.notes.data.OrphanAttachmentScan
import com.example.notes.repository.NotesRepository
import com.example.notes.ui.graph.NoteGraph
import com.example.notes.ui.graph.NoteGraphBuilder
import com.example.notes.util.AttachmentCleaner
import com.example.notes.util.BackupManager
import com.example.notes.util.BackupPayload
import com.example.notes.widget.NotesAppWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random
import timber.log.Timber

enum class NoteSortOrder {
    UPDATED_DESC,    // 更新时间降序 (默认)
    UPDATED_ASC,     // 更新时间升序
    CREATED_DESC,    // 创建时间降序
    CREATED_ASC,     // 创建时间升序
    TITLE_ASC,       // 标题升序
    PRIORITY_DESC    // 重要度降序
}

data class NotesUiState(
    val notes: List<NoteWithCategory> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val activeCategoryId: Long? = null,
    val query: String = "",
    val sortOrder: NoteSortOrder = NoteSortOrder.UPDATED_DESC,
    /**
     * 首次订阅 Flow 期间为 true, 数据到来后切 false。
     * UI 可借此在加载期间显示指示器, 避免空白闪屏。
     */
    val isLoading: Boolean = true
)

@OptIn(ExperimentalCoroutinesApi::class)
class NotesViewModel(
    private val repository: NotesRepository
) : ViewModel() {

    private val activeCategoryId = MutableStateFlow<Long?>(null)
    private val query = MutableStateFlow("")
    private val sortOrder = MutableStateFlow(NoteSortOrder.UPDATED_DESC)

    private val notes = activeCategoryId.flatMapLatest { categoryId ->
        if (categoryId == null) repository.observeNotes() else repository.observeNotesByCategory(categoryId)
    }

    val uiState: StateFlow<NotesUiState> =
        combine(notes, repository.observeCategories(), activeCategoryId, query, sortOrder) { notesList, categories, activeId, q, sort ->
            // SQL 已经 ORDER BY is_pinned DESC, updated_at DESC, 但内存 sortBy*
            // 会丢掉 is_pinned 优先级。所有排序都先按置顶降序, 再按用户选的次级 key。
            val pinnedFirst = compareByDescending<NoteWithCategory> { it.note.isPinned }
            val filtered = if (q.isBlank()) notesList else {
                val needle = q.trim()
                notesList.filter { n ->
                    n.note.title.contains(needle, ignoreCase = true) ||
                        n.note.content.contains(needle, ignoreCase = true) ||
                        n.note.tags.contains(needle, ignoreCase = true)
                }
            }
            val sorted = when (sort) {
                NoteSortOrder.UPDATED_DESC -> filtered.sortedWith(pinnedFirst.thenByDescending { it.note.updatedAt })
                NoteSortOrder.UPDATED_ASC -> filtered.sortedWith(pinnedFirst.thenBy { it.note.updatedAt })
                NoteSortOrder.CREATED_DESC -> filtered.sortedWith(pinnedFirst.thenByDescending { it.note.createdAt })
                NoteSortOrder.CREATED_ASC -> filtered.sortedWith(pinnedFirst.thenBy { it.note.createdAt })
                NoteSortOrder.TITLE_ASC -> filtered.sortedWith(pinnedFirst.thenBy { it.note.title })
                NoteSortOrder.PRIORITY_DESC -> filtered.sortedWith(pinnedFirst.thenByDescending { it.note.priority })
            }
            NotesUiState(
                notes = sorted,
                categories = categories,
                activeCategoryId = activeId,
                query = q,
                sortOrder = sort,
                // combine 首次发射即表示数据已就绪, 关闭 loading。
                // 后续重订阅 (如配置变更) 因为是 stateIn 重启, combine 会在新数据到来
                // 之前不发新值, 故初始值仍带 isLoading=true。
                isLoading = false
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = NotesUiState(isLoading = true)
        )

    // --- F13: 统计 --------------------------------------------------------

    /** 4 个基础计数 (combine 一次发射, 避免 UI 多次重组) */
    val statsTotals: StateFlow<com.example.notes.repository.StatsTotals> =
        repository.observeStatsTotals().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = com.example.notes.repository.StatsTotals(0, 0, 0, 0)
        )

    /** 分类列表, StatsScreen 用 */
    val categories: StateFlow<List<CategoryEntity>> = repository.observeCategories()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    // --- v12: 关系图谱 / 附件中心 / 每日回顾 ------------------------------

    /** 全库双链图谱 (节点=笔记, 边=[[标题]] 链接) */
    val noteGraph: StateFlow<NoteGraph> = repository.observeNotes()
        .map { NoteGraphBuilder.build(it) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = NoteGraph(emptyList(), emptyList())
        )

    /** 附件中心列表 (图片 + 音频) */
    val attachments: StateFlow<List<AttachmentItem>> = repository.observeAttachmentItems()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    private val _orphanScan = MutableStateFlow<OrphanAttachmentScan?>(null)
    val orphanScan: StateFlow<OrphanAttachmentScan?> = _orphanScan.asStateFlow()

    private val _scanningOrphans = MutableStateFlow(false)
    val scanningOrphans: StateFlow<Boolean> = _scanningOrphans.asStateFlow()

    private val _cleanupResult = MutableStateFlow<Int?>(null)
    val cleanupResult: StateFlow<Int?> = _cleanupResult.asStateFlow()

    private val _reviewNotes = MutableStateFlow<List<NoteEntity>>(emptyList())
    val reviewNotes: StateFlow<List<NoteEntity>> = _reviewNotes.asStateFlow()

    private val _reviewLoading = MutableStateFlow(false)
    val reviewLoading: StateFlow<Boolean> = _reviewLoading.asStateFlow()

    /**
     * F13: 一次性拉全量笔记内容, 客户端做字数 / 月度统计。
     * 不放在 Flow 里是因为这种"全量快照 + 客户端计算"的方式, 重新发射
     * 整张大表的开销不必要; 改由 UI 在 totals.totalNotes 变化时
     * 重新拉一次, 频率极低。
     */
    suspend fun getStatsRowsOnce(): List<com.example.notes.data.NoteStatsRow> =
        repository.getStatsRows()

    // --- Intents ---------------------------------------------------------

    fun setQuery(value: String) { query.value = value }
    fun setCategoryFilter(id: Long?) { activeCategoryId.value = id }
    fun setSortOrder(order: NoteSortOrder) { sortOrder.value = order }

    /**
     * 保存笔记并替换其全部图片。
     * @param imageUris 图片 URI 列表，按顺序保存
     * @return 更新后的笔记 id (新建时由数据库生成)
     */
    suspend fun saveNote(
        context: Context,
        id: Long,
        title: String,
        content: String,
        categoryId: Long?,
        tags: List<String>,
        isPinned: Boolean,
        color: Int,
        reminderTime: Long? = null,
        reminderRepeat: String = "NONE",
        imageUris: List<String> = emptyList()
    ): Long {
        // v12: 编辑已有笔记时保留 createdAt / syncId / lastViewedAt,
        // 否则 REPLACE 写入会重置创建时间, 且 WebDAV 同步标识丢失。
        val existing = if (id > 0L) repository.getNoteOnce(id) else null
        val now = System.currentTimeMillis()
        val note = NoteEntity(
            id = id,
            title = title.ifBlank { content.lineSequence().firstOrNull().orEmpty().take(40) },
            content = content,
            categoryId = categoryId,
            tags = tags.joinToString(","),
            isPinned = isPinned,
            color = color,
            reminderTime = reminderTime,
            reminderRepeat = reminderRepeat,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            deletedAt = existing?.deletedAt,
            lastViewedAt = existing?.lastViewedAt,
            syncId = existing?.syncId
        )
        val savedId = repository.saveNote(note)
        // 替换图片 (用于新建和编辑时以最终结果为准)
        repository.replaceNoteImages(savedId, imageUris)
        // F3: 通知桌面小部件刷新
        NotesAppWidget.requestRefresh(context)
        return savedId
    }

    fun deleteNote(id: Long) {
        launchSafe("deleteNote") { repository.deleteNote(id) }
    }

    /**
     * P97: 删除笔记并支持 5 秒内撤销。
     * 流程: 1) 抓取笔记+图片快照; 2) 立即从 DB 删除; 3) 启动 5s 倒计时,
     * 倒计时结束则放弃快照, 删除永久化; 4) UI 通过 [undoLastDelete] 撤销。
     *
     * 返回快照的 noteId (用于 UI 反馈)。同一时间仅支持撤销最近一次删除, 新删除会取消上一次倒计时。
     *
     * F2: 改走软删除 (deleted_at = now), 笔记从主列表消失, 但仍可通过
     * [undoLastDelete] 在 5 秒内立即恢复, 或在 30 天内从回收站恢复。
     */
    private var pendingUndo: NoteWithCategoryAndImages? = null
    private var pendingUndoJob: Job? = null

    fun deleteNoteWithUndo(id: Long) {
        pendingUndoJob?.cancel()
        launchSafe("deleteNoteWithUndo") {
            val snapshot = repository.getNoteSnapshot(id)
            if (snapshot == null) return@launchSafe
            pendingUndo = snapshot
            // F2: 走软删除, 不真删
            repository.deleteNote(id)
            // 5s 倒计时; 若 5s 内用户撤销, 倒计时会被 cancel
            pendingUndoJob = viewModelScope.launch {
                delay(5_000L)
                if (pendingUndo?.note?.id == id) {
                    pendingUndo = null
                }
            }
        }
    }

    /**
     * P97 + F2: 撤销最近一次"软删除" (5 秒内)。
     * 走 [restoreNoteFromSnapshot] 把 deleted_at 置回 NULL, 图片一并还原。
     * @return 是否成功撤销
     */
    suspend fun undoLastDelete(): Boolean {
        pendingUndoJob?.cancel()
        val snapshot = pendingUndo ?: return false
        pendingUndo = null
        return runCatching {
            repository.restoreNoteFromSnapshot(snapshot)
            true
        }.getOrElse {
            Timber.tag("NotesViewModel").e(it, "undoLastDelete failed: ${it.message}")
            false
        }
    }

    fun togglePin(id: Long, pinned: Boolean) {
        launchSafe("togglePin") { repository.togglePin(id, pinned) }
    }

    fun setPriority(id: Long, priority: Int) {
        launchSafe("setPriority") { repository.setPriority(id, priority) }
    }

    fun setTags(id: Long, tags: List<String>) {
        launchSafe("setTags") { repository.setTags(id, tags.joinToString(",")) }
    }

    fun moveToCategory(id: Long, categoryId: Long?) {
        launchSafe("moveToCategory") { repository.moveToCategory(id, categoryId) }
    }

    fun addCategory(name: String, color: Int, parentId: Long? = null) {
        launchSafe("addCategory") { repository.addCategory(name, color, parentId) }
    }

    fun deleteCategory(category: CategoryEntity) {
        launchSafe("deleteCategory") { repository.deleteCategorySafely(category) }
    }

    /** F12: 重新设置分类的父级 (null=顶级) */
    fun setCategoryParent(id: Long, parentId: Long?) {
        launchSafe("setCategoryParent") { repository.setCategoryParent(id, parentId) }
    }

    /**
     * P61: 用 DAO 直接统计某分类下的笔记数, 避免 O(n*m) 内存过滤。
     * 返回异步 Flow, 分类变更时自动刷新。
     */
    fun noteCountForCategoryFlow(categoryId: Long) =
        repository.observeNoteCountForCategory(categoryId)

    fun removeTagFromAllNotes(tag: String) {
        launchSafe("removeTagFromAllNotes") { repository.removeTagFromAllNotes(tag) }
    }

    // --- v12: 附件中心 ----------------------------------------------------

    /** 扫描应用私有目录, 找出没有被任何笔记 (含回收站) 引用的文件 */
    fun scanOrphanAttachments(context: Context) {
        viewModelScope.launch {
            _scanningOrphans.value = true
            runCatching {
                val referenced = repository.collectReferencedAttachmentNames()
                withContext(Dispatchers.IO) {
                    AttachmentCleaner.scan(context.applicationContext, referenced)
                }
            }.onSuccess { _orphanScan.value = it }
                .onFailure { Timber.tag("NotesViewModel").w(it, "scan orphans failed") }
            _scanningOrphans.value = false
        }
    }

    /** 删除扫描到的无引用附件, 结果通过 [cleanupResult] 回传 */
    fun deleteOrphanAttachments() {
        val files = _orphanScan.value?.files ?: return
        launchSafe("deleteOrphanAttachments") {
            val deleted = withContext(Dispatchers.IO) { AttachmentCleaner.delete(files) }
            Timber.tag("NotesViewModel").i("deleted $deleted orphan attachments")
            _orphanScan.value = OrphanAttachmentScan()
            _cleanupResult.value = deleted
        }
    }

    fun consumeCleanupResult() {
        _cleanupResult.value = null
    }

    // --- v12: 每日回顾 / 随机漫游 -----------------------------------------

    /**
     * 每天推送 [limit] 条"很久没看"的旧笔记。
     * 权重 = 距上次查看 (或创建) 的天数, 越久权重越高; 已打「归档」标签的排除。
     * 不足 [limit] 条时放宽到全部未删除笔记, 保证入口永远有内容。
     */
    fun refreshDailyReview(limit: Int = 3) {
        viewModelScope.launch {
            _reviewLoading.value = true
            runCatching {
                val all = repository.getAllNotesForSync()
                pickReviewNotes(all, limit)
            }.onSuccess { _reviewNotes.value = it }
                .onFailure { Timber.tag("NotesViewModel").w(it, "refresh review failed") }
            _reviewLoading.value = false
        }
    }

    private fun pickReviewNotes(all: List<NoteEntity>, limit: Int): List<NoteEntity> {
        val now = System.currentTimeMillis()
        val day = 24L * 60 * 60 * 1000
        val active = all.filter { it.deletedAt == null && !noteTags(it).contains("归档") }
        // 优先"创建满一天"的旧笔记; 不够时放宽到全部
        val old = active.filter { it.createdAt < now - day }
        val pool = if (old.size >= limit) old else active
        val remaining = pool.toMutableList()
        val picked = ArrayList<NoteEntity>(limit)
        while (picked.size < limit && remaining.isNotEmpty()) {
            val weights = remaining.map { note ->
                val lastSeen = note.lastViewedAt ?: note.createdAt
                val ageDays = ((now - lastSeen).coerceAtLeast(0L) / day).coerceIn(1L, 365L)
                ageDays.toDouble()
            }
            val total = weights.sum()
            var index = remaining.lastIndex
            if (total > 0.0) {
                var cursor = Random.nextDouble(total)
                for (i in remaining.indices) {
                    cursor -= weights[i]
                    if (cursor <= 0.0) { index = i; break }
                }
            }
            picked.add(remaining.removeAt(index))
        }
        return picked
    }

    private fun noteTags(note: NoteEntity): List<String> =
        note.tags.split(",").map { it.trim() }.filter { it.isNotBlank() }

    fun markViewed(id: Long) {
        launchSafe("markViewed") { repository.markViewed(id) }
    }

    /** 归档 = 打上「归档」标签 (不删除, 可从标签页找回), 并从当前回顾列表移除 */
    fun archiveReviewNote(note: NoteEntity) {
        val tags = noteTags(note).toMutableList()
        if (!tags.contains("归档")) tags.add("归档")
        setTags(note.id, tags)
        _reviewNotes.value = _reviewNotes.value.filterNot { it.id == note.id }
    }

    /** 给回顾中的笔记追加标签, 同步更新卡片上的标签展示 */
    fun addTagFromReview(note: NoteEntity, tag: String) {
        val trimmed = tag.trim()
        if (trimmed.isEmpty()) return
        val tags = noteTags(note).toMutableList()
        if (!tags.contains(trimmed)) tags.add(trimmed)
        setTags(note.id, tags)
        _reviewNotes.value = _reviewNotes.value.map {
            if (it.id == note.id) it.copy(tags = tags.joinToString(",")) else it
        }
    }

    // --- v12: 系统分享入口 ------------------------------------------------

    /** 分享内容 → 直接新建笔记, 返回新笔记 id */
    suspend fun createNoteFromShare(
        context: Context,
        title: String,
        content: String,
        imageUris: List<String> = emptyList()
    ): Long = saveNote(
        context = context,
        id = 0L,
        title = title,
        content = content,
        categoryId = null,
        tags = emptyList(),
        isPinned = false,
        color = DEFAULT_COLOR,
        imageUris = imageUris
    )

    /**
     * 分享内容 → 追加到今天的日记。
     * 日记约定: 标题 "日记 yyyy-MM-dd", 标签 "日记"; 找不到就新建。
     */
    suspend fun appendToDailyJournal(context: Context, text: String): Long {
        val dateText = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val journalTitle = "日记 $dateText"
        val all = repository.getAllNotesForSync()
        val existing = all.firstOrNull { it.title == journalTitle }
            ?: all.firstOrNull {
                noteTags(it).contains("日记") &&
                    SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                        .format(Date(it.createdAt)) == dateText
            }
        if (existing != null) {
            val merged = listOf(existing.content.trimEnd(), text.trim())
                .filter { it.isNotEmpty() }
                .joinToString("\n\n")
            repository.saveNote(existing.copy(content = merged))
            NotesAppWidget.requestRefresh(context)
            return existing.id
        }
        return saveNote(
            context = context,
            id = 0L,
            title = journalTitle,
            content = text,
            categoryId = null,
            tags = listOf("日记"),
            isPinned = false,
            color = DEFAULT_COLOR
        )
    }

    // --- Trash (F2) ------------------------------------------------------

    /** F2: 回收站列表 (Flow) */
    fun observeTrash() = repository.observeTrash()

    /** F2: 回收站条数 (UI 角标) */
    fun observeTrashCount() = repository.observeTrashCount()

    /** F2: 从回收站恢复一条 */
    fun restoreFromTrash(id: Long) {
        launchSafe("restoreFromTrash") { repository.restoreFromTrash(id) }
    }

    /** F2: 永久删除回收站里某条 (真删) */
    fun permanentlyDeleteTrashed(id: Long) {
        launchSafe("permanentlyDeleteTrashed") { repository.permanentlyDeleteTrashed(id) }
    }

    /** F2: 立即清空回收站 (UI "清空回收站" 按钮) */
    fun emptyTrash() {
        launchSafe("emptyTrash") {
            // 调永久删除循环: 先拿 id 列表, 再逐个 delete
            // 简化: 用 purgeOldTrash(daysOld=0) 删全部
            repository.purgeOldTrash(daysOld = 0)
        }
    }

    /**
     * F9: 忘记 PIN 时调用 —— 清空所有笔记/分类/图片数据 (不含用户偏好主题色等)。
     * 这是故意不做撤销的操作, 配合应用锁重置流程。
     */
    fun clearAllNotesData() {
        launchSafe("clearAllNotesData") {
            repository.clearAllNotesAndRelated()
        }
    }

    // --- Backup / Restore (F1) -----------------------------------------

    /**
     * F1: 备份/恢复操作的 UI 状态。
     * 单一 sealed interface 让 SettingsScreen 只需 collect 一次。
     */
    sealed interface BackupState {
        // P112-FIX: Kotlin 1.8.22 不支持 `data object`, 改用 `object`
        object Idle : BackupState
        object Working : BackupState
        data class Success(val message: String) : BackupState
        data class Error(val message: String) : BackupState
    }

    private val _backupState = MutableStateFlow<BackupState>(BackupState.Idle)
    val backupState: StateFlow<BackupState> = _backupState.asStateFlow()

    /**
     * F1: 把数据库全量导出为 JSON, 写入用户选择的 [targetUri] (SAF)。
     * @param appVersion 写入 JSON 的 appVersion 字段, 仅作记录用
     */
    fun exportBackup(context: Context, targetUri: Uri, appVersion: String) {
        launchSafe("exportBackup") {
            _backupState.value = BackupState.Working
            val result = runCatching {
                val payload = repository.exportBackup(appVersion)
                val json = BackupManager.toJson(payload)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: throw IllegalStateException("无法打开目标 URI: $targetUri")
                }
                // 成功后回传 (笔记数, 分类数, 图片数, 字节数) 便于 UI 摘要
                BackupStats(
                    notes = payload.notes.size,
                    categories = payload.categories.size,
                    images = payload.images.size,
                    bytes = json.toByteArray(Charsets.UTF_8).size
                )
            }
            _backupState.value = result.fold(
                onSuccess = { stats ->
                    BackupState.Success(
                        "备份完成: ${stats.notes} 笔记 / ${stats.categories} 分类 / ${stats.images} 图片 (${stats.bytes / 1024} KB)"
                    )
                },
                onFailure = { e ->
                    Timber.tag("Backup").e(e, "export failed")
                    BackupState.Error("导出失败: ${e.message ?: "未知错误"}")
                }
            )
            // 5s 后自动重置状态, 避免 Success / Error 一直驻留
            delay(5_000L)
            if (_backupState.value is BackupState.Success || _backupState.value is BackupState.Error) {
                _backupState.value = BackupState.Idle
            }
        }
    }

    private data class BackupStats(val notes: Int, val categories: Int, val images: Int, val bytes: Int)

    /**
     * F1: 从 [sourceUri] 读 JSON, 解析后调用 [importBackup] 还原数据库。
     * @param replaceExisting true = 清空旧数据再导入 (典型"恢复"用法);
     *                        false = 追加 (保留现有数据)
     */
    fun importBackup(context: Context, sourceUri: Uri, replaceExisting: Boolean) {
        launchSafe("importBackup") {
            _backupState.value = BackupState.Working
            val result = runCatching {
                val json = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(sourceUri)?.use { input ->
                        input.bufferedReader(Charsets.UTF_8).readText()
                    } ?: throw IllegalStateException("无法打开源 URI: $sourceUri")
                }
                val payload: BackupPayload = BackupManager.fromJson(json)
                val (c, n, img) = repository.importBackup(payload, replaceExisting)
                Triple(c, n, img)
            }
            _backupState.value = result.fold(
                onSuccess = { (c, n, img) ->
                    BackupState.Success("恢复完成: $c 个分类 / $n 条笔记 / $img 张图片")
                },
                onFailure = { e ->
                    Timber.tag("Backup").e(e, "import failed")
                    BackupState.Error("导入失败: ${e.message ?: "文件格式错误"}")
                }
            )
            delay(5_000L)
            if (_backupState.value is BackupState.Success || _backupState.value is BackupState.Error) {
                _backupState.value = BackupState.Idle
            }
        }
    }

    /** 让 UI 主动确认提示, 避免 5s 后状态被自动清掉 */
    fun consumeBackupState() {
        if (_backupState.value is BackupState.Success || _backupState.value is BackupState.Error) {
            _backupState.value = BackupState.Idle
        }
    }
}

/**
 * P90: 给 ViewModel 扩展一个 [launchSafe], 统一捕获 DAO/IO 异常并打日志,
 * 避免 Room 异常被传到全局 CoroutineExceptionHandler 导致 APP 闪退。
 * 原版 8 处 `viewModelScope.launch { ... }` 全部无 try-catch, 一个
 * 偶发的 SQLiteConstraintException 就会让进程崩。
 */
private fun androidx.lifecycle.ViewModel.launchSafe(
    tag: String,
    block: suspend () -> Unit
) {
    viewModelScope.launch {
        runCatching { block() }
            .onFailure { e -> Timber.tag("NotesViewModel").e(e, "$tag failed: ${e.message}") }
    }
}

class ViewModelFactory(
    private val repository: NotesRepository
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(NotesViewModel::class.java) ->
                NotesViewModel(repository) as T
            else -> throw IllegalArgumentException("Unknown VM: ${modelClass.name}")
        }
    }
}
