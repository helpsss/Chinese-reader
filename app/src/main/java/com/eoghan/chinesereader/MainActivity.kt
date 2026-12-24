package com.eoghan.chinesereader

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import android.content.ClipboardManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.*
import java.util.*
import java.util.zip.*

data class Entry(val simp: String, val trad: String, val pinyin: String, val defs: String)
data class Book(val id: String, val title: String, var pos: Int = 0)
data class Saved(val word: String, val pinyin: String, val defs: String, val sentence: String)

object Dict {
    val map = HashMap<String, Entry>(140000)
    var maxLen = 1
    @Volatile var ready = false
    fun load(ctx: Context) {
        if (ready) return
        GZIPInputStream(ctx.assets.open("cedict.dat")).bufferedReader(Charsets.UTF_8).forEachLine { line ->
            val p = line.split('\t'); if (p.size == 4) {
                val e = Entry(p[0], p[1], p[2], p[3])
                if (!map.containsKey(p[0])) map[p[0]] = e
                if (p[1] != p[0] && !map.containsKey(p[1])) map[p[1]] = e
                if (p[0].length > maxLen) maxLen = p[0].length
            }
        }
        ready = true
    }
    fun segment(text: String): List<String> {
        val out = ArrayList<String>(); var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.code in 0x4E00..0x9FFF) {
                var found: String? = null
                val max = minOf(maxLen, text.length - i, 6)
                for (len in max downTo 1) {
                    val s = text.substring(i, i + len)
                    if (map[s] != null) { found = s; break }
                }
                if (found != null) { out.add(found); i += found.length } else { out.add(c.toString()); i++ }
            } else {
                var j = i + 1
                while (j < text.length && text[j].code !in 0x4E00..0x9FFF) j++
                out.add(text.substring(i, j)); i = j
            }
        }
        return out
    }
}

val pinyinCache = HashMap<String,String>()
val pinyinRegex = Regex("""^([a-zA-Z:]+)([1-5])$""")
fun pinyinMarks(numbered: String): String { pinyinCache[numbered]?.let{return it}; val r = pinyinMarksUncached(numbered); if(pinyinCache.size<20000) pinyinCache[numbered]=r; return r }
fun pinyinMarksUncached(numbered: String): String {
    val tones = mapOf('a' to "āáǎàa", 'e' to "ēéěèe", 'i' to "īíǐìi", 'o' to "ōóǒòo", 'u' to "ūúǔùu", 'ü' to "ǖǘǚǜü")
    return numbered.split(' ').joinToString(" ") { syl ->
        val m = pinyinRegex.matchEntire(syl) ?: return@joinToString syl
        var body = m.groupValues[1].replace("u:", "ü").replace("U:", "Ü")
        val tone = m.groupValues[2].toInt() - 1
        if (tone == 4) return@joinToString body
        val idx = when {
            body.contains('a') -> body.indexOf('a')
            body.contains('e') -> body.indexOf('e')
            body.contains("ou") -> body.indexOf('o')
            else -> body.indexOfLast { it.lowercaseChar() in "aeiouü" }
        }
        if (idx < 0) body else {
            val ch = body[idx].lowercaseChar()
            val rep = tones[ch]?.get(tone) ?: body[idx]
            body.substring(0, idx) + (if (body[idx].isUpperCase()) rep.uppercaseChar() else rep) + body.substring(idx + 1)
        }
    }
}

class Store(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("reader", Context.MODE_PRIVATE)
    private val dir = File(ctx.filesDir, "books").apply { mkdirs() }
    fun books(): MutableList<Book> {
        val arr = JSONArray(prefs.getString("books", "[]"))
        return MutableList(arr.length()) { val o = arr.getJSONObject(it); Book(o.getString("id"), o.getString("title"), o.optInt("pos")) }
    }
    fun saveBooks(books: List<Book>) {
        val arr = JSONArray(); books.forEach { arr.put(JSONObject().put("id", it.id).put("title", it.title).put("pos", it.pos)) }
        prefs.edit().putString("books", arr.toString()).apply()
    }
    fun addBook(title: String, text: String): Book {
        val id = System.currentTimeMillis().toString()
        File(dir, "$id.txt").writeText(text)
        val b = Book(id, title.ifBlank { "Untitled" })
        val all = books(); all.add(0, b); saveBooks(all); return b
    }
    fun text(b: Book) = File(dir, "${b.id}.txt").readText()
    fun delete(b: Book) { File(dir, "${b.id}.txt").delete(); saveBooks(books().filter { it.id != b.id }) }
    fun saved(): MutableList<Saved> {
        val arr = JSONArray(prefs.getString("saved", "[]"))
        return MutableList(arr.length()) { val o = arr.getJSONObject(it); Saved(o.getString("w"), o.getString("p"), o.getString("d"), o.getString("s")) }
    }
    fun saveWords(list: List<Saved>) {
        val arr = JSONArray(); list.forEach { arr.put(JSONObject().put("w", it.word).put("p", it.pinyin).put("d", it.defs).put("s", it.sentence)) }
        prefs.edit().putString("saved", arr.toString()).apply()
    }
    var dark: Boolean get() = prefs.getBoolean("dark", false); set(v) = prefs.edit().putBoolean("dark", v).apply()
    var pinyin: Boolean get() = prefs.getBoolean("pinyin", false); set(v) = prefs.edit().putBoolean("pinyin", v).apply()
    var taps: Int get() = prefs.getInt("taps",0); set(v)=prefs.edit().putInt("taps",v).apply()
    var font: Float get() = prefs.getFloat("font", 20f); set(v) = prefs.edit().putFloat("font", v).apply()
}

fun sentenceAt(paragraph: String, token: String): String {
    val idx = paragraph.indexOf(token); if (idx < 0) return paragraph
    var start = idx; while (start > 0 && paragraph[start - 1] !in "。！？!?…\n") start--
    var end = idx; while (end < paragraph.length && paragraph[end] !in "。！？!?…") end++
    if (end < paragraph.length) end++
    return paragraph.substring(start, end).trim()
}

suspend fun fetchUrl(url: String): Pair<String, String> = withContext(Dispatchers.IO) {
    val doc = Jsoup.connect(url).userAgent("Mozilla/5.0").timeout(20000).get()
    doc.select("script,style,nav,header,footer,aside").remove()
    val paras = doc.select("p").map { it.text().trim() }.filter { it.length > 1 }
    val body = if (paras.size >= 3) paras.joinToString("\n\n") else doc.body().text()
    doc.title().ifBlank { url } to body
}

suspend fun readImport(ctx: Context, uri: Uri): Pair<String, String> = withContext(Dispatchers.IO) {
    val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Imported"
    val bytes = ctx.contentResolver.openInputStream(uri)!!.readBytes()
    if (name.endsWith(".epub", true) || (bytes.size > 2 && bytes[0] == 'P'.code.toByte())) {
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        val files = HashMap<String, ByteArray>(); var e = zip.nextEntry
        while (e != null) { files[e.name] = zip.readBytes(); e = zip.nextEntry }
        // spine order from OPF if present, else sorted html
        val opfName = files.keys.firstOrNull { it.endsWith(".opf") }
        var order: List<String> = emptyList()
        if (opfName != null) {
            val opf = String(files[opfName]!!, Charsets.UTF_8)
            val base = opfName.substringBeforeLast('/', "")
            val hrefs = Regex("""id="([^"]+)"[^>]*href="([^"]+)"""").findAll(opf).associate { it.groupValues[1] to it.groupValues[2] }
            val spine = Regex("""<itemref[^>]*idref="([^"]+)"""").findAll(opf).map { it.groupValues[1] }.toList()
            order = spine.mapNotNull { hrefs[it] }.map { if (base.isEmpty()) it else "$base/$it" }
        }
        if (order.isEmpty()) order = files.keys.filter { it.endsWith(".html") || it.endsWith(".xhtml") || it.endsWith(".htm") }.sorted()
        val text = order.mapNotNull { files[it] ?: files[it.substringAfterLast('/')] }
            .joinToString("\n\n") { Jsoup.parse(String(it, Charsets.UTF_8)).body().text() }
        name.removeSuffix(".epub") to text
    } else {
        name to String(bytes, Charsets.UTF_8)
    }
}


val Paper = Color(0xFFFBF6EA); val Seal = Color(0xFF1A1712); val Jade = Color(0xFF4A4236)
val Ink = Color(0xFF1A1712); val Sand = Color(0xFFF0E6D0); val MutedInk = Color(0xFF8A7D68)
data class Site(val cn:String,val en:String,val desc:String,val url:String,val group:String)
val Sites = listOf(
 Site("起点中文网","Qidian","玄幻 · 都市 · 仙侠","https://www.qidian.com","Web novels 网络小说"),
 Site("晋江文学城","JJWXC","言情 · 纯爱 · 衍生","https://www.jjwxc.net","Web novels 网络小说"),
 Site("纵横中文网","Zongheng","玄幻 · 历史 · 科幻","https://www.zongheng.com","Web novels 网络小说"),
 Site("17K小说网","17K","都市 · 玄幻 · 免费专区","https://www.17k.com","Web novels 网络小说"),
 Site("番茄小说","Fanqie","免费小说 · 热门榜单","https://fanqienovel.com","Web novels 网络小说"),
 Site("七猫小说","Qimao","免费小说 · 女频男频","https://www.qimao.com","Web novels 网络小说"),
 Site("飞卢小说","Feilu","同人 · 轻小说 · 脑洞","https://b.faloo.com","Web novels 网络小说"),
 Site("潇湘书院","Xiaoxiang","女频 · 言情 · 古代","https://www.xxsy.net","Web novels 网络小说"),
 Site("红袖添香","Hongxiu","言情小说","https://www.hongxiu.com","Web novels 网络小说"),
 Site("磨铁中文网","Motie","都市 · 历史 · 悬疑","https://www.motie.com","Web novels 网络小说"),
 Site("SF轻小说","SFACG","轻小说 · 二次元","https://book.sfacg.com","Web novels 网络小说"),
 Site("豆瓣阅读","Douban Reading","文学 · 非虚构 · 专栏","https://read.douban.com","Books & classics 书籍经典"),
 Site("微信读书","WeRead","出版书 · 有声书","https://weread.qq.com","Books & classics 书籍经典"),
 Site("维基文库","Wikisource","古籍 · 公版书","https://zh.wikisource.org","Books & classics 书籍经典"),
 Site("中国哲学书电子化计划","ctext.org","先秦 · 古籍原文","https://ctext.org/zhs","Books & classics 书籍经典"),
 Site("古诗文网","Gushiwen","诗词 · 文言文 · 译注","https://www.gushiwen.cn","Books & classics 书籍经典"),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { App() }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun App() {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    var dark by remember { mutableStateOf(store.dark) }
    var dictReady by remember { mutableStateOf(false) }
    var books by remember { mutableStateOf(store.books()) }
    var current by remember { mutableStateOf<Book?>(null) }
    var showSaved by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(store.saved()) }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Dict.load(ctx) }; dictReady = true }

    MaterialTheme(colorScheme = if (dark) darkColorScheme(primary=Seal,secondary=Jade,background=Color(0xFF1B1511),surface=Color(0xFF2A211A),onBackground=Color(0xFFF3E9D7),onSurface=Color(0xFFF3E9D7)) else lightColorScheme(primary=Seal,secondary=Jade,background=Paper,surface=Color.White,onBackground=Ink,onSurface=Ink,surfaceVariant=Sand)) {
        Surface(Modifier.fillMaxSize()) {
            when {
                current != null -> Reader(store, current!!, dark, { dark = it; store.dark = it },
                    onBack = { books = store.books(); current = null },
                    onSave = { s -> if (saved.none { it.word == s.word && it.sentence == s.sentence }) { saved = (saved + s).toMutableList(); store.saveWords(saved) } })
                showSaved -> SavedScreen(saved, onBack = { showSaved = false },
                    onDelete = { saved = saved.filter { s -> s != it }.toMutableList(); store.saveWords(saved) })
                else -> Library(books, dictReady, status, dark, { dark = it; store.dark = it },
                    onOpen = { current = it },
                    onDelete = { store.delete(it); books = store.books() },
                    onSaved = { showSaved = true },
                    onAdd = { title, text -> store.addBook(title, text); books = store.books() },
                    onStatus = { status = it })
            }
        }
    }
}


@Composable
fun Library(books: List<Book>, dictReady: Boolean, status: String, dark: Boolean, setDark: (Boolean) -> Unit,
            onOpen: (Book) -> Unit, onDelete: (Book) -> Unit, onSaved: () -> Unit,
            onAdd: (String, String) -> Unit, onStatus: (String) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }; var input by remember { mutableStateOf("") }
    var clipUrl by remember { mutableStateOf("") }
    LaunchedEffect(Unit){ val cm=ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val t=cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim() ?: ""
        if(t.startsWith("http")) clipUrl=t }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { onStatus("Importing…")
            runCatching { readImport(ctx, uri) }.onSuccess { (t, text) -> onAdd(t, text); onStatus("") }
                .onFailure { onStatus("Import failed: ${it.message}") } }
    }
    fun importUrl(url:String){ scope.launch { onStatus("Fetching $url …"); runCatching { fetchUrl(url) }
        .onSuccess { (t,text)-> onAdd(t,text); onStatus("") }.onFailure { onStatus("Fetch failed — open in browser instead: ${it.message}") } } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(Seal), contentAlignment = Alignment.Center){
                    Text("璆", color=Color.White, fontSize=28.sp, fontWeight=FontWeight.Bold, fontFamily=FontFamily.Serif) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Qiu 璆", fontSize=28.sp, fontWeight=FontWeight.Bold, fontFamily=FontFamily.Serif)
                    Text("Qiu · tap a word, read the story", color=MutedInk, fontSize=13.sp)
                }
                OutlinedButton(onClick={setDark(!dark)}, shape=RoundedCornerShape(50)) { Text(if(dark)"☀ Light" else "☾ Dark") }
            }
            if (!dictReady) Text("Loading dictionary 词典加载中…", color=Jade, modifier=Modifier.padding(top=10.dp))
            if (status.isNotEmpty()) Text(status, color=Seal, modifier=Modifier.padding(top=8.dp))
        }
        item {
            Card(shape=RoundedCornerShape(24.dp), colors=CardDefaults.cardColors(containerColor=Color.Transparent)) {
                Box(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF1A1712), Color(0xFF3A332A)))).padding(22.dp)) {
                    Column {
                        Text("读万卷书", color=Color.White, fontSize=30.sp, fontWeight=FontWeight.Bold, fontFamily=FontFamily.Serif)
                        Text("Read Chinese stories with instant help.\nTap 词语 for meaning · long-press for the whole sentence.", color=Color(0xFFF0E6D0), fontSize=14.sp)
                        Spacer(Modifier.height(14.dp))
                        if (books.isNotEmpty()) Button(onClick={onOpen(books.first())}, colors=ButtonDefaults.buttonColors(containerColor=Paper, contentColor=Seal), shape=RoundedCornerShape(50)) {
                            Text("▶ Continue reading · ${books.first().title}", maxLines=1, overflow=TextOverflow.Ellipsis) }
                        else Text("Start below: paste text, import a file, or pick a story site ↓", color=Color.White, fontWeight=FontWeight.SemiBold)
                    }
                }
            }
        }
        item {
            Text("Add a story 添加", fontSize=19.sp, fontWeight=FontWeight.Bold, fontFamily=FontFamily.Serif)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp), modifier=Modifier.fillMaxWidth()) {
                Button(onClick={dialog="paste";title="";input=""}, Modifier.weight(1f).height(56.dp), shape=RoundedCornerShape(16.dp)) { Text("✎ Paste\n粘贴", lineHeight=16.sp) }
                Button(onClick={dialog="url";input=""}, Modifier.weight(1f).height(56.dp), shape=RoundedCornerShape(16.dp), colors=ButtonDefaults.buttonColors(containerColor=Jade)) { Text("🔗 URL\n链接", lineHeight=16.sp) }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp), modifier=Modifier.fillMaxWidth()) {
                OutlinedButton(onClick={importer.launch(arrayOf("text/plain","application/epub+zip","*/*"))}, Modifier.weight(1f).height(56.dp), shape=RoundedCornerShape(16.dp)) { Text("⇪ Import\nTXT / EPUB", lineHeight=16.sp) }
                OutlinedButton(onClick=onSaved, Modifier.weight(1f).height(56.dp), shape=RoundedCornerShape(16.dp)) { Text("★ Saved words\n生词本", lineHeight=16.sp) }
            }
        }
        if(clipUrl.isNotEmpty()) item { Card(shape=RoundedCornerShape(18.dp), colors=CardDefaults.cardColors(containerColor=Sand)) {
            Column(Modifier.padding(16.dp)){ Text("Clipboard link detected", fontWeight=FontWeight.Bold); Text(clipUrl, maxLines=2, fontSize=12.sp, color=MutedInk)
            Row{ Button(onClick={importUrl(clipUrl); clipUrl=""}){Text("Import chapter")}; Spacer(Modifier.width(8.dp)); TextButton(onClick={clipUrl=""}){Text("Dismiss")} } } } }
        item { Text("My library 我的书架 (${books.size})", fontSize=19.sp, fontWeight=FontWeight.Bold, fontFamily=FontFamily.Serif) }
        if (books.isEmpty()) item {
            Card(shape=RoundedCornerShape(20.dp), colors=CardDefaults.cardColors(containerColor=Sand)) {
                Text("书架还是空的 — No books yet.\nPaste Chinese text, import TXT/EPUB, or open a story site below, copy a chapter URL, then use URL import.", Modifier.padding(18.dp), color=Ink)
            }
        }
        items(books, key={it.id}) { b ->
            Card(shape=RoundedCornerShape(20.dp), modifier=Modifier.fillMaxWidth().clickable{onOpen(b)},
                colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface), elevation=CardDefaults.cardElevation(2.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(Jade), contentAlignment=Alignment.Center){
                        Text(b.title.take(1).ifBlank{"书"}, color=Color.White, fontSize=22.sp, fontFamily=FontFamily.Serif) }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(b.title, fontSize=18.sp, fontWeight=FontWeight.SemiBold, maxLines=2, overflow=TextOverflow.Ellipsis)
                        Text("Continue at paragraph ${b.pos+1} · 继续阅读", color=MutedInk, fontSize=12.sp)
                    }
                    TextButton(onClick={onDelete(b)}) { Text("Delete", color=Seal) }
                }
            }
        }
        item {
            Text("Discover stories 发现故事", fontSize=19.sp, fontWeight=FontWeight.Bold, fontFamily=FontFamily.Serif)
            Text("Tap a site to open it in your browser. Find a chapter, copy its link, then URL-import it here for tap-to-translate reading. “Import” tries fetching the page directly.", color=MutedInk, fontSize=13.sp)
        }
        Sites.groupBy{it.group}.forEach { (group, sites) ->
            item { Text(group, color=Seal, fontWeight=FontWeight.Bold, fontSize=15.sp) }
            items(sites.chunked(2)) { pair ->
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp), modifier=Modifier.fillMaxWidth()) {
                    pair.forEach { site ->
                        Card(shape=RoundedCornerShape(18.dp), modifier=Modifier.weight(1f).clickable{
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(site.url))) },
                            colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface), elevation=CardDefaults.cardElevation(2.dp)) {
                            Column(Modifier.padding(14.dp)) {
                                Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Seal), contentAlignment=Alignment.Center){
                                    Text(site.cn.take(1), color=Color.White, fontWeight=FontWeight.Bold, fontFamily=FontFamily.Serif) }
                                Spacer(Modifier.height(8.dp))
                                Text(site.cn, fontWeight=FontWeight.Bold, fontSize=16.sp, maxLines=1, overflow=TextOverflow.Ellipsis)
                                Text(site.en, color=Jade, fontSize=12.sp, fontWeight=FontWeight.SemiBold)
                                Text(site.desc, color=MutedInk, fontSize=12.sp, minLines=2)
                                TextButton(onClick={importUrl(site.url)}, contentPadding=PaddingValues(0.dp)) { Text("⇩ Import page", fontSize=12.sp) }
                            }
                        }
                    }
                    if (pair.size==1) Spacer(Modifier.weight(1f))
                }
            }
        }
        item { Text("Tap a word for its definition. Double-tap or long-press for full sentence translation.", color=MutedInk, fontSize=12.sp) }
    }
    if (dialog.isNotEmpty()) {
        AlertDialog(onDismissRequest = { dialog = "" },
            title = { Text(if (dialog == "paste") "Paste text 粘贴" else "Open URL 链接") },
            text = { Column {
                if (dialog == "paste") OutlinedTextField(title, { title = it }, label = { Text("Title") })
                OutlinedTextField(input, { input = it }, label = { Text(if (dialog == "paste") "Chinese text" else "Chapter https://…") },
                    modifier = Modifier.height(if (dialog == "paste") 220.dp else 60.dp))
            } },
            confirmButton = { Button(onClick = {
                if (dialog == "paste") { if (input.isNotBlank()) onAdd(title, input) } else importUrl(input.trim())
                dialog = ""
            }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } })
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun Reader(store: Store, book: Book, dark: Boolean, setDark: (Boolean) -> Unit, onBack: () -> Unit, onSave: (Saved) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val paragraphs = remember { store.text(book).split(Regex("\n\\s*\n|\n")).map { it.trim() }.filter { it.isNotEmpty() } }
    var pinyin by remember { mutableStateOf(store.pinyin) }
    var font by remember { mutableStateOf(store.font) }
    var popup by remember { mutableStateOf<Entry?>(null) }
    var popupSentence by remember { mutableStateOf("") }
    var sentence by remember { mutableStateOf<Pair<String, String>?>(null) } // zh, en/status
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = book.pos.coerceIn(0, maxOf(0, paragraphs.size - 1)))
    val tts = remember { TextToSpeech(ctx) { } }
    DisposableEffect(Unit) { onDispose { tts.stop(); tts.shutdown() } }
    fun speak(s: String) { tts.language = Locale.CHINA; tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "u") }
    fun translateSentence(s: String) {
        sentence = s to "Translating (first use downloads the on-device model)…"
        val options = TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.CHINESE)
            .setTargetLanguage(TranslateLanguage.ENGLISH).build()
        val translator = Translation.getClient(options)
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener { translator.translate(s)
                .addOnSuccessListener { sentence = s to it }
                .addOnFailureListener { sentence = s to "Translation failed: ${it.message}" } }
            .addOnFailureListener { sentence = s to "Model download failed (needs internet once): ${it.message}" }
    }
    LaunchedEffect(listState.firstVisibleItemIndex) {
        book.pos = listState.firstVisibleItemIndex
        val all = store.books(); all.firstOrNull { it.id == book.id }?.pos = book.pos; store.saveBooks(all)
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Library") }
            Text(book.title, maxLines = 1, modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
            TextButton(onClick = { pinyin = !pinyin; store.pinyin = pinyin }) { Text(if (pinyin) "Pinyin on" else "Pinyin") }
            TextButton(onClick = { setDark(!dark) }) { Text(if (dark) "Light" else "Dark") }
        }
        Text("Progress ${if(paragraphs.isEmpty())0 else (book.pos+1)*100/paragraphs.size}% · ¶${book.pos+1}/${paragraphs.size} · taps ${store.taps} · auto-saved", fontSize=12.sp, color=MutedInk, modifier=Modifier.padding(horizontal=20.dp))
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("A", fontSize = 12.sp)
            Slider(font, { font = it; store.font = it }, valueRange = 14f..32f, modifier = Modifier.weight(1f))
            Text("A", fontSize = 22.sp)
            TextButton(onClick = { scope.launch { listState.animateScrollToItem(book.pos.coerceIn(0, maxOf(0, paragraphs.size - 1))) } }) { Text("Bookmark ¶${book.pos + 1}") }
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            itemsIndexed(paragraphs, key = { idx, _ -> idx }) { idx, para ->
                // Segment once per paragraph, cached by remember; single Text node (not FlowRow of Columns)
                val tokens = remember(para) { if (Dict.ready) Dict.segment(para) else listOf(para) }
                val starts = remember(tokens) { var acc=0; tokens.map { val st=acc; acc+=it.length; st } }
                var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                fun tokenAt(offset:Int): String? {
                    var lo=0; var hi=tokens.size-1
                    while(lo<=hi){ val mid=(lo+hi)/2; val st=starts[mid]; val en=st+tokens[mid].length
                        if(offset<st) hi=mid-1 else if(offset>=en) lo=mid+1 else return tokens[mid] }
                    return null
                }
                Column(Modifier.padding(vertical = 10.dp)) {
                    Text(remember(para,tokens){ buildAnnotatedString{ append(para); var acc=0; tokens.forEach{t-> if(Dict.map[t]!=null && t.length>1) addStyle(SpanStyle(textDecoration=TextDecoration.Underline, color=Ink), acc, acc+t.length); acc+=t.length } } }, fontSize = font.sp, lineHeight = (font*1.55f).sp, fontFamily = FontFamily.Serif,
                        onTextLayout = { layout = it },
                        modifier = Modifier.fillMaxWidth().pointerInput(para, tokens) {
                            detectTapGestures(
                                onTap = { pos -> val off = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                                    val tok = tokenAt(off) ?: return@detectTapGestures
                                    store.taps++; Dict.map[tok]?.let { popup = it; popupSentence = sentenceAt(para, tok) } },
                                onDoubleTap = { pos -> val off = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                                    tokenAt(off)?.let { translateSentence(sentenceAt(para, it)) } },
                                onLongPress = { pos -> val off = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                                    tokenAt(off)?.let { translateSentence(sentenceAt(para, it)) } }
                            )
                        })
                    if (pinyin) {
                        val py = remember(para) { tokens.joinToString(" ") { t -> Dict.map[t]?.let{ pinyinMarks(it.pinyin) } ?: t } }
                        Text(py, fontSize = (font*0.62f).sp, lineHeight=(font*0.95f).sp, color = MutedInk, modifier=Modifier.padding(top=4.dp))
                    }
                    Row {
                        TextButton(onClick = { speak(para) }, contentPadding=PaddingValues(0.dp)) { Text("🔊 Listen ¶${idx+1}", fontSize=12.sp) }
                        Spacer(Modifier.width(16.dp))
                        TextButton(onClick = { translateSentence(para.take(400)) }, contentPadding=PaddingValues(0.dp)) { Text("Translate paragraph", fontSize=12.sp) }
                    }
                }
            }
        }
    }
    popup?.let { e ->
        AlertDialog(onDismissRequest = { popup = null },
            title = { Text("${e.simp}  ${pinyinMarks(e.pinyin)}", fontSize = 24.sp) },
            text = { Column {
                if (e.trad != e.simp) Text("Traditional: ${e.trad}")
                Text(e.defs.replace("/", "; "))
                Spacer(Modifier.height(8.dp)); Text(popupSentence, fontSize = 13.sp)
            } },
            confirmButton = { Row {
                TextButton(onClick = { speak(e.simp) }) { Text("🔊") }
                Button(onClick = { onSave(Saved(e.simp, pinyinMarks(e.pinyin), e.defs.replace("/", "; "), popupSentence)); popup = null }) { Text("Save word") }
            } },
            dismissButton = { TextButton(onClick = { popup = null }) { Text("Close") } })
    }
    sentence?.let { (zh, en) ->
        AlertDialog(onDismissRequest = { sentence = null }, title = { Text("Sentence") },
            text = { Column { Text(zh); Spacer(Modifier.height(8.dp)); Text(en, fontWeight = FontWeight.Bold) } },
            confirmButton = { Row {
                TextButton(onClick = { speak(zh) }) { Text("🔊") }
                Button(onClick = { sentence = null }) { Text("Close") }
            } })
    }
}

@Composable
fun SavedScreen(saved: List<Saved>, onBack: () -> Unit, onDelete: (Saved) -> Unit) {
    val ctx = LocalContext.current
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            val csv = buildString {
                appendLine("#separator:Comma"); appendLine("#html:false")
                appendLine("Word,Pinyin,Definition,Sentence")
                saved.forEach { appendLine(listOf(it.word, it.pinyin, it.defs, it.sentence)
                    .joinToString(",") { v -> "\"" + v.replace("\"", "\"\"") + "\"" }) }
            }
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(csv.toByteArray()) }
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row { TextButton(onClick = onBack) { Text("← Library") }
            Text("Saved words (${saved.size})", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Button(onClick = { exporter.launch("saved-words.csv") }, enabled = saved.isNotEmpty()) { Text("Export CSV") } }
        Text("CSV imports into Anki (File → Import). Fields: Word, Pinyin, Definition, Sentence.", fontSize = 12.sp)
        LazyColumn {
            items(saved) { s ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("${s.word}  ${s.pinyin}", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(s.defs); Text(s.sentence, fontSize = 12.sp)
                    }
                    TextButton(onClick = { onDelete(s) }) { Text("✕") }
                }
                HorizontalDivider()
            }
        }
    }
}
