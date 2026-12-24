package com.eoghan.chinesereader

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = intent?.getStringExtra(Intent.EXTRA_TEXT) ?: intent?.data?.toString()
        setContent { App(initial) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(initialShared: String? = null) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    val scope = rememberCoroutineScope()

    var dark by remember { mutableStateOf(store.dark) }
    var dictReady by remember { mutableStateOf(Dict.ready) }
    var books by remember { mutableStateOf(store.books()) }
    var current by remember { mutableStateOf<Book?>(null) }
    var showSaved by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(store.saved()) }
    var status by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { Dict.load(ctx) }
        dictReady = Dict.ready
    }

    LaunchedEffect(initialShared) {
        val shared = initialShared ?: return@LaunchedEffect
        if (shared.isBlank()) return@LaunchedEffect
        status = "Importing..."
        scope.launch {
            try {
                val isUrl = shared.startsWith("http://") || shared.startsWith("https://")
                if (isUrl) {
                    val ch = fetchChapter(shared)
                    val b = withContext(Dispatchers.IO) {
                        store.addBook(ch.bookTitle.ifBlank { "Untitled" }, ch.text, shared, ch.next, ch.prev)
                    }
                    books = store.books()
                    status = "Added: ${b.title}"
                } else {
                    val title = shared.trim().lines().firstOrNull()?.take(30) ?: "Import"
                    val b = withContext(Dispatchers.IO) { store.addBook(title, shared, "", "", "") }
                    books = store.books()
                    status = "Added text"
                }
            } catch (e: Exception) {
                status = "Import failed: ${e.message?.take(60) ?: "error"}"
            }
        }
    }

    fun openBook(b: Book) {
        scope.launch {
            val text = withContext(Dispatchers.IO) { store.text(b) }
            current = b.copy()
            status = if (text.isBlank()) "Empty" else ""
        }
    }

    val onAdd: (String, String, String, String, String) -> Unit = { title, text, url, next, prev ->
        scope.launch {
            val b = withContext(Dispatchers.IO) { store.addBook(title, text, url, next, prev) }
            books = store.books()
            status = "Added: ${b.title}"
        }
    }

    val setDark: (Boolean) -> Unit = { d ->
        dark = d
        store.dark = d
    }

    QiuTheme(dark) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when {
                current != null -> {
                    val b = current!!
                    Reader(
                        store = store,
                        book = b,
                        dark = dark,
                        setDark = setDark,
                        onBack = { current = null; books = store.books() },
                        onSave = { s: Saved ->
                            val list = store.saved().toMutableList()
                            list.add(s)
                            store.saveWords(list)
                            saved = list
                        },
                        onNextChapter = {
                            if (b.next.isNotBlank()) {
                                scope.launch {
                                    status = "Loading next..."
                                    try {
                                        val ch = fetchChapter(b.next)
                                        val nb = withContext(Dispatchers.IO) {
                                            store.addBook(ch.bookTitle.ifBlank { b.title }, ch.text, b.next, ch.next, ch.prev)
                                        }
                                        books = store.books()
                                        current = nb
                                        status = ""
                                    } catch (e: Exception) {
                                        status = "Next failed: ${e.message?.take(60) ?: "error"}"
                                    }
                                }
                            } else status = "No next chapter"
                        }
                    )
                }
                showSaved -> SavedScreen(
                    saved = saved,
                    onBack = { showSaved = false },
                    onDelete = { item: Saved ->
                        val list = store.saved().toMutableList().apply { remove(item) }
                        store.saveWords(list)
                        saved = list
                    }
                )
                else -> Library(
                    books = books,
                    dictReady = dictReady,
                    status = status,
                    dark = dark,
                    setDark = setDark,
                    onOpen = { openBook(it) },
                    onDelete = { b ->
                        scope.launch {
                            withContext(Dispatchers.IO) { store.delete(b) }
                            books = store.books()
                        }
                    },
                    onSaved = { showSaved = true },
                    onAdd = onAdd,
                    onStatus = { status = it }
                )
            }
        }
    }
}
