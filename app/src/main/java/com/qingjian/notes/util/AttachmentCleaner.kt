package com.qingjian.notes.util

import android.content.Context
import com.qingjian.notes.data.OrphanAttachmentScan
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * v12: 附件中心的孤儿文件清理。
 *
 * 设计取舍:
 * 1) 只看应用自己的两个附件目录 (images / audio), 不去扫描相册等其他位置;
 * 2) 用"文件名"与引用集合比对 —— 相册图片是 content:// 无法反查路径,
 *    而拍照 / 涂鸦 / 分享图片的文件名由本应用生成, 足以判重;
 * 3) 最近 10 分钟内修改的文件跳过, 避免把正在保存中的涂鸦/分享图片误删。
 */
object AttachmentCleaner {

    private val FRESH_FILE_WINDOW_MS = TimeUnit.MINUTES.toMillis(10)

    fun scan(context: Context, referencedNames: Set<String>): OrphanAttachmentScan {
        val dirs = listOfNotNull(
            context.getExternalFilesDir("images"),
            context.getExternalFilesDir("audio")
        ).filter { it.isDirectory }

        val now = System.currentTimeMillis()
        val orphans = ArrayList<File>()
        var totalBytes = 0L
        for (dir in dirs) {
            val files = dir.listFiles() ?: continue
            for (file in files) {
                if (!file.isFile) continue
                if (referencedNames.contains(file.name)) continue
                if (now - file.lastModified() < FRESH_FILE_WINDOW_MS) continue
                orphans.add(file)
                totalBytes += file.length()
            }
        }
        return OrphanAttachmentScan(
            files = orphans.sortedByDescending { it.lastModified() },
            totalBytes = totalBytes
        )
    }

    fun delete(files: List<File>): Int {
        var deleted = 0
        files.forEach { file ->
            if (runCatching { file.delete() }.getOrDefault(false)) deleted++
        }
        return deleted
    }

    /** 人类可读体积: 1.2 MB / 340 KB / 12 B */
    fun formatSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(java.util.Locale.US, "%.1f MB", mb)
    }
}
