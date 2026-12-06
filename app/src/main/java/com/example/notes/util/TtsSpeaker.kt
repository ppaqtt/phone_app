package com.example.notes.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import timber.log.Timber
import java.util.Locale

/**
 * 系统 TextToSpeech 朗读封装。
 *
 * - 初始化是异步的, 用 [isReady] 判断引擎是否可用;
 * - 长文本按句子切成 <= 3000 字的小段, 用 QUEUE_ADD 排队, 避免超过
 *   TextToSpeech.getMaxSpeechInputLength();
 * - 回调统一切回主线程, 方便 Compose 直接更新状态。
 */
class TtsSpeaker(context: Context) {

    private var tts: TextToSpeech? = null
    private var ready = false
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 朗读状态变化回调, 保证在主线程触发 */
    var onSpeakingChanged: ((Boolean) -> Unit)? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (status == TextToSpeech.SUCCESS) {
                tts?.let { engine ->
                    runCatching { engine.setLanguage(Locale.SIMPLIFIED_CHINESE) }
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = notifySpeaking(true)
                        override fun onDone(utteranceId: String?) = notifySpeaking(false)
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) = notifySpeaking(false)
                    })
                }
            } else {
                Timber.tag("TtsSpeaker").w("TextToSpeech init failed: $status")
            }
        }
    }

    val isReady: Boolean get() = ready

    /**
     * 朗读文本。会先停止上一段。
     * @return false = 引擎未就绪
     */
    fun speak(text: String): Boolean {
        val engine = tts ?: return false
        if (!ready) return false
        val plain = stripMarkdown(text)
        if (plain.isBlank()) return false
        engine.stop()
        val chunks = splitForSpeech(plain)
        chunks.forEachIndexed { index, chunk ->
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(chunk, mode, null, "qingjian_$index")
        }
        return chunks.isNotEmpty()
    }

    fun stop() {
        runCatching { tts?.stop() }
        notifySpeaking(false)
    }

    fun shutdown() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ready = false
    }

    private fun notifySpeaking(speaking: Boolean) {
        mainHandler.post { onSpeakingChanged?.invoke(speaking) }
    }

    /**
     * 极简 Markdown 清洗: 去掉代码围栏、标题井号、强调符号、链接 URL 与表格竖线,
     * 让 TTS 不会把符号念出来。
     */
    private fun stripMarkdown(raw: String): String {
        var text = raw
        text = text.replace(Regex("```[\\s\\S]*?```"), " 代码块 ")
        text = text.replace(Regex("!\\[[^\\]]*\\]\\([^)]*\\)"), " ")
        text = text.replace(Regex("\\[([^\\]]*)\\]\\([^)]*\\)"), "$1")
        text = text.replace(Regex("^\\s{0,3}#{1,6}\\s*", RegexOption.MULTILINE), "")
        text = text.replace(Regex("[*_~`]{1,3}"), "")
        text = text.replace(Regex("^\\s*[-*+]\\s+\\[[ xX]\\]\\s*", RegexOption.MULTILINE), "")
        text = text.replace(Regex("^\\s*[-*+]\\s+", RegexOption.MULTILINE), "")
        text = text.replace("|", " ")
        text = text.replace(Regex("\\n{3,}"), "\n\n")
        return text.trim()
    }

    /** 按句号/问号/感叹号/换行切段, 保证每段不超过引擎上限 */
    private fun splitForSpeech(text: String): List<String> {
        val max = TextToSpeech.getMaxSpeechInputLength().coerceAtMost(3000)
        if (text.length <= max) return listOf(text)

        val result = mutableListOf<String>()
        val sentenceEnd = Regex("(?<=[。！？!?；;\\n])")
        val sentences = text.split(sentenceEnd)
        val buffer = StringBuilder()
        for (sentence in sentences) {
            if (buffer.length + sentence.length > max) {
                if (buffer.isNotEmpty()) {
                    result.add(buffer.toString())
                    buffer.clear()
                }
                if (sentence.length > max) {
                    sentence.chunked(max).forEach { result.add(it) }
                    continue
                }
            }
            buffer.append(sentence)
        }
        if (buffer.isNotEmpty()) result.add(buffer.toString())
        return result
    }
}
