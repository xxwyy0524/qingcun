package app.qingcun

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class DouyinTest {
    private val id = "7000000000000000123"
    private val address = "https://aweme.snssdk.com/aweme/v1/playwm/?line=0&ratio=540p&video_id=test%2B1"
    private val item = """{"aweme_id":"$id","desc":"测试 } 标题","author":{"nickname":"测试作者"},
        "video":{"duration":55000,"play_addr":{"uri":"v01234567890123","url_list":["$address"]},
        "cover":{"url_list":["https://bad.example/cover","https://p1.douyinpic.com/image"]}}}"""
    private fun html(rows: String) = """<script>window._ROUTER_DATA = {"loaderData":{"layout":null,
        "video_(id)\u002Fpage":{"videoInfoRes":{"item_list":[$rows]}}}};</script>"""

    @Test fun pasteShareText() {
        assertEquals("https://v.douyin.com/A_b-C/?from=123", Douyin.link(
            "1.23 示例 http://v.douyin.com/A_b-C/?from=123，打开抖音观看！").toString())
    }
    @Test fun ids() {
        for (link in listOf("www.douyin.com/video/$id", "www.iesdouyin.com/share/video/$id/?a=b",
            "www.douyin.com/?modal_id=$id", "www.douyin.com/note/$id", "www.iesdouyin.com/share/slides/$id/")) assertEquals(id, Douyin.id(Douyin.link("https://" + link)))
    }
    @Test fun rejectInvalidInput() {
        listOf("不是链接","https://douyin.com.example/video/$id","https://v.douyin.com/",
            "https://www.douyin.com/user/$id").forEach {
            assertThrows(Problem::class.java) { Douyin.link(it) }
        }
    }
    @Test fun rejectUntrustedRedirects() {
        listOf("https://127.0.0.1/","https://notdouyin.com/","http://douyin.com/",
            "https://douyin.com:8443/", "https://user@douyin.com/", "https://aweme.snssdk.com/")
            .forEach { assertThrows(Problem::class.java) { Douyin.checkUrl(it.toHttpUrl(), false) } }
    }
    @Test fun alternateShareAndMediaDomainsHaveSeparateScopes() {
        val page = "https://www.iesdouyin.net/share/video/$id/".toHttpUrl()
        assertEquals(page, Douyin.checkUrl(page, false))
        for (host in listOf("v3.idouyinvod.com", "v9.douyincdn.com", "p1.idouyinpic.com",
            "v6.ixiguavideo.com", "v3-dy.ixigua.com")) {
            val url = "https://$host/video/a?sig=a%2Fb".toHttpUrl()
            assertEquals(url, Douyin.checkUrl(url, true))
            assertThrows(Problem::class.java) { Douyin.checkUrl(url, false) }
        }
    }
    @Test fun rejectLookalikesCredentialsAndNonstandardPortsForMedia() {
        for (raw in listOf("https://idouyinvod.com.invalid/", "https://notdouyincdn.com/",
            "https://127.0.0.1/", "https://[::1]/", "http://v1.idouyinvod.com/",
            "https://v1.douyincdn.com:8443/", "https://name:pass@v1.idouyinvod.com/")) {
            assertThrows(Problem::class.java) { Douyin.checkUrl(raw.toHttpUrl(), true) }
        }
    }
    @Test fun alternateSignedVideoSurvivesParsing() {
        val signed = "https://v1.idouyinvod.com/video/test?sig=a%2Bb&key=%2F"
        assertEquals(signed, (Douyin.parse(html(item.replace(address, signed)), id) as Video).source.url)
    }
    @Test fun onlyReportRejectedSourceWhenNoAllowedCandidateRemains() {
        val bad = "https://unknown.invalid/private?sig=secret"
        val error = assertThrows(Problem::class.java) { Douyin.parse(html(item.replace(address, bad)), id) }
        assertEquals("媒体地址被拦截（域名不受支持）\nunknown.invalid", error.message)
        val urls = "$bad\",\"$address"
        val video = Douyin.parse(html(item.replace(address, urls)), id) as Video
        assertEquals(address.replace("/playwm/", "/play/"), video.source.url)
    }
    @Test fun blockedRedirectIsNeverRequestedAndOnlyReportsStageAndHost() {
        for (media in listOf(false, true)) {
            var calls = 0
            val error = assertThrows(Problem::class.java) {
                Douyin.followRedirects("https://v.douyin.com/demo/".toHttpUrl(), media, null) { req ->
                    calls++
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(302).message("Found")
                        .header("Location", "https://unknown.invalid/private?sig=secret")
                        .body("".toResponseBody()).build()
                }
            }
            assertEquals(1, calls)
            val stage = if (media) "媒体跳转" else "分享页跳转"
            assertEquals(stage + "被拦截（域名不受支持）\nunknown.invalid", error.message)
        }
    }
    @Test fun chooseExactItemAndPlayback() {
        val v = Douyin.parse(html(item.replace(id, "999") + "," + item), id) as Video
        assertEquals("测试 } 标题",v.title)
        assertEquals("测试作者",v.author)
        assertEquals("https://p1.douyinpic.com/image",v.cover)
        assertEquals(55000L,v.duration)
        assertEquals(address.replace("/playwm/", "/play/"), v.source.url)
        assertEquals("分辨率未知", v.source.quality)
    }
    @Test fun parsingKeepsTheDefaultForFallback() {
        for (query in listOf("video_id=a", "ratio=origin", "ratio=2160p", "ratio=360p")) {
            val url = "https://aweme.snssdk.com/aweme/v1/play/?$query"
            val other = "https://v1.douyinvod.com/file.mp4?ratio=1080p"
            assertEquals(url, (Douyin.parse(html(item.replace(address, "$url\",\"$other")), id) as Video).source.url)
        }
    }
    @Test fun directMediaAddressIsUnchanged() {
        val url = "https://v1.douyinvod.com/a.mp4?token=playwm&key=%2F"
        assertEquals(url, (Douyin.parse(html(item.replace(address, url)), id) as Video).source.url)
        assertEquals("分辨率未知", (Douyin.parse(html(item.replace(address, url)), id) as Video).source.quality)
    }
    @Test fun noFallbackToSynthesizedPlayback() {
        for (url in listOf("", "https://bad.example/file.mp4")) {
            assertThrows(Problem::class.java) { Douyin.parse(html(item.replace(address, url)), id) }
        }
    }
    @Test fun refuseMissingItemsOrWrongVideo() {
        for (page in listOf(html(""), html(item.replace(id, "123")), "<html></html>"))
            assertThrows(Problem::class.java) { Douyin.parse(page,id) }
    }
    @Test fun albumKeepsOrderAndMirrors() {
        val a = "https://p1.douyinpic.com/a.webp"
        val b = "https://p2.douyinpic.com/b.jpg"
        val item = """{"aweme_id":"$id","images":[{"url_list":["https://bad.invalid/","$b","$a"]},{"url_list":["$a"]}]}"""
        val album = Douyin.parse(html(item), id) as Album
        assertEquals(listOf(listOf(b, a), listOf(a)), album.photos.map { it.urls })
    }

    @Test fun validateMp4AndSize() {
        fun response(data: String) = Response.Builder().code(206).message("Partial")
            .protocol(Protocol.HTTP_1_1).request(Request.Builder().url("https://www.douyin.com/").build())
            .header("Content-Range","bytes 0-11/123456").body(data.toResponseBody()).build()
        response("0000ftypisom").use {
            assertEquals(123456L, Douyin.verifyVideo(it))
            assertEquals("0000ftypisom",it.body!!.string())
        }
        response("<html>error</html>").use { assertThrows(Problem::class.java) { Douyin.verifyVideo(it) } }
    }
    @Test fun checkActualResolutionAfterAudioTrack() {
        val bytes = java.nio.ByteBuffer.allocate(184)
        for (offset in listOf(0, 92)) {
            bytes.putInt(offset, 92)
            bytes.putInt(offset + 4, 0x746b6864)
        }
        bytes.putInt(176, 720 shl 16)
        bytes.putInt(180, 1280 shl 16)
        assertNull(Douyin.quality(bytes.array().copyOf(183)))
        assertEquals("720P", Douyin.quality(bytes.array()))
    }
}
