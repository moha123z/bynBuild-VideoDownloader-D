package com.vdl.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

private val Dark = darkColorScheme(
    primary = Color(0xFF8C9CFF), onPrimary = Color(0xFF0B0E1A),
    background = Color(0xFF0E1015), onBackground = Color(0xFFE6E8F0),
    surface = Color(0xFF171A22), onSurface = Color(0xFFE6E8F0),
    surfaceVariant = Color(0xFF222633), onSurfaceVariant = Color(0xFFB4B9C8),
    error = Color(0xFFFF7B7B)
)

class MainActivity : ComponentActivity() {
    private var shared by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        shared = urlFrom(intent)
        setContent {
            MaterialTheme(colorScheme = Dark) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Root(shared) { shared = null }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shared = urlFrom(intent)
    }

    private fun urlFrom(i: Intent?): String? =
        i?.takeIf { it.action == Intent.ACTION_SEND }?.getStringExtra(Intent.EXTRA_TEXT)
            ?.let { Regex("https?://\\S+").find(it)?.value }
}

@Composable
fun Root(shared: String?, consume: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var url by rememberSaveable { mutableStateOf("") }
    var updating by remember { mutableStateOf(false) }
    val tasks by Engine.tasks.collectAsState()
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) perm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(shared) {
        if (shared != null) { url = shared; tab = 0; consume() }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("محمّل الفيديو", style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { ctx.startActivity(Intent(ctx, LoginActivity::class.java)) }) {
                    Icon(Icons.Default.Person, "تسجيل الدخول")
                }
                IconButton(enabled = !updating, onClick = {
                    if (!Engine.online(ctx)) {
                        Toast.makeText(ctx, "لا يوجد اتصال بالإنترنت.", Toast.LENGTH_SHORT).show()
                    } else {
                        updating = true
                        Toast.makeText(ctx, "جارٍ تحديث المحرّك…", Toast.LENGTH_SHORT).show()
                        scope.launch {
                            val m = Engine.update(ctx)
                            updating = false
                            Toast.makeText(ctx, m, Toast.LENGTH_LONG).show()
                        }
                    }
                }) {
                    if (updating) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Refresh, "تحديث المحرّك")
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("تحميل") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("التنزيلات (${tasks.size})") })
            }
            if (tab == 0) DownloadTab(url, { url = it }) { tab = 1 } else TasksTab(tasks)
        }
    }
}

@Composable
fun Choice(sel: Boolean, label: String, mod: Modifier = Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Box(
        mod.clip(shape)
            .background(if (sel) c.primary.copy(alpha = 0.18f) else c.surfaceVariant)
            .border(1.5.dp, if (sel) c.primary else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (sel) c.primary else c.onSurface, fontWeight = FontWeight.Medium)
    }
}

private fun fmt(s: Long): String = when {
    s <= 0 -> ""
    s >= 3600 -> "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
    else -> "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun DownloadTab(url: String, onUrl: (String) -> Unit, onStarted: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    val c = MaterialTheme.colorScheme
    val es by Engine.state.collectAsState()
    var loading by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<Info?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var audio by remember { mutableStateOf<Boolean?>(null) }
    var height by remember { mutableStateOf<Int?>(null) }
    var afmt by remember { mutableStateOf("mp3") }

    fun analyze() {
        val u = Regex("https?://\\S+").find(url)?.value
        if (u == null) { err = "الصق رابطًا صحيحًا يبدأ بـ http أو https."; return }
        if (!Engine.online(ctx)) { err = "لا يوجد اتصال بالإنترنت."; return }
        err = null; info = null; audio = null; height = null; loading = true
        scope.launch {
            try {
                val i = Engine.analyze(u)
                info = i
                if (!i.hasVideo) audio = true
            } catch (e: Throwable) {
                err = Engine.friendly(e)
            } finally {
                loading = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        OutlinedTextField(
            value = url, onValueChange = onUrl, singleLine = true,
            label = { Text("رابط الفيديو") }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { analyze() }),
            trailingIcon = {
                if (url.isNotEmpty()) IconButton(onClick = { onUrl("") }) { Icon(Icons.Default.Close, "مسح") }
            }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = { clip.getText()?.text?.let { onUrl(it.trim()) } },
                modifier = Modifier.weight(1f).height(48.dp)
            ) { Text("لصق") }
            Button(
                onClick = { analyze() }, enabled = !loading && url.isNotBlank(),
                modifier = Modifier.weight(2f).height(48.dp)
            ) {
                if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text("تحليل الرابط")
            }
        }
        if (es == 0) {
            Text("جارٍ تجهيز المحرّك (أول تشغيل فقط)…", color = c.onSurfaceVariant)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (es == 2) Text("تعذّر تجهيز المحرّك: ${Engine.initError}", color = c.error)
        err?.let { Text(it, color = c.error) }

        info?.let { i ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface).padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AsyncImage(
                    model = i.thumb, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.width(120.dp).height(68.dp).clip(RoundedCornerShape(10.dp)).background(c.surfaceVariant)
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(i.title, maxLines = 3, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(listOf(i.by, fmt(i.dur)).filter { it.isNotBlank() }.joinToString(" • "),
                        color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }

            Text("عاوز الفيديو ولا الصوت فقط؟", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (i.hasVideo) Choice(audio == false, "🎬 فيديو", Modifier.weight(1f)) { audio = false }
                Choice(audio == true, "🎵 صوت فقط", Modifier.weight(1f)) { audio = true }
            }

            if (audio == false) {
                Text("الجودة", color = c.onSurfaceVariant)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Choice(height == null, "الأفضل") { height = null }
                    i.heights.forEach { h -> Choice(height == h, "${h}p") { height = h } }
                }
            }
            if (audio == true) {
                Text("الصيغة", color = c.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Choice(afmt == "mp3", "MP3") { afmt = "mp3" }
                    Choice(afmt == "m4a", "M4A") { afmt = "m4a" }
                }
            }
            if (audio != null) {
                Button(
                    onClick = {
                        if (!Engine.online(ctx)) {
                            err = "لا يوجد اتصال بالإنترنت."
                        } else {
                            Engine.download(ctx, i, audio == true, height, afmt)
                            Toast.makeText(ctx, "بدأ التحميل", Toast.LENGTH_SHORT).show()
                            onStarted()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) { Text("بدء التحميل", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
fun TasksTab(tasks: List<Task>) {
    if (tasks.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("لا توجد تنزيلات بعد", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(tasks.asReversed(), key = { it.id }) { TaskItem(it) }
    }
}

private fun openFile(ctx: Context, t: Task) {
    try {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(t.uri), t.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: Exception) {
        Toast.makeText(ctx, "تعذّر فتح الملف. ستجده في مجلد Downloads/VideoDownloader.", Toast.LENGTH_LONG).show()
    }
}

@Composable
fun TaskItem(t: Task) {
    val ctx = LocalContext.current
    val c = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(t.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
        if (t.st == St.RUNNING) LinearProgressIndicator(progress = { t.p / 100f }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (t.st) {
                    St.RUNNING -> "${t.p.toInt()}%  ${t.msg}"
                    St.DONE -> "✅ تم الحفظ في ${t.msg}"
                    St.ERROR -> t.msg
                    St.CANCELED -> "أُلغي"
                },
                color = if (t.st == St.ERROR) c.error else c.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
            )
            when (t.st) {
                St.RUNNING -> IconButton(onClick = { Engine.cancel(t.id) }) { Icon(Icons.Default.Close, "إلغاء") }
                St.DONE -> {
                    IconButton(onClick = { openFile(ctx, t) }) { Icon(Icons.Default.PlayArrow, "فتح") }
                    IconButton(onClick = { Engine.remove(t.id) }) { Icon(Icons.Default.Delete, "إزالة من القائمة") }
                }
                else -> IconButton(onClick = { Engine.remove(t.id) }) { Icon(Icons.Default.Delete, "إزالة من القائمة") }
            }
        }
    }
}
