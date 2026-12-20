package app.qingcun

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as Col
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.FileOutputStream
import java.io.IOException

class Library(private val resolver: ContentResolver) {
    private val movies = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val pictures = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private suspend fun save(collection: Uri, name: String, type: String, path: String,
                             write: suspend (FileOutputStream) -> Unit): Uri {
        val values = ContentValues().apply {
            put(Col.DISPLAY_NAME, name)
            put(Col.MIME_TYPE, type)
            put(Col.RELATIVE_PATH, path)
            put(Col.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw Problem("无法创建相册文件，请检查存储空间")
        try {
            val descriptor = resolver.openFileDescriptor(uri, "rw") ?: throw Problem("无法写入相册")
            ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { write(it) }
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


    suspend fun download(video: Video, paused: () -> Boolean, report: (Progress) -> Unit) {
        save(movies, "轻存_" + System.currentTimeMillis() + ".mp4", "video/mp4", "Movies/轻存/") {
            Transfer(video.source, paused, report).run(it.channel)
        }
    }

    suspend fun picture(photo: Photo, name: String) {
        var last: IOException? = null
        for (url in photo.urls.take(4)) {
            currentCoroutineContext().ensureActive()
            val data = try {
                Douyin.open(url.toHttpUrl(), true).use {
                    val body = it.body ?: throw Problem("图片下载失败")
                    if (body.source().request(32L * 1024 * 1024)) throw Problem("图片超过 32 MB")
                    body.bytes()
                }
            } catch (e: IOException) {
                last = e
                continue
            }
            val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, info)
            if (info.outWidth <= 0 || info.outHeight <= 0) continue
            val extension = when (info.outMimeType) {
                "image/jpeg" -> ".jpg"
                "image/png" -> ".png"
                "image/webp" -> ".webp"
                "image/gif" -> ".gif"
                "image/heif" -> ".heic"
                "image/avif" -> ".avif"
                else -> continue
            }
            save(pictures, name + extension, info.outMimeType, "Pictures/轻存/") { it.write(data) }
            return
        }
        throw last ?: Problem("无法读取图片，请重新解析")
    }
}
