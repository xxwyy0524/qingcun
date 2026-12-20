package app.qingcun

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Response
import java.io.IOException

/** Query labels only request a rendition. A server may serve the same MP4 at several labels. */
internal object Renditions {
    private const val WINDOW = 1024L * 1024

    fun candidates(video: Video): List<HttpUrl> {
        val originals = (listOf(video.source) + video.alternatives).map { it.url.toHttpUrl() }
        val endpoint = originals.firstOrNull {
            it.encodedPath.trimEnd('/') == "/aweme/v1/play" && !it.queryParameter("video_id").isNullOrBlank()
        } ?: return originals.distinct()
        val requests = listOf("4k", "2160p", "1440p", "1080p", "720p").map {
            endpoint.newBuilder().setQueryParameter("ratio", it).build()
        }
        // Do not modify signed CDN URLs. Keep the original even if it has no ratio.
        return (requests + originals).distinctBy {
            if (it == endpoint && it.queryParameter("ratio") != null)
                it.newBuilder().setQueryParameter("ratio", it.queryParameter("ratio")).build()
            else it
        }
    }

    suspend fun best(video: Video, inspect: (HttpUrl) -> Source = ::probe): Video = coroutineScope {
        val limit = Semaphore(3)
        val available = candidates(video).map { url ->
            async(Dispatchers.IO) {
                limit.withPermit {
                    try { inspect(url) } catch (_: IOException) { null }
                }
            }
        }.awaitAll().filterNotNull()
        val ranked = available.sortedWith(compareByDescending<Source> {
            it.quality.removeSuffix("P").toIntOrNull() ?: 0
        }.thenByDescending { it.size }).distinctBy { it.quality to it.size }
        val first = ranked.firstOrNull() ?: throw Problem("没有可用的视频源，请稍后重新解析")
        return@coroutineScope video.copy(source = first, alternatives = ranked.drop(1))
    }

    private fun probe(url: HttpUrl): Source {
        val response = try { Douyin.open(url, true, "bytes=0-" + (WINDOW - 1), probe = true) }
            catch (_: RangeRejected) { Douyin.open(url, true, probe = true) }
        val source = response.use {
            val size = Douyin.verifyVideo(it)
            val ranges = it.code == 206 && size > 0 && it.header("Content-Range")
                .orEmpty().startsWith("bytes 0-")
            val tag = it.header("ETag")?.takeUnless { value -> value.startsWith("W/") }
            Source(readQuality(it) ?: "分辨率未知", it.request.url.toString(), size, ranges, tag)
        }
        if (source.quality != "分辨率未知" || !source.ranges || source.size <= WINDOW) return source
        // Some MP4s store their track headers after the media payload.
        val tail = try {
            Douyin.open(source.url.toHttpUrl(), true, "bytes=" + (source.size - WINDOW) + "-", probe = true).use {
                if (it.code == 206) Douyin.quality(it.peekBody(WINDOW).bytes()) else null
            }
        } catch (_: IOException) { null }
        return if (tail == null) source else source.copy(quality = tail)
    }

    private fun readQuality(response: Response): String? {
        for (limit in listOf(32768L, 131072L, 524288L, WINDOW)) {
            val prefix = response.peekBody(limit).bytes()
            Douyin.quality(prefix)?.let { return it }
            if (prefix.size < limit) break
        }
        return null
    }
}

/** Storage errors and cancellation must not trigger another network transfer. */
internal class SourceUnavailable(cause: IOException) : IOException(cause.message, cause)

internal suspend fun saveBest(video: Video, save: suspend (Source) -> Unit): Source {
    val choices = listOf(video.source) + video.alternatives
    for ((index, source) in choices.withIndex()) {
        currentCoroutineContext().ensureActive()
        try {
            save(source)
            return source
        } catch (e: SourceUnavailable) {
            if (index == choices.lastIndex) throw e
        }
    }
    error("Video has no source")
}
