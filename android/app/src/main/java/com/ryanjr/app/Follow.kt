package com.ryanjr.app

import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private fun limit() = 0
private fun who() = if (Prefs.followWorker.isBlank()) "All workers" else "The worker ${Prefs.followWorker}"

private suspend fun startSocial(kind: String, targets: List<JSONObject>) {
    Api.post("/api/social/start", obj("kind" to kind, "limit" to limit(), "targets" to JSONArray(targets.map { obj("id" to it.optString("id"), "name" to it.optString("name")) })))
}

/** Runs follow / unfollow / swap, asking first when it is more than one person. */
@Composable
fun rememberRunner(): (String, List<JSONObject>) -> Unit {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var ask by remember { mutableStateOf<Pair<String, List<JSONObject>>?>(null) }
    fun go(k: String, t: List<JSONObject>) = scope.launch { try { startSocial(k, t) } catch (e: ApiError) { toast(ctx, e.message ?: "") } }
    ask?.let { (k, t) ->
        Confirm("${who()} will ${if (k == "followunfollow") "follow, then unfollow" else k} ${fmt(t.size)} people. Start?", { go(k, t); ask = null }, { ask = null })
    }
    return { k, t -> if (t.isEmpty()) toast(ctx, "Nobody to do this for.") else if (t.size > 1) ask = k to t else go(k, t) }
}

@Composable
fun SocialLive(): JSONObject? {
    val scope = rememberCoroutineScope()
    val st by rememberPoll("/api/social/status", 1000)
    return st
}

fun LazyListScope.liveItem(s: JSONObject?, scope: kotlinx.coroutines.CoroutineScope) {
    if (s != null && (s.optBoolean("running") || s.optInt("actionsTotal") > 0)) item {
        LiveCard(s.optString("label").ifBlank { s.optString("kind") }, s.optInt("actionsDone"), s.optInt("actionsTotal"), s.optInt("ok"), s.optInt("already"), s.optInt("failed"),
            if (s.optBoolean("running")) ({ scope.launch { try { Api.post("/api/social/stop") } catch (_: ApiError) {} } }) else null)
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
fun BulkIcons(onFollow: () -> Unit, onSwap: () -> Unit, onUnfollow: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        FilledTonalIconButton(onFollow) { Icon(Icons.Rounded.PersonAdd, "Follow all") }
        Spacer(Modifier.width(6.dp))
        FilledTonalIconButton(onSwap) { Icon(Icons.Rounded.SwapHoriz, "Follow then unfollow") }
        Spacer(Modifier.width(6.dp))
        FilledTonalIconButton(onUnfollow) { Icon(Icons.Rounded.PersonRemove, "Unfollow all") }
    }
}

@Composable
fun PersonRow(i: Int, n: Int, u: JSONObject, onOpen: () -> Unit, run: (String, List<JSONObject>) -> Unit) {
    Seg(i, n, onClick = onOpen) {
        Avatar(u.optString("image"), u.optString("name"), 40.dp)
        Spacer(Modifier.width(12.dp))
        TitleSub(u.optString("name").ifBlank { u.optString("id") }, u.optString("description").ifBlank { "ID ${u.optString("id")}" })
        var on by remember(u) { mutableStateOf(u.optBoolean("following")) }
        val small = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
        if (on) OutlinedButton({ on = false; run("unfollow", listOf(u)) }, Modifier.height(32.dp), contentPadding = small) { Text("Unfollow", maxLines = 1, style = MaterialTheme.typography.labelMedium) }
        else Button({ on = true; run("follow", listOf(u)) }, Modifier.height(32.dp), contentPadding = small) { Text("Follow", maxLines = 1, style = MaterialTheme.typography.labelMedium) }
    }
}

@Composable
fun FollowScreen(open: (String, String) -> Unit, favs: () -> Unit, comment: () -> Unit, header: LazyListScope.() -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val live = SocialLive()
    val run = rememberRunner()
    var q by remember { mutableStateOf("") }
    var scopeKey by remember { mutableStateOf("all") }
    var results by remember { mutableStateOf(listOf<JSONObject>()) }
    var note by remember { mutableStateOf("") }
    NotifyOnFinish(live?.optBoolean("running") == true, "Follow run finished")
    fun search(): kotlinx.coroutines.Job = scope.launch {
        if (q.isBlank()) { results = emptyList(); return@launch }
        try {
            val r = Api.get("/api/people/search?q=${Api.enc(q.trim())}&scope=$scopeKey")
            results = r.arr("items")
            val m = r.optJSONObject("members")
            note = m?.optString("error").orEmpty().ifBlank { if (m?.optBoolean("building") == true) "Reading group members… ${m.optString("progress")}" else "" }
            if (m?.optBoolean("building") == true) { kotlinx.coroutines.delay(2500); search() }
        } catch (e: ApiError) { results = emptyList(); note = e.message ?: "" }
    }
    Screen("People", profile = false, actions = {
        IconButton(favs) { Icon(Icons.Rounded.FavoriteBorder, "Favourites") }
        IconButton(comment) { Icon(Icons.Rounded.ChatBubbleOutline, "Comment") }
    }) {
        header()
        item { SearchField(q, { q = it }, { search() }) }
        item {
            Spacer(Modifier.height(8.dp))
            val opts = listOf("all" to Icons.Rounded.Apps, "authors" to Icons.Rounded.Edit, "members" to Icons.Rounded.Groups)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                opts.forEachIndexed { i, (k, ic) ->
                    SegmentedButton(scopeKey == k, { scopeKey = k; if (q.isNotBlank()) search() }, SegmentedButtonDefaults.itemShape(i, opts.size), icon = {}) { Icon(ic, k, Modifier.size(20.dp)) }
                }
            }
            if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(8.dp))
        }
        if (results.isNotEmpty()) item { BulkIcons({ run("follow", results) }, { run("followunfollow", results) }, { run("unfollow", results) }); Spacer(Modifier.height(6.dp)) }
        items(results.size) { i -> val u = results[i]; PersonRow(i, results.size, u, { open(u.optString("id"), u.optString("name")) }, run) }
    }
}

@Composable
fun ProfileScreen(id: String, name: String, back: () -> Unit, openList: (String) -> Unit, openPerson: (String, String) -> Unit = { _, _ -> }, mine: Boolean = false, edit: () -> Unit = {}, write: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val live = SocialLive()
    val run = rememberRunner()
    var info by remember { mutableStateOf<JSONObject?>(null) }
    var fav by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var viewer by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf("moments") }
    var works by remember { mutableStateOf(listOf<JSONObject>()) }
    var worksLoaded by remember { mutableStateOf(false) }
    var moments by remember { mutableStateOf(listOf<JSONObject>()) }
    var momentsLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(id) { try { moments = Api.get("/api/people/posts?id=${Api.enc(id)}").arr("items") } catch (_: ApiError) {}; momentsLoaded = true }
    LaunchedEffect(id) { try { works = Api.get("/api/people/works?id=${Api.enc(id)}").arr("items") } catch (_: ApiError) {}; worksLoaded = true }
    if (viewer) PictureViewer(i0 = info, fallbackName = name) { viewer = false }
    LaunchedEffect(id) {
        try { info = Api.get("/api/people/user?id=${Api.enc(id)}") } catch (e: ApiError) { err = e.message ?: "" }
        try { fav = Api.get("/api/favorites").arr("items").any { it.optString("id") == id } } catch (_: ApiError) {}
    }
    val i = info
    val me = obj("id" to id, "name" to (i?.optString("name") ?: name))
    Screen(i?.optString("name")?.ifBlank { name } ?: name, back, actions = {
        IconButton({
            scope.launch {
                try { fav = Api.post("/api/favorites", obj("id" to id, "name" to me.optString("name"), "image" to (i?.optString("image") ?: ""))).optBoolean("on") } catch (e: ApiError) { toast(ctx, e.message ?: "Could not update favourite") }
            }
        }) { Icon(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Favourite", tint = if (fav) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
        var more by remember { mutableStateOf(false) }
        var askBlock by remember { mutableStateOf(false) }
        if (askBlock) Confirm("Block ${i?.optString("name")?.ifBlank { name } ?: name}?", { askBlock = false; scope.launch { try { Api.post("/api/people/block", obj("id" to id, "on" to true)); toast(ctx, "Blocked") } catch (e: ApiError) { toast(ctx, e.message ?: "Not accepted") } } }, { askBlock = false })
        if (!mine) Box {
            IconButton({ more = true }) { Icon(Icons.Rounded.MoreVert, "More") }
            DropdownMenu(more, { more = false }) {
                DropdownMenuItem({ Text("Block") }, { more = false; askBlock = true })
                DropdownMenuItem({ Text("Unblock") }, { more = false; scope.launch { try { Api.post("/api/people/block", obj("id" to id, "on" to false)); toast(ctx, "Unblocked") } catch (e: ApiError) { toast(ctx, e.message ?: "Not accepted") } } })
            }
        }
    }) {
        item {
            ProfileHead(i, name, err, id, { viewer = true }, openList)
            if (i?.optBoolean("blockedYou") == true) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.errorContainer).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Block, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onErrorContainer); Spacer(Modifier.width(8.dp))
                    Text("This person has blocked you.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                }
            } else if (i?.optBoolean("blockedThem") == true) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Block, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(8.dp))
                    Text("You have blocked this person.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            if (mine) Button(edit, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Edit profile") } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button({ run("follow", listOf(me)) }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Follow", maxLines = 1, fontSize = 14.sp) }
                FilledTonalIconButton({ run("followunfollow", listOf(me)) }) { Icon(Icons.Rounded.SwapHoriz, "Follow then unfollow") }
                OutlinedButton({ run("unfollow", listOf(me)) }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Unfollow", maxLines = 1, fontSize = 14.sp) }
            }
            Spacer(Modifier.height(16.dp))
            val tabs = listOf("moments" to "Moments", "works" to "Works")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                tabs.forEachIndexed { k, (key, label) -> SegmentedButton(tab == key, { tab = key }, SegmentedButtonDefaults.itemShape(k, tabs.size)) { Text(label) } }
            }
        }
        if (tab == "works") {
            if (works.isEmpty()) item { Text(if (worksLoaded) "No works yet" else "Loading", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            items(works.size) { k ->
                val w = works[k]
                Seg(k, works.size) {
                    Cover(w.optString("image"), 52.dp, 72.dp); Spacer(Modifier.width(12.dp))
                    TitleSub(w.optString("title"), listOf(w.optString("kind"), w.optString("tags")).filter { it.isNotBlank() }.joinToString(" · "))
                    if (w.optString("views").isNotBlank()) Text(w.optString("views"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else { if (mine) item { Button(write, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("New post") } }; momentItems(moments, momentsLoaded) { pid, pn -> if (pid != id) openPerson(pid, pn) } }
    }
}

@Composable
fun PeopleListScreen(id: String, kind: String, name: String, back: () -> Unit, open: (String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    val live = SocialLive()
    val run = rememberRunner()
    var items by remember { mutableStateOf(listOf<JSONObject>()) }
    var next by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    fun load(reset: Boolean) = scope.launch {
        loading = true
        try {
            val r = Api.get("/api/people/list?id=${Api.enc(id)}&kind=$kind&page=${if (reset) 0 else next}")
            items = (if (reset) emptyList() else items) + r.arr("items").onEach { if (kind != "followers") it.put("following", true) }; next = r.optInt("next")
        } catch (e: ApiError) { err = e.message ?: "" }
        loading = false
    }
    LaunchedEffect(id, kind) { load(true) }
    fun pick(l: List<JSONObject>) = if (filter.isBlank()) l else l.filter { it.optString("name").contains(filter.trim(), true) }
    val shown = pick(items)
    // Bulk buttons act on the whole list: read every remaining page first, slowly, then start.
    fun bulk(k: String) = scope.launch {
        loading = true
        var all = items; var nx = next
        while (nx > 0) {
            try {
                val r = Api.get("/api/people/list?id=${Api.enc(id)}&kind=$kind&page=$nx")
                all = all + r.arr("items").onEach { if (kind != "followers") it.put("following", true) }; nx = r.optInt("next")
            } catch (e: ApiError) { err = e.message ?: ""; break }
            delay(600)
        }
        items = all; next = nx; loading = false
        run(k, pick(all))
    }
    Screen(if (kind == "followers") "Followers" else "Following", back) {
        item {
            SearchField(filter, { filter = it }, {}, "Search")
            Spacer(Modifier.height(8.dp))
            BulkIcons({ bulk("follow") }, { bulk("followunfollow") }, { bulk("unfollow") })
            Spacer(Modifier.height(6.dp))
            ErrorLine(err)
        }
        items(shown.size) { i -> val u = shown[i]; PersonRow(i, shown.size, u, { open(u.optString("id"), u.optString("name")) }, run) }
        item {
            if (loading) Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else if (next > 0) TextButton({ load(false) }, Modifier.fillMaxWidth()) { Text("More") }
        }
    }
}

@Composable
fun FavsScreen(back: () -> Unit, open: (String, String) -> Unit) {
    var items by remember { mutableStateOf(listOf<JSONObject>()) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { try { items = Api.get("/api/favorites").arr("items") } catch (_: ApiError) {}; done = true }
    val run = rememberRunner()
    Screen("Favourites", back) {
        if (items.isEmpty()) item { Text(if (done) "No favourites yet." else "Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        items(items.size) { i -> val u = items[i]; PersonRow(i, items.size, u, { open(u.optString("id"), u.optString("name")) }, run) }
    }
}

// The people the main account has blocked, each with an unblock button. Mobi (MangaToon and NovelToon both) has no
// way to see who has blocked you, so only this one list exists.
@Composable
fun BlockedScreen(back: () -> Unit, open: (String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var tab by remember { mutableStateOf("blocked") }
    val items = remember { mutableStateListOf<JSONObject>() }
    var page by remember { mutableStateOf(0) }
    var next by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf("") }
    val theyBlocked = remember { mutableStateListOf<JSONObject>() }
    var scanning by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    suspend fun load(p: Int) {
        loading = true
        try { val r = Api.get("/api/people/blocklist?page=$p"); if (p == 0) items.clear(); items.addAll(r.arr("items")); next = r.optInt("next"); page = p } catch (e: ApiError) { err = e.message ?: "" }
        loading = false
    }
    suspend fun loadBlockedMe() {
        try {
            val r = Api.get("/api/people/blockedme"); theyBlocked.clear(); theyBlocked.addAll(r.arr("items"))
            val s = r.optJSONObject("status"); scanning = s?.optBoolean("running") == true; progress = s?.optString("progress").orEmpty()
        } catch (e: ApiError) { err = e.message ?: "" }
    }
    LaunchedEffect(Unit) { load(0); loadBlockedMe() }
    // while a scan runs, keep pulling the growing list
    LaunchedEffect(scanning) { while (scanning) { delay(3000); loadBlockedMe() } }
    Screen("Blocked", back, actions = {
        if (tab == "blockedme") IconButton({ scope.launch { try { Api.post("/api/people/blockedme/scan", obj()); scanning = true; loadBlockedMe() } catch (e: ApiError) { toast(ctx, e.message ?: "Could not start") } } }, enabled = !scanning) { Icon(Icons.Rounded.Refresh, "Check again") }
    }) {
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(tab == "blocked", { tab = "blocked" }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("You blocked", maxLines = 1) }
                SegmentedButton(tab == "blockedme", { tab = "blockedme"; scope.launch { loadBlockedMe() } }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Blocked you", maxLines = 1) }
            }
            Spacer(Modifier.height(10.dp))
            if (tab == "blockedme") {
                Text("${theyBlocked.size} ${if (theyBlocked.size == 1) "person has" else "people have"} blocked you", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(4.dp, 0.dp, 4.dp, 4.dp))
                Text("Mobi has no ready list of who blocked you. Refresh checks everyone in all your groups one by one (slow on purpose) and adds anyone who has blocked you. Opening a profile adds them too. Newest on top.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp, 0.dp, 4.dp, 8.dp))
                if (scanning || progress.isNotBlank()) Row(Modifier.padding(4.dp, 0.dp, 4.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (scanning) { CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                    Text(progress, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            ErrorLine(err)
        }
        if (tab == "blocked") {
            if (items.isEmpty() && !loading) item { Text("You have not blocked anyone.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            items(items.size) { i ->
                val u = items[i]
                Seg(i, items.size, onClick = { open(u.optString("id"), u.optString("name")) }) {
                    Avatar(u.optString("image"), u.optString("name"), 40.dp)
                    Spacer(Modifier.width(12.dp))
                    TitleSub(u.optString("name").ifBlank { "User" }, "ID ${u.optString("id")}")
                    OutlinedButton({ scope.launch { try { Api.post("/api/people/block", obj("id" to u.optString("id"), "on" to false)); items.remove(u); toast(ctx, "Unblocked") } catch (e: ApiError) { toast(ctx, e.message ?: "Not accepted") } } }, Modifier.height(32.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) { Text("Unblock", maxLines = 1, style = MaterialTheme.typography.labelMedium) }
                }
            }
            item {
                if (loading) Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else if (next > 0) TextButton({ scope.launch { load(page + 1) } }, Modifier.fillMaxWidth()) { Text("More") }
            }
        } else {
            if (theyBlocked.isEmpty() && !scanning) item { Text("No one found yet. Tap refresh to check your group members, or open someone's profile.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            items(theyBlocked.size) { i ->
                val u = theyBlocked[i]
                Seg(i, theyBlocked.size, onClick = { open(u.optString("id"), u.optString("name")) }) {
                    Avatar(u.optString("image"), u.optString("name"), 40.dp)
                    Spacer(Modifier.width(12.dp))
                    TitleSub(u.optString("name").ifBlank { "User" }, "ID ${u.optString("id")}")
                }
            }
        }
    }
}

/** A book handed over from the Books tab so the comment screen opens straight on it. */
object CommentTarget { var book: JSONObject? = null }

@Composable
fun CommentScreen(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val live = SocialLive()
    val book = remember { BookSearch() }
    var presets by remember { mutableStateOf("") }
    var comments by remember { mutableStateOf(listOf<JSONObject>()) }
    var replyTo by remember { mutableStateOf<JSONObject?>(null) }
    var err by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { try { presets = Api.get("/api/presets").strs("items").joinToString("\n") } catch (_: ApiError) {} }
    LaunchedEffect(Unit) { CommentTarget.book?.let { book.picked = it; CommentTarget.book = null } }
    val p = book.picked
    LaunchedEffect(p) {
        comments = emptyList(); replyTo = null
        if (p != null) try { comments = Api.get("/api/people/comments?contentId=${Api.enc(p.optString("id"))}&episodeId=${Api.enc(p.optString("firstEpisodeId"))}").arr("items") } catch (_: ApiError) {}
    }
    if (confirm && p != null) Confirm("${who()} will ${if (replyTo != null) "reply" else "comment"} on “${p.optString("title")}”. Start?", {
        confirm = false
        scope.launch {
            try {
                val texts = presets.lines().map { it.trim() }.filter { it.isNotEmpty() }
                Api.post("/api/presets", obj("items" to JSONArray(texts), "replace" to true))
                Api.post("/api/social/start", obj("kind" to "comment", "limit" to limit(), "contentId" to p.optString("id"), "episodeId" to p.optString("firstEpisodeId"),
                    "commentId" to (replyTo?.optString("id") ?: ""), "texts" to JSONArray(texts), "title" to p.optString("title")))
            } catch (e: ApiError) { err = e.message ?: "" }
        }
    }, { confirm = false })
    Screen("Comment", back) {
        if (p == null) bookPicker(book, scope) else {
            item { PickedBook(p) { book.picked = null } }
            item {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(presets, { presets = it }, Modifier.fillMaxWidth(), label = { Text("Preset comments") }, minLines = 4, maxLines = 8)
                ErrorLine(err)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button({ err = ""; if (presets.isBlank()) err = "Write at least one comment." else confirm = true }, Modifier.weight(1f)) { Text(if (replyTo != null) "Reply" else "Comment", maxLines = 1) }
                    if (replyTo != null) OutlinedButton({ replyTo = null }) { Text("New", maxLines = 1) }
                }
                Spacer(Modifier.height(8.dp))
            }
            items(comments.size) { i ->
                val c = comments[i]
                Seg(i, comments.size) {
                    Column(Modifier.weight(1f)) {
                        Text(c.optString("content"), style = MaterialTheme.typography.bodyMedium, maxLines = 4)
                        Text("${c.optString("user")} · ${fmt(c.optLong("likes"))} · ${fmt(c.optLong("replies"))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton({ replyTo = c; toast(ctx, "Replying to ${c.optString("user")}") }) { Text("Reply", maxLines = 1) }
                }
            }
        }
    }
}

/** The full picture of a person, with a button to save it to Pictures. */
@Composable
fun PictureViewer(i0: JSONObject?, fallbackName: String, close: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val url = (i0?.optString("image") ?: "").replace("http://", "https://")
    androidx.compose.ui.window.Dialog(onDismissRequest = close, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = androidx.compose.ui.graphics.Color.Black, modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().systemBarsPadding()) {
                if (url.isBlank()) Text("No picture", color = androidx.compose.ui.graphics.Color.White, modifier = Modifier.align(Alignment.Center))
                else coil.compose.AsyncImage(url, null, Modifier.fillMaxSize().clickable(onClick = close), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                IconButton(close, Modifier.align(Alignment.TopStart).padding(8.dp)) { Icon(Icons.Rounded.Close, "Close", tint = androidx.compose.ui.graphics.Color.White) }
                if (url.isNotBlank()) IconButton({
                    try {
                        val r = android.app.DownloadManager.Request(android.net.Uri.parse(url)).setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                            .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_PICTURES, "${(i0?.optString("name") ?: fallbackName).ifBlank { "picture" }}.jpg")
                        ctx.getSystemService(android.app.DownloadManager::class.java).enqueue(r)
                        toast(ctx, "Saving to Pictures")
                    } catch (e: Exception) { toast(ctx, "Could not save the picture") }
                }, Modifier.align(Alignment.TopEnd).padding(8.dp)) { Icon(Icons.Rounded.Download, "Download", tint = androidx.compose.ui.graphics.Color.White) }
            }
        }
    }
}

/** The MangaToon style header: cover, avatar, name, bio and follow counts. */
@Composable
fun ProfileHead(i: JSONObject?, name: String, err: String, uid: String = "", onAvatar: () -> Unit, openList: (String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column {
            Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                val cv = i?.optString("cover").orEmpty()
                if (cv.isNotBlank()) coil.compose.AsyncImage(cv, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(androidx.compose.ui.graphics.Color.Transparent, MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)))))
            }
            Row(Modifier.fillMaxWidth().offset(y = (-40).dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.clip(CircleShape).border(3.dp, MaterialTheme.colorScheme.surface, CircleShape).clickable { onAvatar() }) { Avatar(i?.optString("image"), name, 84.dp) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(bottom = 4.dp)) {
                    val shownId = (i?.optString("id")?.ifBlank { uid } ?: uid)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(i?.optString("name")?.ifBlank { name } ?: name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
                        if (shownId.isNotBlank()) {
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.Rounded.ContentCopy, "Copy ID", Modifier.size(28.dp).clip(CircleShape).clickable {
                                (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("user id", shownId)); toast(ctx, "Copied ID")
                            }.padding(5.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    val g = i?.optInt("gender") ?: 0
                    val vip = i?.optInt("vip") ?: 0
                    val bd = i?.optJSONArray("badges")
                    if (bd != null && bd.length() > 0) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 2.dp)) { for (k in 0 until minOf(4, bd.length())) coil.compose.AsyncImage(bd.optString(k).replace("http://", "https://"), null, Modifier.height(18.dp).widthIn(max = 40.dp)) }
                    if (g > 0 || vip > 0) Text(listOfNotNull(if (g == 1) "Male" else if (g == 2) "Female" else null, if (vip > 0) "Lv $vip" else null).joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            Column(Modifier.offset(y = (-28).dp).padding(horizontal = 8.dp)) {
                if (i != null && i.optString("intro").isNotBlank()) Text(i.optString("intro"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                ErrorLine(err)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    Column(Modifier.clickable { openList("follows") }) { Text(i?.let { fmt(it.optLong("following")) } ?: "-", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold); Text("Following", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Column(Modifier.clickable { openList("followers") }) { Text(i?.let { fmt(it.optLong("followers")) } ?: "-", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold); Text("Followers", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
    }
}
