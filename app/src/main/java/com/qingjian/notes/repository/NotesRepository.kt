package com.qingjian.notes.repository

import com.qingjian.notes.data.BacklinkScanStateDao
import com.qingjian.notes.data.BacklinkScanStateEntity
import com.qingjian.notes.data.AttachmentItem
import com.qingjian.notes.data.AttachmentKind
import com.qingjian.notes.data.CategoryDao
import com.qingjian.notes.data.CategoryEntity
import com.qingjian.notes.data.NoteAttachmentDao
import com.qingjian.notes.data.NoteAttachmentEntity
import com.qingjian.notes.data.NoteBacklinkDao
import com.qingjian.notes.data.NoteBacklinkEntity
import com.qingjian.notes.data.NoteChangeLogDao
import com.qingjian.notes.data.NoteChangeLogEntity
import com.qingjian.notes.data.NoteCharCountRow
import com.qingjian.notes.data.NoteCommentDao
import com.qingjian.notes.data.NoteCommentEntity
import com.qingjian.notes.data.NoteDao
import com.qingjian.notes.data.NoteEntity
import com.qingjian.notes.data.NoteIdTitleContentTags
import com.qingjian.notes.data.NoteImageDao
import com.qingjian.notes.data.NoteImageEntity
import com.qingjian.notes.data.NoteLinkRow
import com.qingjian.notes.data.NoteStatsRow
import com.qingjian.notes.data.NoteWithCategory
import com.qingjian.notes.data.NoteWithCategoryAndImages
import com.qingjian.notes.data.SearchHistoryDao
import com.qingjian.notes.data.SearchHistoryEntity
import com.qingjian.notes.data.SyncConfigDao
import com.qingjian.notes.data.SyncConfigEntity
import com.qingjian.notes.data.TagGroupDao
import com.qingjian.notes.data.TagGroupEntity
import com.qingjian.notes.data.TagGroupTagEntity
import com.qingjian.notes.data.UserNoteTemplateDao
import com.qingjian.notes.data.UserNoteTemplateEntity
import com.qingjian.notes.util.BackupManager
import com.qingjian.notes.util.BackupPayload
import android.net.Uri
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.UUID

/** 正文里音频附件的 Markdown 语法: [音频](content://...) */
private val AUDIO_LINK_REGEX = Regex("\\[音频\\]\\(([^)]+)\\)")

/**
 * Single source of truth for the UI layer. The ViewModel never talks to the
 * DAOs directly — that keeps test doubles and future data sources (network,
 * sync) easy to plug in.
 */

/** F13: 4 个基础计数, combine 一次发射避免 UI 多次重组 */
data class StatsTotals(
    val totalNotes: Int,
    val pinnedNotes: Int,
    val notesWithReminder: Int,
    val totalImages: Int
)

class NotesRepository(
    private val database: RoomDatabase,
    private val noteDao: NoteDao,
    private val categoryDao: CategoryDao,
    private val noteImageDao: NoteImageDao,
    private val noteVersionDao: com.qingjian.notes.data.NoteVersionDao,
    private val noteEncryptionDao: com.qingjian.notes.data.NoteEncryptionDao,
    private val tagGroupDao: TagGroupDao,
    private val noteBacklinkDao: NoteBacklinkDao,
    private val noteAttachmentDao: NoteAttachmentDao,
    private val noteCommentDao: NoteCommentDao,
    private val searchHistoryDao: SearchHistoryDao,
    private val syncConfigDao: SyncConfigDao,
    private val noteChangeLogDao: NoteChangeLogDao,
    private val userNoteTemplateDao: UserNoteTemplateDao,
    private val backlinkScanStateDao: BacklinkScanStateDao
) {

    // --- Notes -----------------------------------------------------------

    fun observeNotes(): Flow<List<NoteWithCategory>> = noteDao.observeAll()

    fun observeNote(id: Long): Flow<NoteWithCategory?> = noteDao.observeById(id)

    fun observeNoteWithImages(id: Long): Flow<NoteWithCategoryAndImages?> =
        noteDao.observeWithImages(id)

    fun observeNotesByCategory(categoryId: Long): Flow<List<NoteWithCategory>> =
        noteDao.observeByCategory(categoryId)

    fun searchNotes(query: String): Flow<List<NoteWithCategory>> =
        if (query.isBlank()) noteDao.observeAll() else noteDao.search(query)

    suspend fun saveNote(note: NoteEntity): Long {
        val now = System.currentTimeMillis()
        return if (note.id == 0L) {
            noteDao.insert(
                note.copy(
                    updatedAt = now,
                    syncId = note.syncId.ifBlank { UUID.randomUUID().toString() }
                )
            )
        } else {
            // 编辑时保留创建时间 / 同步标识 / 回收站状态, 避免整行 REPLACE 丢掉这些字段
            val existing = noteDao.getNoteOnce(note.id)
            noteDao.update(
                note.copy(
                    createdAt = existing?.createdAt ?: note.createdAt,
                    updatedAt = now,
                    syncId = note.syncId.ifBlank {
                        existing?.syncId?.ifBlank { UUID.randomUUID().toString() }
                            ?: UUID.randomUUID().toString()
                    },
                    deletedAt = existing?.deletedAt ?: note.deletedAt,
                    lastViewedAt = existing?.lastViewedAt ?: note.lastViewedAt
                )
            )
            note.id
        }
    }

    suspend fun deleteNote(note: NoteEntity) = noteDao.delete(note)

    /**
     * F2: 删除按钮改走"软删除" — 把 deleted_at 设为当前时间, 笔记从列表消失,
     * 30 天内可在回收站恢复, 30 天后由 [TrashJanitor] 真删。
     * 用"真删"路径只在"回收站永久删除"按钮和备份清空时使用。
     */
    suspend fun deleteNote(id: Long) = noteDao.softDelete(id)

    /**
     * F2: 真正从数据库删除一条笔记 (硬删除), 关联 note_images 通过
     * 外键 CASCADE 自动级联删除。
     */
    suspend fun permanentDeleteNote(id: Long) = noteDao.permanentDelete(id)
    suspend fun togglePin(id: Long, pinned: Boolean) = noteDao.setPinned(id, pinned)

    /**
     * P97: 获取笔记及其图片的快照, 用于删除-撤销逻辑。
     * 调用者负责在删除前保存, 撤销时通过 [restoreNoteFromSnapshot] 还原。
     */
    suspend fun getNoteSnapshot(id: Long): NoteWithCategoryAndImages? =
        noteDao.getWithImagesOnce(id)

    /**
     * P97: 用快照恢复一条笔记 (包括原 id 和全部图片)。
     * 关联图片必须先恢复, 否则 noteId 外键可能找不到对应笔记。
     *
     * F2: 撤销软删除时, 强制把 deleted_at 置 NULL, 否则软删除行还在, 主列表看不到。
     */
    suspend fun restoreNoteFromSnapshot(snapshot: NoteWithCategoryAndImages) {
        database.withTransaction {
            val restored = snapshot.note.copy(
                deletedAt = null,
                updatedAt = System.currentTimeMillis()
            )
            noteDao.insertWithId(restored)
            noteImageDao.deleteByNote(snapshot.note.id)
            val images = snapshot.images.map { it.copy(id = 0) }
            if (images.isNotEmpty()) noteImageDao.insertAll(images)
        }
    }

    suspend fun setPriority(id: Long, priority: Int) = noteDao.setPriority(id, priority)
    suspend fun setTags(id: Long, tags: String) = noteDao.setTags(id, tags)
    suspend fun moveToCategory(id: Long, categoryId: Long?) = noteDao.setCategory(id, categoryId)

    suspend fun getAllNotesForSync(): List<NoteEntity> = noteDao.getAllNotesForSync()

    /** F3: 桌面小部件取最近 N 条笔记 */
    suspend fun getRecentNotes(limit: Int = 5): List<NoteEntity> = noteDao.getRecentNotes(limit)

    /**
     * F15: 一次性取一条笔记 (按主键), 用于 ReminderWorker 检查 repeat 字段。
     * 非响应式, 避免 Room 在 Worker 协程里订阅 Flow 持长生命周期。
     */
    suspend fun getNoteOnce(id: Long): NoteEntity? = noteDao.getNoteOnce(id)

    /** F15: 一次性更新提醒时间 + 重复模式 (触发后重排) */
    suspend fun updateReminder(id: Long, reminderTime: Long, repeat: String) {
        noteDao.updateReminderTime(id, reminderTime)
        noteDao.setReminderRepeat(id, repeat)
    }

    /**
     * 批量移除所有笔记中的指定标签 (一次 SQL 完成)。
     *
     * P111-FIX: 旧实现走 DAO `@Query` 内联 SQL, KSP 解析器在 `|| :tag ||`
     * 处报 "no viable alternative at input 'UPDATE notes SET tag' / Unused parameter: tag"。
     * 上一版改用 `@RawQuery` + `SimpleSQLiteQuery` 也引起 88 个 cascade 编译错误。
     *
     * 最终方案: 完全绕开 Room/KSP 解析, 直接用 `database.openHelper.writableDatabase.execSQL()`
     * 执行, SQL 中 `:tag` 替换为已转义的字面量, 由 SQLite 直接解析。
     *
     * SQL 含义: 包裹后用 REPLACE 去除 `,tag,` 子串, 再 TRIM 掉残留首尾逗号。
     * WHERE 用 `instr` 提前过滤, 减少 REPLACE 调用次数 (空 tags 跳过)。
     *
     * 安全性: tag 通过 [escapeSqlString] 转义, 拒绝包含分隔符/控制字符的输入,
     * 避免 SQL 注入; 空 tag / 纯空白 tag 直接 no-op。
     */
    suspend fun removeTagFromAllNotes(tag: String) {
        if (tag.isBlank()) return
        // 防御: tag 内不能含逗号 (会破坏 `,tag,` 包裹语义); 也不能含 SQL 控制字符
        val sanitized = tag.replace(",", "").replace(Regex("[\\x00'\";\\-\\-]"), "")
        if (sanitized.isBlank()) return
        val escaped = escapeSqlString(sanitized)
        val sql = """
            UPDATE notes
            SET tags = TRIM(',' FROM REPLACE(',' || tags || ',', ',' || '$escaped' || ',', ','))
            WHERE tags != '' AND instr(',' || tags || ',', ',' || '$escaped' || ',') > 0
        """.trimIndent()
        database.withTransaction {
            database.openHelper.writableDatabase.execSQL(sql)
        }
    }

    /** 把字符串转义为 SQL 字面量, 包裹单引号并转义内部单引号 */
    private fun escapeSqlString(s: String): String =
        s.replace("'", "''")

    // --- Categories ------------------------------------------------------

    fun observeCategories(): Flow<List<CategoryEntity>> = categoryDao.observeAll()

    suspend fun addCategory(name: String, color: Int, parentId: Long? = null): Long =
        categoryDao.insert(CategoryEntity(name = name.trim(), color = color, parentId = parentId))

    /** F12: 修改分类的父级 */
    suspend fun setCategoryParent(id: Long, parentId: Long?) =
        categoryDao.setParent(id, parentId)

    /**
     * 中价值/中工作量: 设置分类置顶状态。
     */
    suspend fun setCategoryPinned(id: Long, pinned: Boolean) =
        categoryDao.setPinned(id, pinned)

    suspend fun deleteCategory(category: CategoryEntity) = categoryDao.delete(category)

    /**
     * P61: 观察某分类下的笔记数, 用 SQL COUNT 替代内存过滤。
     */
    fun observeNoteCountForCategory(categoryId: Long): Flow<Int> =
        categoryDao.observeNoteCountForCategory(categoryId)

    /**
     * 删除分类前先清理笔记的 category_id 和子分类的 parent_id, 避免外键约束失败。
     * P54: 用 [RoomDatabase.withTransaction] 包裹两步操作, 保证原子性。
     * (Room 的 @Transaction 注解只对 DAO 接口方法生效, 在 Repository 上无效。)
     *
     * F12: 增加"清空子分类 parent_id"步骤, 防止删父分类后子分类残留指向不存在的父级。
     */
    suspend fun deleteCategorySafely(category: CategoryEntity) {
        database.withTransaction {
            categoryDao.clearCategoryForNotes(category.id)
            categoryDao.clearParentForChildren(category.id)
            categoryDao.delete(category)
        }
    }

    suspend fun noteCountForCategory(id: Long): Int = categoryDao.noteCountForCategory(id)

    // --- Stats (F13) ------------------------------------------------------

    /** F13: 全部 / 置顶 / 提醒数 (Flow, 增删改自动刷新) */
    fun observeStatsTotals() = combine(
        noteDao.observeTotalCount(),
        noteDao.observePinnedCount(),
        noteDao.observeReminderCount(),
        noteImageDao.observeImageCount()
    ) { total, pinned, reminder, images ->
        StatsTotals(total, pinned, reminder, images)
    }

    /** F13: 一次性取全量笔记内容投影, 客户端做字数/分类/月度统计 */
    suspend fun getStatsRows(): List<NoteStatsRow> = noteDao.getContentForStats()

    // --- Note Images -----------------------------------------------------

    fun observeNoteImages(noteId: Long): Flow<List<NoteImageEntity>> =
        noteImageDao.observeByNote(noteId)

    /** 用一组图片 URI 替换该笔记的全部图片 (按传入顺序写入 position) */
    suspend fun replaceNoteImages(noteId: Long, uris: List<String>) {
        noteImageDao.deleteByNote(noteId)
        if (uris.isEmpty()) return
        val entities = uris.mapIndexed { index, uri ->
            NoteImageEntity(noteId = noteId, uri = uri, position = index)
        }
        noteImageDao.insertAll(entities)
    }

    suspend fun appendNoteImages(noteId: Long, uris: List<String>, startPosition: Int) {
        if (uris.isEmpty()) return
        val entities = uris.mapIndexed { index, uri ->
            NoteImageEntity(noteId = noteId, uri = uri, position = startPosition + index)
        }
        noteImageDao.insertAll(entities)
    }

    suspend fun deleteNoteImage(image: NoteImageEntity) = noteImageDao.delete(image)

    // --- Trash (F2) ------------------------------------------------------

    /** F2: 回收站列表 (Flow, 自动刷新) */
    fun observeTrash() = noteDao.observeTrash()

    /** F2: 回收站条目数 (用于 UI 角标) */
    fun observeTrashCount(): Flow<Int> = noteDao.observeTrashCount()

    /** F2: 从回收站恢复一条笔记 */
    suspend fun restoreFromTrash(id: Long) = noteDao.restoreFromTrash(id)

    /**
     * F2: 物理删除回收站里某条笔记 (永久删除按钮)。
     * 注意 deleteNote(id) 走软删除, 想真删必须调这个。
     */
    suspend fun permanentlyDeleteTrashed(id: Long) = noteDao.permanentDelete(id)

    /**
     * F2: 清空 N 天前的已删笔记 (后台 TrashJanitor 调)。
     * @return 真删的条数
     */
    suspend fun purgeOldTrash(daysOld: Int = 30): Int {
        val threshold = System.currentTimeMillis() - daysOld * 24L * 60 * 60 * 1000
        return noteDao.purgeOldTrash(threshold)
    }

    /**
     * F9: 清空笔记相关的全部表 (notes / note_images / categories / trash)
     * 用于忘记 PIN 后的数据重置流程。在事务中执行, 保证全清或全留。
     */
    suspend fun clearAllNotesAndRelated() {
        database.withTransaction {
            noteImageDao.clearAll()
            noteDao.clearAll()
            categoryDao.clearAll()
        }
    }

    // --- Backup / Restore (F1) -----------------------------------------

    /**
     * F1: 一次性把所有数据拉出来, 构建成可序列化的 payload。
     * 用事务保证导出期间 4 个表的数据一致 (避免读到半改状态)。
     */
    suspend fun exportBackup(appVersion: String): BackupPayload {
        return database.withTransaction {
            val categories = categoryDao.getAllOnce()
            val notes = noteDao.getAllNotesForSync()
            val images = noteImageDao.getAllOnce()
            com.qingjian.notes.util.BackupManager.buildPayload(
                appVersion = appVersion,
                categories = categories,
                notes = notes,
                images = images
            )
        }
    }

    /**
     * F1: 用 payload 还原数据, 全部在一个事务里完成。
     *
     * @param replaceExisting true = 清空旧数据再导入 (典型用法);
     *                        false = 保留旧数据, 备份内容作为新增 (id 会重新分配)。
     * @return (导入的分类数, 导入的笔记数, 导入的图片数)
     *
     * 实现要点:
     * 1) 旧 id → 新 id 映射表, 处理数据库 AUTO_INCREMENT 复用问题;
     * 2) 分类先于笔记导入, 否则笔记的 category_id 外键找不到父;
     * 3) 笔记先于图片导入, 否则图片的 noteId 外键找不到父;
     * 4) 不删除旧 category, 用 REPLACE 让 OnConflictStrategy 处理。
     */
    suspend fun importBackup(
        payload: BackupPayload,
        replaceExisting: Boolean
    ): Triple<Int, Int, Int> {
        return database.withTransaction {
            if (replaceExisting) {
                // 清空 3 张表; 图片先删 (外键依赖), 笔记次之, 分类最后
                noteImageDao.clearAll()
                noteDao.clearAll()
                categoryDao.clearAll()
            }

            val categories = payload.categories ?: emptyList()
            val notes = payload.notes ?: emptyList()
            val images = payload.images ?: emptyList()

            // 1) 分类
            val categoryIdMap = HashMap<Long, Long>(categories.size)
            categories.forEach { c ->
                val newId = categoryDao.insertWithId(
                    CategoryEntity(
                        id = c.oldId,
                        name = c.name ?: "",
                        color = if (c.color == 0) 0xFF6750A4.toInt() else c.color,
                        createdAt = if (c.createdAt == 0L) System.currentTimeMillis() else c.createdAt,
                        syncId = c.syncId.orEmpty()
                    )
                )
                categoryIdMap[c.oldId] = newId
            }

            // F12: 第二轮 — 维护 parent_id。老备份没有 parentOldId 时仍保持顶级。
            // 用单独的循环确保父分类已先插入, 查找 categoryIdMap 不会撞到 -1。
            categories.forEach { c ->
                if (c.parentOldId != null) {
                    val newId = categoryIdMap[c.oldId] ?: return@forEach
                    val newParentId = categoryIdMap[c.parentOldId]
                    categoryDao.setParent(newId, newParentId)
                }
            }

            // 2) 笔记
            val noteIdMap = HashMap<Long, Long>(notes.size)
            notes.forEach { n ->
                val newCategoryId = n.categoryOldId?.let { categoryIdMap[it] }
                val newId = noteDao.insertWithId(
                    NoteEntity(
                        id = n.oldId,
                        title = n.title ?: "",
                        content = n.content ?: "",
                        categoryId = newCategoryId,
                        tags = n.tags ?: "",
                        isPinned = n.isPinned,
                        priority = n.priority,
                        color = if (n.color == 0) -1 else n.color,
                        reminderTime = n.reminderTime,
                        reminderRepeat = if (n.reminderRepeat.isNullOrBlank()) "NONE" else n.reminderRepeat,
                        createdAt = if (n.createdAt == 0L) System.currentTimeMillis() else n.createdAt,
                        updatedAt = if (n.updatedAt == 0L) System.currentTimeMillis() else n.updatedAt,
                        deletedAt = n.deletedAt,
                        lastViewedAt = n.lastViewedAt,
                        syncId = n.syncId.orEmpty()
                    )
                )
                noteIdMap[n.oldId] = newId
            }

            // 3) 图片
            val imageEntities = images.mapNotNull { img ->
                val newNoteId = noteIdMap[img.noteOldId] ?: return@mapNotNull null
                val u = img.uri ?: return@mapNotNull null
                NoteImageEntity(
                    id = img.oldId,
                    noteId = newNoteId,
                    uri = u,
                    position = img.position
                )
            }
            if (imageEntities.isNotEmpty()) {
                noteImageDao.insertAll(imageEntities)
            }

            Timber.tag("Backup")
                .i("imported categories=${categoryIdMap.size} notes=${noteIdMap.size} images=${imageEntities.size}")
            // 验证: 事务内立即读一次确认数据真的落库了
            val verifyNotes = noteDao.getAllNotesForSync().size
            val verifyCats = categoryDao.getAllOnce().size
            val verifyImages = noteImageDao.getAllOnce().size
            Timber.tag("Backup").i("verify after import: notes=$verifyNotes categories=$verifyCats images=$verifyImages")
            Triple(categoryIdMap.size, noteIdMap.size, imageEntities.size)
        }
    }

    // --- 进阶功能: 笔记内链 / 模板 / 历史版本 / 加密 / 批量导出 -------

    /** 进阶功能: 按精确标题查笔记 (内链跳转) */
    suspend fun findByExactTitle(title: String, excludeId: Long = 0L): NoteWithCategory? =
        noteDao.findByExactTitle(title, excludeId)

    /** 进阶功能: 模糊搜索标题 (内链自动补全) */
    suspend fun searchByTitlePrefix(keyword: String, limit: Int = 10): List<NoteWithCategory> =
        noteDao.searchByTitlePrefix(keyword, limit)

    /** 进阶功能: 标题 -> id 解析 */
    suspend fun getIdByTitle(title: String): Long? = noteDao.getIdByTitle(title)

    /** 进阶功能: 历史版本列表 (Flow) */
    fun observeNoteVersions(noteId: Long) = noteVersionDao.observeByNote(noteId)

    /** 进阶功能: 保存一个历史版本快照 */
    suspend fun saveNoteVersion(noteId: Long, title: String, content: String) {
        noteVersionDao.insert(com.qingjian.notes.data.NoteVersionEntity(noteId = noteId, title = title, content = content))
        // 保留最近 20 个版本
        val overflow = noteVersionDao.getOverflow(noteId, keepCount = 20)
        if (overflow.isNotEmpty()) {
            noteVersionDao.deleteByIds(overflow.map { it.id })
        }
    }

    /** 进阶功能: 删除某个历史版本 */
    suspend fun deleteNoteVersion(versionId: Long) = noteVersionDao.deleteByIds(listOf(versionId))

    /** 进阶功能: 覆盖笔记标题与内容 (历史版本恢复用) */
    suspend fun updateNoteContent(id: Long, title: String, content: String) {
        val current = noteDao.getNoteOnce(id) ?: return
        noteDao.update(
            current.copy(
                title = title,
                content = content,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    /** 进阶功能: 设置笔记加密 (加密 content 后清空原文) */
    suspend fun setNoteEncrypted(noteId: Long, encryptedContent: String, salt: String) {
        noteEncryptionDao.upsert(
            com.qingjian.notes.data.NoteEncryptionEntity(
                noteId = noteId,
                encryptedContent = encryptedContent,
                salt = salt
            )
        )
        // 把原 content 清空 (只保留 title), 这样搜索时不会泄漏密文, 列表展示也只看标题
        val current = noteDao.getNoteOnce(noteId) ?: return
        noteDao.update(current.copy(content = "", updatedAt = System.currentTimeMillis()))
    }

    /** 进阶功能: 读取加密记录 */
    suspend fun getNoteEncryption(noteId: Long) = noteEncryptionDao.get(noteId)

    /** 进阶功能: 解除加密 (恢复原文) */
    suspend fun removeNoteEncryption(noteId: Long, plainContent: String) {
        noteEncryptionDao.delete(noteId)
        val current = noteDao.getNoteOnce(noteId) ?: return
        noteDao.update(current.copy(content = plainContent, updatedAt = System.currentTimeMillis()))
    }

    /** 进阶功能: 批量按 id 取笔记 (用于 zip 导出) */
    suspend fun getNotesByIds(ids: List<Long>): List<NoteEntity> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        // 走通用 query, 避免为单次使用加 DAO
        ids.mapNotNull { id -> noteDao.getNoteOnce(id) }
    }

    // --- 高价值/低工作量: 星标 + 排序扩展 -----------------------------

    /** 设置/取消笔记星标 (高价值/低工作量) */
    suspend fun setFavorite(id: Long, favorite: Boolean) = noteDao.setFavorite(id, favorite)

    /** 响应式: 统计当前收藏的笔记总数 (用于角标 / 状态管理) */
    fun observeFavoriteCount(): Flow<Int> = noteDao.observeFavoriteCount()

    /** 一次性取所有笔记的 (id, 字符数) 投影, 为"按字数排序"提供排序键 */
    suspend fun getCharCounts(): List<com.qingjian.notes.data.NoteCharCountRow> = noteDao.getCharCounts()

    // --- 中价值/中工作量: 标签分组 ------------------------------------

    /** 观察所有标签分组 */
    fun observeTagGroups(): Flow<List<TagGroupEntity>> = tagGroupDao.observeAll()

    /** 新增标签分组 */
    suspend fun addTagGroup(name: String, color: Int = 0xFF6750A4.toInt()): Long =
        tagGroupDao.insert(TagGroupEntity(name = name.trim(), color = color))

    /** 删除标签分组 */
    suspend fun deleteTagGroup(group: TagGroupEntity) = tagGroupDao.delete(group)

    /** 获取某分组下的所有标签 */
    suspend fun getTagsForGroup(groupId: Long): List<String> = tagGroupDao.getTagsForGroup(groupId)

    /** 添加标签到分组 */
    suspend fun addTagToGroup(tagName: String, groupId: Long) =
        tagGroupDao.insertTagToGroup(TagGroupTagEntity(tagName = tagName.trim(), groupId = groupId))

    /** 从分组移除标签 */
    suspend fun removeTagFromGroup(tagName: String, groupId: Long) =
        tagGroupDao.removeTagFromGroup(tagName.trim(), groupId)

    /** 获取某标签所属的所有分组 id */
    suspend fun getGroupIdsForTag(tagName: String): List<Long> = tagGroupDao.getGroupIdsForTag(tagName.trim())

    // --- 笔记锁定 / 草稿 / 颜色标签 / 阅读时间 ------------------------

    suspend fun setLocked(id: Long, locked: Boolean) = noteDao.setLocked(id, locked)
    suspend fun setDraft(id: Long, draft: Boolean) = noteDao.setDraft(id, draft)
    suspend fun setColorTag(id: Long, colorTag: Int) = noteDao.setColorTag(id, colorTag)
    suspend fun setReadTimeSeconds(id: Long, seconds: Int) = noteDao.setReadTime(id, seconds)
    suspend fun setArchived(id: Long, archived: Boolean) = noteDao.setArchived(id, archived)
    fun observeDrafts(): Flow<List<NoteEntity>> = noteDao.observeDrafts()
    fun observeLocked(): Flow<List<NoteEntity>> = noteDao.observeLocked()
    fun observeArchivedNotes(): Flow<List<NoteEntity>> = noteDao.observeArchivedNotes()

    // --- 反向链接 -------------------------------------------------------

    fun observeBacklinksFor(noteId: Long): Flow<List<NoteEntity>> = noteBacklinkDao.observeBacklinksFor(noteId)
    fun observeForwardLinksFor(noteId: Long): Flow<List<NoteEntity>> = noteBacklinkDao.observeForwardLinksFor(noteId)
    suspend fun scanAndUpdateBacklinks(noteId: Long, content: String) {
        val contentHash = content.trim().hashCode().toLong()
        val existing = backlinkScanStateDao.getByNoteId(noteId)
        if (existing != null && existing.lastContentHash == contentHash) return

        database.withTransaction {
            noteBacklinkDao.deleteBySource(noteId)

            val pattern = Regex("""\[\[([^\[\]\n]{1,60})\]\]""")
            val refs = pattern.findAll(content).mapNotNull { m ->
                val ref = m.groupValues[1].trim()
                if (ref.isEmpty()) null else ref
            }.distinct().toList()

            if (refs.isNotEmpty()) {
                val allNotes = noteDao.getNotesForLinkAndTagScan()
                val matches = refs.flatMap { ref ->
                    allNotes.filter {
                        it.title.trim().equals(ref, ignoreCase = true) ||
                        it.title.contains(ref, ignoreCase = true)
                    }
                }.distinctBy { it.id }
                val titleToId = matches.associate { it.title.trim() to it.id }
                refs.forEach { ref ->
                    val targetId = titleToId[ref]
                        ?: matches.firstOrNull { it.title.contains(ref, ignoreCase = true) }?.id
                        ?: return@forEach
                    if (targetId != noteId) {
                        noteBacklinkDao.upsert(
                            NoteBacklinkEntity(sourceNoteId = noteId, targetNoteId = targetId)
                        )
                    }
                }
            }

            backlinkScanStateDao.upsert(
                BacklinkScanStateEntity(noteId = noteId, lastScannedAt = System.currentTimeMillis(), lastContentHash = contentHash)
            )
        }
    }

    // --- 附件（语音/图片/通用） ---------------------------------------

    fun observeAttachmentsFor(noteId: Long): Flow<List<NoteAttachmentEntity>> = noteAttachmentDao.observeByNote(noteId)
    suspend fun addAttachment(attachment: NoteAttachmentEntity) = noteAttachmentDao.insert(attachment)
    suspend fun removeAttachment(id: Long) = noteAttachmentDao.deleteById(id)
    suspend fun reorderAttachmentsFor(@Suppress("UNUSED_PARAMETER") noteId: Long, ids: List<Long>) {
        database.withTransaction {
            ids.forEachIndexed { idx, aid -> noteAttachmentDao.updatePosition(aid, idx) }
        }
    }

    // --- 评论 -----------------------------------------------------------

    fun observeCommentsFor(noteId: Long): Flow<List<NoteCommentEntity>> = noteCommentDao.observeByNote(noteId)
    suspend fun addComment(noteId: Long, content: String, createdAt: Long = System.currentTimeMillis()) =
        noteCommentDao.insert(NoteCommentEntity(noteId = noteId, content = content.trim(), createdAt = createdAt))
    suspend fun removeComment(id: Long) = noteCommentDao.deleteById(id)

    // --- 搜索历史 -------------------------------------------------------

    fun observeSearchHistory(limit: Int = 10): Flow<List<SearchHistoryEntity>> = searchHistoryDao.observeRecent(limit)
    suspend fun recordSearch(query: String) {
        if (query.isBlank()) return
        searchHistoryDao.upsertSearch(query.trim())
    }
    suspend fun clearSearchHistory() = searchHistoryDao.clearAll()

    // --- 同步配置 -------------------------------------------------------

    fun observeSyncConfig(): Flow<List<SyncConfigEntity>> = syncConfigDao.observeAll()
    suspend fun getSyncConfig(key: String): SyncConfigEntity? = syncConfigDao.getByKey(key)
    suspend fun putSyncConfig(key: String, value: String) =
        syncConfigDao.upsert(SyncConfigEntity(key = key.trim(), value = value))

    // --- 用户模板 -------------------------------------------------------

    fun observeUserTemplates(): Flow<List<UserNoteTemplateEntity>> = userNoteTemplateDao.observeAll()
    suspend fun addUserTemplate(name: String, content: String, tags: String = "", categoryId: Long? = null): Long =
        userNoteTemplateDao.insert(UserNoteTemplateEntity(name = name.trim(), content = content, tags = tags, categoryId = categoryId, createdAt = System.currentTimeMillis()))
    suspend fun removeUserTemplate(id: Long) = userNoteTemplateDao.deleteById(id)

    // --- 变更日志 -------------------------------------------------------

    suspend fun recordNoteChange(noteId: Long, changeType: String, changedAt: Long = System.currentTimeMillis()) =
        noteChangeLogDao.insert(NoteChangeLogEntity(noteId = noteId, changeType = changeType, changedAt = changedAt))
    fun observeChangesFor(noteId: Long): Flow<List<NoteChangeLogEntity>> = noteChangeLogDao.observeByNote(noteId)

    // --- 高级统计 -------------------------------------------------------

    suspend fun getAllNoteIdsTitleContentTags(): List<NoteIdTitleContentTags> = noteDao.getNotesForLinkAndTagScan()

    // --- WebDAV 同步 -----------------------------------------------------

    /** 双链图谱: 取全部未删除笔记的 id/标题/正文 */
    suspend fun getLinkRows(): List<NoteLinkRow> = noteDao.getLinkRows()

    /** 静态站导出: 取某个分类 (null=全部) 的有效笔记, 非响应式 */
    suspend fun getNotesOnce(categoryId: Long?): List<NoteEntity> =
        if (categoryId == null) {
            noteDao.getAllNotesForSync()
        } else {
            noteDao.getByCategoryOnce(categoryId).map { it.note }
        }

    /** 打开笔记时记录查看时间 (每日回顾加权依据) */
    suspend fun markViewed(id: Long) = noteDao.markViewed(id)

    // --- 附件中心 --------------------------------------------------------

    /**
     * 全库附件: 图片 (note_images) + 音频 (正文 `[音频](uri)`)。
     * 只列未删除笔记; 删除的笔记仍参与 orphan 引用判断, 避免恢复后丢附件。
     */
    fun observeAttachmentItems(): Flow<List<AttachmentItem>> = combine(
        noteDao.observeAll(),
        noteImageDao.observeAllImages()
    ) { notes, images ->
        val noteById = notes.associateBy { it.note.id }
        val items = ArrayList<AttachmentItem>(images.size + 8)
        images.forEach { image ->
            val note = noteById[image.noteId] ?: return@forEach
            items.add(
                AttachmentItem(
                    key = "img_${image.id}",
                    kind = AttachmentKind.IMAGE,
                    uri = image.uri,
                    noteId = note.note.id,
                    noteTitle = note.note.title
                )
            )
        }
        notes.forEach { nwc ->
            AUDIO_LINK_REGEX.findAll(nwc.note.content).forEachIndexed { index, match ->
                items.add(
                    AttachmentItem(
                        key = "audio_${nwc.note.id}_$index",
                        kind = AttachmentKind.AUDIO,
                        uri = match.groupValues[1],
                        noteId = nwc.note.id,
                        noteTitle = nwc.note.title
                    )
                )
            }
        }
        items
    }

    /**
     * 收集所有被引用的附件文件名 (含回收站笔记)。
     * 用文件名而不是完整路径匹配, 因为相册图片是 content:// (无法反查路径),
     * 而拍照/涂鸦/分享图片在应用私有目录, 文件名由本应用生成, 足以判重。
     */
    suspend fun collectReferencedAttachmentNames(): Set<String> {
        val names = HashSet<String>()
        noteImageDao.getAllOnce().forEach { image ->
            Uri.parse(image.uri).lastPathSegment?.let { names.add(it) }
        }
        noteDao.getAllOnceIncludingDeleted().forEach { note ->
            AUDIO_LINK_REGEX.findAll(note.content).forEach { match ->
                Uri.parse(match.groupValues[1]).lastPathSegment?.let { names.add(it) }
            }
        }
        return names
    }

    /**
     * 给所有缺少 sync_id 的笔记/分类补 UUID。
     * 首次同步前调用, 之后每条记录都有稳定的跨设备标识。
     */
    suspend fun ensureSyncIds() {
        database.withTransaction {
            noteDao.getAllOnceIncludingDeleted().forEach { note ->
                if (note.syncId.isBlank()) {
                    noteDao.setSyncId(note.id, UUID.randomUUID().toString())
                }
            }
            categoryDao.getAllOnce().forEach { category ->
                if (category.syncId.isBlank()) {
                    categoryDao.setSyncId(category.id, UUID.randomUUID().toString())
                }
            }
        }
    }

    /**
     * 同步快照: 含软删除墓碑, 不含本机 content:// 图片。
     * 调用前应先 [ensureSyncIds]。
     */
    suspend fun buildSyncPayload(appVersion: String): BackupPayload = database.withTransaction {
        val categories = categoryDao.getAllOnce()
        val notes = noteDao.getAllOnceIncludingDeleted()
        BackupManager.buildSyncPayload(appVersion, categories, notes)
    }

    data class SyncApplyResult(
        val categoriesCreated: Int,
        val notesCreated: Int,
        val notesUpdated: Int
    )

    /**
     * 把合并后的快照写回本地 (不删除本地数据)。
     *
     * 合并规则:
     * - 分类按 syncId 对齐, 老数据无 syncId 时退化为按名称匹配;
     * - 笔记按 syncId 对齐, 远端 updatedAt 更新时才覆盖本地;
     * - 远端墓碑 (deletedAt != null) 会同步为本地软删除。
     */
    suspend fun applySyncPayload(payload: BackupPayload): SyncApplyResult {
        return database.withTransaction {
            var categoriesCreated = 0
            var notesCreated = 0
            var notesUpdated = 0

            val catIdBySync = HashMap<String, Long>()
            val catIdByOld = HashMap<Long, Long>()
            payload.categories?.forEach { c ->
                val syncKey = c.syncId?.takeIf { it.isNotBlank() }
                val bySync = syncKey?.let { categoryDao.findBySyncId(it) }
                // 分类名在本地唯一; 两台设备各自建了同名分类时, 复用本地那条并补上 syncId
                val existing = bySync ?: c.name?.let { categoryDao.findByName(it) }
                val id = if (existing != null) {
                    if (syncKey != null && existing.syncId.isBlank()) {
                        categoryDao.setSyncId(existing.id, syncKey)
                    }
                    existing.id
                } else {
                    categoriesCreated++
                    categoryDao.insert(
                        CategoryEntity(
                            name = c.name ?: "",
                            color = c.color,
                            createdAt = c.createdAt,
                            syncId = syncKey.orEmpty()
                        )
                    )
                }
                syncKey?.let { catIdBySync[it] = id }
                catIdByOld[c.oldId] = id
            }

            payload.notes?.forEach { n ->
                val syncId = n.syncId?.takeIf { it.isNotBlank() }
                    ?: "legacy-${n.oldId}-${n.createdAt}"
                val existing = noteDao.findBySyncId(syncId)
                val resolvedCategory = n.categorySyncId?.let { catIdBySync[it] }
                    ?: n.categoryOldId?.let { catIdByOld[it] }
                    ?: existing?.categoryId

                if (existing == null) {
                    noteDao.insert(
                        NoteEntity(
                            title = n.title ?: "",
                            content = n.content ?: "",
                            categoryId = resolvedCategory,
                            tags = n.tags ?: "",
                            isPinned = n.isPinned,
                            priority = n.priority,
                            color = n.color,
                            reminderTime = n.reminderTime,
                            reminderRepeat = if (n.reminderRepeat.isNullOrBlank()) "NONE" else n.reminderRepeat,
                            createdAt = n.createdAt,
                            updatedAt = n.updatedAt,
                            deletedAt = n.deletedAt,
                            syncId = syncId
                        )
                    )
                    notesCreated++
                } else if (n.updatedAt > existing.updatedAt) {
                    noteDao.update(
                        existing.copy(
                            title = n.title ?: existing.title,
                            content = n.content ?: existing.content,
                            categoryId = resolvedCategory,
                            tags = n.tags ?: existing.tags,
                            isPinned = n.isPinned,
                            priority = n.priority,
                            color = n.color,
                            reminderTime = n.reminderTime,
                            reminderRepeat = if (n.reminderRepeat.isNullOrBlank()) existing.reminderRepeat else n.reminderRepeat,
                            createdAt = n.createdAt,
                            updatedAt = n.updatedAt,
                            deletedAt = n.deletedAt
                        )
                    )
                    notesUpdated++
                }
            }

            SyncApplyResult(categoriesCreated, notesCreated, notesUpdated)
        }
    }
}
