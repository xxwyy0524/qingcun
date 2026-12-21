package app.qingcun

import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer

class RenditionsTest {
    private val endpoint = "https://aweme.snssdk.com/aweme/v1/play/?line=0&video_id=test%2B1"
    private val direct = "https://v1.douyinvod.com/movie.mp4?sig=a%2Bb"
    private fun video(url: String) = Video("test", "a", null, 3000, Source("分辨率未知", url, -1))

    private fun response(height: Int?, offset: Int = 32): Response {
        val data = ByteBuffer.allocate(offset + 92)
        data.putInt(0, 32).putInt(4, 0x66747970)
        if (height != null) {
            data.putInt(offset, 92).putInt(offset + 4, 0x746b6864)
            data.putInt(offset + 84, (height * 16 / 9) shl 16).putInt(offset + 88, height shl 16)
        }
        return Response.Builder().request(Request.Builder().url(direct).build())
            .protocol(Protocol.HTTP_1_1).message("Partial").code(206)
            .header("Content-Range", "bytes 0-" + (data.capacity() - 1) + "/16413075")
            .body(data.array().toResponseBody()).build()
    }

    @Test fun requestOnly4kAndKeepWhatComesBack() {
        for (height in listOf(2160, 1440, 1080, 720, 480)) {
            var calls = 0
            val result = Renditions.resolve(video("$endpoint&ratio=720p&ratio=1080p")) { url ->
                calls++
                assertEquals(listOf("4k"), url.queryParameterValues("ratio"))
                assertEquals("test+1", url.queryParameter("video_id"))
                assertEquals("0", url.queryParameter("line"))
                response(height)
            }
            assertEquals(1, calls)
            assertEquals("${height}P", result.source.quality)
            assertEquals(direct, result.source.url)
            assertEquals(16413075L, result.source.size)
            assertTrue(result.source.ranges)
        }
    }

    @Test fun missingRatioAndLaterTrackHeader() {
        var calls = 0
        val result = Renditions.resolve(video(endpoint)) {
            calls++
            assertEquals("4k", it.queryParameter("ratio"))
            response(1080, 350000)
        }
        assertEquals(1, calls)
        assertEquals("1080P", result.source.quality)
    }

    @Test fun mobileRedirectChainKeepsRangeSignatureAndOneQualityRequest() {
        val mirror = "https://v3.idouyinvod.com/video/a?sig=a%2Bb&key=%2F"
        val requests = mutableListOf<Request>()
        val result = Renditions.resolve(video(endpoint)) { url ->
            Douyin.followRedirects(url, true, "bytes=0-1048575") { req ->
                requests.add(req)
                when (requests.size) {
                    1, 2 -> Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                        .code(302).message("Found").body("".toResponseBody())
                        .header("Location", if (requests.size == 1) "http://v9.douyincdn.com/a" else mirror)
                        .build()
                    else -> response(1080).newBuilder().request(req).build()
                }
            }
        }
        assertEquals(listOf("aweme.snssdk.com", "v9.douyincdn.com", "v3.idouyinvod.com"),
            requests.map { it.url.host })
        assertTrue(requests.all { it.url.isHttps && it.header("Range") == "bytes=0-1048575" })
        assertEquals(listOf("4k"), requests.flatMap { it.url.queryParameterValues("ratio") })
        assertEquals(mirror, result.source.url)
        assertEquals("1080P", result.source.quality)
    }

    @Test fun noExtraReadOrGuessedQualityForMissingTrackHeader() {
        var calls = 0
        val result = Renditions.resolve(video(endpoint)) { calls++; response(null, 1048576) }
        assertEquals(1, calls)
        assertEquals("分辨率未知", result.source.quality)
    }

    @Test fun directUrlKeepsSignature() {
        var calls = 0
        Renditions.resolve(video(direct)) {
            calls++
            assertEquals(direct, it.toString())
            response(720)
        }
        assertEquals(1, calls)
    }

    @Test fun failureDoesNotTryAnyOtherRendition() {
        for (failure in listOf(RangeRejected(), Problem("unavailable"), IOException("timeout"))) {
            var calls = 0
            assertThrows(IOException::class.java) {
                Renditions.resolve(video(endpoint)) { calls++; throw failure }
            }
            assertEquals(1, calls)
        }
    }
}
