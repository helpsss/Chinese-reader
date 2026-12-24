package com.eoghan.chinesereader

import android.content.Context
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
import androidx.compose.ui.Modifier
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
        GZIPInputStream(ctx.assets.open("cedict.tsv.gz")).bufferedReader(Charsets.UTF_8).forEachLine { line ->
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
                val max = minOf(maxLen, text.length - i, 8)
                for (len in max downTo 1) {
                    val s = text.substring(i, i + len)
                    if (map.containsKey(s)) { found = s; break }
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

fun pinyinMarks(numbered: String): String {
    val tones = mapOf('a' to "āáǎàa", 'e' to "ēéěèe", 'i' to "īíǐìi", 'o' to "ōóǒòo", 'u' to "ūúǔùu", 'ü' to "ǖǘǚǜü")
    return numbered.split(' ').joinToString(" ") { syl ->
        val m = Regex("""^([a-zA-Z:]+)([1-5])$""").matchEntire(syl) ?: return@joinToString syl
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

    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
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
    var dialog by remember { mutableStateOf("") } // paste | url
    var title by remember { mutableStateOf("") }; var input by remember { mutableStateOf("") }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            onStatus("Importing…")
            runCatching { readImport(ctx, uri) }.onSuccess { (t, text) -> onAdd(t, text); onStatus("") }
                .onFailure { onStatus("Import failed: ${it.message}") }
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row { Text("Chinese Reader", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { setDark(!dark) }) { Text(if (dark) "Light" else "Dark") } }
        if (!dictReady) Text("Loading dictionary…")
        if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.primary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { dialog = "paste"; title = ""; input = "" }) { Text("Paste") }
            Button(onClick = { dialog = "url"; input = "" }) { Text("URL") }
            Button(onClick = { importer.launch(arrayOf("text/plain", "application/epub+zip", "*/*")) }) { Text("Import") }
            OutlinedButton(onClick = onSaved) { Text("Saved") }
        }
        Spacer(Modifier.height(12.dp))
        if (books.isEmpty()) Text("No books yet. Paste Chinese text, open a URL, or import a TXT/EPUB.\n\nTap a word for its definition. Double-tap or long-press for the full sentence translation.")
        LazyColumn {
            items(books) { b ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(b) }.padding(vertical = 12.dp)) {
                    Column(Modifier.weight(1f)) { Text(b.title, fontSize = 18.sp); Text("Paragraph ${b.pos + 1}", fontSize = 12.sp) }
                    TextButton(onClick = { onDelete(b) }) { Text("Delete") }
                }
                HorizontalDivider()
            }
        }
    }
    if (dialog.isNotEmpty()) {
        AlertDialog(onDismissRequest = { dialog = "" },
            title = { Text(if (dialog == "paste") "Paste text" else "Open URL") },
            text = { Column {
                if (dialog == "paste") OutlinedTextField(title, { title = it }, label = { Text("Title") })
                OutlinedTextField(input, { input = it }, label = { Text(if (dialog == "paste") "Chinese text" else "https://…") },
                    modifier = Modifier.height(if (dialog == "paste") 220.dp else 60.dp))
            } },
            confirmButton = { Button(onClick = {
                if (dialog == "paste") { if (input.isNotBlank()) onAdd(title, input) }
                else scope.launch { onStatus("Fetching…"); runCatching { fetchUrl(input.trim()) }
                    .onSuccess { (t, text) -> onAdd(t, text); onStatus("") }
                    .onFailure { onStatus("Fetch failed: ${it.message}") } }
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
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("A", fontSize = 12.sp)
            Slider(font, { font = it; store.font = it }, valueRange = 14f..32f, modifier = Modifier.weight(1f))
            Text("A", fontSize = 22.sp)
            TextButton(onClick = { scope.launch { listState.animateScrollToItem(book.pos.coerceIn(0, maxOf(0, paragraphs.size - 1))) } }) { Text("Bookmark ¶${book.pos + 1}") }
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            itemsIndexed(paragraphs) { idx, para ->
                val tokens = remember(para) { Dict.segment(para) }
                FlowRow(Modifier.padding(vertical = 8.dp)) {
                    tokens.forEach { token ->
                        val entry = Dict.map[token]
                        Column(Modifier.combinedClickable(
                            onClick = { if (entry != null) { popup = entry; popupSentence = sentenceAt(para, token) } },
                            onDoubleClick = { translateSentence(sentenceAt(para, token)) },
                            onLongClick = { translateSentence(sentenceAt(para, token)) }
                        ).padding(horizontal = 1.dp)) {
                            if (pinyin && entry != null) Text(pinyinMarks(entry.pinyin), fontSize = (font * 0.45f).sp,
                                color = MaterialTheme.colorScheme.primary)
                            Text(token, fontSize = font.sp, lineHeight = (font * 1.35f).sp)
                        }
                    }
                }
                TextButton(onClick = { speak(para) }) { Text("🔊 Paragraph ${idx + 1}") }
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
