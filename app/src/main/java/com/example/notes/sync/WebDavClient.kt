package com.example.notes.sync

import android.util.Xml
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** 远端目录里的一个条目 (文件或子目录) */
data class DavEntry(
    val name: String,
    val isDirectory: Boolean,
    /** 服务端 Last-Modified, 解析失败为 0 */
    val lastModified: Long,
    val size: Long
)

class WebDavException(val code: Int, message: String) : IOException(message)

/**
 * 最小 WebDAV 客户端 (RFC 4918):
 * - PROPFIND Depth:1 列目录
 * - MKCOL 建目录
 * - PUT / GET / DELETE 同步文件
 *
 * 只依赖项目的 OkHttp, 兼容 Nextcloud / 坚果云 的 Basic Auth。
 * baseUrl 必须是"目标文件夹"的完整地址, 例如:
 * - Nextcloud: https://cloud.example.com/remote.php/dav/files/<user>/qingjian/
 * - 坚果云:    https://dav.jianguoyun.com/dav/qingjian/
 */
class WebDavClient(private val config: WebDavConfig) {

    private val baseUrl: HttpUrl = run {
        val raw = config.baseUrl.trim()
        if (raw.isEmpty()) throw IllegalArgumentException("WebDAV 地址为空")
        val withScheme = if (raw.contains("://")) raw else "https://$raw"
        val normalized = if (withScheme.endsWith("/")) withScheme else "$withScheme/"
        normalized.toHttpUrlOrNull() ?: throw IllegalArgumentException("WebDAV 地址格式不正确")
    }

    private val authHeader: String = Credentials.basic(
        config.username,
        config.password,
        Charsets.UTF_8
    )

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun ensureDirectory(relativePath: String = "") {
        val body = "".toRequestBody(null)
        val response = client.newCall(
            Request.Builder()
                .url(urlFor(relativePath))
                .header("Authorization", authHeader)
                .header("User-Agent", USER_AGENT)
                .method("MKCOL", body)
                .build()
        ).execute()
        response.use {
            // 201 = 创建成功; 405 = 已存在 (不同服务器返回不同)
            if (!it.isSuccessful && it.code != 405) {
                throw WebDavException(it.code, describe("创建目录失败", it.code))
            }
        }
    }

    fun list(directory: String): List<DavEntry> {
        val folderUrl = urlFor(if (directory.endsWith("/")) directory else "$directory/")
        val body = PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url(folderUrl)
            .header("Authorization", authHeader)
            .header("User-Agent", USER_AGENT)
            .header("Depth", "1")
            .method("PROPFIND", body)
            .build()

        val response = client.newCall(request).execute()
        val xml = response.use {
            if (!it.isSuccessful) {
                throw WebDavException(it.code, describe("列目录失败", it.code))
            }
            it.body?.string().orEmpty()
        }
        if (xml.isBlank()) return emptyList()

        val rawEntries = parsePropfind(xml)
        val baseSegments = folderUrl.pathSegments.filter { it.isNotEmpty() }
        val entries = ArrayList<DavEntry>(rawEntries.size)
        rawEntries.forEach { raw ->
            val resolved = folderUrl.resolve(raw.href) ?: return@forEach
            val segments = resolved.pathSegments.filter { it.isNotEmpty() }
            if (segments.size <= baseSegments.size) return@forEach // 目录自身
            if (!segments.take(baseSegments.size).joinToString("/")
                    .equals(baseSegments.joinToString("/"), ignoreCase = true)
            ) {
                // href 不在当前目录下, 忽略
                return@forEach
            }
            val name = segments.lastOrNull() ?: return@forEach
            entries.add(
                DavEntry(
                    name = name,
                    isDirectory = raw.isDirectory,
                    lastModified = raw.lastModified,
                    size = raw.size
                )
            )
        }
        return entries
    }

    fun getBytes(relativePath: String): ByteArray {
        val response = client.newCall(
            Request.Builder()
                .url(urlFor(relativePath))
                .header("Authorization", authHeader)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
        ).execute()
        return response.use {
            if (!it.isSuccessful) throw WebDavException(it.code, describe("下载失败", it.code))
            it.body?.bytes() ?: ByteArray(0)
        }
    }

    fun putBytes(relativePath: String, bytes: ByteArray) {
        val body = bytes.toRequestBody("application/json; charset=utf-8".toMediaType())
        val response = client.newCall(
            Request.Builder()
                .url(urlFor(relativePath))
                .header("Authorization", authHeader)
                .header("User-Agent", USER_AGENT)
                .put(body)
                .build()
        ).execute()
        response.use {
            if (!it.isSuccessful) throw WebDavException(it.code, describe("上传失败", it.code))
        }
    }

    fun delete(relativePath: String) {
        val response = client.newCall(
            Request.Builder()
                .url(urlFor(relativePath))
                .header("Authorization", authHeader)
                .header("User-Agent", USER_AGENT)
                .delete()
                .build()
        ).execute()
        response.use {
            if (!it.isSuccessful && it.code != 404) {
                throw WebDavException(it.code, describe("删除失败", it.code))
            }
        }
    }

    private fun describe(action: String, code: Int): String = when (code) {
        401, 403 -> "认证失败 ($code)，请检查用户名与应用密码"
        404 -> "$action：目录不存在 (404)，请检查 WebDAV 地址"
        507 -> "$action：服务器空间不足 (507)"
        else -> "$action ($code)"
    }

    private fun urlFor(relativePath: String): HttpUrl {
        val clean = relativePath.trim().trimStart('/')
        return if (clean.isEmpty()) baseUrl else baseUrl.newBuilder()
            .addPathSegments(clean)
            .build()
    }

    // --- PROPFIND XML 解析 ------------------------------------------------

    private data class RawEntry(
        var href: String = "",
        var isDirectory: Boolean = false,
        var lastModified: Long = 0L,
        var size: Long = 0L
    )

    private fun parsePropfind(xml: String): List<RawEntry> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))

        val result = ArrayList<RawEntry>()
        var current: RawEntry? = null
        var hrefSeen = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "response" -> {
                            current = RawEntry()
                            hrefSeen = false
                        }
                        "href" -> if (current != null && !hrefSeen) {
                            current.href = parser.nextText().trim()
                            hrefSeen = true
                        }
                        "collection" -> current?.isDirectory = true
                        "getlastmodified" -> current?.lastModified = parseHttpDate(parser.nextText())
                        "getcontentlength" -> current?.size =
                            parser.nextText().trim().toLongOrNull() ?: 0L
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.substringAfter(':') == "response") {
                        current?.let { if (it.href.isNotEmpty()) result.add(it) }
                        current = null
                    }
                }
            }
            event = parser.next()
        }
        return result
    }

    private fun parseHttpDate(value: String): Long {
        val text = value.trim()
        if (text.isEmpty()) return 0L
        val formats = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd HH:mm:ss"
        )
        formats.forEach { pattern ->
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                    isLenient = true
                }.parse(text)?.time
            }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return 0L
    }

    companion object {
        private const val USER_AGENT = "QingjianNotes/1.20 WebDAV"
        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:resourcetype/>
    <d:getlastmodified/>
    <d:getcontentlength/>
    <d:getetag/>
  </d:prop>
</d:propfind>"""
    }
}
