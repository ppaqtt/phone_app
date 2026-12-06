package com.qingjian.notes.data

import java.io.File

/** v12: 附件中心里的一条附件 (图片来自 note_images, 音频来自正文 [音频](uri) 语法) */
enum class AttachmentKind { IMAGE, AUDIO }

data class AttachmentItem(
    /** 稳定 key, 用于 LazyColumn 的 key */
    val key: String,
    val kind: AttachmentKind,
    val uri: String,
    val noteId: Long,
    val noteTitle: String
) {
    /** 文件名 (URI 最后一段), 用于列表展示 */
    val displayName: String
        get() = android.net.Uri.parse(uri).lastPathSegment
            ?: uri.substringAfterLast('/').ifBlank { uri }
}

/** v12: 无引用附件扫描结果 */
data class OrphanAttachmentScan(
    val files: List<File> = emptyList(),
    val totalBytes: Long = 0L
)
