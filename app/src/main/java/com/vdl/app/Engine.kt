package com.vdl.app

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import java.util.UUID

enum class St { RUNNING, DONE, ERROR, CANCELED }

data class Task(
    val id: String, val title: String, val st: St = St.RUNNING, val p: Float = 0f,
    val msg: String = "", val uri: String? = null, val mime: String = ""
)

data class Info(
    val url: String, val title: String, val thumb: String?, val by: String,
    val dur: Long, val heights: List<Int>, val hasVideo: Boolean
)

object Engine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ready = CompletableDeferred<Unit>()
    val tasks = MutableStateFlow<List<Task>>(emptyList())
    val state = MutableStateFlow(0) // 0 = تجهيز، 1 = جاهز، 2 = فشل
    var initError = ""
    private lateinit var appCtx: Application
    private var updated = false
    private val clients = listOf<String?>(null, "android_vr", "tv", "web_safari", "mweb")

    private fun isYt(u: String) = Regex("youtube\\.com|youtu\\.be|youtube-nocookie\\.com").containsMatchIn(u)

    private fun addCookies(r: YoutubeDLRequest, c: String?) {
        val f = File(appCtx.filesDir, "cookies.txt")
        if (f.exists() && (c == null || c in setOf("web_safari", "mweb", "tv"))) r.addOption("--cookies", f.absolutePath)
    }

    fun saveCookies(ctx: Context): Int {
        val cm = android.webkit.CookieManager.getInstance()
        cm.flush()
        val exp = System.currentTimeMillis() / 1000 + 31536000
        val seen = HashSet<String>()
        val sb = StringBuilder("# Netscape HTTP Cookie File\n")
        for ((url, dom) in listOf("https://www.youtube.com" to ".youtube.com", "https://accounts.google.com" to ".google.com", "https://www.google.com" to ".google.com")) {
            cm.getCookie(url)?.split(";")?.forEach { kv ->
                val t = kv.trim()
                val i = t.indexOf('=')
                if (i > 0 && seen.add(dom + t.substring(0, i)))
                    sb.append("$dom\tTRUE\t/\tTRUE\t$exp\t${t.substring(0, i)}\t${t.substring(i + 1)}\n")
            }
        }
        val f = File(ctx.filesDir, "cookies.txt")
        if (!sb.contains("\tSID\t") && !sb.contains("\t__Secure-3PSID\t")) { f.delete(); return 0 }
        f.writeText(sb.toString())
        return seen.size
    }

    fun clearCookies(ctx: Context) { File(ctx.filesDir, "cookies.txt").delete() }

    private fun retriable(e: Throwable): Boolean {
        val m = (e.message ?: "").lowercase()
        return listOf("sign in", "not a bot", "po token", "http error 403", "format is not available", "unavailable", "confirm your age", "429")
            .any { it in m }
    }

    private suspend fun <T> withClients(url: String, stop: () -> Boolean = { false }, block: (String?) -> T): T {
        var last: Throwable? = null
        for (round in 0..1) {
            for (c in if (isYt(url)) clients else listOf(null)) {
                try { return block(c) } catch (e: Throwable) { last = e; if (stop() || !retriable(e)) throw e }
            }
            if (round == 0 && isYt(url) && !updated) { updated = true; doUpdate(appCtx) } else break
        }
        throw last ?: IllegalStateException("فشل غير معروف")
    }

    fun init(app: Application) {
        appCtx = app
        scope.launch {
            try {
                YoutubeDL.getInstance().init(app)
                FFmpeg.getInstance().init(app)
                if (online(app)) withTimeoutOrNull(25_000) { doUpdate(app) }
                state.value = 1
                ready.complete(Unit)
            } catch (e: Throwable) {
                initError = e.message ?: e.toString()
                state.value = 2
                ready.completeExceptionally(e)
            }
        }
    }

    fun online(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val c = cm.getNetworkCapabilities(cm.activeNetwork)
        return c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    suspend fun analyze(url: String): Info = withContext(Dispatchers.IO) {
        ready.await()
        val out = withClients(url) { c ->
            val r = YoutubeDLRequest(url)
            r.addOption("--dump-single-json")
            r.addOption("--no-playlist")
            r.addOption("--playlist-items", "1")
            r.addOption("--no-warnings")
            if (c != null) r.addOption("--extractor-args", "youtube:player_client=$c")
            addCookies(r, c)
            YoutubeDL.getInstance().execute(r).out
        }
        val line = out.lineSequence().firstOrNull { it.trimStart().startsWith("{") }
            ?: throw IllegalStateException("لم يتم العثور على معلومات الفيديو.")
        val j = JSONObject(line)
        val e = if (j.optString("_type") == "playlist") j.optJSONArray("entries")?.optJSONObject(0) ?: j else j
        val fs = e.optJSONArray("formats")
        val hs = java.util.TreeSet<Int>(compareByDescending<Int> { it })
        var hasVideo = fs == null || fs.length() == 0
        if (fs != null) for (k in 0 until fs.length()) {
            val f = fs.optJSONObject(k) ?: continue
            val v = f.optString("vcodec", "")
            if (v != "none") hasVideo = true
            val h = f.optInt("height", 0)
            if (h > 0 && v != "none") hs.add(h)
        }
        fun s(key: String) = e.optString(key).takeIf { it.isNotBlank() && it != "null" }
        Info(
            url = url,
            title = s("title") ?: url,
            thumb = s("thumbnail")?.takeIf { it.startsWith("http") },
            by = s("uploader") ?: "",
            dur = e.optDouble("duration", 0.0).let { if (it.isNaN()) 0L else it.toLong() },
            heights = hs.toList(),
            hasVideo = hasVideo
        )
    }

    private fun upd(id: String, f: (Task) -> Task) = tasks.update { l -> l.map { if (it.id == id) f(it) else it } }
    private fun Context.nm() = getSystemService(NotificationManager::class.java)

    fun notif(c: Context, text: String, p: Int = -1, ongoing: Boolean = true): Notification =
        NotificationCompat.Builder(c, "dl")
            .setSmallIcon(if (ongoing) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_download_done)
            .setContentTitle(if (ongoing) "جارٍ التحميل" else "اكتمل التحميل")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .apply { if (ongoing) setProgress(100, p.coerceAtLeast(0), p < 0) }
            .build()

    fun download(ctx: Context, i: Info, audio: Boolean, h: Int?, afmt: String) {
        val app = ctx.applicationContext
        val id = UUID.randomUUID().toString()
        tasks.update { it + Task(id, i.title) }
        ContextCompat.startForegroundService(app, Intent(app, KeepAlive::class.java))
        scope.launch {
            val dir = File(app.getExternalFilesDir(null) ?: app.cacheDir, "tmp/$id").apply { mkdirs() }
            try {
                ready.await()
                withClients(i.url, { tasks.value.firstOrNull { it.id == id }?.st == St.CANCELED }) { c ->
                val r = YoutubeDLRequest(i.url)
                r.addOption("--no-playlist")
                r.addOption("--playlist-items", "1")
                r.addOption("--no-mtime")
                r.addOption("--newline")
                if (c != null) r.addOption("--extractor-args", "youtube:player_client=$c")
                addCookies(r, c)
                r.addOption("--retries", "5")
                r.addOption("-N", "4")
                r.addOption("-o", dir.absolutePath + "/%(title).80s [%(id)s].%(ext)s")
                if (audio) {
                    r.addOption("-f", if (afmt == "m4a") "ba[ext=m4a]/ba/b" else "ba/b")
                    r.addOption("-x")
                    r.addOption("--audio-format", afmt)
                    r.addOption("--audio-quality", "0")
                } else {
                    r.addOption("-f", "bv*+ba/b")
                    r.addOption("-S", (if (h != null) "res:$h" else "res") + ",vcodec:h264,acodec:aac")
                    r.addOption("--merge-output-format", "mp4")
                }
                var last = -1
                YoutubeDL.getInstance().execute(r, id) { p, _, line ->
                    val pi = p.toInt().coerceIn(0, 100)
                    if (pi != last) {
                        last = pi
                        val sp = Regex("at\\s+(\\S+/s)").find(line)?.groupValues?.get(1).orEmpty()
                        upd(id) { if (it.st == St.RUNNING) it.copy(p = pi.toFloat(), msg = sp) else it }
                        app.nm().notify(1, notif(app, i.title, pi))
                    }
                }
                }
                if (tasks.value.firstOrNull { it.id == id }?.st == St.CANCELED) return@launch
                upd(id) { it.copy(p = 100f, msg = "جارٍ الحفظ…") }
                val skip = setOf("part", "ytdl", "temp", "json", "jpg", "jpeg", "webp", "png", "vtt", "srt")
                val f = dir.listFiles()?.filter { it.isFile && it.extension.lowercase() !in skip }
                    ?.maxByOrNull { it.length() }
                    ?: throw IllegalStateException("لم يتم العثور على الملف الناتج.")
                val (uri, mime) = save(app, f)
                upd(id) { it.copy(st = St.DONE, uri = uri.toString(), mime = mime, msg = "Downloads/VideoDownloader") }
                app.nm().notify(id.hashCode(), notif(app, i.title, ongoing = false))
            } catch (e: Throwable) {
                upd(id) { if (it.st == St.CANCELED) it else it.copy(st = St.ERROR, msg = friendly(e)) }
            } finally {
                dir.deleteRecursively()
                if (tasks.value.none { it.st == St.RUNNING }) app.stopService(Intent(app, KeepAlive::class.java))
            }
        }
    }

    fun cancel(id: String) {
        upd(id) { it.copy(st = St.CANCELED, msg = "أُلغي") }
        scope.launch { YoutubeDL.getInstance().destroyProcessById(id) }
    }

    fun remove(id: String) = tasks.update { l -> l.filterNot { it.id == id } }

    private fun mimeOf(e: String) = when (e.lowercase()) {
        "mp4" -> "video/mp4"; "mkv" -> "video/x-matroska"; "webm" -> "video/webm"
        "mp3" -> "audio/mpeg"; "m4a" -> "audio/mp4"; "opus", "ogg" -> "audio/ogg"
        else -> "application/octet-stream"
    }

    private fun save(ctx: Context, f: File): Pair<Uri, String> {
        val mime = mimeOf(f.extension)
        val res = ctx.contentResolver
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/VideoDownloader")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = res.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            ?: throw IllegalStateException("تعذّر إنشاء الملف في مجلد التنزيلات.")
        res.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        res.update(uri, done, null, null)
        return uri to mime
    }

    fun friendly(e: Throwable): String {
        val raw = e.message ?: ""
        val m = raw.lowercase()
        val tail = raw.lines().lastOrNull { it.isNotBlank() }?.take(140) ?: ""
        return when {
            "unsupported url" in m -> "الرابط غير مدعوم أو لا يحتوي على فيديو."
            "private video" in m -> "الفيديو خاص ولا يمكن تحميله."
            "sign in" in m || "not a bot" in m || "po token" in m ->
                "يوتيوب رفض الطلب (فحص الحماية). جرّب مرة أخرى بعد دقيقة، أو بدّل الشبكة (واي فاي/بيانات).\n(" + tail + ")"
            "log in" in m || "login" in m || "cookies" in m -> "هذا الموقع يطلب تسجيل دخول، ولا يمكن التحميل منه بدون حساب."
            "unable to resolve host" in m || "network is unreachable" in m || "timed out" in m || "connection" in m ->
                "تعذّر الاتصال بالإنترنت. تأكد من الاتصال وأعد المحاولة."
            "geo" in m && "restrict" in m || "not available in your country" in m -> "الفيديو غير متاح في بلدك."
            "no space" in m -> "لا توجد مساحة كافية على الجهاز."
            else -> "حدث خطأ: " + (raw.lines().lastOrNull { it.isNotBlank() }?.take(160) ?: "غير معروف") +
                "\nجرّب تحديث المحرّك من زر ⟳ بالأعلى."
        }
    }

    suspend fun update(ctx: Context): String {
        try { ready.await() } catch (e: Throwable) { return friendly(e) }
        return doUpdate(ctx)
    }

    private suspend fun doUpdate(ctx: Context): String = withContext(Dispatchers.IO) {
        try {
            val yd = YoutubeDL.getInstance()
            val m = yd.javaClass.methods.filter { it.name == "updateYoutubeDL" }.maxByOrNull { it.parameterCount }
                ?: return@withContext "ميزة التحديث غير متاحة في هذا الإصدار."
            val a = arrayOfNulls<Any>(m.parameterCount)
            a[0] = ctx.applicationContext
            if (a.size > 1) a[1] = channel(m.parameterTypes[1])
            val r = m.invoke(yd, *a)?.toString().orEmpty()
            if (r.contains("ALREADY", true)) "المحرّك محدّث بالفعل ✅" else "تم تحديث المحرّك ✅"
        } catch (e: Throwable) {
            friendly((e as? InvocationTargetException)?.targetException ?: e)
        }
    }

    private fun channel(t: Class<*>): Any? {
        t.enumConstants?.let { c -> return c.firstOrNull { it.toString().contains("stable", true) } ?: c.firstOrNull() }
        t.declaredFields.firstOrNull { Modifier.isStatic(it.modifiers) && t.isAssignableFrom(it.type) && it.name.contains("stable", true) }
            ?.let { it.isAccessible = true; return it.get(null) }
        t.declaredClasses.firstOrNull { it.simpleName.contains("stable", true) }
            ?.let { return it.getField("INSTANCE").get(null) }
        val comp = t.declaredFields.firstOrNull { it.name == "Companion" }?.let { it.isAccessible = true; it.get(null) }
        comp?.javaClass?.methods?.firstOrNull { it.name.contains("stable", true) && it.parameterCount == 0 }
            ?.let { return it.invoke(comp) }
        return null
    }
}
