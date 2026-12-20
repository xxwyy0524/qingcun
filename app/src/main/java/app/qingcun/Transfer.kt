package app.qingcun

import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Response
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class Progress(val bytes: Long = 0, val total: Long = -1, val speed: Long = 0, val connections: Int = 1)

private const val MIB = 1024L * 1024
private const val BLOCK = 6 * MIB
private class RetrySingle : IOException()
internal class RangeRejected : IOException()
private class SourceUnavailable(cause: IOException) : IOException(cause.message, cause)

/** Workers write to disjoint offsets in a pending MediaStore file. No part files or merge pass. */
class Transfer(private val source: Source, private val paused: () -> Boolean,
               private val report: (Progress) -> Unit,
               private val request: (String?) -> Response = { Douyin.open(source.url.toHttpUrl(), true, it) }) {
    private val written = AtomicLong()
    private val reduce = AtomicBoolean()
    @Volatile private var lanes = 1

    suspend fun run(file: FileChannel): Long = coroutineScope {
        val ticker = launch {
            var last = 0L
            var time = System.nanoTime()
            while (isActive) {
                delay(300)
                val current = written.get()
                val now = System.nanoTime()
                val speed = (current - last).coerceAtLeast(0L) * 1_000_000_000L / (now - time).coerceAtLeast(1)
                report(Progress(current, source.size, speed, lanes))
                time = now
                last = current
            }
        }
        try {
            if (source.ranges && source.size >= 12 * MIB) {
                try { parallel(file) } catch (_: RetrySingle) { single(file, false) }
            } else single(file, source.ranges)
            val size = written.get()
            if (size == 0L || file.size() != size || (source.size > 0 && size != source.size))
                throw Problem("视频下载不完整，请重新保存")
            size
        } finally { ticker.cancel() }
    }

    private suspend fun ready() {
        currentCoroutineContext().ensureActive()
        while (paused()) delay(100)
    }

    private suspend fun parallel(file: FileChannel) = coroutineScope {
        val next = AtomicLong()
        val max = if (source.size >= 36 * MIB) 4 else 2
        lanes = 2
        // Start with two requests. Only expand when the first blocks finish without retries.
        suspend fun worker(index: Int) {
            while (true) {
                ready()
                if (reduce.get()) lanes = 1
                if (index >= lanes) return
                val start = next.getAndAdd(BLOCK)
                if (start >= source.size) return
                val end = minOf(start + BLOCK, source.size)
                try {
                    part(file, start, end, true)
                } catch (e: IOException) {
                    if (e is Problem) throw e
                    throw RetrySingle()
                }
                if (!reduce.get() && index == 0 && lanes < max && next.get() < source.size) {
                    lanes = max
                    for (n in 2 until max) launch(Dispatchers.IO) { worker(n) }
                }
            }
        }
        repeat(2) { launch(Dispatchers.IO) { worker(it) } }
    }

    private suspend fun single(file: FileChannel, canResume: Boolean) {
        lanes = 1
        file.truncate(0)
        written.set(0)
        try {
            part(file, 0, source.size, canResume, whole = true)
        } catch (_: RetrySingle) {
            file.truncate(0)
            written.set(0)
            part(file, 0, source.size, false, whole = true)
        }
    }

    private suspend fun part(file: FileChannel, start: Long, end: Long, canResume: Boolean, whole: Boolean = false) {
        val data = ByteArray(128 * 1024)
        val buffer = ByteBuffer.wrap(data)
        var offset = start
        var attempts = 0
        while (end < 0 || offset < end) {
            ready()
            val range = if (whole && offset == 0L) null else "bytes=" + offset + "-" + (end - 1)
            try {
                fromSource { request(range) }.use { response ->
                    if (range != null && (response.code != 206 ||
                        response.header("Content-Range") != "bytes " + offset + "-" + (end - 1) + "/" + source.size))
                        throw RetrySingle()
                    val tag = response.header("ETag")
                    if (source.etag != null && tag != null && tag != source.etag)
                        throw SourceUnavailable(IOException("视频已更新，请重新解析"))
                    val body = response.body ?: throw SourceUnavailable(IOException("empty response"))
                    if (offset == 0L) {
                        val length = fromSource { Douyin.verifyVideo(response) }
                        if (source.size > 0 && length > 0 && source.size != length)
                            throw SourceUnavailable(IOException("视频已更新，请重新解析"))
                    }
                    val input = body.byteStream()
                    while (end < 0 || offset < end) {
                        currentCoroutineContext().ensureActive()
                        if (paused() && canResume) break
                        if (paused()) ready()
                        val n = fromSource { input.read(data) }
                        if (n < 0) {
                            if (end < 0) return
                            throw SourceUnavailable(IOException("short read"))
                        }
                        if (end >= 0 && n > end - offset) throw RetrySingle()
                        buffer.clear()
                        buffer.limit(n)
                        while (buffer.hasRemaining()) {
                            val count = file.write(buffer, offset)
                            if (count <= 0) throw Problem("无法写入相册，请检查剩余空间")
                            offset += count
                            written.addAndGet(count.toLong())
                        }
                    }
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                if (e is RangeRejected && range != null) throw RetrySingle()
                if (e !is SourceUnavailable || e.cause is Problem || ++attempts > 2) throw e
                reduce.set(true)
                if (!canResume) {
                    offset = 0
                    written.set(0)
                    file.truncate(0)
                }
                delay(attempts * 350L)
            }
        }
    }

    private inline fun <T> fromSource(action: () -> T): T = try {
        action()
    } catch (e: RangeRejected) {
        throw e
    } catch (e: IOException) {
        throw SourceUnavailable(e)
    }
}
