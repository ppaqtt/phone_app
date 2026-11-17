package com.example.notes.sync

import android.content.Context
import com.example.notes.data.NoteEntity
import com.example.notes.repository.NotesRepository
import com.google.gson.GsonBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** 单条笔记在远端的 JSON 结构 (不含图片/音频等二进制附件) */
data class SyncNote(
    val schema: Int = 1,
    val syncId: String = "",
    val title: String = "",
    val content: String = "",
    val categoryName: String? = null,
    val tags: String = "",
    val isPinned: Boolean = false,
    val priority: Int = 0,
    val color: Int = 0,
    val reminderTime: Long? = null,
    val reminderRepeat: String = "NONE",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val deletedAt: Long? = null
)

data class SyncOutcome(
    val uploaded: Int,
    val downloaded: Int,
    val conflicts: Int,
    val warnings: List<String>
) {
    val isClean: Boolean get() = warnings.isEmpty()

    fun summary(): String = buildString {
        append("同步完成：上传 $uploaded 条，下载 $downloaded 条")
        if (conflicts > 0) append("，$conflicts 条冲突已保留双版本")
        if (warnings.isNotEmpty()) append("，${warnings.size} 条跳过")
    }
}

/**
 * WebDAV 双向增量同步。
 *
 * 规则:
 * 1) 每条笔记在远端对应 `notes/{syncId}.json`; syncId 首次同步时生成并写回本地。
 * 2) 用本地 `updated_at` 与上次同步时间判断本地是否变化; 用 PROPFIND 的
 *    Last-Modified 判断远端是否变化, 只对变化文件发 GET, 实现增量。
 * 3) 双方都变化且内容不同 → 冲突: 远端版本覆盖原笔记, 本地版本另存为
 *    "冲突副本" 并上传, 保证两份都保留。
 * 4) 软删除以墓碑 JSON (deletedAt != null) 同步, 另一台设备同步后会进回收站。
 *
 * 当前不包含图片 / 音频等二进制附件, UI 中已明确提示。
 */
class WebDavSyncManager(
    context: Context,
    private val repository: NotesRepository
) {

    private val settings = WebDavSettings(context)
    private val gson = GsonBuilder().setPrettyPrinting().create()

    suspend fun sync(
        config: WebDavConfig,
        onProgress: (String) -> Unit = {}
    ): SyncOutcome = withContext(Dispatchers.IO) {
        if (!config.isConfigured) throw IllegalArgumentException("请先填写 WebDAV 地址")
        val client = WebDavClient(config)
        val startedAt = System.currentTimeMillis()
        val lastSyncAt = settings.lastSyncAt
        val firstSync = lastSyncAt <= 0L
        val warnings = ArrayList<String>()

        onProgress("连接 WebDAV…")
        client.ensureDirectory("")
        client.ensureDirectory(NOTES_DIR)

        onProgress("读取远端列表…")
        val remoteEntries = client.list(NOTES_DIR)
            .filter { !it.isDirectory && it.name.endsWith(JSON_SUFFIX) }
        val remoteMap = HashMap<String, DavEntry>(remoteEntries.size)
        remoteEntries.forEach { entry ->
            remoteMap[entry.name.removeSuffix(JSON_SUFFIX)] = entry
        }

        // 1) 给从未同步过的本地笔记补 syncId
        val locals = repository.getAllNotesIncludingDeleted().map { note ->
            if (note.syncId.isNullOrBlank()) {
                val newId = newSyncId()
                repository.setSyncId(note.id, newId)
                note.copy(syncId = newId)
            } else {
                note
            }
        }
        val localMap = locals.associateBy { it.syncId.orEmpty() }
        val categoryNames = repository.getAllCategoriesOnce().associate { it.id to it.name }
        val uploads = LinkedHashMap<String, SyncNote>()
        var downloaded = 0
        var conflicts = 0

        onProgress("对比本地与远端…")
        locals.forEach { local ->
            val syncId = local.syncId.orEmpty()
            if (syncId.isEmpty()) return@forEach
            val remoteEntry = remoteMap[syncId]
            val localChanged = firstSync || local.updatedAt > lastSyncAt

            if (remoteEntry == null) {
                if (firstSync || localChanged) {
                    uploads[syncId] = toSyncNote(local, categoryNames)
                }
                return@forEach
            }

            val remoteChanged = firstSync ||
                remoteEntry.lastModified > lastSyncAt - CLOCK_SKEW_MS ||
                remoteEntry.lastModified == 0L
            if (!remoteChanged) {
                if (localChanged) uploads[syncId] = toSyncNote(local, categoryNames)
                return@forEach
            }

            val remote = fetchRemote(client, syncId, warnings) ?: return@forEach

            if (firstSync) {
                // 首次同步不做冲突副本, 直接按 updatedAt 新者胜出
                if (remote.updatedAt > local.updatedAt) {
                    applyRemote(remote, local)
                    downloaded++
                } else {
                    uploads[syncId] = toSyncNote(local, categoryNames)
                }
                return@forEach
            }

            if (!localChanged) {
                if (remote.updatedAt > local.updatedAt ||
                    (remote.deletedAt != null && local.deletedAt == null)
                ) {
                    applyRemote(remote, local)
                    downloaded++
                }
                return@forEach
            }

            // 双方都变化 (远端 mtime 可能因服务器时钟偏差误报, 用内容 updatedAt 再确认一次)
            if (remote.updatedAt <= lastSyncAt && remote.deletedAt == null) {
                uploads[syncId] = toSyncNote(local, categoryNames)
                return@forEach
            }
            if (remote.updatedAt == local.updatedAt &&
                remote.deletedAt == local.deletedAt
            ) {
                return@forEach
            }
            if (local.deletedAt != null && remote.deletedAt == null) {
                // 本机删除 vs 远端编辑: 保留远端编辑为独立副本, 本机删除生效
                insertRemoteCopy(remote)
                uploads[syncId] = toSyncNote(local, categoryNames)
                conflicts++
            } else {
                // 本机编辑 vs 远端编辑/删除: 本地版本另存副本, 远端版本覆盖原笔记
                if (local.deletedAt == null) {
                    val copy = createConflictCopy(local)
                    uploads[copy.syncId.orEmpty()] = toSyncNote(copy, categoryNames)
                }
                applyRemote(remote, local)
                conflicts++
                downloaded++
            }
        }

        // 2) 远端独有笔记 → 导入本地
        remoteMap.forEach { (syncId, entry) ->
            if (localMap.containsKey(syncId)) return@forEach
            if (!firstSync && entry.lastModified != 0L &&
                entry.lastModified <= lastSyncAt - CLOCK_SKEW_MS
            ) {
                // 上次同步后就存在的文件, 可能是本机硬删除的笔记, 不再复活
                return@forEach
            }
            if (repository.findNoteBySyncId(syncId) != null) return@forEach
            val remote = fetchRemote(client, syncId, warnings) ?: return@forEach
            insertRemote(remote)
            downloaded++
        }

        // 3) 上传变化
        if (uploads.isNotEmpty()) onProgress("上传 ${uploads.size} 条笔记…")
        uploads.values.distinctBy { it.syncId }.forEach { note ->
            runCatching {
                client.putBytes("$NOTES_DIR/${note.syncId}$JSON_SUFFIX", gson.toJson(note).toByteArray(Charsets.UTF_8))
            }.onFailure { e ->
                Timber.tag("WebDavSync").w(e, "upload ${note.syncId} failed")
                warnings.add("上传失败: ${note.title.ifBlank { note.syncId }}")
            }
        }
        val uploaded = uploads.size - warnings.count { it.startsWith("上传失败") }

        if (warnings.isEmpty()) {
            settings.lastSyncAt = startedAt
        }
        val outcome = SyncOutcome(
            uploaded = uploaded.coerceAtLeast(0),
            downloaded = downloaded,
            conflicts = conflicts,
            warnings = warnings
        )
        settings.lastResult = outcome.summary() + " · " +
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
        outcome
    }

    /** 仅测试连接与目录可写性, 不读写笔记 */
    suspend fun testConnection(config: WebDavConfig): String = withContext(Dispatchers.IO) {
        if (!config.isConfigured) throw IllegalArgumentException("请先填写 WebDAV 地址")
        val client = WebDavClient(config)
        client.ensureDirectory("")
        val count = client.list("").count { !it.isDirectory }
        "连接成功，根目录下找到 $count 个文件/文件夹"
    }

    // --- 内部实现 ---------------------------------------------------------

    private fun fetchRemote(
        client: WebDavClient,
        syncId: String,
        warnings: MutableList<String>
    ): SyncNote? = runCatching {
        val json = String(client.getBytes("$NOTES_DIR/$syncId$JSON_SUFFIX"), Charsets.UTF_8)
        gson.fromJson(json, SyncNote::class.java)
    }.onFailure { e ->
        Timber.tag("WebDavSync").w(e, "fetch $syncId failed")
        warnings.add("读取失败: $syncId")
    }.getOrNull()?.takeIf { it.syncId.isNotBlank() }

    private suspend fun applyRemote(remote: SyncNote, local: NoteEntity) {
        val categoryId = remote.categoryName?.let { repository.ensureCategory(it) }
        val merged = local.copy(
            title = remote.title,
            content = remote.content,
            categoryId = categoryId,
            tags = remote.tags,
            isPinned = remote.isPinned,
            priority = remote.priority,
            color = remote.color,
            reminderTime = remote.reminderTime,
            reminderRepeat = remote.reminderRepeat,
            createdAt = remote.createdAt,
            updatedAt = remote.updatedAt,
            deletedAt = remote.deletedAt,
            syncId = local.syncId
        )
        repository.updateNoteFromSync(merged)
    }

    private suspend fun insertRemote(remote: SyncNote) {
        val categoryId = remote.categoryName?.let { repository.ensureCategory(it) }
        repository.insertNoteFromSync(
            NoteEntity(
                id = 0L,
                title = remote.title,
                content = remote.content,
                categoryId = categoryId,
                tags = remote.tags,
                isPinned = remote.isPinned,
                priority = remote.priority,
                color = remote.color,
                reminderTime = remote.reminderTime,
                reminderRepeat = remote.reminderRepeat,
                createdAt = remote.createdAt,
                updatedAt = remote.updatedAt,
                deletedAt = remote.deletedAt,
                syncId = remote.syncId
            )
        )
    }

    /** 删除冲突: 把远端已被删除、但本机仍编辑的内容保留成新笔记 */
    private suspend fun insertRemoteCopy(remote: SyncNote) {
        if (remote.deletedAt != null) return
        val categoryId = remote.categoryName?.let { repository.ensureCategory(it) }
        val now = System.currentTimeMillis()
        repository.insertNoteFromSync(
            NoteEntity(
                id = 0L,
                title = conflictTitle(remote.title, now),
                content = remote.content,
                categoryId = categoryId,
                tags = remote.tags,
                isPinned = false,
                priority = remote.priority,
                color = remote.color,
                reminderTime = null,
                reminderRepeat = "NONE",
                createdAt = now,
                updatedAt = now,
                syncId = newSyncId()
            )
        )
    }

    /** 编辑冲突: 保留本地版本为「冲突副本」, 供用户稍后手动合并 */
    private suspend fun createConflictCopy(local: NoteEntity): NoteEntity {
        val now = System.currentTimeMillis()
        val copy = local.copy(
            id = 0L,
            title = conflictTitle(local.title, now),
            createdAt = now,
            updatedAt = now,
            deletedAt = null,
            lastViewedAt = null,
            syncId = newSyncId()
        )
        val insertedId = repository.insertNoteFromSync(copy)
        return copy.copy(id = insertedId)
    }

    private fun conflictTitle(title: String, now: Long): String {
        val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(now))
        val base = title.ifBlank { "无标题" }
        return "$base (冲突副本 $stamp)"
    }

    private fun toSyncNote(note: NoteEntity, categoryNames: Map<Long, String>): SyncNote =
        SyncNote(
            syncId = note.syncId.orEmpty(),
            title = note.title,
            content = note.content,
            categoryName = note.categoryId?.let { categoryNames[it] },
            tags = note.tags,
            isPinned = note.isPinned,
            priority = note.priority,
            color = note.color,
            reminderTime = note.reminderTime,
            reminderRepeat = note.reminderRepeat,
            createdAt = note.createdAt,
            updatedAt = note.updatedAt,
            deletedAt = note.deletedAt
        )

    private fun newSyncId(): String =
        UUID.randomUUID().toString().replace("-", "")

    companion object {
        private const val NOTES_DIR = "notes"
        private const val JSON_SUFFIX = ".json"
        /** 允许 2 分钟服务器时钟偏差, 避免误判"远端未变化" */
        private const val CLOCK_SKEW_MS = 2 * 60 * 1000L
    }
}
