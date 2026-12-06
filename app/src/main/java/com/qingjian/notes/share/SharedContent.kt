package com.qingjian.notes.share

import android.content.Intent
import android.net.Uri

/** v12: 系统分享 / 划词分享进入应用时携带的内容 */
sealed interface SharedContent {
    data class Text(val text: String) : SharedContent
    data class Image(val uri: String) : SharedContent
}

/**
 * 解析 ACTION_SEND / ACTION_PROCESS_TEXT。
 *
 * 支持:
 * - 其他应用「分享」纯文本 → ACTION_SEND + text/plain
 * - 其他应用「分享」图片   → ACTION_SEND + image/*
 * - 选中文字后「分享到清笺」→ ACTION_PROCESS_TEXT
 */
object ShareIntentParser {

    fun parse(intent: Intent?): SharedContent? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_PROCESS_TEXT -> {
                val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
                    ?: intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT_READONLY)
                text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    SharedContent.Text(it)
                }
            }

            Intent.ACTION_SEND -> {
                val type = intent.type.orEmpty()
                if (type.startsWith("image/")) {
                    @Suppress("DEPRECATION")
                    val stream = intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                    stream?.let { SharedContent.Image(it.toString()) }
                } else {
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
                        ?.toString()
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    if (text != null) {
                        SharedContent.Text(text)
                    } else {
                        intent.getStringExtra(Intent.EXTRA_SUBJECT)
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { SharedContent.Text(it) }
                    }
                }
            }

            else -> null
        }
    }
}
