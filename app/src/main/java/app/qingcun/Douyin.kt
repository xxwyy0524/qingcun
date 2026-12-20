package app.qingcun

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

data class Source(val quality: String, val url: String, val size: Long)
data class Video(
    val id: String, val title: String, val author: String, val cover: String?,
    val duration: Long, val streams: List<Source>
)

class Problem(message: String) : IOException(message)

object Douyin {
    const val agent = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    const val referer = "https://www.iesdouyin.com/"
    val client = OkHttpClient.Builder().followRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", agent)
                .header("Referer", referer).header("Accept-Encoding", "identity").build())
        }.build()

    private val links = Regex("""(?i)https?://(?:(?:www|v|m|www-h5)\.)?(?:douyin|iesdouyin)\.com/[a-z0-9_./?%&=+~-]*""")
    private val idPath = Regex("""^/(?:share/)?video/(\d{15,21})/?$""")
    private val short = Regex("""^/[a-zA-Z0-9_-]{3,64}/?$""")
    private val shareHosts = listOf("douyin.com", "iesdouyin.com")
    private val mediaHosts = shareHosts + listOf("snssdk.com", "douyinvod.com", "douyinpic.com",
        "byteimg.com", "bytecdn.cn", "amemv.com", "zjcdn.com", "bytev.com", "pstatp.com")

    fun checkUrl(url: HttpUrl, media: Boolean): HttpUrl {
        val domains = if (media) mediaHosts else shareHosts
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            domains.none { url.host == it || url.host.endsWith("." + it) }) throw Problem("链接来源不受支持")
        return url
    }

    fun id(url: HttpUrl): String? = idPath.matchEntire(url.encodedPath)?.groupValues?.get(1)
        ?: listOf("modal_id", "aweme_id").firstNotNullOfOrNull { key ->
            url.queryParameter(key)?.takeIf { it.matches(Regex("\\d{15,21}")) }
        }

    fun link(text: String): HttpUrl {
        for (match in links.findAll(text.take(16384))) {
            val url = match.value.trimEnd('.').toHttpUrl().newBuilder().scheme("https").port(443).build()
            if (id(url) != null) return url
            if (url.host == "v.douyin.com" && short.matches(url.encodedPath))
                return url.newBuilder().query(null).build()
        }
        throw Problem("请粘贴含抖音视频链接的完整分享文案")
    }

    // Check each redirect before sending a request, including the jump to the video CDN.
    fun open(start: HttpUrl, media: Boolean, range: String? = null): Response {
        var url = start
        repeat(7) {
            val req = Request.Builder().url(checkUrl(url, media))
            if (range != null) req.header("Range", range)
            val response = client.newCall(req.build()).execute()
            if (response.isSuccessful) return response
            response.use {
                if (!it.isRedirect) throw Problem("服务器返回 " + it.code + "，请重新解析或稍后再试")
                val target = it.header("Location")?.let(url::resolve) ?: throw Problem("跳转地址无效")
                url = if (target.scheme == "http" && target.port == 80)
                    target.newBuilder().scheme("https").port(443).build() else target
            }
        }
        throw Problem("链接跳转次数过多")
    }

    fun parse(html: String, expected: String): Video {
        val marker = Regex("""(?:window\.)?_ROUTER_DATA\s*=\s*""").find(html)
            ?: throw Problem("分享页暂不可用，请确认视频可公开播放后重试")
        val json = html.substring(marker.range.last + 1).substringBefore("</script>").trim().trimEnd(';')
        val pages = JsonParser.parseString(json).asJsonObject.getAsJsonObject("loaderData")
        val items = pages.entrySet().asSequence().map { it.value }.filter { it.isJsonObject }
            .mapNotNull { it.asJsonObject.getAsJsonObject("videoInfoRes")?.get("item_list") }
            .filter { it.isJsonArray }.flatMap { it.asJsonArray.asSequence() }
        val item = items.filter { it.isJsonObject }.map { it.asJsonObject }
            .firstOrNull { it.string("aweme_id") == expected }
            ?: throw Problem("没有找到对应的公开视频，可能需要在抖音内观看")
        if (item.get("images")?.let { it.isJsonArray && it.asJsonArray.size() > 0 } == true)
            throw Problem("这是图文作品，目前仅支持视频")
        val video = item.getAsJsonObject("video") ?: throw Problem("作品没有视频")
        val cover = video.getAsJsonObject("cover")?.getAsJsonArray("url_list")
            ?.firstNotNullOfOrNull { runCatching { checkUrl(it.asString.toHttpUrl(), true).toString() }.getOrNull() }
        val addr = video.getAsJsonObject("play_addr")
        val vid = addr.string("uri").takeIf { it.matches(Regex("[a-zA-Z0-9_-]{12,100}")) }
            ?: throw Problem("没有可用的播放标识")
        // Request the playback rendition. Never silently use the watermarked share download.
        val streams = listOf("1080", "720").map {
            val url = "https://aweme.snssdk.com/aweme/v1/play/".toHttpUrl().newBuilder()
                .addQueryParameter("ratio", it + "p").addQueryParameter("video_id", vid).build()
            Source(it + "P", url.toString(), -1)
        }
        return Video(expected, item.string("desc").ifBlank { "抖音视频" },
            item.getAsJsonObject("author")?.string("nickname").orEmpty(), cover,
            video.get("duration")?.asLong ?: 0, streams)
    }

    private fun JsonObject.string(field: String) = get(field)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

    fun verifyVideo(response: Response): Long {
        val body = response.body ?: throw Problem("没有视频数据")
        val buffer = body.source()
        if (!buffer.request(12) || buffer.buffer.clone().readUtf8(8).drop(4) != "ftyp")
            throw Problem("播放源没有返回有效的 MP4 视频")
        return if (response.code == 206) {
            response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1
        } else body.contentLength()
    }

    // ISO BMFF track headers carry width and height as 16.16 fixed point values.
    // An audio track has zero dimensions and can precede the video track.
    internal fun quality(prefix: ByteArray): String? {
        val bytes = ByteBuffer.wrap(prefix)
        for (i in 4 until prefix.size - 4) {
            if (bytes.getInt(i) != 0x746b6864) continue // tkhd
            val length = bytes.getInt(i - 4)
            if (length != 92 && length != 104) continue
            val end = i - 4 + length
            if (end > prefix.size) continue
            val w = bytes.getInt(end - 8) ushr 16
            val h = bytes.getInt(end - 4) ushr 16
            if (w in 64..16384 && h in 64..16384) return minOf(w, h).toString() + "P"
        }
        return null
    }

    suspend fun resolve(text: String): Video = coroutineScope {
        val start = link(text)
        val canonical = id(start)?.let { (referer + "share/video/" + it + "/?from_ssr=1").toHttpUrl() }
        val video = open(canonical ?: start, false).use {
            val current = id(it.request.url) ?: throw Problem("短链已失效，或分享的不是视频")
            val body = it.body ?: throw Problem("分享页返回空内容")
            if (body.source().request(3L * 1024 * 1024)) throw Problem("分享页内容过大")
            parse(body.string(), current)
        }
        val probes = video.streams.map { source -> async {
            try {
                open(source.url.toHttpUrl(), true, "bytes=0-262143").use {
                    val size = verifyVideo(it)
                    val actual = quality(it.peekBody(262144).bytes())
                    source.copy(quality = actual ?: source.quality, url = it.request.url.toString(), size = size)
                }
            } catch (_: IOException) { null }
        } }
        val sources = probes.mapNotNull { it.await() }.sortedByDescending { it.size }
            .distinctBy { if (it.size > 0) it.size else it.url }.distinctBy { it.quality }
            .sortedByDescending { it.quality.dropLast(1).toInt() }
        if (sources.isEmpty()) throw Problem("暂时没有可用的无平台水印播放源，请稍后再试")
        video.copy(streams = sources)
    }
}
