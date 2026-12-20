package app.qingcun

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer

class RenditionsTest {
    private val url = "https://aweme.snssdk.com/aweme/v1/play/?line=0&ratio=720p&video_id=test"
    private val video = Video("test", "a", null, 3000, Source("分辨率未知", url, -1))

    private fun track(width: Int, height: Int, size: Long): Source {
        val header = ByteBuffer.allocate(92)
        header.putInt(0, 92).putInt(4, 0x746b6864)
        header.putInt(84, width shl 16).putInt(88, height shl 16)
        return Source(Douyin.quality(header.array())!!, url, size)
    }

    @Test fun prefersTrue4kToLarger1080File() {
        val result = runBlocking {
            Renditions.best(video) {
                if (it.queryParameter("ratio") == "2160p") track(2160, 3840, 4000)
                else track(1920, 1080, 5000)
            }
        }
        assertEquals("2160P", result.source.quality)
        assertEquals(1, result.alternatives.size)
    }

    @Test fun serverDowngradeAndUnsupportedRatios() {
        val result = runBlocking {
            Renditions.best(video) {
                when (it.queryParameter("ratio")) {
                    "4k", "1080p" -> track(1080, 1920, 16_413_075)
                    "720p" -> track(720, 1280, 11_381_264)
                    else -> throw IOException("unavailable")
                }
            }
        }
        assertEquals("1080P", result.source.quality)
        assertEquals(16_413_075L, result.source.size)
        assertEquals(listOf("720P"), result.alternatives.map { it.quality })
    }

    @Test fun measuredResolutionOutranksUnverifiedLabel() {
        val result = runBlocking {
            Renditions.best(video) {
                if (it.queryParameter("ratio") == "720p") track(1280, 720, 700)
                else Source("分辨率未知", it.toString(), 3000)
            }
        }
        assertEquals("720P", result.source.quality)
    }

    @Test fun signedDirectAddressPreserved() {
        val direct = "https://v1.douyinvod.com/movie.mp4?sig=a%2Bb"
        val post = video.copy(source = video.source.copy(url = direct))
        assertEquals(listOf(direct), Renditions.candidates(post).map { it.toString() })
    }

    @Test fun noSourceGivesError() {
        assertThrows(Problem::class.java) {
            runBlocking { Renditions.best(video) { throw IOException("test") } }
        }
    }

    @Test fun fallbackWhenHighResolutionExpires() {
        val choices = video.copy(source = track(3840,2160,4000), alternatives = listOf(track(1920,1080,3000)))
        val attempts = mutableListOf<String>()
        val saved = runBlocking {
            saveBest(choices) {
                attempts.add(it.quality)
                if (it.quality == "2160P") throw SourceUnavailable(IOException("expired"))
            }
        }
        assertEquals(listOf("2160P","1080P"), attempts)
        assertEquals("1080P", saved.quality)
    }

    @Test fun storageFailureNeverDowngrades() {
        var attempts = 0
        assertThrows(IOException::class.java) {
            runBlocking {
                saveBest(video.copy(alternatives = listOf(track(720,1280,500)))) {
                    attempts++
                    throw IOException("storage full")
                }
            }
        }
        assertEquals(1, attempts)
    }
}
