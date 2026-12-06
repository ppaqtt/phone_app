package com.example.notes.util

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.FileProvider
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 真实录音封装。
 *
 * - 用 [MediaRecorder] 把录音落成应用私有目录下的 .m4a (AAC) 文件;
 * - 文件通过 FileProvider 暴露为 content:// URI, 可直接写进笔记正文与播放;
 * - 把生命周期收敛在 start / stop / cancel 三个方法里, 任何一步异常都
 *   保证已创建的半成品文件被删除, 不留垃圾。
 */
class AudioRecorder(private val context: Context) {

    data class Result(
        val uri: String,
        val durationMs: Long,
        val file: File
    )

    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startedAt: Long = 0L

    /**
     * 开始录音。
     * @return true = 已开始; false = 麦克风被占用 / 权限缺失 / 创建文件失败
     */
    @Suppress("DEPRECATION")
    fun start(): Boolean {
        if (recorder != null) return false
        return runCatching {
            val dir = context.getExternalFilesDir("audio") ?: File(context.filesDir, "audio")
            if (!dir.exists()) dir.mkdirs()
            val file = File(
                dir,
                "REC_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())}.m4a"
            )
            // 先记录引用, 失败时由 catch 分支删除半成品文件
            outputFile = file

            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                MediaRecorder()
            }
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(128_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()

            recorder = r
            startedAt = System.currentTimeMillis()
            true
        }.getOrElse { e ->
            Timber.tag("AudioRecorder").e(e, "start failed: ${e.message}")
            releaseQuietly()
            outputFile?.delete()
            outputFile = null
            false
        }
    }

    /** 当前音量, 归一化到 0f..1f, 供录制中的波形使用 */
    fun currentAmplitude(): Float {
        val r = recorder ?: return 0f
        return runCatching {
            (r.maxAmplitude / 32767f).coerceIn(0f, 1f)
        }.getOrDefault(0f)
    }

    /** 停止并返回结果; 失败时删除文件并返回 null */
    fun stop(): Result? {
        val r = recorder ?: return null
        val file = outputFile
        val duration = System.currentTimeMillis() - startedAt
        val stopped = runCatching { r.stop() }.isSuccess
        releaseQuietly()
        outputFile = null

        if (!stopped || file == null || !file.exists() || file.length() <= 0L) {
            file?.delete()
            return null
        }
        val uri = runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            ).toString()
        }.getOrElse { e ->
            Timber.tag("AudioRecorder").e(e, "FileProvider failed")
            file.delete()
            return null
        }
        return Result(uri = uri, durationMs = duration, file = file)
    }

    /** 放弃本次录音 (退出页面 / 开始失败时调用) */
    fun cancel() {
        if (recorder == null) return
        runCatching { recorder?.stop() }
        releaseQuietly()
        outputFile?.delete()
        outputFile = null
    }

    private fun releaseQuietly() {
        runCatching { recorder?.release() }
        recorder = null
    }
}
