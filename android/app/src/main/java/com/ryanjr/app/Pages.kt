package com.ryanjr.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun ago(t: Long): String {
    if (t <= 0) return ""
    val s = System.currentTimeMillis() / 1000 - t
    return when {
        s < 90 -> "now"
        s < 3600 -> "${s / 60} m ago"
        s < 86400 -> "${s / 3600} h ago"
        s < 86400 * 7 -> "${s / 86400} d ago"
        else -> SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(t * 1000))
    }
}

/** One post: who, when, text, up to three pictures, comment and like counts. */
@Composable
fun PostCard(p: JSONObject, openProfile: (String, String) -> Unit) {
    val u = p.optJSONObject("user")
    val uid = u?.optString("id").orEmpty()
    val name = u?.optString("name").orEmpty()
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var liked by remember(p) { mutableStateOf(p.optBoolean("liked")) }
    var likes by remember(p) { mutableLongStateOf(p.optLong("likes")) }
    Column(Modifier.fillMaxWidth().hairline(RoundedCornerShape(20.dp)).pressable(RoundedCornerShape(20.dp)) { PostNav.go?.invoke(p) }.background(MaterialTheme.colorScheme.surfaceContainer).padding(14.dp)) {
        Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable { if (uid.isNotBlank()) openProfile(uid, name) }, verticalAlignment = Alignment.CenterVertically) {
            Avatar(u?.optString("image"), name.ifBlank { "?" }, 38.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(name.ifBlank { "User" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(ago(p.optLong("at")), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val text = p.optString("text")
        if (text.isNotBlank()) { Spacer(Modifier.height(10.dp)); Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 8, overflow = TextOverflow.Ellipsis) }
        val imgs = p.optJSONArray("images")
        if (imgs != null && imgs.length() > 0) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (k in 0 until minOf(3, imgs.length())) AsyncImage(imgs.optString(k), null, Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(12.dp)).hairline(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { Viewer.open((0 until imgs.length()).map { imgs.optString(it) }, k) }, contentScale = ContentScale.Crop)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.ChatBubbleOutline, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(4.dp)); Text(fmt(p.optLong("comments")), style = MaterialTheme.typography.labelMedium) }
            Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                val on = !liked; liked = on; likes += if (on) 1 else -1
                scope.launch { try { Api.post("/api/people/post/like", obj("id" to p.optString("id"), "on" to on)) } catch (e: ApiError) { liked = !on; likes += if (on) -1 else 1; toast(ctx, e.message ?: "Not accepted") } }
            }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, null, Modifier.size(18.dp), tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(4.dp)); Text(fmt(likes), style = MaterialTheme.typography.labelMedium) }
        }
    }
}

/** Moments: a two-column feed like the MangaToon community, that keeps loading more as you scroll. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(openProfile: (String, String) -> Unit, search: () -> Unit, write: () -> Unit) {
    val items = remember { mutableStateListOf<JSONObject>() }
    var page by remember { mutableStateOf(0) }
    var more by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    val grid = rememberLazyStaggeredGridState()
    val inset = LocalBottomInset.current
    val op = LocalOpenProfile.current
    val glass = MaterialTheme.colorScheme.background.copy(alpha = 0.84f)
    suspend fun load(p: Int) {
        if (loading) return
        loading = true
        try {
            val r = Api.get("/api/people/posts?page=$p"); val arr = r.arr("items")
            if (p == 0) items.clear()
            items.addAll(arr)
            more = r.optInt("next") != 0 && arr.isNotEmpty()
            page = p
        } catch (e: ApiError) { err = e.message ?: "" }
        loading = false
    }
    LaunchedEffect(Unit) { load(0) }
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.collect { last ->
            if (more && !loading && last >= 0 && last >= items.size - 4) load(page + 1)
        }
    }
    Scaffold(
        modifier = Modifier.glassBackdrop(),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Moments", maxLines = 1, style = MaterialTheme.typography.titleLarge) },
                actions = {
                    IconButton(write) { Icon(Icons.Rounded.Add, "New post") }
                    IconButton(search) { Icon(Icons.Rounded.Search, "Search") }
                    if (op != null) IconButton(op) { Avatar(Me.avatar, Me.name.ifBlank { Api.user }, 32.dp) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = glass, scrolledContainerColor = glass),
            )
        },
    ) { pad ->
        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()), contentAlignment = Alignment.Center) {
                Text(if (loading) "Loading" else err.ifBlank { "No posts yet" }, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Fixed(Prefs.momentCols.coerceIn(1, 2)),
                state = grid,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(10.dp, pad.calculateTopPadding() + 6.dp, 10.dp, 24.dp + inset),
                verticalItemSpacing = 10.dp,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items.size) { k -> PostCard(items[k], openProfile) }
                if (more) item(span = StaggeredGridItemSpan.FullLine) { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp) } }
            }
        }
    }
}

/** Moments search: hashtags and people. Tap a hashtag to browse its posts, tap a person to open them. */
@Composable
fun MomentsSearchScreen(openProfile: (String, String) -> Unit, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("tags") }
    var tags by remember { mutableStateOf(listOf<JSONObject>()) }
    var people by remember { mutableStateOf(listOf<JSONObject>()) }
    var hot by remember { mutableStateOf(listOf<JSONObject>()) }
    var picked by remember { mutableStateOf<JSONObject?>(null) }
    var posts by remember { mutableStateOf(listOf<JSONObject>()) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { try { hot = Api.get("/api/people/topics").arr("items") } catch (_: ApiError) {} }
    fun run() {
        val w = q.trim()
        scope.launch {
            if (kind == "tags") { tags = if (w.isBlank()) emptyList() else try { Api.get("/api/people/topics?word=" + Api.enc(w)).arr("items") } catch (_: ApiError) { emptyList() } }
            else { people = if (w.isBlank()) emptyList() else try { Api.get("/api/people/search?q=" + Api.enc(w) + "&scope=all").arr("items") } catch (_: ApiError) { emptyList() } }
        }
    }
    LaunchedEffect(kind) { run() }
    fun open(t: JSONObject) { picked = t; busy = true; posts = emptyList(); scope.launch { posts = try { Api.get("/api/people/topic/posts?id=" + Api.enc(t.optString("id"))).arr("items") } catch (_: ApiError) { emptyList() }; busy = false } }

    val tag = picked
    if (tag != null) {
        Screen("# " + tag.optString("name"), { picked = null }) {
            if (busy && posts.isEmpty()) item { Text("Loading", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            else if (posts.isEmpty()) item { Text("No posts yet", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            items(posts.size) { k -> PostCard(posts[k], openProfile); Spacer(Modifier.height(8.dp)) }
        }
        return
    }
    Screen("Search moments", back) {
        item { SearchField(q, { q = it }, { run() }, hint = "Hashtags or people"); Spacer(Modifier.height(10.dp)) }
        item {
            val opts = listOf("tags" to "Hashtags", "people" to "People")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                opts.forEachIndexed { i, (k, l) -> SegmentedButton(kind == k, { kind = k }, SegmentedButtonDefaults.itemShape(i, opts.size), icon = {}) { Text(l, maxLines = 1) } }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (kind == "tags") {
            val shown = if (q.isBlank()) hot else tags
            if (q.isBlank() && shown.isNotEmpty()) item { Text("Popular", Modifier.padding(start = 4.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall) }
            if (shown.isEmpty()) item { Text(if (q.isBlank()) "Loading" else "No hashtags found", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp)) }
            items(shown.size) { k -> val t = shown[k]; Seg(k, shown.size, { open(t) }, card = true) { Text("#", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium); Spacer(Modifier.width(10.dp)); Text(t.optString("name"), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis) } }
        } else {
            if (people.isEmpty()) item { Text(if (q.isBlank()) "Type a name to find people" else "No people found", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp)) }
            items(people.size) { k -> val u = people[k]; Seg(k, people.size, { openProfile(u.optString("id"), u.optString("name")) }, card = true) { Avatar(u.optString("image"), u.optString("name"), 42.dp); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(u.optString("name"), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall); val s = u.optString("sub"); if (s.isNotBlank()) Text(s, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) } } }
        }
    }
}

/** Search: the hot words as chips, then the matching books. */
@Composable
fun SearchScreen(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var word by remember { mutableStateOf("") }
    var hot by remember { mutableStateOf(listOf<String>()) }
    var res by remember { mutableStateOf(listOf<JSONObject>()) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf((Api.prefs.getString("search_history", "") ?: "").split("\n").filter { it.isNotBlank() }) }
    var tags by remember { mutableStateOf(listOf<String>()) }
    var kindFilter by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { try { tags = Api.get("/api/people/topics").arr("items").map { it.optString("name") }.filter { it.isNotBlank() }.take(14) } catch (_: ApiError) {} }
    LaunchedEffect(Unit) { try { val a = Api.get("/api/people/find/hot").optJSONArray("words"); if (a != null) hot = (0 until a.length()).map { a.optString(it) } } catch (_: ApiError) {} }
    fun go(w: String) {
        if (w.isBlank()) return
        word = w; busy = true
        history = (listOf(w.trim()) + history.filter { !it.equals(w.trim(), true) }).take(10)
        Api.prefs.edit().putString("search_history", history.joinToString("\n")).apply()
        scope.launch { try { res = Api.get("/api/people/find?word=" + Api.enc(w)).arr("items") } catch (_: ApiError) { res = emptyList() }; busy = false; done = true }
    }
    Screen("Search", back) {
        item {
            OutlinedTextField(word, { word = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(28.dp),
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (word.isNotEmpty()) IconButton({ word = ""; res = emptyList(); done = false }) { Icon(Icons.Rounded.Close, "Clear") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go(word) }))
            Spacer(Modifier.height(10.dp))
        }
        if (!done && history.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("History", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    IconButton({ history = emptyList(); Api.prefs.edit().remove("search_history").apply() }, Modifier.size(32.dp)) { Icon(Icons.Rounded.DeleteOutline, "Clear history", Modifier.size(20.dp)) }
                }
            }
            item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(history.size) { k -> AssistChip({ go(history[k]) }, { Text(history[k], maxLines = 1) }) } } }
            item { Spacer(Modifier.height(12.dp)) }
        }
        if (!done && tags.isNotEmpty()) {
            item { SectionTitle("Trending tags") }
            item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(tags.size) { k -> AssistChip({ go(tags[k]) }, { Text("#" + tags[k], maxLines = 1) }) } } }
            item { Spacer(Modifier.height(12.dp)) }
        }
        if (done && res.isNotEmpty()) item {
            val opts = listOf("" to "All", "views" to "Most viewed", "likes" to "Most liked")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) { opts.forEachIndexed { i, (k, l) -> SegmentedButton(kindFilter == k, { kindFilter = k }, SegmentedButtonDefaults.itemShape(i, opts.size)) { Text(l, maxLines = 1, style = MaterialTheme.typography.labelMedium) } } }
            Spacer(Modifier.height(8.dp))
        }
        if (!done && hot.isNotEmpty()) {
            item { SectionTitle("Popular searches") }
            item { LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(hot.size) { k -> AssistChip({ go(hot[k]) }, { Text(hot[k], maxLines = 1) }) } } }
        }
        if (busy) item { Text("Searching", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        else if (done && res.isEmpty()) item { Text("Nothing found", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        val list = when (kindFilter) { "views" -> res.sortedByDescending { it.optLong("watch") }; "likes" -> res.sortedByDescending { it.optLong("likes") }; else -> res }
        items(list.size) { k ->
            val b = list[k]
            Seg(k, list.size) {
                Cover(b.optString("image"), 56.dp, 76.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(b.optString("title"), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(b.optString("desc"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${fmt(b.optLong("watch"))} views · ${fmt(b.optLong("likes"))} likes", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Posts of one person, as list items inside another page. */
fun LazyListScope.momentItems(posts: List<JSONObject>, loaded: Boolean, openProfile: (String, String) -> Unit) {
    if (posts.isEmpty()) item { Text(if (loaded) "No posts yet" else "Loading", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
    items(posts.size) { k -> PostCard(posts[k], openProfile); Spacer(Modifier.height(8.dp)) }
}

/** Pick any stored account (the main one too) and make it the signed-in session. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountPicker(current: String, close: () -> Unit, main: Boolean = false, done: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var all by remember { mutableStateOf(listOf<JSONObject>()) }
    var q by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf("") }
    val sortMode = rememberSortMode()
    LaunchedEffect(Unit) { try { all = Api.get("/api/grabber").arr("choices") } catch (_: ApiError) {} }
    val shown = sortAccts(all.filter { matchesAcct(it, q) }, sortMode.value)
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxHeight(0.92f).imePadding().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text("Switch account", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
            AcctFilter(q, { q = it }, sortMode, shown.size, all.size)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(shown.size) { k ->
                    val a = shown[k]; val em = a.optString("email"); val nm = a.optString("nickname").ifBlank { em }
                    Seg(k, shown.size, {
                        if (busy.isBlank() && !em.equals(current, true)) { busy = em; scope.launch {
                            try { Api.post("/api/session/switch", obj("email" to em, "main" to main)); AcctRecent.touch(em); done() } catch (e: ApiError) { toast(ctx, e.message ?: "Could not switch") }
                            busy = ""
                        } }
                    }) {
                        Avatar(a.optString("image"), nm, 40.dp); Spacer(Modifier.width(12.dp))
                        TitleSub(nm + if (a.optBoolean("main")) " (main)" else "", em)
                        if (busy == em) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else RadioButton(em.equals(current, true), null)
                    }
                }
            }
        }
    }
}

private fun pictureB64(ctx: android.content.Context, uri: android.net.Uri): String {
    val bmp = ctx.contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it) }
    val s = minOf(1f, 1600f / maxOf(bmp.width, bmp.height))
    val out = if (s < 1f) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true) else bmp
    val bo = java.io.ByteArrayOutputStream()
    out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, bo)
    return "data:image/jpeg;base64," + android.util.Base64.encodeToString(bo.toByteArray(), android.util.Base64.NO_WRAP)
}

/** Search for a hashtag (topic): the hot list first, then results while you type. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopicPicker(close: () -> Unit, pick: (JSONObject) -> Unit) {
    var q by remember { mutableStateOf("") }
    var items by remember { mutableStateOf(listOf<JSONObject>()) }
    LaunchedEffect(q) {
        kotlinx.coroutines.delay(350)
        try { items = Api.get("/api/people/topics?word=" + Api.enc(q.trim())).arr("items") } catch (_: ApiError) {}
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxHeight(0.92f).imePadding().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text("Select topic", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(28.dp), leadingIcon = { Text("#", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 12.dp)) }, placeholder = { Text("Insert topic") })
            Spacer(Modifier.height(8.dp))
            if (q.isBlank()) Text("Recommended", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (items.isEmpty()) item { Text(if (q.isBlank()) "Loading" else "No topics found", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp)) }
                items(items.size) { k -> val t = items[k]; Seg(k, items.size, { pick(t) }) { Text("#", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium); Spacer(Modifier.width(10.dp)); Text(t.optString("name"), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis) } }
            }
        }
    }
}

/** Pick a book to recommend or link to a post. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkPicker(close: () -> Unit, pick: (JSONObject) -> Unit) {
    var q by remember { mutableStateOf("") }
    var items by remember { mutableStateOf(listOf<JSONObject>()) }
    LaunchedEffect(q) {
        if (q.isBlank()) { items = emptyList(); return@LaunchedEffect }
        kotlinx.coroutines.delay(450)
        try { items = Api.get("/api/people/find?word=" + Api.enc(q.trim())).arr("items") } catch (_: ApiError) {}
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxHeight(0.92f).imePadding().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text("Add a work", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(28.dp), leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text("Search title") })
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(items.size) { k -> val b = items[k]; Seg(k, items.size, { pick(b) }) { Cover(b.optString("image"), 44.dp, 60.dp); Spacer(Modifier.width(12.dp)); TitleSub(b.optString("title"), "${fmt(b.optLong("watch"))} views") } }
            }
        }
    }
}

/** Create a post like MangaToon: Picture, Recommended or YouTube, with hashtags and a linked work. */
@Composable
fun NewPostScreen(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var kind by remember { mutableStateOf("picture") }
    var menu by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var yt by remember { mutableStateOf("") }
    var pics by remember { mutableStateOf(listOf<android.net.Uri>()) }
    var topics by remember { mutableStateOf(listOf<JSONObject>()) }
    var work by remember { mutableStateOf<JSONObject?>(null) }
    var topicSheet by remember { mutableStateOf(false) }
    var workSheet by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetMultipleContents()) { l -> pics = (pics + l).distinct().take(9) }
    if (topicSheet) TopicPicker({ topicSheet = false }) { t -> if (topics.none { it.optString("id") == t.optString("id") }) topics = topics + t; topicSheet = false }
    if (workSheet) WorkPicker({ workSheet = false }) { b -> work = b; workSheet = false }
    val kinds = listOf("picture" to "Picture", "work" to "Recommended", "youtube" to "YouTube")
    val ok = !busy && when (kind) { "youtube" -> yt.isNotBlank(); "work" -> work != null; else -> text.isNotBlank() || pics.isNotEmpty() }
    Screen("Create a post", back, actions = {
        Button({
            busy = true; err = ""
            scope.launch {
                try {
                    val body = obj("text" to text, "topics" to JSONArray(topics.map { it.optString("id") }))
                    if (kind == "youtube") body.put("youtube", yt)
                    if (kind == "work") body.put("work", work?.optString("id") ?: "")
                    if (kind == "picture" && pics.isNotEmpty()) {
                        val list = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { pics.map { pictureB64(ctx, it) } }
                        body.put("images", JSONArray(list))
                    }
                    Api.post("/api/people/post", body); toast(ctx, "Posted"); back()
                } catch (e: ApiError) { err = e.message ?: "Could not post" } catch (e: Exception) { err = "Could not read a picture" }
                busy = false
            }
        }, enabled = ok, shape = RoundedCornerShape(20.dp), modifier = Modifier.padding(end = 8.dp)) { Text(if (busy) "..." else "Post") }
    }) {
        item {
            Box {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable { menu = true }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(when (kind) { "work" -> Icons.Rounded.MenuBook; "youtube" -> Icons.Rounded.PlayCircle; else -> Icons.Rounded.Image }, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(kinds.first { it.first == kind }.second, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Icon(Icons.Rounded.ExpandMore, null)
                }
                DropdownMenu(menu, { menu = false }) { kinds.forEach { (k, n) -> DropdownMenuItem({ Text(n) }, { kind = k; menu = false }) } }
            }
            Spacer(Modifier.height(8.dp))
            when (kind) {
                "picture" -> {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(pics.size) { k -> Box { AsyncImage(pics[k], null, Modifier.size(96.dp).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop); IconButton({ pics = pics.filterIndexed { i, _ -> i != k } }, Modifier.align(Alignment.TopEnd).size(28.dp)) { Icon(Icons.Rounded.Close, "Remove", tint = androidx.compose.ui.graphics.Color.White) } } }
                        if (pics.size < 9) item { Box(Modifier.size(96.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { pick.launch("image/*") }, contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, "Add pictures") } }
                    }
                }
                "youtube" -> OutlinedTextField(yt, { yt = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(20.dp), leadingIcon = { Icon(Icons.Rounded.Link, null) }, placeholder = { Text("YouTube link") })
                else -> Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { workSheet = true }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (work != null) { Cover(work!!.optString("image"), 36.dp, 48.dp); Spacer(Modifier.width(12.dp)); Text(work!!.optString("title"), Modifier.weight(1f), maxLines = 2) } else { Icon(Icons.Rounded.Search, null); Spacer(Modifier.width(12.dp)); Text("Choose a comic or novel to recommend", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(text, { text = it.take(2000) }, Modifier.fillMaxWidth().heightIn(min = 160.dp), shape = RoundedCornerShape(20.dp), placeholder = { Text("You wanna say...") })
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(topics.size) { k -> InputChip(true, { topics = topics.filterIndexed { i, _ -> i != k } }, { Text("# " + topics[k].optString("name"), maxLines = 1) }, trailingIcon = { Icon(Icons.Rounded.Close, null, Modifier.size(16.dp)) }) }
                item { AssistChip({ topicSheet = true }, { Text("Add a topic") }, leadingIcon = { Text("#", color = MaterialTheme.colorScheme.primary) }) }
                if (kind != "work") item { AssistChip({ workSheet = true }, { Text(if (work != null) work!!.optString("title") else "Add a work", maxLines = 1) }, leadingIcon = { Icon(Icons.Rounded.MenuBook, null, Modifier.size(18.dp)) }) }
            }
            ErrorLine(err)
        }
    }
}

/** Library: what the main account read lately. */
@Composable
fun LibraryScreen(back: () -> Unit) {
    var items by remember { mutableStateOf(listOf<JSONObject>()) }
    var loaded by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { try { items = Api.get("/api/people/library").arr("items") } catch (e: ApiError) { err = e.message ?: "" }; loaded = true }
    Screen("Library", back) {
        item { ErrorLine(err) }
        if (items.isEmpty()) item { Text(if (loaded) "Nothing read yet" else "Loading", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        items(items.size) { k -> val b = items[k]; Seg(k, items.size) { Cover(b.optString("image"), 52.dp, 72.dp); Spacer(Modifier.width(12.dp)); TitleSub(b.optString("title"), b.optString("sub")) } }
    }
}

private val storyLangs = listOf("en" to "English", "id" to "Bahasa Indonesia", "vi" to "Tiếng Việt", "th" to "ภาษาไทย", "es" to "Español", "pt" to "Português", "fr" to "Français", "zh" to "简体中文", "tw" to "繁體中文", "ar" to "عربى", "de" to "Deutsch", "it" to "Italiano", "nl" to "Nederlands")

/** Story language: the language of the works and posts the main account sees. */
@Composable
fun StoryLanguagePage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var cur by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { try { cur = Api.get("/api/people/language").optString("lang") } catch (_: ApiError) {} }
    Screen("Story language", back) {
        item { ErrorLine(err) }
        items(storyLangs.size) { k ->
            val (code, name) = storyLangs[k]
            Seg(k, storyLangs.size, { scope.launch { try { cur = Api.post("/api/people/language", obj("lang" to code)).optString("lang"); err = "" } catch (e: ApiError) { err = e.message ?: "" } } }) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                RadioButton(cur == code, null)
            }
        }
    }
}
