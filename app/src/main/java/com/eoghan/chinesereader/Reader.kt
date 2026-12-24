package com.eoghan.chinesereader

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Reader(
    store: Store, book: Book, dark: Boolean, setDark: (Boolean) -> Unit,
    onBack: () -> Unit, onSave: (Saved) -> Unit, onNextChapter: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val rawText = remember(book.id) { store.text(book) }
    val paragraphs = remember(rawText) { rawText.split(Regex("\\n+")).map { it.trim() }.filter { it.isNotEmpty() } }
    var font by remember { mutableStateOf(store.font) }
    var showStyle by remember { mutableStateOf(false) }
    var pinyinOn by remember { mutableStateOf(store.pinyin) }
    var dictReady by remember { mutableStateOf(false) }
    val pinyinCache = remember { mutableStateMapOf<Int, String>() }
    val listState = rememberLazyListState()

    var sheetOpen by remember { mutableStateOf(false) }
    var selText by remember { mutableStateOf("") }
    var selPinyin by remember { mutableStateOf("") }
    var selTrad by remember { mutableStateOf("") }
    var selDefs by remember { mutableStateOf("") }
    var selSentence by remember { mutableStateOf("") }
    var selTranslation by remember { mutableStateOf<String?>(null) }
    var selTranslating by remember { mutableStateOf(false) }
    val translator = remember {
        Translation.getClient(TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.CHINESE).setTargetLanguage(TranslateLanguage.ENGLISH).build())
    }
    val tts = remember {
        var t: TextToSpeech? = null
        TextToSpeech(ctx) { status -> if (status == TextToSpeech.SUCCESS) t?.language = Locale.SIMPLIFIED_CHINESE }
        t
    }
    DisposableEffect(Unit) { onDispose { tts?.stop(); tts?.shutdown(); translator.close() } }

    LaunchedEffect(Unit) {
        if (dictReady) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            try { Dict.load(ctx) } catch (e: Exception) { Log.e("Reader", "dict load fail", e) }
        }
        dictReady = true
    }

    LaunchedEffect(book.id) {
        if (book.pos > 0) listState.scrollToItem(book.pos.coerceAtMost(paragraphs.size))
    }

    LaunchedEffect(listState.firstVisibleItemIndex, paragraphs.size) {
        val idx = listState.firstVisibleItemIndex
        if (idx != book.pos) {
            book.pos = idx
            val list = store.books().toMutableList()
            val i = list.indexOfFirst { it.id == book.id }
            if (i >= 0) { list[i] = book; store.saveBooks(list) }
        }
    }

    BackHandler { onBack() }

    fun lookup(text: String, sentence: String) {
        selText = text
        val e = Dict.map[text]
        selPinyin = e?.let { pinyinMarks(it.pinyin) } ?: ""
        selTrad = e?.trad ?: ""
        selDefs = e?.defs ?: ""
        selSentence = sentence
        selTranslation = null
        sheetOpen = true
        store.taps = store.taps + 1
    }

    fun translateSentence(sentence: String) {
        selSentence = sentence
        selTranslation = null
        selTranslating = true
        scope.launch {
            try {
                val task = translator.translate(sentence)
                val res = withContext(Dispatchers.IO) { Tasks.await(task) }
                selTranslation = res
            } catch (e: Exception) { selTranslation = "…" }
            selTranslating = false
        }
    }

    fun computeSpans(para: String): List<Pair<Int, Int>> {
        val tokens = Dict.segment(para)
        val result = ArrayList<Pair<Int, Int>>(tokens.size)
        var pos = 0
        for (t in tokens) {
            val len = t.length
            if (len > 0) {
                result.add(Pair(pos, pos + len))
                pos += len
            }
        }
        return result
    }

    fun sentenceFor(text: String, para: String, offset: Int): String {
        val boundaries = charArrayOf('。', '！', '？', '.', '!', '?', '\n')
        var start = offset
        while (start > 0 && para[start - 1] !in boundaries) start--
        var end = offset + text.length
        while (end < para.length && para[end] !in boundaries) end++
        if (end < para.length && para[end] != '\n') end++
        return para.substring(start, end).trim()
    }

    Column(Modifier.fillMaxSize().background(colors.background)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(8.dp)) {
                Text("←", color = colors.onSurface, fontSize = 20.sp)
            }
            Text(
                book.title, color = colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { showStyle = !showStyle }, contentPadding = PaddingValues(8.dp)) {
                Text("Aa", color = colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }
        }
        val progress = if (paragraphs.isEmpty()) 0f else (listState.firstVisibleItemIndex.toFloat() / paragraphs.size).coerceIn(0f, 1f)
        Box(Modifier.fillMaxWidth().height(2.dp).background(colors.surfaceVariant)) {
            Box(Modifier.fillMaxWidth(progress).height(2.dp).background(colors.primary))
        }
        if (showStyle) {
            Surface(color = colors.surface, tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Pinyin", color = colors.onSurface, modifier = Modifier.weight(1f))
                        Switch(checked = pinyinOn, onCheckedChange = { pinyinOn = it; store.pinyin = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Dark", color = colors.onSurface, modifier = Modifier.weight(1f))
                        Switch(checked = dark, onCheckedChange = { setDark(it) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Font", color = colors.onSurface, modifier = Modifier.padding(end = 12.dp))
                        Slider(
                            value = font, onValueChange = { font = it; store.font = it },
                            valueRange = 14f..28f, modifier = Modifier.weight(1f)
                        )
                        Text("${font.toInt()}", color = colors.onSurfaceVariant, fontSize = 13.sp)
                    }
                }
            }
        }
        if (paragraphs.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No content", color = colors.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().weight(1f),
                contentPadding = PaddingValues(24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                items(count = paragraphs.size) { idx ->
                    val para = paragraphs[idx]
                    val spans = remember(para, dictReady) {
                        if (!dictReady) emptyList() else computeSpans(para)
                    }
                    val annotated = remember(para, spans, pinyinOn, dictReady) {
                        buildAnnotatedString {
                            append(para)
                            if (dictReady) {
                                spans.forEach { span ->
                                    if (span.second - span.first >= 2)
                                        addStyle(SpanStyle(textDecoration = TextDecoration.Underline), span.first, span.second)
                                }
                            }
                        }
                    }
                    var layout: TextLayoutResult? by remember { mutableStateOf(null) }
                    Column {
                        Text(
                            text = annotated,
                            color = colors.onSurface,
                            fontSize = font.sp,
                            fontFamily = FontFamily.Serif,
                            lineHeight = (font * 1.7f).sp,
                            modifier = Modifier.fillMaxWidth().pointerInput(para, spans) {
                                detectTapGestures(
                                    onTap = { offset ->
                                        val l = layout
                                        if (l != null && spans.isNotEmpty()) {
                                            val o = l.getOffsetForPosition(offset)
                                            val hit = spans.firstOrNull { o >= it.first && o < it.second }
                                            if (hit != null) {
                                                val word = para.substring(hit.first, hit.second)
                                                lookup(word, sentenceFor(word, para, hit.first))
                                            }
                                        }
                                    },
                                    onDoubleTap = { translateSentence(para) },
                                    onLongPress = { translateSentence(para) }
                                )
                            },
                            onTextLayout = { layout = it }
                        )
                        if (pinyinOn && dictReady && spans.isNotEmpty()) {
                            val py = pinyinCache.getOrPut(idx) {
                                val sb = StringBuilder()
                                var last = 0
                                spans.forEach { span ->
                                    val s = span.first
                                    val e = span.second
                                    if (s > last) sb.append(para.substring(last, s)).append(" ")
                                    val w = para.substring(s, e)
                                    val entry = Dict.map[w]
                                    val pyVal = entry?.let { pinyinMarks(it.pinyin) } ?: w
                                    sb.append(pyVal).append(" ")
                                    last = e
                                }
                                if (last < para.length) sb.append(para.substring(last))
                                sb.toString().trim()
                            }
                            Text(
                                py, color = colors.onSurfaceVariant, fontSize = (font * 0.62f).sp,
                                fontFamily = FontFamily.Serif, modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }
        }
        Surface(color = colors.surface, tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val pct = if (paragraphs.isEmpty()) 0 else ((listState.firstVisibleItemIndex * 100) / paragraphs.size).coerceIn(0, 100)
                Text("$pct%", color = colors.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.width(44.dp))
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val curPara = paragraphs.getOrNull(listState.firstVisibleItemIndex) ?: ""
                    TextButton(onClick = {
                        if (curPara.isNotEmpty()) {
                            tts?.speak(curPara.take(500), TextToSpeech.QUEUE_FLUSH, null, "p${listState.firstVisibleItemIndex}")
                        }
                    }, contentPadding = PaddingValues(6.dp)) { Text("🔊", fontSize = 16.sp) }
                    TextButton(onClick = { if (curPara.isNotEmpty()) translateSentence(curPara) }, contentPadding = PaddingValues(6.dp)) {
                        Text("译", color = colors.onSurface, fontSize = 15.sp)
                    }
                }
                if (book.next.isNotBlank()) {
                    TextButton(onClick = onNextChapter, contentPadding = PaddingValues(8.dp)) {
                        Text("下一章", color = colors.primary, fontSize = 14.sp)
                    }
                }
            }
        }
    }

    if (sheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { sheetOpen = false },
            containerColor = colors.surface,
            contentColor = colors.onSurface,
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(Modifier.fillMaxWidth().padding(20.dp).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(selText, fontSize = 26.sp, fontWeight = FontWeight.Medium, color = colors.onSurface,
                        fontFamily = FontFamily.Serif)
                    Spacer(Modifier.width(12.dp))
                    if (selTrad.isNotEmpty() && selTrad != selText)
                        Text(selTrad, fontSize = 18.sp, color = colors.onSurfaceVariant, fontFamily = FontFamily.Serif)
                }
                if (selPinyin.isNotEmpty()) {
                    Text(selPinyin, fontSize = 15.sp, color = colors.primary, modifier = Modifier.padding(top = 4.dp))
                }
                if (selDefs.isNotEmpty()) {
                    Text(selDefs, fontSize = 15.sp, color = colors.onSurface, modifier = Modifier.padding(top = 10.dp))
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = {
                        tts?.speak(selText, TextToSpeech.QUEUE_FLUSH, null, "word")
                    }) { Text("🔊") }
                    FilledTonalButton(onClick = {
                        scope.launch {
                            val saved = Saved(selText, selPinyin, selDefs, selSentence)
                            onSave(saved)
                            withContext(Dispatchers.IO) {
                                val list = store.saved().toMutableList()
                                list.add(saved)
                                store.saveWords(list)
                            }
                            Toast.makeText(ctx, "Saved", Toast.LENGTH_SHORT).show()
                            sheetOpen = false
                        }
                    }) { Text("★ Save") }
                    FilledTonalButton(onClick = {
                        selTranslating = true; selTranslation = null
                        scope.launch {
                            try {
                                val task = translator.translate(selSentence)
                                val res = withContext(Dispatchers.IO) { Tasks.await(task) }
                                selTranslation = res
                            } catch (e: Exception) { selTranslation = "…" }
                            selTranslating = false
                        }
                    }, enabled = !selTranslating) { Text("译 Sentence") }
                }
                if (selSentence.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Text("Context", fontSize = 12.sp, color = colors.onSurfaceVariant, fontWeight = FontWeight.Medium)
                    Text(selSentence, fontSize = 14.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                        fontFamily = FontFamily.Serif)
                }
                if (selTranslating) {
                    Spacer(Modifier.height(10.dp))
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else if (selTranslation != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(selTranslation!!, fontSize = 15.sp, color = colors.onSurface)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
fun SavedScreen(saved: List<Saved>, onBack: () -> Unit, onDelete: (Saved) -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var list by remember { mutableStateOf(saved) }
    LaunchedEffect(saved) { list = saved }

    BackHandler { onBack() }

    Column(Modifier.fillMaxSize().background(colors.background)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(8.dp)) {
                Text("←", color = colors.onSurface, fontSize = 20.sp)
            }
            Text("Saved", color = colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f))
            TextButton(onClick = {
                val sb = StringBuilder()
                sb.append("\"word\",\"pinyin\",\"defs\",\"sentence\"\n")
                list.forEach { s ->
                    sb.append("\"${s.word.replace("\"", "\"\"")}\",")
                    sb.append("\"${s.pinyin.replace("\"", "\"\"")}\",")
                    sb.append("\"${s.defs.replace("\"", "\"\"")}\",")
                    sb.append("\"${s.sentence.replace("\"", "\"\"")}\"\n")
                }
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/csv"
                    putExtra(Intent.EXTRA_TEXT, sb.toString())
                }
                ctx.startActivity(Intent.createChooser(share, "Export CSV"))
            }, contentPadding = PaddingValues(8.dp)) {
                Text("Export", color = colors.primary, fontSize = 14.sp)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.surfaceVariant))
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No saved words", color = colors.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(list.size) { idx ->
                    val s = list[idx]
                    Surface(
                        color = colors.surface, shape = RoundedCornerShape(10.dp), tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(s.word, fontSize = 18.sp, color = colors.onSurface,
                                        fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium)
                                    if (s.pinyin.isNotEmpty()) {
                                        Spacer(Modifier.width(8.dp))
                                        Text(s.pinyin, fontSize = 13.sp, color = colors.primary)
                                    }
                                }
                                if (s.defs.isNotEmpty()) {
                                    Text(s.defs, fontSize = 13.sp, color = colors.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 4.dp))
                                }
                                if (s.sentence.isNotEmpty()) {
                                    Text(s.sentence, fontSize = 12.sp, color = colors.onSurfaceVariant,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 4.dp), fontFamily = FontFamily.Serif)
                                }
                            }
                            TextButton(onClick = {
                                list = list.toMutableList().also { it.removeAt(idx) }
                                onDelete(s)
                            }, contentPadding = PaddingValues(4.dp)) {
                                Text("✕", color = colors.onSurfaceVariant, fontSize = 16.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
