package com.eoghan.chinesereader

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch

val CreamBg = Color(0xFFFBF6EA); val CreamInk = Color(0xFF1A1712)
val DarkBg = Color(0xFF14100C); val DarkSurface = Color(0xFF221B15)
val DarkText = Color(0xFFF3E9D7); val DarkMuted = Color(0xFFB8A88F)

@Composable fun QiuTheme(dark: Boolean, content: @Composable () -> Unit) {
    val scheme = if (dark) darkColorScheme(
        primary = Color(0xFFC9A87C), onPrimary = DarkBg,
        background = DarkBg, onBackground = DarkText,
        surface = DarkSurface, onSurface = DarkText,
        surfaceVariant = Color(0xFF2E251C), onSurfaceVariant = DarkMuted,
        inverseSurface = Color(0xFFE8D9BE), inverseOnSurface = DarkBg,
        outline = Color(0xFF4A3D2E), error = Color(0xFFCF6679)
    ) else lightColorScheme(
        primary = Color(0xFF8B6B3D), onPrimary = CreamBg,
        background = CreamBg, onBackground = CreamInk,
        surface = Color(0xFFF3EBD8), onSurface = CreamInk,
        surfaceVariant = Color(0xFFEDE3CE), onSurfaceVariant = Color(0xFF6B5D48),
        inverseSurface = CreamInk, inverseOnSurface = CreamBg,
        outline = Color(0xFFC9BBA3), error = Color(0xFFB3261E)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable fun Library(
    books: List<Book>, dictReady: Boolean, status: String, dark: Boolean, setDark: (Boolean) -> Unit,
    onOpen: (Book) -> Unit, onDelete: (Book) -> Unit, onSaved: () -> Unit,
    onAdd: (title: String, text: String, url: String, next: String, prev: String) -> Unit,
    onStatus: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var showPaste by remember { mutableStateOf(false) }
    var showUrl by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }
    var urlText by remember { mutableStateOf("") }
    var confirmDel by remember { mutableStateOf<Book?>(null) }
    var busy by remember { mutableStateOf(false) }
    var clipUrl by remember { mutableStateOf("") }

    val openDoc = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (busy) return@rememberLauncherForActivityResult
        busy = true; onStatus("读取中…")
        scope.launch {
            runCatching { readImport(ctx, uri) }.onSuccess { imp ->
                if (imp.second.isBlank()) {
                    onStatus("导入失败：文件为空")
                } else {
                    val title = imp.first.ifBlank {
                        imp.second.trim().lineSequence().firstOrNull()?.take(20)?.ifBlank { "本地导入" } ?: "本地导入"
                    }
                    onAdd(title, imp.second, "", "", "")
                    onStatus("已导入：$title")
                }
            }.onFailure { onStatus("导入失败：${it.message ?: "无法读取文件"}") }
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val t = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim().orEmpty()
        if (t.startsWith("http://") || t.startsWith("https://")) clipUrl = t
    }

    fun doImportUrl(u: String) {
        if (u.isBlank() || busy) return
        busy = true; onStatus("导入中…")
        scope.launch {
            runCatching { fetchChapter(u) }.onSuccess { ch ->
                onAdd(
                    if (ch.bookTitle.isBlank()) ch.chapterTitle else "${ch.bookTitle} - ${ch.chapterTitle}",
                    ch.text, u, ch.next, ch.prev
                )
                onStatus("已导入：${ch.chapterTitle}")
                clipUrl = ""
                showUrl = false
            }.onFailure { onStatus("导入失败：${it.message ?: "网络错误"}") }
            busy = false
        }
    }

    Scaffold(topBar = {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("璆", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(6.dp))
            Text("Qiu", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (!dictReady) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            TextButton(onClick = { setDark(!dark) }) { Text(if (dark) "☀" else "☾", fontSize = 16.sp) }
        }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (clipUrl.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth()
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            clipUrl, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontSize = 12.sp, modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { doImportUrl(clipUrl) }, enabled = !busy) { Text("导入", fontSize = 12.sp) }
                        TextButton(onClick = { clipUrl = "" }) { Text("✕", fontSize = 12.sp) }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Chip("书架/书签", tab == 0) { tab = 0 }
                Chip("发现", tab == 1) { tab = 1 }
                Chip("粘贴", false) { showPaste = true }
                Chip("URL", false) { showUrl = true }
                Chip("本地导入", false) {
                    if (!busy) {
                        openDoc.launch(arrayOf("text/plain", "application/epub+zip", "*/*"))
                    }
                }
                Chip("生词本", false) { onSaved() }
            }
            if (status.isNotBlank()) {
                Text(
                    status, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                )
            }
            if (tab == 0) {
                LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 20.dp)
                ) {
                    if (books.isNotEmpty()) {
                        item {
                            Text(
                                "继续阅读", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        val last = books.first()
                        item(key = "cont") {
                            Surface(
                                color = MaterialTheme.colorScheme.inverseSurface,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().clickable { onOpen(last) }
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(
                                        last.title, color = MaterialTheme.colorScheme.inverseOnSurface,
                                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "进度 ${last.pos}",
                                        color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.7f),
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                    if (books.isNotEmpty()) {
                        item {
                            Text(
                                "书架", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                    items(books, key = { it.id }) { b ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().clickable { onOpen(b) }
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        b.title, fontWeight = FontWeight.Medium, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (b.url.isNotBlank()) {
                                        Text(
                                            b.url, fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                TextButton(onClick = { confirmDel = b }) {
                                    Text("删", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    if (books.isEmpty()) {
                        item {
                            Column(
                                Modifier.fillMaxWidth().padding(top = 80.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("书架空空如也", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    "粘贴文字或导入 URL 开始阅读", fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            } else {
                var group by remember { mutableStateOf("全部") }
                val groups = remember { Sites.map { it.group }.distinct() }
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Chip("全部", group == "全部") { group = "全部" }
                        groups.forEach { g -> Chip(g, group == g) { group = g } }
                    }
                    val list = Sites.filter { group == "全部" || it.group == group }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 20.dp)
                    ) {
                        items(list, key = { it.cn }) { s ->
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Column(Modifier.padding(10.dp).clickable {
                                    val i = Intent(Intent.ACTION_VIEW, Uri.parse(s.url))
                                    runCatching { ctx.startActivity(i) }
                                }) {
                                    Text(s.cn, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                    Text(s.en, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(
                                        s.desc, fontSize = 11.sp, maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                    TextButton(
                                        onClick = { doImportUrl(s.url) },
                                        enabled = !busy,
                                        contentPadding = PaddingValues(0.dp)
                                    ) { Text("导入", fontSize = 11.sp) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPaste) Dialog(onDismissRequest = { showPaste = false }) {
        Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(16.dp).width(320.dp)) {
                Text("粘贴文字", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    pasteText, { pasteText = it },
                    Modifier.fillMaxWidth().height(160.dp),
                    placeholder = { Text("粘贴中文内容…") }
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { showPaste = false }) { Text("取消") }
                    TextButton(onClick = {
                        if (pasteText.isNotBlank()) {
                            val t = pasteText.trim().lineSequence().firstOrNull()?.take(20)?.ifBlank { "粘贴文章" } ?: "粘贴文章"
                            onAdd(t, pasteText.trim(), "", "", "")
                            pasteText = ""
                            showPaste = false
                            onStatus("已添加")
                        }
                    }) { Text("添加") }
                }
            }
        }
    }

    if (showUrl) Dialog(onDismissRequest = { showUrl = false }) {
        Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.padding(16.dp).width(300.dp)) {
                Text("导入 URL", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    urlText, { urlText = it },
                    Modifier.fillMaxWidth(),
                    placeholder = { Text("https://…") },
                    singleLine = true
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { showUrl = false }) { Text("取消") }
                    TextButton(onClick = { doImportUrl(urlText.trim()) }, enabled = !busy) { Text("导入") }
                }
            }
        }
    }

    confirmDel?.let { b ->
        Dialog(onDismissRequest = { confirmDel = null }) {
            Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.padding(16.dp).width(260.dp)) {
                    Text("删除书籍", fontWeight = FontWeight.SemiBold)
                    Text(
                        "确定删除《${b.title}》？", fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { confirmDel = null }) { Text("取消") }
                        TextButton(onClick = { onDelete(b); confirmDel = null }) {
                            Text("删除", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            label,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}
