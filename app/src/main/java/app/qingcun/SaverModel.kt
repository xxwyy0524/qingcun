package app.qingcun

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import java.io.IOException

class SaverModel(private val app: Application) : AndroidViewModel(app) {
    private val library = Library(app.contentResolver)
    private val settings = app.getSharedPreferences("settings", 0)
    var mode by mutableIntStateOf(settings.getInt("theme", 0))
    var text by mutableStateOf("")
    var loading by mutableStateOf(false)
    var details by mutableStateOf<Post?>(null)
    var error by mutableStateOf("")
    var player by mutableStateOf<Uri?>(null)
    var busy by mutableStateOf(false)
    var progress by mutableStateOf(Progress())
    var paused by mutableStateOf(false)
    var isVideo by mutableStateOf(false)
    var count by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var failed by mutableStateOf<List<Int>>(emptyList())
    private var parsing: Job? = null
    private var saving: Job? = null

    fun notifyUser(s: String) = Toast.makeText(app, s, Toast.LENGTH_SHORT).show()
    fun theme(value: Int) {
        mode = value
        settings.edit().putInt("theme", value).apply()
    }

    fun accept(value: String) {
        if (busy) {
            notifyUser("请先完成或取消当前下载")
            return
        }
        parsing?.cancel()
        loading = false
        player = null
        details = null
        failed = emptyList()
        error = ""
        text = value.take(16384)
    }

    private fun explain(e: Exception) = when (e) {
        is Problem -> e.message.orEmpty()
        is IOException -> "连接或写入失败，请检查网络和可用空间后重试"
        else -> "暂时无法处理，请检查分享链接或稍后重试"
    }

    fun parse() {
        if (loading || busy) return
        val input = text
        error = ""
        loading = true
        parsing = viewModelScope.launch {
            try {
                details = withContext(Dispatchers.IO) { Douyin.resolve(input) }
                text = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = explain(e) }
            finally { if (isActive) loading = false }
        }
    }

    private fun launchSave(video: Boolean, action: suspend () -> String) {
        if (busy) return
        busy = true
        isVideo = video
        paused = false
        error = ""
        count = 0
        failed = emptyList()
        saving = viewModelScope.launch {
            try {
                val message = action()
                notifyUser(message)
                if (video) details = null
            } catch (e: CancellationException) {
                notifyUser(if (!video && count > 0) "下载已取消，已保存 $count 张" else "下载已取消")
                throw e
            } catch (e: Exception) { error = explain(e) }
            finally {
                paused = false
                busy = false
                saving = null
            }
        }
    }

    fun start(video: Video) {
        launchSave(true) {
            val saved = saveBest(video) { source ->
                val current = video.copy(source = source,
                    alternatives = (listOf(video.source) + video.alternatives).filterNot { it == source })
                details = current
                progress = Progress(total = source.size)
                withContext(Dispatchers.IO) { library.download(current, { paused }) { progress = it } }
            }
            "已保存至相册 · " + saved.quality
        }
    }

    fun saveCover(url: String) {
        total = 1
        launchSave(false) {
            withContext(Dispatchers.IO) { library.picture(Photo(listOf(url)), "封面_" + System.currentTimeMillis()) }
            "封面已保存至相册 · 轻存"
        }
    }

    fun savePhotos(album: Album, indices: List<Int>) {
        total = indices.size
        launchSave(false) {
            val stamp = System.currentTimeMillis()
            val missing = mutableListOf<Int>()
            // A small batch bounds memory and avoids dozens of simultaneous CDN requests.
            for (batch in indices.chunked(3)) {
                coroutineScope {
                    batch.map { index ->
                        async {
                            val name = "轻存_" + stamp + "_" + (index + 1).toString().padStart(3, '0')
                            try {
                                withContext(Dispatchers.IO) { library.picture(album.photos[index], name) }
                                count++
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { missing.add(index) }
                        }
                    }.awaitAll()
                }
            }
            failed = missing.sorted()
            if (missing.isNotEmpty()) error = "已保存 $count 张，另有 " + missing.size + " 张未能保存"
            if (error.isEmpty()) "已保存 $count 张图片至相册 · 轻存" else error
        }
    }

    fun cancel() { saving?.cancel() }
}
