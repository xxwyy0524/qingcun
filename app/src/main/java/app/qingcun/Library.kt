package app.qingcun

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as Col
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.OutputStream


data class Saved(val uri: Uri, val id: String, val title: String, val quality: String,
                 val duration: Long, val bytes: Long)
data class Progress(val bytes: Long = 0, val total: Long = -1, val speed: Long = 0)

class Library(private val resolver: ContentResolver) {
    private val movies = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val folder = "Movies/轻存/"

    // MediaStore itself is the history, so deleting a file in Gallery also removes the entry.
    fun history(): List<Saved> = buildList {
        val fields = arrayOf(Col._ID, Col.DISPLAY_NAME, Col.DURATION, Col.SIZE)
        resolver.query(movies, fields, Col.RELATIVE_PATH + "=? AND " + Col.IS_PENDING + "=0",
            arrayOf(folder), Col._ID + " DESC")?.use { cursor ->
            while (cursor.moveToNext()) {
                val parts = cursor.getString(1).substringBeforeLast('.').split("_", limit = 4)
                if (parts.size == 4 && parts.first() == "轻存") {
                    add(Saved(ContentUris.withAppendedId(movies, cursor.getLong(0)), parts[1], parts[3],
                        parts[2], cursor.getLong(2), cursor.getLong(3)))
                }
            }
        }
    }

    private suspend fun save(collection: Uri, name: String, type: String, path: String,
                             write: suspend (OutputStream) -> Unit): Uri {
        val values = ContentValues().apply {
            put(Col.DISPLAY_NAME, name)
            put(Col.MIME_TYPE, type)
            put(Col.RELATIVE_PATH, path)
            put(Col.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw Problem("无法创建相册文件，请检查存储空间")
        try {
            val stream = resolver.openOutputStream(uri) ?: throw Problem("无法写入相册")
            stream.use { write(it) }
            if (type == "video/mp4") {
                val reader = MediaMetadataRetriever()
                try {
                    resolver.openFileDescriptor(uri, "r")!!.use { reader.setDataSource(it.fileDescriptor) }
                    if (reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes" ||
                        (reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) <= 0)
                        throw Problem("视频文件不完整，请重新下载")
                } finally { reader.release() }
            }
            currentCoroutineContext().ensureActive()
            val published = resolver.update(uri, ContentValues().apply { put(Col.IS_PENDING, 0) }, null, null)
            if (published != 1) throw Problem("保存失败，请检查手机剩余空间")
            return uri
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    suspend fun cover(video: Video) {
        val url = video.cover ?: throw Problem("此视频没有封面")
        Douyin.open(url.toHttpUrl(), true).use { response ->
            val body = response.body ?: throw Problem("封面下载失败")
            if (body.source().request(12L * 1024 * 1024)) throw Problem("封面文件过大")
            val data = body.bytes()
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, options)
            if (options.outWidth.toLong() * options.outHeight > 20000000) throw Problem("封面尺寸过大")
            val bmp = BitmapFactory.decodeByteArray(data, 0, data.size) ?: throw Problem("无法读取封面")
            save(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                "封面_" + video.id + ".jpg", "image/jpeg", "Pictures/轻存/") {
                if (!bmp.compress(Bitmap.CompressFormat.JPEG, 96, it)) throw Problem("写入封面失败")
            }
        }
    }

    suspend fun download(video: Video, paused: () -> Boolean, report: (Progress) -> Unit): Saved {
        val source = video.source
        val title = video.title.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]+"""), " ").trim().take(42)
        val name = "轻存_" + video.id + "_" + source.quality + "_" + title + ".mp4"
        var bytes = 0L
        val uri = save(movies, name, "video/mp4", folder) { output ->
            val buffer = ByteArray(64 * 1024)
            var total = source.size
            do {
                while (paused()) delay(125)
                currentCoroutineContext().ensureActive()
                val range = if (bytes > 0) "bytes=" + bytes + "-" else null
                Douyin.open(source.url.toHttpUrl(), true, range).use { response ->
                    if (bytes == 0L) {
                        val length = Douyin.verifyVideo(response)
                        if (total > 0 && length > 0 && total != length) throw Problem("视频已更新，请重新解析")
                        if (length > 0) total = length
                    } else if (response.code != 206 || !response.header("Content-Range").orEmpty()
                            .startsWith("bytes " + bytes + "-")) {
                        throw Problem("服务器不支持继续下载，请重新保存")
                    }
                    val input = response.body!!.byteStream()
                    var tick = System.nanoTime()
                    var checkpoint = bytes
                    while (!paused()) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) {
                            if (total > 0 && bytes != total) throw Problem("文件下载不完整，请重试")
                            return@save
                        }
                        output.write(buffer, 0, count)
                        bytes += count
                        val now = System.nanoTime()
                        if (now - tick > 250_000_000) {
                            report(Progress(bytes, total, (bytes - checkpoint) * 1_000_000_000L / (now - tick)))
                            tick = now
                            checkpoint = bytes
                        }
                    }
                }
            } while (total < 0 || bytes < total)
        }
        return Saved(uri, video.id, title, source.quality, video.duration, bytes)
    }
}
