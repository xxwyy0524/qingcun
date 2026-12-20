package app.qingcun

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.pager.*
import coil.request.CachePolicy
import coil.request.ImageRequest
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
import kotlinx.coroutines.launch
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

    private fun readShare(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { model.accept(it.toString()) }
            setIntent(Intent(this, MainActivity::class.java))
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
private const val pause = "M9,6 V18 M15,6 V18"

@Composable
private fun Glyph(data: String, size: Int = 22, tint: Color = LocalContentColor.current) {
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    Canvas(Modifier.size(size.dp)) {
        val scale = this.size.width / 24
        drawContext.canvas.save()
        drawContext.canvas.scale(scale, scale)
        drawPath(path, tint, style = Stroke(if (data == pause) 3f else 2f,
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
    BackHandler(m.details != null || m.loading) {
        if (m.busy) m.notifyUser("请先完成或取消当前下载")
        else m.accept(if (m.loading) m.text else "")
    }
    Scaffold(modifier = Modifier.imePadding()) { padding ->
        val main = Modifier.padding(padding).fillMaxSize()
        when (val post = m.details) {
            null -> Column(main.background(Brush.radialGradient(
                listOf(colors.primaryContainer, colors.background), center = androidx.compose.ui.geometry.Offset.Zero,
                radius = with(LocalDensity.current) { 340.dp.toPx() }
            )).verticalScroll(rememberScrollState()).padding(18.dp, 10.dp)) {
                Input(m) { settings = true }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = .6f))
                Spacer(Modifier.height(24.dp))
                Heading("怎么保存？", size = 19)
                Spacer(Modifier.height(12.dp))
                Text("在抖音点「分享」并复制链接，回到轻存粘贴解析。视频请求 4K，按实际返回的画质保存。图集可以单张或整组保存。",
                    color = secondary, lineHeight = 25.sp)
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Glyph(download, 18, colors.primary)
                    Text("  文件存入系统相册，应用不保留下载记录", fontSize = 14.sp, color = secondary)
                }
            }
            else -> Details(m, post, main)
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
            Text("视频保存至 Movies/轻存\n图片和封面保存至 Pictures/轻存\n\n仅保存自己创作或获准保存的作品。原片内的文字和标志会保留。", color = secondary)
        } }, confirmButton = { TextButton({ settings = false }) { Text("完成") } })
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
            Modifier.fillMaxWidth(), placeholder = { Text("粘贴抖音视频或图文分享链接", color = secondary) },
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
    Primary(if (m.loading) "正在解析…" else "解析链接", link, m.loading) {
        focus.clearFocus()
        m.parse()
    }
    if (m.error.isNotBlank()) Text(m.error, Modifier.padding(top = 10.dp), color = colors.error)
    Spacer(Modifier.height(26.dp))
}

@Composable
private fun RemoteImage(url: String?, modifier: Modifier, scale: ContentScale, label: String) {
    val context = LocalContext.current
    val request = remember(url, context) {
        ImageRequest.Builder(context).data(url).diskCachePolicy(CachePolicy.DISABLED).build()
    }
    AsyncImage(request, label, modifier, contentScale = scale)
}

@Composable
private fun Details(m: SaverModel, post: Post, modifier: Modifier) {
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    val album = post as? Album
    val count = album?.photos?.size ?: 1
    val pager = rememberPagerState(pageCount = { count })
    val scope = rememberCoroutineScope()
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Box(Modifier.fillMaxWidth().height(62.dp), contentAlignment = Alignment.Center) {
            IconButton({ m.accept("") }, Modifier.align(Alignment.CenterStart)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回")
            }
            Heading(if (album == null) "视频详情" else "图集详情", size = 21)
            if (album != null) Text("${pager.currentPage + 1} / $count", Modifier.align(Alignment.CenterEnd), color = secondary)
        }
        if (album != null) {
            val previews = rememberLazyListState()
            LaunchedEffect(pager.currentPage) {
                previews.animateScrollToItem((pager.currentPage - 2).coerceAtLeast(0))
            }
            val height = (LocalConfiguration.current.screenHeightDp * .44f).coerceIn(220f, 490f).dp
            HorizontalPager(pager, Modifier.fillMaxWidth().height(height).clip(rounded).background(colors.surfaceVariant)) { i ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    RemoteImage(album.photos[i].urls.first(), Modifier.fillMaxSize(), ContentScale.Fit, "第 ${i+1} 张")
                }
            }
            if (count > 1) LazyRow(Modifier.padding(top = 12.dp).fillMaxWidth(), state = previews,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(count) { i ->
                    val outline = if (pager.currentPage == i) colors.primary else Color.Transparent
                    RemoteImage(album.photos[i].urls.first(), Modifier.size(54.dp).clip(RoundedCornerShape(9.dp))
                        .clickable { scope.launch { pager.scrollToPage(i) } }
                        .border(2.dp, outline, RoundedCornerShape(9.dp)), ContentScale.Crop, "查看第 ${i+1} 张")
                }
            }
        } else if (post is Video) {
            Box(Modifier.fillMaxWidth().aspectRatio(4f/3f).clip(rounded).background(Color(0xFF151A25))
                .clickable(enabled = !m.busy) { m.player = Uri.parse(post.source.url) }) {
                RemoteImage(post.cover, Modifier.fillMaxSize(), ContentScale.Crop, "视频封面")
                Icon(Icons.Rounded.PlayArrow, "预览视频", Modifier.align(Alignment.Center).size(62.dp)
                    .background(Color.Black.copy(alpha = .45f), CircleShape)
                    .border(2.dp, Color.White, CircleShape).padding(10.dp), tint = Color.White)
                Text(duration(post.duration), Modifier.align(Alignment.BottomEnd).padding(10.dp)
                    .background(Color.Black.copy(alpha = .67f), CircleShape).padding(horizontal = 9.dp, vertical = 2.dp),
                    color = Color.White, fontSize = 15.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(post.title, fontSize = if (album == null) 23.sp else 18.sp, fontWeight = FontWeight.Bold,
            lineHeight = 25.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val info = if (post is Video) "   ·   " + post.source.quality + "   ·   " + mb(post.source.size) else ""
        Text("@" + post.author + info, Modifier.padding(top = 6.dp), color = secondary, fontSize = 15.sp)
        Spacer(Modifier.height(18.dp))
        if (m.error.isNotBlank()) Text(m.error, Modifier.padding(bottom = 10.dp), color = colors.error)
        if (m.busy) {
            Status(m)
        } else {
            if (post is Video) {
                Primary("保存无水印视频", download) { m.start(post) }
            } else if (album != null) {
                if (m.failed.isNotEmpty()) {
                    Primary("重试未保存的 " + m.failed.size + " 张", download) { m.savePhotos(album, m.failed) }
                } else {
                    Primary("保存当前图片", download) { m.savePhotos(album, listOf(pager.currentPage)) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (album != null && count > 1) {
                    TextButton({ m.savePhotos(album, album.photos.indices.toList()) }, Modifier.weight(1f)) {
                        Glyph(photo, 20)
                        Text(" 保存全部 $count 张", fontSize = 16.sp)
                    }
                    VerticalDivider(Modifier.height(20.dp))
                }
                if (post is Video && post.cover != null) {
                    TextButton({ m.saveCover(post.cover) }, Modifier.weight(1f)) {
                        Glyph(photo, 20, secondary)
                        Text(" 保存封面", color = secondary, fontSize = 16.sp)
                    }
                    VerticalDivider(Modifier.height(20.dp))
                }
                TextButton({
                    clipboard.setPrimaryClip(ClipData.newPlainText("作品文案", post.title))
                    m.notifyUser("已复制文案")
                }, Modifier.weight(1f)) {
                    Glyph(paste, 20, secondary)
                    Text(" 复制文案", color = secondary, fontSize = 16.sp)
                }
            }
        }
    }
}

@Composable
private fun Status(m: SaverModel) {
    val p = m.progress
    val fraction = when {
        !m.isVideo -> m.count.toFloat() / m.total.coerceAtLeast(1)
        p.total > 0 -> (p.bytes.toFloat() / p.total).coerceIn(0f, 1f)
        else -> null
    }
    Column(Modifier.fillMaxWidth().background(colors.primaryContainer, rounded).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val label = if (m.paused) "已暂停" else "正在下载"
                Text(if (m.isVideo) label else "正在保存图片  ${m.count} / ${m.total}", fontWeight = FontWeight.Bold)
                if (m.isVideo) {
                    val speed = if (m.paused) "" else "   ·   " + mb(p.speed) + "/s"
                    Text(mb(p.bytes) + speed + "   ·   ${p.connections} 路", color = secondary, fontSize = 14.sp)
                }
            }
            if (m.isVideo) IconButton({ m.paused = !m.paused }, Modifier.background(blue, CircleShape)
                .semantics { contentDescription = if (m.paused) "继续" else "暂停" }) {
                if (m.paused) Icon(Icons.Rounded.PlayArrow, null, tint = Color.White)
                else Glyph(pause, 22, Color.White)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (fraction != null) LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth().height(7.dp)
            .clip(CircleShape), color = blue, trackColor = colors.primary.copy(alpha = .15f))
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(fraction?.let { (it * 100).toInt().toString() + "%" }.orEmpty(), Modifier.weight(1f))
            TextButton({ m.cancel() }) { Text("取消下载") }
        }
    }
}
