package com.qingjian.notes.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.qingjian.notes.data.AttachmentItem
import com.qingjian.notes.data.CategoryEntity
import com.qingjian.notes.data.DEFAULT_COLOR
import com.qingjian.notes.data.NoteEntity
import com.qingjian.notes.data.NoteWithCategory
import com.qingjian.notes.data.NoteWithCategoryAndImages
import com.qingjian.notes.data.OrphanAttachmentScan
import com.qingjian.notes.data.TagGroupEntity
import com.qingjian.notes.repository.NotesRepository
import com.qingjian.notes.util.AttachmentCleaner
import com.qingjian.notes.util.BackupManager
import com.qingjian.notes.util.BackupPayload
import com.qingjian.notes.util.CategoryBackup
import com.qingjian.notes.util.ImageBackup
import com.qingjian.notes.util.NoteBackup
import com.qingjian.notes.widget.NotesAppWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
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
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

enum class NoteSortOrder {
    UPDATED_DESC,    // 更新时间降序 (默认)
    UPDATED_ASC,     // 更新时间升序
    CREATED_DESC,    // 创建时间降序
    CREATED_ASC,     // 创建时间升序
    TITLE_ASC,       // 标题升序
    PRIORITY_DESC,   // 重要度降序
    CONTENT_LENGTH_DESC, // 字数降序 (高价值/低工作量)
    CONTENT_LENGTH_ASC   // 字数升序 (高价值/低工作量)
}

data class NotesUiState(
    val notes: List<NoteWithCategory> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val activeCategoryId: Long? = null,
    val query: String = "",
    val sortOrder: NoteSortOrder = NoteSortOrder.UPDATED_DESC,
    /** 是否只显示收藏 (星标) 笔记 (高价值/低工作量) */
    val showOnlyFavorites: Boolean = false,
    /**
     * 首次订阅 Flow 期间为 true, 数据到来后切 false。
     * UI 可借此在加载期间显示指示器, 避免空白闪屏。
     */
    val isLoading: Boolean = true,
    /** 中价值/中工作量: 标签分组列表 */
    val tagGroups: List<TagGroupEntity> = emptyList(),
    /** 只显示草稿 */
    val showOnlyDrafts: Boolean = false,
    /** 只显示已锁定 */
    val showOnlyLocked: Boolean = false,
    /** 颜色标签筛选 (0 = 不过滤, 其他 = 只显示该颜色) */
    val activeColorTag: Int = 0,
    /** 只显示已归档笔记 */
    val showOnlyArchived: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class NotesViewModel(
    private val repository: NotesRepository
) : ViewModel() {

    private val activeCategoryId = MutableStateFlow<Long?>(null)
    private val query = MutableStateFlow("")
    private val sortOrder = MutableStateFlow(NoteSortOrder.UPDATED_DESC)
    /** 高价值/低工作量: 只显示星标笔记 */
    private val showOnlyFavorites = MutableStateFlow(false)
    private val showOnlyDrafts = MutableStateFlow(false)
    private val showOnlyLocked = MutableStateFlow(false)
    private val activeColorTag = MutableStateFlow(0)
    private val showOnlyArchived = MutableStateFlow(false)

    private val notes = activeCategoryId.flatMapLatest { categoryId ->
        if (categoryId == null) repository.observeNotes() else repository.observeNotesByCategory(categoryId)
    }

    val uiState: StateFlow<NotesUiState> =
        combine(
            listOf<Flow<*>>(
                notes,
                repository.observeCategories(),
                activeCategoryId,
                query,
                sortOrder,
                showOnlyFavorites,
                repository.observeTagGroups(),
                showOnlyDrafts,
                showOnlyLocked,
                activeColorTag,
                showOnlyArchived
            )
        ) { args ->
            @Suppress("UNCHECKED_CAST")
            val notesList = args[0] as List<NoteWithCategory>
            @Suppress("UNCHECKED_CAST")
            val categories = args[1] as List<CategoryEntity>
            val activeId = args[2] as Long?
            val q = args[3] as String
            val sort = args[4] as NoteSortOrder
            val onlyFav = args[5] as Boolean
            @Suppress("UNCHECKED_CAST")
            val tagGroups = args[6] as List<TagGroupEntity>
            val onlyDrafts = args[7] as Boolean
            val onlyLocked = args[8] as Boolean
            val colorTag = args[9] as Int
            val onlyArchived = args[10] as Boolean
            // SQL 已经 ORDER BY is_pinned DESC, updated_at DESC, 但内存 sortBy*
            // 会丢掉 is_pinned 优先级。所有排序都先按置顶降序, 再按星标降序, 最后按用户选的次级 key。
            val pinnedFirst = compareByDescending<NoteWithCategory> { it.note.isPinned }
            val favoriteFirst = pinnedFirst.thenByDescending { it.note.isFavorite }
            var filtered = notesList
            // 高价值/低工作量: 星标筛选
            if (onlyFav) filtered = filtered.filter { it.note.isFavorite }
            if (onlyDrafts) filtered = filtered.filter { it.note.isDraft }
            if (onlyLocked) filtered = filtered.filter { it.note.isLocked }
            if (colorTag != 0) filtered = filtered.filter { it.note.colorTag == colorTag }
            // 归档: 默认排除归档=true 时只显示归档, 否则默认排除归档
            if (onlyArchived) {
                filtered = filtered.filter { it.note.isArchived }
            } else {
                filtered = filtered.filterNot { it.note.isArchived }
            }
            if (q.isNotBlank()) {
                val needle = q.trim()
                filtered = filtered.filter { n ->
                    n.note.title.contains(needle, ignoreCase = true) ||
                        n.note.content.contains(needle, ignoreCase = true) ||
                        n.note.tags.contains(needle, ignoreCase = true)
                }
            }
            val sorted = when (sort) {
                NoteSortOrder.UPDATED_DESC -> filtered.sortedWith(favoriteFirst.thenByDescending { it.note.updatedAt })
                NoteSortOrder.UPDATED_ASC -> filtered.sortedWith(favoriteFirst.thenBy { it.note.updatedAt })
                NoteSortOrder.CREATED_DESC -> filtered.sortedWith(favoriteFirst.thenByDescending { it.note.createdAt })
                NoteSortOrder.CREATED_ASC -> filtered.sortedWith(favoriteFirst.thenBy { it.note.createdAt })
                NoteSortOrder.TITLE_ASC -> filtered.sortedWith(favoriteFirst.thenBy { it.note.title })
                NoteSortOrder.PRIORITY_DESC -> filtered.sortedWith(favoriteFirst.thenByDescending { it.note.priority })
                // 高价值/低工作量: 按内容字数排序 (content.length, 实时计算, 无额外 IO)
                NoteSortOrder.CONTENT_LENGTH_DESC -> filtered.sortedWith(favoriteFirst.thenByDescending { it.note.content.length })
                NoteSortOrder.CONTENT_LENGTH_ASC -> filtered.sortedWith(favoriteFirst.thenBy { it.note.content.length })
            }
            NotesUiState(
                notes = sorted,
                categories = categories,
                activeCategoryId = activeId,
                query = q,
                sortOrder = sort,
                showOnlyFavorites = onlyFav,
                isLoading = false,
                tagGroups = tagGroups,
                showOnlyDrafts = onlyDrafts,
                showOnlyLocked = onlyLocked,
                activeColorTag = colorTag,
                showOnlyArchived = onlyArchived
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = NotesUiState(isLoading = true)
        )

    /** 全部笔记 (不受分类筛选影响), 知识图谱页使用 */
    val allNotes: StateFlow<List<NoteWithCategory>> = repository.observeNotes()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    // --- 附件中心 / 每日回顾 ------------------------------------------------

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

    // --- F13: 统计 --------------------------------------------------------

    /** 4 个基础计数 (combine 一次发射, 避免 UI 多次重组) */
    val statsTotals: StateFlow<com.qingjian.notes.repository.StatsTotals> =
        repository.observeStatsTotals().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = com.qingjian.notes.repository.StatsTotals(0, 0, 0, 0)
        )

    /** 分类列表, StatsScreen 用 */
    val categories: StateFlow<List<CategoryEntity>> = repository.observeCategories()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    /**
     * F13: 一次性拉全量笔记内容, 客户端做字数 / 月度统计。
     * 不放在 Flow 里是因为这种"全量快照 + 客户端计算"的方式, 重新发射
     * 整张大表的开销不必要; 改由 UI 在 totals.totalNotes 变化时
     * 重新拉一次, 频率极低。
     */
    suspend fun getStatsRowsOnce(): List<com.qingjian.notes.data.NoteStatsRow> =
        runCatching { repository.getStatsRows() }.getOrDefault(emptyList())

    // --- Intents ---------------------------------------------------------

    fun setQuery(value: String) { query.value = value }
    fun setCategoryFilter(id: Long?) { activeCategoryId.value = id }
    fun setSortOrder(order: NoteSortOrder) { sortOrder.value = order }
    /** 高价值/低工作量: 切换"只显示收藏"过滤 */
    fun setShowOnlyFavorites(value: Boolean) { showOnlyFavorites.value = value }
    /** 高价值/低工作量: 设置单篇笔记的星标状态 */
    fun setFavorite(noteId: Long, favorite: Boolean) {
        launchSafe("setFavorite") { repository.setFavorite(noteId, favorite) }
    }

    /** 切换"只显示草稿"过滤 */
    fun setShowOnlyDrafts(value: Boolean) { showOnlyDrafts.value = value }
    /** 切换"只显示已锁定"过滤 */
    fun setShowOnlyLocked(value: Boolean) { showOnlyLocked.value = value }
    /** 设置颜色标签过滤 (0 = 不过滤) */
    fun setColorTagFilter(colorTag: Int) { activeColorTag.value = colorTag }
    /** 切换"只显示归档"过滤 */
    fun setShowOnlyArchived(value: Boolean) { showOnlyArchived.value = value }

    /** 设置单篇笔记的锁定状态 */
    fun setLocked(noteId: Long, locked: Boolean) {
        launchSafe("setLocked") { repository.setLocked(noteId, locked) }
    }
    /** 设置单篇笔记的草稿状态 */
    fun setDraft(noteId: Long, draft: Boolean) {
        launchSafe("setDraft") { repository.setDraft(noteId, draft) }
    }
    /** 设置单篇笔记的颜色标签 */
    fun setColorTag(noteId: Long, colorTag: Int) {
        launchSafe("setColorTag") { repository.setColorTag(noteId, colorTag) }
    }
    /** 设置单篇笔记的归档状态 */
    fun setArchived(noteId: Long, archived: Boolean) {
        launchSafe("setArchived") { repository.setArchived(noteId, archived) }
    }
    /** 设置单篇笔记的预估阅读时间 (秒) */
    fun setReadTimeSeconds(noteId: Long, seconds: Int) {
        launchSafe("setReadTimeSeconds") { repository.setReadTimeSeconds(noteId, seconds) }
    }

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
        val note = NoteEntity(
            id = id,
            title = title.ifBlank { content.lineSequence().firstOrNull().orEmpty().take(40) },
            content = content,
            categoryId = categoryId,
            tags = tags.joinToString(","),
            isPinned = isPinned,
            color = color,
            reminderTime = reminderTime,
            reminderRepeat = reminderRepeat
        )
        val savedId = repository.saveNote(note)
        // 替换图片 (用于新建和编辑时以最终结果为准)
        repository.replaceNoteImages(savedId, imageUris)
        // 保存后同步闪卡: `#card` / `==高亮==` 内容变化时自动增删卡片, 不影响已有复习进度
        runCatching {
            (context.applicationContext as com.qingjian.notes.NotesApplication)
                .flashcardRepository
                .syncFromNote(savedId, note.title, note.content)
        }.onFailure {
            Timber.tag("NotesViewModel").w(it, "flashcard sync failed")
        }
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
     * 中价值/中工作量: 设置分类置顶状态。
     */
    fun setCategoryPinned(id: Long, pinned: Boolean) {
        launchSafe("setCategoryPinned") { repository.setCategoryPinned(id, pinned) }
    }

    /**
     * 中价值/中工作量: 创建标签分组。
     */
    fun addTagGroup(name: String, color: Int = 0xFF6750A4.toInt()) {
        launchSafe("addTagGroup") { repository.addTagGroup(name, color) }
    }

    /**
     * 中价值/中工作量: 删除标签分组。
     */
    fun deleteTagGroup(group: TagGroupEntity) {
        launchSafe("deleteTagGroup") { repository.deleteTagGroup(group) }
    }

    /**
     * 中价值/中工作量: 将标签添加到分组。
     */
    fun addTagToGroup(tagName: String, groupId: Long) {
        launchSafe("addTagToGroup") { repository.addTagToGroup(tagName, groupId) }
    }

    /**
     * 中价值/中工作量: 从分组移除标签。
     */
    fun removeTagFromGroup(tagName: String, groupId: Long) {
        launchSafe("removeTagFromGroup") { repository.removeTagFromGroup(tagName, groupId) }
    }

    /**
     * 中价值/中工作量: 获取某分组下的所有标签。
     */
    suspend fun getTagsForGroup(groupId: Long): List<String> = repository.getTagsForGroup(groupId)

    /**
     * P61: 用 DAO 直接统计某分类下的笔记数, 避免 O(n*m) 内存过滤。
     * 返回异步 Flow, 分类变更时自动刷新。
     */
    fun noteCountForCategoryFlow(categoryId: Long) =
        repository.observeNoteCountForCategory(categoryId)

    fun removeTagFromAllNotes(tag: String) {
        launchSafe("removeTagFromAllNotes") { repository.removeTagFromAllNotes(tag) }
    }

    fun observeSearchHistory(limit: Int = 10) = repository.observeSearchHistory(limit)

    fun recordSearch(query: String) {
        launchSafe("recordSearch") { repository.recordSearch(query) }
    }

    fun clearSearchHistory() {
        launchSafe("clearSearchHistory") { repository.clearSearchHistory() }
    }

    suspend fun getAllNotesForTagCloud(): List<com.qingjian.notes.data.NoteIdTitleContentTags> =
        runCatching { repository.getAllNoteIdsTitleContentTags() }.getOrDefault(emptyList())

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
                    notes = payload.notes?.size ?: 0,
                    categories = payload.categories?.size ?: 0,
                    images = payload.images?.size ?: 0,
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
                val root = com.google.gson.JsonParser.parseString(json).asJsonObject
                val rawCatLen = if (root.has("categories") && root.get("categories").isJsonArray) root.getAsJsonArray("categories").size() else -1
                val rawNotesLen = if (root.has("notes") && root.get("notes").isJsonArray) root.getAsJsonArray("notes").size() else -1
                val rawImgLen = if (root.has("images") && root.get("images").isJsonArray) root.getAsJsonArray("images").size() else -1
                
                val version = if (root.has("version")) root.getAsJsonPrimitive("version").asInt else BackupPayload.CURRENT_VERSION
                val exportedAt = if (root.has("exportedAt")) root.getAsJsonPrimitive("exportedAt").asLong else null
                val appVersion = if (root.has("appVersion") && !root.get("appVersion").isJsonNull) root.getAsJsonPrimitive("appVersion").asString else null
                
                val categories = mutableListOf<CategoryBackup>()
                if (root.has("categories") && root.get("categories").isJsonArray) {
                    root.getAsJsonArray("categories").forEach { catElem ->
                        val catObj = catElem.asJsonObject
                        categories.add(CategoryBackup(
                            oldId = if (catObj.has("oldId")) catObj.getAsJsonPrimitive("oldId").asLong else 0L,
                            name = if (catObj.has("name") && !catObj.get("name").isJsonNull) catObj.getAsJsonPrimitive("name").asString else "",
                            color = if (catObj.has("color")) catObj.getAsJsonPrimitive("color").asInt else 0,
                            parentOldId = if (catObj.has("parentOldId") && !catObj.get("parentOldId").isJsonNull) catObj.getAsJsonPrimitive("parentOldId").asLong else null,
                            createdAt = if (catObj.has("createdAt")) catObj.getAsJsonPrimitive("createdAt").asLong else 0L
                        ))
                    }
                }
                
                val notes = mutableListOf<NoteBackup>()
                if (root.has("notes") && root.get("notes").isJsonArray) {
                    root.getAsJsonArray("notes").forEach { noteElem ->
                        val noteObj = noteElem.asJsonObject
                        val title = if (noteObj.has("title") && !noteObj.get("title").isJsonNull) noteObj.getAsJsonPrimitive("title").asString else ""
                        val content = if (noteObj.has("content") && !noteObj.get("content").isJsonNull) noteObj.getAsJsonPrimitive("content").asString else ""
                        notes.add(NoteBackup(
                            oldId = if (noteObj.has("oldId")) noteObj.getAsJsonPrimitive("oldId").asLong else 0L,
                            title = title,
                            content = content,
                            categoryOldId = if (noteObj.has("categoryOldId") && !noteObj.get("categoryOldId").isJsonNull) noteObj.getAsJsonPrimitive("categoryOldId").asLong else null,
                            tags = if (noteObj.has("tags") && !noteObj.get("tags").isJsonNull) noteObj.getAsJsonPrimitive("tags").asString else "",
                            isPinned = if (noteObj.has("isPinned")) noteObj.getAsJsonPrimitive("isPinned").asBoolean else false,
                            priority = if (noteObj.has("priority")) noteObj.getAsJsonPrimitive("priority").asInt else 0,
                            color = if (noteObj.has("color")) noteObj.getAsJsonPrimitive("color").asInt else -1,
                            reminderTime = if (noteObj.has("reminderTime") && !noteObj.get("reminderTime").isJsonNull) noteObj.getAsJsonPrimitive("reminderTime").asLong else null,
                            reminderRepeat = if (noteObj.has("reminderRepeat") && !noteObj.get("reminderRepeat").isJsonNull) noteObj.getAsJsonPrimitive("reminderRepeat").asString else null,
                            createdAt = if (noteObj.has("createdAt")) noteObj.getAsJsonPrimitive("createdAt").asLong else 0L,
                            updatedAt = if (noteObj.has("updatedAt")) noteObj.getAsJsonPrimitive("updatedAt").asLong else 0L
                        ))
                    }
                }
                
                val images = mutableListOf<ImageBackup>()
                if (root.has("images") && root.get("images").isJsonArray) {
                    root.getAsJsonArray("images").forEach { imgElem ->
                        val imgObj = imgElem.asJsonObject
                        images.add(ImageBackup(
                            oldId = if (imgObj.has("oldId")) imgObj.getAsJsonPrimitive("oldId").asLong else 0L,
                            noteOldId = if (imgObj.has("noteOldId")) imgObj.getAsJsonPrimitive("noteOldId").asLong else 0L,
                            uri = if (imgObj.has("uri") && !imgObj.get("uri").isJsonNull) imgObj.getAsJsonPrimitive("uri").asString else "",
                            position = if (imgObj.has("position")) imgObj.getAsJsonPrimitive("position").asInt else 0
                        ))
                    }
                }
                
                val payload = BackupPayload(version, exportedAt, appVersion, categories, notes, images)
                val catSize = categories.size
                val noteSize = notes.size
                val imgSize = images.size
                
                val emptyTitleNotes = notes.count { it.title.isNullOrEmpty() }
                val emptyContentNotes = notes.count { it.content.isNullOrEmpty() }
                Timber.tag("Backup")
                    .w("parsed payload: version=${payload.version} categories=$catSize notes=$noteSize images=$imgSize jsonLen=${json.length}")
                Timber.tag("Backup")
                    .w("notes with empty title: $emptyTitleNotes, empty content: $emptyContentNotes")
                
                val (c, n, img) = repository.importBackup(payload, replaceExisting)
                listOf(rawCatLen, rawNotesLen, rawImgLen, catSize, noteSize, imgSize, c, n, img)
            }
            result.onFailure { e ->
                Timber.tag("Backup").e(e, "import failed with exception")
            }
            _backupState.value = result.fold(
                onSuccess = { stats ->
                    val rawCat = stats[0]; val rawNote = stats[1]; val rawImg = stats[2]
                    val catSize = stats[3]; val noteSize = stats[4]; val imgSize = stats[5]
                    val c = stats[6]; val n = stats[7]; val img = stats[8]
                    BackupState.Success("恢复完成: $c/$n/$img (原始JSON: cat=$rawCat note=$rawNote img=$rawImg, 解析后: cat=$catSize note=$noteSize img=$imgSize)")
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

    // --- 进阶功能: 笔记内链 / 模板 / 历史版本 / 加密 -----------------------

    /** 进阶功能: 按精确标题查笔记 (用于内链 [[标题]] 跳转) */
    suspend fun findNoteByTitle(title: String, excludeId: Long = 0L) =
        repository.findByExactTitle(title, excludeId)

    /** 进阶功能: 模糊搜索标题 (用于内链自动补全) */
    suspend fun searchNotesByTitlePrefix(keyword: String, limit: Int = 10) =
        repository.searchByTitlePrefix(keyword, limit)

    /** 进阶功能: 解析内链, 返回 (id, title) 列表 */
    suspend fun resolveNoteLinks(content: String, @Suppress("UNUSED_PARAMETER") currentNoteId: Long = 0L): List<Pair<Long?, String>> {
        val titles = com.qingjian.notes.util.NoteLinkHelper.extractUniqueTitles(content)
        return titles.map { title ->
            val id = repository.getIdByTitle(title)
            id to title
        }
    }

    /** 进阶功能: 模板新建笔记 (一步完成: 渲染模板 + 插入数据库) */
    suspend fun createNoteFromTemplate(
        context: Context,
        templateType: Int,
        categoryId: Long? = null
    ): Long {
        val template = com.qingjian.notes.util.NoteTemplates.get(templateType) ?: return 0L
        val title = com.qingjian.notes.util.NoteTemplates.render(template.title)
        val content = com.qingjian.notes.util.NoteTemplates.render(template.content)
        val id = repository.saveNote(
            NoteEntity(
                title = title,
                content = content,
                categoryId = categoryId,
                templateType = templateType
            )
        )
        com.qingjian.notes.widget.NotesAppWidget.requestRefresh(context)
        return id
    }

    /** 进阶功能: 历史版本列表 */
    fun observeNoteVersions(noteId: Long) = repository.observeNoteVersions(noteId)

    /** 进阶功能: 保存一个历史版本快照 (UI 编辑保存时调用) */
    suspend fun saveNoteVersion(noteId: Long, title: String, content: String) {
        repository.saveNoteVersion(noteId, title, content)
    }

    /** 进阶功能: 删除某个历史版本 */
    fun deleteNoteVersion(versionId: Long) {
        launchSafe("deleteNoteVersion") { repository.deleteNoteVersion(versionId) }
    }

    /** 进阶功能: 恢复某历史版本 (会先把当前内容作为新版本存档) */
    suspend fun restoreNoteVersion(noteId: Long, version: com.qingjian.notes.data.NoteVersionEntity) {
        val current = repository.getNoteOnce(noteId) ?: return
        // 把当前快照存入历史
        repository.saveNoteVersion(current.id, current.title, current.content)
        // 用历史覆盖当前
        repository.updateNoteContent(
            id = noteId,
            title = version.title,
            content = version.content
        )
    }

    /** 进阶功能: 加密笔记正文 */
    suspend fun encryptNote(noteId: Long, password: String): Boolean {
        val note = repository.getNoteOnce(noteId) ?: return false
        if (note.content.isEmpty()) return true
        val encrypted = com.qingjian.notes.util.NoteEncryptor.encrypt(note.content, password)
        val salt = com.qingjian.notes.util.NoteEncryptor.newSalt()
        repository.setNoteEncrypted(noteId, encrypted, salt)
        return true
    }

    /** 进阶功能: 解除加密 */
    suspend fun decryptNote(noteId: Long, password: String): String? {
        val record = repository.getNoteEncryption(noteId) ?: return null
        return runCatching {
            com.qingjian.notes.util.NoteEncryptor.decrypt(record.encryptedContent, password)
        }.getOrNull()
    }

    /** 进阶功能: 检查笔记是否已加密 */
    suspend fun isNoteEncrypted(noteId: Long): Boolean =
        repository.getNoteEncryption(noteId) != null

    /** 进阶功能: 批量导出选中笔记为 Markdown 压缩包 (zip) */
    suspend fun exportNotesAsZip(
        context: Context,
        noteIds: List<Long>,
        targetUri: Uri
    ): Int = withContext(Dispatchers.IO) {
        val notes = repository.getNotesByIds(noteIds)
        val tempDir = java.io.File(context.cacheDir, "export_zip_${System.currentTimeMillis()}").apply { mkdirs() }
        var writtenCount = 0
        notes.forEach { n ->
            val title = n.title.ifBlank { "无标题" }
            val safeName = title.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(60)
            val file = java.io.File(tempDir, "$safeName.md")
            val sb = StringBuilder()
            if (n.title.isNotBlank()) sb.append("# ").append(n.title).appendLine().appendLine()
            if (n.tags.isNotBlank()) sb.appendLine("> 标签: ${n.tags}")
            sb.append(n.content)
            file.writeText(sb.toString(), Charsets.UTF_8)
            writtenCount++
        }
        val zipFile = java.io.File(context.cacheDir, "notes_export_${System.currentTimeMillis()}.zip")
        java.util.zip.ZipOutputStream(java.io.FileOutputStream(zipFile)).use { zos ->
            tempDir.listFiles()?.forEach { f ->
                zos.putNextEntry(java.util.zip.ZipEntry(f.name))
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
            java.io.FileInputStream(zipFile).use { it.copyTo(out) }
        }
        // 清理临时
        tempDir.listFiles()?.forEach { it.delete() }
        tempDir.delete()
        zipFile.delete()
        writtenCount
    }

    /** 高价值/低工作量: 一键导出全部笔记为 Markdown ZIP (用于设置页) */
    suspend fun exportAllNotesAsZip(
        context: Context,
        targetUri: Uri
    ): Int = withContext(Dispatchers.IO) {
        // 取所有有效笔记 (非删除) 的 id 列表, 然后复用 exportNotesAsZip 的单笔记流程
        val noteIds = repository.getAllNotesForSync().map { it.id }
        exportNotesAsZip(context, noteIds, targetUri)
    }

    // --- 用户模板 -------------------------------------------------------

    fun observeUserTemplates() = repository.observeUserTemplates()

    fun addUserTemplate(name: String, content: String, tags: String = "", categoryId: Long? = null) {
        launchSafe("addUserTemplate") { repository.addUserTemplate(name, content, tags, categoryId) }
    }

    fun removeUserTemplate(id: Long) {
        launchSafe("removeUserTemplate") { repository.removeUserTemplate(id) }
    }

    // --- 内链 ---------------------------------------------------------

    fun observeBacklinksFor(noteId: Long) = repository.observeBacklinksFor(noteId)

    fun observeForwardLinksFor(noteId: Long) = repository.observeForwardLinksFor(noteId)

    fun scanAndUpdateBacklinks(noteId: Long, content: String) {
        launchSafe("scanAndUpdateBacklinks") { repository.scanAndUpdateBacklinks(noteId, content) }
    }

    // --- 附件 ------------------------------------------------------------

    fun observeAttachmentsFor(noteId: Long) = repository.observeAttachmentsFor(noteId)

    fun addAttachment(attachment: com.qingjian.notes.data.NoteAttachmentEntity) {
        launchSafe("addAttachment") { repository.addAttachment(attachment) }
    }

    fun removeAttachment(id: Long) {
        launchSafe("removeAttachment") { repository.removeAttachment(id) }
    }

    // --- 评论 --------------------------------------------------------

    fun observeCommentsFor(noteId: Long) = repository.observeCommentsFor(noteId)

    fun addComment(noteId: Long, content: String, createdAt: Long = System.currentTimeMillis()) {
        launchSafe("addComment") { repository.addComment(noteId, content, createdAt) }
    }

    fun removeComment(id: Long) {
        launchSafe("removeComment") { repository.removeComment(id) }
    }

    // --- 同步配置 ---------------------------------------------------

    fun observeSyncConfig() = repository.observeSyncConfig()

    suspend fun getSyncConfig(key: String) = repository.getSyncConfig(key)

    fun putSyncConfig(key: String, value: String) {
        launchSafe("putSyncConfig") { repository.putSyncConfig(key, value) }
    }

    // --- 变更日志 --------------------------------------------------

    fun observeChangesFor(noteId: Long) = repository.observeChangesFor(noteId)

    fun recordChange(noteId: Long, changeType: String, changedAt: Long = System.currentTimeMillis()) {
        launchSafe("recordChange") { repository.recordNoteChange(noteId, changeType, changedAt) }
    }

    // --- 静态站导出 --------------------------------------------------------

    /**
     * 把某分类 (null = 全部) 的笔记导出为可解压的 HTML 小站 ZIP。
     * @return 导出的笔记篇数
     */
    suspend fun exportStaticSite(
        context: Context,
        targetUri: Uri,
        categoryId: Long?,
        siteTitle: String
    ): Int = withContext(Dispatchers.IO) {
        val notes = repository.getNotesOnce(categoryId)
        context.contentResolver.openOutputStream(targetUri, "wt")?.use { output ->
            com.qingjian.notes.util.StaticSiteExporter.export(output, siteTitle, notes)
        } ?: throw IllegalStateException("无法写入目标文件")
    }

    // --- 附件中心 ---------------------------------------------------------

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

    // --- 每日回顾 / 随机漫游 -----------------------------------------------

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

    // --- 系统分享入口 -----------------------------------------------------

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
