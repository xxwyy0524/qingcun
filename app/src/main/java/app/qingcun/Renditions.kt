package app.qingcun

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Response

internal object Renditions {
    private const val WINDOW = 1024L * 1024

    fun canRequestQuality(url: HttpUrl) =
        url.encodedPath.trimEnd('/') == "/aweme/v1/play" && !url.queryParameter("video_id").isNullOrBlank()

    // One quality request. Preview and transfer both reuse the final URL after redirects.
    fun resolve(video: Video, request: (HttpUrl) -> Response = { url ->
        Douyin.open(url, true, "bytes=0-" + (WINDOW - 1), probe = true)
    }): Video {
        val original = video.source.url.toHttpUrl()
        val url = if (canRequestQuality(original))
            original.newBuilder().setQueryParameter("ratio", "4k").build()
        else original // Signed file URLs are already bound to a specific stream.

        return request(url).use {
            val size = Douyin.verifyVideo(it)
            val ranges = it.code == 206 && size > 0 && it.header("Content-Range")
                .orEmpty().startsWith("bytes 0-")
            val tag = it.header("ETag")?.takeUnless { value -> value.startsWith("W/") }
            val quality = readQuality(it) ?: "分辨率未知"
            video.copy(source = Source(quality, it.request.url.toString(), size, ranges, tag))
        }
    }

    // Peek at successively larger portions of the same response, never fetch a second range.
    private fun readQuality(response: Response): String? {
        for (limit in listOf(32768L, 131072L, 524288L, WINDOW)) {
            val prefix = response.peekBody(limit).bytes()
            Douyin.quality(prefix)?.let { return it }
            if (prefix.size < limit) break
        }
        return null
    }
}
