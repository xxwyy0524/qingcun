package app.qingcun

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToLong

class MainActivity : ComponentActivity() {
    private val model by viewModels<SaverModel>()

    override fun onCreate(state: android.os.Bundle?) {
        super.onCreate(state)
        if (state == null) readShare(intent)
        setContent {
            val dark = when (model.mode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            DisposableEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(bars, bars)
                onDispose { }
            }
            MaterialTheme(colorScheme = if (dark) night else day) { App(model) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readShare(intent)
    }

    override fun onResume() {
        super.onResume()
        model.refresh()
    }

    private fun readShare(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { model.accept(it.toString()) }
        }
    }
}

private val day = lightColorScheme(
    primary = Color(0xFF0C52FA), primaryContainer = Color(0xFFEBF1FF),
    surface = Color.White, background = Color.White, onSurface = Color(0xFF11131B),
    onBackground = Color(0xFF11131B), onSurfaceVariant = Color(0xFF595F6D),
    outlineVariant = Color(0xFFDCE0EA), surfaceVariant = Color(0xFFF3F5F9)
)
private val night = darkColorScheme(
    primary = Color(0xFF82A5FF), primaryContainer = Color(0xFF1D2C4D),
    surface = Color(0xFF101115), background = Color(0xFF101115), onSurface = Color.White,
    onBackground = Color.White, onSurfaceVariant = Color(0xFFB8BFCF),
    outlineVariant = Color(0xFF383E4A), surfaceVariant = Color(0xFF1D2028)
)
private val colors @Composable get() = MaterialTheme.colorScheme
private val rounded = RoundedCornerShape(16.dp)
private val blue = Color(0xFF1258FA)
private val secondary @Composable get() = colors.onSurfaceVariant
private fun mb(size: Long) = if (size < 0) "大小未知" else "%.1f MB".format(Locale.US, size / 1e6)
private fun duration(ms: Long): String {
    val seconds = (ms / 1000.0).roundToLong()
    return "%02d:%02d".format(Locale.US, seconds / 60, seconds % 60)
}

private const val download = "M12,3 V15 M7,10 L12,15 L17,10 M4,16 V20 H20 V16"
private const val link = "M9,15 L15,9 M10,6 L12,4 A5.65,5.65 0,0 1,20 12 L18,14 M14,18 L12,20 A5.65,5.65 0,0 1,4 12 L6,10"
private const val paste = "M6,17 H4 V5 H8 M16,5 H20 V9 M8,3 H16 V7 H8 Z M9,11 H21 V22 H9 Z"
private const val photo = "M3,4 H21 V20 H3 Z M3,16 L9,10 L14,15 L17,12 L21,16 M16,8 h1"
private const val home = "M3,10 L12,3 L21,10 V21 H15 V14 H9 V21 H3 Z"
private const val pause = "M9,6 V18 M15,6 V18"
private const val more = "M5,12 h0.6 M12,12 h0.6 M19,12 h0.6"

@Composable
private fun Glyph(data: String, size: Int = 22, tint: Color = LocalContentColor.current) {
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    Canvas(Modifier.size(size.dp)) {
        val scale = this.size.width / 24
        drawContext.canvas.save()
        drawContext.canvas.scale(scale, scale)
        drawPath(path, tint, style = Stroke(if (data == more || data == pause) 3f else 2f,
            cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawContext.canvas.restore()
    }
}

@Composable
private fun Heading(text: String, modifier: Modifier = Modifier, size: Int = 22) {
    Text(text, modifier, fontSize = size.sp, fontWeight = FontWeight.Bold, lineHeight = (size + 7).sp)
}

@Composable
private fun Primary(text: String, glyph: String, busy: Boolean = false, action: () -> Unit) {
    Button(action, Modifier.fillMaxWidth().heightIn(min = 58.dp), enabled = !busy,
        shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(blue, Color.White)) {
        if (busy) CircularProgressIndicator(Modifier.size(21.dp), strokeWidth = 2.dp)
        else Glyph(glyph, 24)
        Spacer(Modifier.width(9.dp))
        Text(text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun App(m: SaverModel) {
    var settings by remember { mutableStateOf(false) }
    BackHandler(m.page == Screen.Home && m.task != null) {
        m.page = Screen.Downloads
        m.notifyUser("下载尚未完成，请保持应用打开，或点取消下载")
    }
    BackHandler(m.page != Screen.Home || m.loading) {
        if (m.loading) m.accept(m.text) else m.page = Screen.Home
    }
    Scaffold(
        modifier = Modifier.imePadding(),
        bottomBar = {
            if (m.page != Screen.Details) {
                Column {
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = .6f))
                    Row(Modifier.fillMaxWidth().navigationBarsPadding()) {
                        listOf(Screen.Home, Screen.Downloads).forEach { item ->
                            val active = m.page == item
                            val tint = if (active) colors.primary else secondary
                            val first = item == Screen.Home
                            Column(Modifier.weight(1f).clickable {
                                if (m.loading) m.accept(m.text)
                                m.page = item
                            }.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Glyph(if (first) home else download, 25, tint)
                                Text(if (first) "首页" else "下载", color = tint, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        val main = Modifier.padding(padding).fillMaxSize()
        when (m.page) {
            Screen.Home -> Box(main.background(Brush.radialGradient(
                listOf(colors.primaryContainer, colors.background), center = androidx.compose.ui.geometry.Offset.Zero,
                radius = with(LocalDensity.current) { 340.dp.toPx() }))) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp, 10.dp, 18.dp, 22.dp)) {
                    item { Input(m) { settings = true } }
                    if (m.history.isNotEmpty()) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Heading("最近保存", modifier = Modifier.weight(1f))
                                TextButton({ m.page = Screen.Downloads }) {
                                    Text("全部  ›", color = secondary, fontSize = 16.sp)
                                }
                            }
                        }
                        savedRows(m, m.history.take(3))
                    } else item {
                        Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Glyph(download, 42, colors.outlineVariant)
                            Spacer(Modifier.height(12.dp))
                            Text("保存的视频会显示在这里", color = secondary, fontSize = 15.sp)
                        }
                    }
                }
            }
            Screen.Details -> Details(m, main)
            Screen.Downloads -> Downloads(m, main)
        }
    }
    if (settings) AlertDialog(onDismissRequest = { settings = false }, title = { Heading("设置") },
        text = { Column {
            Text("外观", color = secondary)
            listOf("跟随系统", "浅色模式", "深色模式").forEachIndexed { index, title ->
                Row(Modifier.fillMaxWidth().clickable { m.theme(index) },
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(m.mode == index, { m.theme(index) })
                    Text(title)
                }
            }
            HorizontalDivider()
            Spacer(Modifier.height(18.dp))
            Text("视频保存至 Movies/轻存\n封面保存至 Pictures/轻存\n\n仅保存自己创作或获准保存的作品。原片内的文字和标志会保留。", color = secondary)
        } }, confirmButton = { TextButton({ settings = false }) { Text("完成") } })
    if (m.duplicate) AlertDialog(onDismissRequest = { m.duplicate = false },
        title = { Heading("这档画质已经保存过") },
        confirmButton = { TextButton({ m.start(true) }) { Text("再保存一份") } },
        dismissButton = { TextButton({ m.duplicate = false; m.page = Screen.Downloads }) { Text("查看下载") } })
    m.player?.let { Player(it) { m.player = null } }
}

@Composable
private fun Input(m: SaverModel, settings: () -> Unit) {
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    val focus = LocalFocusManager.current
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.mark), null, Modifier.requiredSize(76.dp), tint = colors.primary)
        }
        Spacer(Modifier.width(10.dp))
        Heading("轻存", Modifier.weight(1f), size = 34)
        IconButton(settings) { Icon(Icons.Rounded.Settings, "设置", Modifier.size(28.dp)) }
    }
    Spacer(Modifier.height(14.dp))
    Column(Modifier.fillMaxWidth().clip(rounded).background(colors.surface)
        .border(1.dp, colors.outlineVariant, rounded)) {
        TextField(m.text, { m.text = it.take(16384); m.error = "" },
            Modifier.fillMaxWidth(), placeholder = { Text("粘贴抖音分享文案或视频链接", color = secondary) },
            minLines = 3, maxLines = 5, readOnly = m.loading,
            textStyle = TextStyle(fontSize = 17.sp, lineHeight = 26.sp),
            colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent))
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton({ m.accept("") }, enabled = !m.loading) { Text("清空", color = secondary, fontSize = 16.sp) }
            TextButton({
                val data = clipboard.primaryClip
                val value = if (data != null && data.itemCount > 0) data.getItemAt(0).text else null
                if (value.isNullOrBlank()) m.notifyUser("请先在抖音复制链接") else m.accept(value.toString())
                focus.clearFocus()
            }, enabled = !m.loading) {
                Glyph(paste, 19)
                Text(" 粘贴", fontSize = 16.sp)
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    Primary(if (m.loading) "正在获取视频…" else "解析视频", link, m.loading) {
        focus.clearFocus()
        m.parse()
    }
    if (m.error.isNotBlank()) Text(m.error, Modifier.padding(top = 10.dp), color = colors.error)
    Spacer(Modifier.height(26.dp))
}

@Composable
private fun Details(m: SaverModel, modifier: Modifier) {
    val video = m.details ?: return
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Box(Modifier.fillMaxWidth().height(62.dp), contentAlignment = Alignment.Center) {
            IconButton({ m.page = Screen.Home }, Modifier.align(Alignment.CenterStart)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回")
            }
            Heading("视频详情", size = 21)
        }
        Box(Modifier.fillMaxWidth().aspectRatio(4f/3f).clip(rounded).background(Color(0xFF151A25))
            .clickable { m.player = Uri.parse(video.streams[m.selected].url) }) {
            AsyncImage(video.cover, "视频封面", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Icon(Icons.Rounded.PlayArrow, "预览视频", Modifier.align(Alignment.Center).size(62.dp)
                .background(Color.Black.copy(alpha = .45f), CircleShape)
                .border(2.dp, Color.White, CircleShape).padding(10.dp), tint = Color.White)
            Text(duration(video.duration), Modifier.align(Alignment.BottomEnd).padding(10.dp)
                .background(Color.Black.copy(alpha = .67f), CircleShape).padding(horizontal = 9.dp, vertical = 2.dp),
                color = Color.White, fontSize = 15.sp)
        }
        Spacer(Modifier.height(18.dp))
        Text(video.title, fontSize = 23.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp,
            maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text("@" + video.author, Modifier.padding(top = 4.dp), color = secondary)
        Spacer(Modifier.height(24.dp))
        Heading("清晰度", size = 19)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            video.streams.forEachIndexed { index, source ->
                val chosen = m.selected == index
                Row(Modifier.weight(1f).clip(rounded)
                    .background(if (chosen) colors.primaryContainer else colors.surface)
                    .border(1.5.dp, if (chosen) colors.primary else colors.outlineVariant, rounded)
                    .clickable { m.selected = index }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Heading(source.quality, size = 20)
                        Text(mb(source.size), color = secondary, fontSize = 14.sp)
                    }
                    if (chosen) Icon(Icons.Rounded.CheckCircle, "已选中", tint = colors.primary)
                    else Box(Modifier.size(21.dp).border(2.dp, colors.outlineVariant, CircleShape))
                }
            }
        }
        Spacer(Modifier.height(28.dp))
        Primary(if (m.task != null) "查看当前下载" else "保存无水印视频", download) { m.start() }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ m.saveCover() }, Modifier.weight(1f), enabled = !m.coverBusy && video.cover != null) {
                Glyph(photo, 20, secondary)
                Text(if (m.coverBusy) " 保存中…" else " 保存封面", color = secondary, fontSize = 16.sp)
            }
            VerticalDivider(Modifier.height(20.dp))
            TextButton({
                clipboard.setPrimaryClip(ClipData.newPlainText("视频文案", video.title))
                m.notifyUser("已复制文案")
            }, Modifier.weight(1f)) {
                Glyph(paste, 20, secondary)
                Text(" 复制文案", color = secondary, fontSize = 16.sp)
            }
        }
    }
}

@Composable
private fun Thumb(file: Saved, modifier: Modifier) {
    val context = LocalContext.current
    var image by remember(file.uri) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(file.uri) {
        image = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(file.uri, Size(360, 204), null).asImageBitmap() }.getOrNull()
        }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(colors.surfaceVariant)) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

private fun LazyListScope.savedRows(m: SaverModel, rows: List<Saved>) {
    items(rows, key = { it.uri.toString() }) { item ->
        var menu by remember { mutableStateOf(false) }
        val context = LocalContext.current
        Row(Modifier.fillMaxWidth().clickable { m.player = item.uri }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Thumb(item, Modifier.width(116.dp).height(70.dp))
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(item.quality + " · " + duration(item.duration), color = secondary, fontSize = 14.sp)
            }
            Box {
                IconButton({ menu = true }, Modifier.semantics { contentDescription = "更多" }) {
                    Glyph(more, tint = secondary)
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("播放视频") }, onClick = { menu = false; m.player = item.uri })
                    DropdownMenuItem({ Text("分享视频") }, onClick = {
                        menu = false
                        val share = Intent(Intent.ACTION_SEND).setType("video/mp4")
                            .putExtra(Intent.EXTRA_STREAM, item.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(Intent.createChooser(share, "分享视频"))
                    })
                }
            }
        }
    }
}

@Composable
private fun Downloads(m: SaverModel, modifier: Modifier) {
    val context = LocalContext.current
    val current = m.task
    val done = m.finished
    val rows = m.history.filter { it.uri != done?.uri }
    LazyColumn(modifier, contentPadding = PaddingValues(18.dp, 22.dp, 18.dp, 24.dp)) {
        item {
            Heading("下载", size = 34)
            Spacer(Modifier.height(28.dp))
        }
        if (current != null) item {
            Heading(if (m.paused) "已暂停" else "正在下载")
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().background(colors.primaryContainer, rounded).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(current.video.cover, null, Modifier.size(92.dp).clip(RoundedCornerShape(10.dp)),
                    contentScale = ContentScale.Crop)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(current.video.title, fontWeight = FontWeight.Bold, fontSize = 17.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(current.source.quality + " · " + mb(m.progress.total),
                                color = secondary, fontSize = 13.sp)
                        }
                        IconButton({ m.paused = !m.paused }, Modifier.size(42.dp)
                            .background(blue, CircleShape).semantics { contentDescription = if (m.paused) "继续" else "暂停" }) {
                            if (m.paused) Icon(Icons.Rounded.PlayArrow, null, tint = Color.White)
                            else Glyph(pause, 22, Color.White)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    val p = m.progress
                    val fraction = if (p.total > 0) (p.bytes.toFloat() / p.total).coerceIn(0f, 1f) else 0f
                    if (p.total > 0) LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
                        color = blue, trackColor = colors.primary.copy(alpha = .15f))
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(if (p.total > 0) (fraction * 100).toInt().toString() + "%" else mb(p.bytes), fontSize = 14.sp)
                        Text(if (m.paused) "已暂停" else mb(p.speed) + "/s", fontSize = 14.sp)
                    }
                }
            }
            TextButton({ m.cancel() }) { Text("取消下载") }
        }
        if (m.failure.isNotEmpty()) item {
            Text(m.failure, color = colors.error)
            TextButton({ m.page = Screen.Home; m.parse() }) { Text("重新解析") }
        }
        if (done != null) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, Modifier.size(30.dp), tint = Color(0xFF15BD89))
                Heading(" 已保存到相册")
            }
            Spacer(Modifier.height(14.dp))
            Column(Modifier.fillMaxWidth().background(colors.surfaceVariant, rounded).padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Thumb(done, Modifier.size(86.dp))
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(done.title, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(done.quality + " · " + mb(done.bytes), color = secondary)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button({ m.player = done.uri }, Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(blue, Color.White)) { Text("播放视频") }
                    OutlinedButton({
                        val gallery = Intent(Intent.ACTION_VIEW).setDataAndType(done.uri, "video/mp4")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        runCatching { context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY)) }
                            .recoverCatching { context.startActivity(gallery) }
                            .onFailure { m.notifyUser("请到相册的「轻存」目录查看") }
                    }, Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("打开相册") }
                }
            }
            Spacer(Modifier.height(22.dp))
        }
        if (rows.isNotEmpty()) {
            item { Heading(if (done != null) "历史记录" else "已保存", modifier = Modifier.padding(vertical = 10.dp)) }
            savedRows(m, rows)
        } else if (done == null && current == null && m.failure.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(top = 92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Glyph(download, 54, colors.outlineVariant)
                Spacer(Modifier.height(14.dp))
                Text("还没有保存的视频", color = secondary)
                TextButton({ m.page = Screen.Home }) { Text("去粘贴链接") }
            }
        }
    }
}
