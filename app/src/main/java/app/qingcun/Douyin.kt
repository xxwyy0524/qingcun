package app.qingcun

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

data class Source(val quality: String, val url: String, val size: Long,
                  val ranges: Boolean = false, val etag: String? = null)
sealed interface Post {
    val title: String
    val author: String
}
data class Photo(val urls: List<String>)
data class Album(override val title: String, override val author: String, val photos: List<Photo>) : Post
data class Video(
    override val title: String, override val author: String, val cover: String?,
    val duration: Long, val source: Source
) : Post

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
    private val idPath = Regex("""^/(?:share/)?(?:video|note|slides)/(\d{15,21})/?$""")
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
            if (url.host == "v.douyin.com" && short.matches(url.encodedPath)) return url
        }
        throw Problem("请粘贴含抖音视频或图文链接的完整分享文案")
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
                if (range != null && it.code in listOf(400, 416, 501)) throw RangeRejected()
                if (!it.isRedirect) throw Problem("服务器返回 " + it.code + "，请重新解析或稍后再试")
                val target = it.header("Location")?.let(url::resolve) ?: throw Problem("跳转地址无效")
                url = if (target.scheme == "http" && target.port == 80)
                    target.newBuilder().scheme("https").port(443).build() else target
            }
        }
        throw Problem("链接跳转次数过多")
    }

    fun parse(html: String, expected: String): Post {
        val marker = Regex("""(?:window\.)?_ROUTER_DATA\s*=\s*""").find(html)
            ?: throw Problem("分享页暂不可用，请确认视频可公开播放后重试")
        val json = html.substring(marker.range.last + 1).substringBefore("</script>").trim().trimEnd(';')
        val pages = JsonParser.parseString(json).asJsonObject.getAsJsonObject("loaderData")
        val items = pages.entrySet().asSequence().map { it.value }.filter { it.isJsonObject }
            .flatMap { it.asJsonObject.entrySet().asSequence() }
            .mapNotNull { it.value.takeIf { obj -> obj.isJsonObject }?.asJsonObject?.get("item_list") }
            .filter { it.isJsonArray }.flatMap { it.asJsonArray.asSequence() }
        val item = items.filter { it.isJsonObject }.map { it.asJsonObject }
            .firstOrNull { it.string("aweme_id") == expected }
            ?: throw Problem("没有找到对应的公开作品，可能需要在抖音内观看")
        val author = item.get("author")?.takeIf { it.isJsonObject }?.asJsonObject?.string("nickname").orEmpty()
        val images = item.get("images")?.takeIf { it.isJsonArray }?.asJsonArray
        if (images != null && images.size() > 0) {
            val photos = images.map { image ->
                val urls = image.takeIf { it.isJsonObject }?.asJsonObject?.get("url_list")
                    ?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { raw ->
                        runCatching { checkUrl(raw.asString.toHttpUrl(), true).toString() }.getOrNull()
                    }.orEmpty().distinct()
                if (urls.isEmpty()) throw Problem("部分图片地址不可用，请重新分享图集")
                Photo(urls)
            }
            return Album(item.string("desc").ifBlank { "抖音图集" }, author, photos)
        }
        val video = item.getAsJsonObject("video") ?: throw Problem("作品没有视频")
        val cover = video.getAsJsonObject("cover")?.getAsJsonArray("url_list")
            ?.firstNotNullOfOrNull { runCatching { checkUrl(it.asString.toHttpUrl(), true).toString() }.getOrNull() }
        val address = video.get("play_addr")?.takeIf { it.isJsonObject }?.asJsonObject
            ?.get("url_list")?.takeIf { it.isJsonArray }?.asJsonArray?.firstOrNull()
            ?.takeIf { it.isJsonPrimitive }?.asString?.toHttpUrlOrNull()
            ?: throw Problem("分享页没有提供可用的播放地址，请重新分享视频")
        // Preserve the page's first rendition and its complete query, including an absent ratio.
        val original = checkUrl(address, true)
        val playback = if (original.encodedPath.trimEnd('/') == "/aweme/v1/playwm")
            original.newBuilder().setPathSegment(2, "play").build() else original
        val label = original.queryParameter("ratio")?.uppercase()
            ?.takeIf { it.matches(Regex("[0-9]{2,5}P")) } ?: "链接画质"
        return Video(item.string("desc").ifBlank { "抖音视频" }, author, cover,
            video.get("duration")?.asLong ?: 0, Source(label, playback.toString(), -1))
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

    fun resolve(text: String): Post {
        val start = link(text)
        val canonical = id(start)?.let {
            if (start.encodedPath.startsWith("/share/video/")) start
            else (referer + "share/video/" + it + "/").toHttpUrl().newBuilder()
                .encodedQuery(start.encodedQuery).setQueryParameter("from_ssr", "1").build()
        }
        val video = open(canonical ?: start, false).use {
            val current = id(it.request.url) ?: throw Problem("短链已失效或作品类型暂不支持")
            val body = it.body ?: throw Problem("分享页返回空内容")
            if (body.source().request(3L * 1024 * 1024)) throw Problem("分享页内容过大")
            parse(body.string(), current)
        }
        if (video !is Video) return video
        val probe = try { open(video.source.url.toHttpUrl(), true, "bytes=0-262143") }
            catch (_: RangeRejected) { open(video.source.url.toHttpUrl(), true) }
        return probe.use {
            val size = verifyVideo(it)
            val actual = quality(it.peekBody(262144).bytes())
            val ranges = it.code == 206 && size > 0 && it.header("Content-Range")
                .orEmpty().startsWith("bytes 0-")
            video.copy(source = Source(actual ?: video.source.quality, it.request.url.toString(), size,
                ranges, it.header("ETag")?.takeIf { tag -> !tag.startsWith("W/") }))
        }
    }
}
