package app.qingcun

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import java.io.IOException

enum class Screen { Home, Details, Downloads }
data class Task(val video: Video, val source: Source)

class SaverModel(private val app: Application) : AndroidViewModel(app) {
    private val library = Library(app.contentResolver)
    private val settings = app.getSharedPreferences("settings", 0)
    var mode by mutableIntStateOf(settings.getInt("theme", 0))
    var page by mutableStateOf(Screen.Home)
    var text by mutableStateOf("")
    var loading by mutableStateOf(false)
    var coverBusy by mutableStateOf(false)
    var details by mutableStateOf<Video?>(null)
    var selected by mutableIntStateOf(0)
    var error by mutableStateOf("")
    var history by mutableStateOf<List<Saved>>(emptyList())
    var player by mutableStateOf<Uri?>(null)
    var task by mutableStateOf<Task?>(null)
    var finished by mutableStateOf<Saved?>(null)
    var progress by mutableStateOf(Progress())
    var paused by mutableStateOf(false)
    var failure by mutableStateOf("")
    var duplicate by mutableStateOf(false)
    private var parsing: Job? = null
    private var saving: Job? = null
    private var querying: Job? = null

    fun notifyUser(s: String) = Toast.makeText(app, s, Toast.LENGTH_SHORT).show()
    fun theme(value: Int) {
        mode = value
        settings.edit().putInt("theme", value).apply()
    }

    fun refresh() {
        querying?.cancel()
        querying = viewModelScope.launch {
            try {
                history = withContext(Dispatchers.IO) { library.history() }
                if (history.none { it.uri == finished?.uri }) finished = null
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notifyUser("暂时无法读取保存记录") }
        }
    }

    fun accept(value: String) {
        parsing?.cancel()
        loading = false
        player = null
        duplicate = false
        failure = ""
        page = Screen.Home
        error = ""
        text = value.take(16384)
    }

    private fun explain(e: Exception) = when (e) {
        is Problem -> e.message.orEmpty()
        is IOException -> "连接或写入失败，请检查网络和可用空间后重试"
        else -> "暂时无法处理此视频，请检查分享链接或稍后重试"
    }

    fun parse() {
        if (loading) return
        val input = text
        error = ""
        loading = true
        parsing = viewModelScope.launch {
            try {
                details = withContext(Dispatchers.IO) { Douyin.resolve(input) }
                selected = 0
                page = Screen.Details
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = explain(e) }
            finally { if (isActive) loading = false }
        }
    }

    fun saveCover() {
        val video = details ?: return
        if (coverBusy) return
        coverBusy = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { library.cover(video) }
                notifyUser("封面已保存到相册")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notifyUser(explain(e)) }
            finally { coverBusy = false }
        }
    }

    fun start(confirm: Boolean = false) {
        if (task != null) {
            page = Screen.Downloads
            return
        }
        val video = details ?: return
        val source = video.streams[selected]
        if (!confirm && history.any { it.id == video.id && it.quality == source.quality }) {
            duplicate = true
            return
        }
        duplicate = false
        page = Screen.Downloads
        task = Task(video, source)
        progress = Progress(total = source.size)
        finished = null
        failure = ""
        paused = false
        querying?.cancel()
        saving = viewModelScope.launch {
            try {
                finished = withContext(Dispatchers.IO) {
                    library.download(video, source, { paused }) { progress = it }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure = explain(e) }
            finally {
                task = null
                paused = false
                refresh()
            }
        }
    }

    fun cancel() { saving?.cancel() }
}
