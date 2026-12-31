package com.ryanjr.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Book search used by Views, Likes and Comment. */
class BookSearch {
    var q by mutableStateOf("")
    var items by mutableStateOf(listOf<JSONObject>())
    var picked by mutableStateOf<JSONObject?>(null)
    var err by mutableStateOf("")
    var busy by mutableStateOf(false)
    suspend fun go() {
        if (q.isBlank()) return
        busy = true; err = ""
        try { items = Api.get("/api/search?q=${Api.enc(q.trim())}").arr("items").take(15) } catch (e: ApiError) { err = e.message ?: "" }
        busy = false
    }
}

fun LazyListScope.bookPicker(s: BookSearch, scope: kotlinx.coroutines.CoroutineScope) {
    item { SearchField(s.q, { s.q = it }, { scope.launch { s.go() } }, "Search a title") }
    item { ErrorLine(s.err) }
    items(s.items) { b ->
        Surface(onClick = { s.picked = b; s.items = emptyList() }, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Cover(b.optString("cover"))
                Column {
                    Text(b.optString("title"), style = MaterialTheme.typography.titleSmall, maxLines = 2)
                    Text("${b.optString("author").ifBlank { "Unknown" }} · ${b.optString("episodes")} pages", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

fun novelOf(b: JSONObject) = obj("id" to b.optString("id"), "title" to b.optString("title"), "cover" to b.optString("cover"), "firstEpisodeId" to b.optString("firstEpisodeId"))

@Composable
fun PickedBook(b: JSONObject, onClear: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(b.optString("cover"))
            Text(b.optString("title"), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2)
            IconButton(onClear) { Icon(Icons.Rounded.Close, "Clear") }
        }
    }
}

/** The last few books used, kept on the phone, newest first. */
object Recent {
    fun list(): List<JSONObject> {
        val a = try { org.json.JSONArray(Api.prefs.getString("recentBooks", "[]")) } catch (_: Exception) { org.json.JSONArray() }
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }
    fun add(b: JSONObject) {
        val keep = list().filter { it.optString("id") != b.optString("id") }.take(9)
        val out = org.json.JSONArray(); out.put(novelOf(b)); keep.forEach { out.put(it) }
        Api.prefs.edit().putString("recentBooks", out.toString()).apply()
    }
}

@Composable
fun ModeToggle(people: Boolean, set: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(!people, { set(false) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Books") }
        SegmentedButton(people, { set(true) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("People") }
    }
}

/** Views and Likes in one place: pick a book, then choose what to do with it. People search (Follow) sits behind the same search. */
@Composable
fun BooksScreen(open: (String, String) -> Unit, favs: () -> Unit, comment: () -> Unit) {
    val scope = rememberCoroutineScope()
    val vs by rememberPoll("/api/status", 1000)
    val ls by rememberPoll("/api/likes/status", 1000)
    val book = remember { BookSearch() }
    var people by remember { mutableStateOf(false) }
    var action by remember { mutableStateOf(if (Access.can("views")) "views" else "likes") }
    var views by remember { mutableStateOf(Prefs.defViews) }
    var procs by remember { mutableStateOf(Prefs.defProcs) }
    var first by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var recent by remember { mutableStateOf(Recent.list()) }
    val v = vs; val l = ls
    val vRun = v?.optBoolean("running") == true
    val lRun = l?.optBoolean("running") == true
    NotifyOnFinish(vRun, "Views finished")
    NotifyOnFinish(lRun, "Likes finished")
    if (people) { FollowScreen(open, favs, comment, header = { item { ModeToggle(true) { people = it }; Spacer(Modifier.height(8.dp)) } }); return }
    Screen("Books", profile = false) {
        item { ModeToggle(false) { people = it }; Spacer(Modifier.height(8.dp)) }
        val p = book.picked
        if (p == null) {
            bookPicker(book, scope)
            if (book.items.isEmpty() && book.q.isNotBlank() && !book.busy) item { Text("Nothing found.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            if (book.items.isEmpty() && book.q.isBlank() && recent.isNotEmpty()) {
                item { SectionTitle("Recent") }
                items(recent.size) { k ->
                    val b = recent[k]
                    Seg(k, recent.size, { book.picked = b }, card = true) { Cover(b.optString("cover"), 36.dp, 48.dp); Spacer(Modifier.width(12.dp)); Text(b.optString("title"), Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.titleSmall) }
                }
            }
        } else {
            item { PickedBook(p) { book.picked = null; recent = Recent.list() } }
            item {
                Spacer(Modifier.height(8.dp))
                if (Access.can("views") && Access.can("likes")) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(action == "views", { action = "views" }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Views") }
                    SegmentedButton(action == "likes", { action = "likes" }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Likes") }
                }
                Spacer(Modifier.height(8.dp))
                if (action == "views") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(views, { views = it.filter(Char::isDigit) }, Modifier.weight(1f), singleLine = true, label = { Text("Views") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        OutlinedTextField(procs, { procs = it.filter(Char::isDigit) }, Modifier.weight(1f), singleLine = true, label = { Text("Processes") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                } else {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(!first, { first = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("All pages") }
                        SegmentedButton(first, { first = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("First page") }
                    }
                }
                ErrorLine(err)
                Spacer(Modifier.height(8.dp))
                Button({
                    err = ""
                    scope.launch {
                        try {
                            if (action == "views") Api.post("/api/start", obj("episodeId" to p.optString("firstEpisodeId"), "totalViews" to (views.toIntOrNull() ?: 0), "processes" to (procs.toIntOrNull() ?: 1), "retries" to Prefs.retries, "novel" to novelOf(p)))
                            else Api.post("/api/likes/start", obj("novel" to novelOf(p), "mode" to if (first) "first" else "all"))
                            Recent.add(p); recent = Recent.list()
                        } catch (e: ApiError) { err = e.message ?: "" }
                    }
                }, Modifier.fillMaxWidth(), enabled = if (action == "views") !vRun && (views.toIntOrNull() ?: 0) > 0 else !lRun) { Text("Start") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton({ CommentTarget.book = p; comment() }, Modifier.fillMaxWidth()) { Icon(Icons.AutoMirrored.Rounded.Comment, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Comment on this book") }
            }
        }
    }
}

/** A finished job card you can swipe away; the choice is remembered until a new job changes its numbers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DismissCard(key: String, sig: String, canDismiss: Boolean, content: @Composable () -> Unit) {
    var gone by remember(sig) { mutableStateOf(Api.prefs.getString("gone_$key", "") == sig) }
    if (gone) return
    if (!canDismiss) { content(); return }
    val st = rememberSwipeToDismissBoxState(confirmValueChange = {
        if (it != SwipeToDismissBoxValue.Settled) { Api.prefs.edit().putString("gone_$key", sig).apply(); gone = true }
        true
    })
    SwipeToDismissBox(st, backgroundContent = {}) { content() }
}
