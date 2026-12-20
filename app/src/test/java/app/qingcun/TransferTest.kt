package app.qingcun

import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.RandomAccessFile
import java.util.Collections

class TransferTest {
    @get:Rule val temp = TemporaryFolder()
    private val url = "https://example.invalid/video"
    private val calls = Collections.synchronizedList(mutableListOf<String?>())

    private fun download(mib: Int, ranges: Boolean = true, ignore: Boolean = false, short: Boolean = false) {
        val data = ByteArray(mib * 1024 * 1024 + 31) { ((it * 7 + it / 1021) % 241).toByte() }
        "ftyp".toByteArray().copyInto(data, 4)
        val source = Source("test", url, data.size.toLong(), ranges)
        val job = Transfer(source, { false }, {}) { range ->
            calls.add(range)
            val response = Response.Builder().request(Request.Builder().url(url).build())
                .protocol(Protocol.HTTP_1_1).message("test")
            if (range == null || ignore) {
                response.code(200).body(data.toResponseBody()).build()
            } else {
                val (first, last) = range.substringAfter('=').split('-').map { it.toInt() }
                val limit = if (short && first == 0) 65536 else last + 1
                response.code(206).header("Content-Range", "bytes $first-$last/${data.size}")
                    .body(data.copyOfRange(first, limit).toResponseBody()).build()
            }
        }
        val output = temp.newFile()
        RandomAccessFile(output, "rw").use { file ->
            assertEquals(data.size.toLong(), runBlocking { job.run(file.channel) })
        }
        assertArrayEquals(data, output.readBytes())
    }

    @Test fun smallFileSingleRequest() {
        download(1)
        assertEquals(listOf<String?>(null), calls)
    }
    @Test fun nonRangeSingleRequest() {
        download(13, ranges = false)
        assertEquals(listOf<String?>(null), calls)
    }
    @Test fun parallelTailNotAligned() {
        download(13)
        assertEquals(3, calls.size)
        assertFalse(calls.contains(null))
    }
    @Test fun ignoredRangesRestartCleanly() {
        download(13, ignore = true)
        assertTrue(calls.size > 1)
        assertNull(calls.last())
    }
    @Test fun shortReadResumesAtWrittenOffset() {
        download(13, short = true)
        assertTrue(calls.any { it?.startsWith("bytes=65536-") == true })
    }
}
