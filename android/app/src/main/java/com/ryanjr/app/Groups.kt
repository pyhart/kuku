package com.ryanjr.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.graphics.luminance
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.buildAnnotatedString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Groups and chats live on this phone: the saved copy shows at once. New data is only fetched while "Keep chats updated" is on. */
/** A saved chat keeps every message ever seen. Messages the sender later removed stay here and get a small mark. */
private fun mergeChat(old: JSONObject?, fresh: JSONObject): JSONObject {
    val fm = fresh.optJSONArray("messages") ?: return fresh
    val keep = java.util.TreeMap<Long, JSONObject>()
    val freshIds = HashSet<Long>()
    var low = Long.MAX_VALUE
    for (i in 0 until fm.length()) { val m = fm.getJSONObject(i); val id = m.optLong("id"); freshIds.add(id); if (id < low) low = id; keep[id] = m }
    val om = old?.optJSONArray("messages")
    if (om != null) for (i in 0 until om.length()) {
        val m = om.getJSONObject(i); val id = m.optLong("id")
        if (id in freshIds) continue
        if (fm.length() > 0 && id >= low) m.put("gone", true)
        keep[id] = m
    }
    val out = org.json.JSONArray(); keep.values.forEach { out.put(it) }
    return JSONObject(fresh.toString()).put("messages", out)
}

/** Opens what a notice points at: a person, a post (with its comments to reply to), or a web page. */
private fun openLink(ctx: android.content.Context, url: String, openProfile: (String, String) -> Unit) {
    val u = url.removePrefix("mangatoon://")
    val num = { names: List<String> -> names.firstNotNullOfOrNull { n -> Regex("[?&]$n=(\\d+)").find(u)?.groupValues?.get(1) } }
    val user = num(listOf("userId", "user_id"))
    val post = if (u.contains("post", true) || u.contains("community", true)) num(listOf("postId", "post_id", "content_id", "id")) else null
    when {
        user != null && post == null -> openProfile(user, "")
        post != null -> { PostNav.go?.invoke(obj("id" to post, "text" to "", "user" to obj("id" to "", "name" to ""))) }
        u.startsWith("http") -> try { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u))) } catch (_: Exception) {}
        else -> toast(ctx, "Nothing to open for this notice.")
    }
}

/** The chat list keeps every conversation ever seen, so a chat does not vanish when Mobi stops listing it. */
private fun mergeConvs(old: JSONObject?, fresh: JSONObject): JSONObject {
    val fm = fresh.optJSONArray("items") ?: return fresh
    val seen = HashSet<String>(); val out = org.json.JSONArray()
    for (i in 0 until fm.length()) { val c = fm.getJSONObject(i); seen.add(c.optString("id")); out.put(c) }
    val om = old?.optJSONArray("items")
    if (om != null) for (i in 0 until om.length()) { val c = om.getJSONObject(i); if (c.optString("id") !in seen) out.put(c) }
    val list = (0 until out.length()).map { out.getJSONObject(it) }.sortedByDescending { it.optLong("at") }
    return JSONObject(fresh.toString()).put("items", org.json.JSONArray(list))
}

/** Joins two saved copies of one chat by message id (used when importing a backup). */
private fun unionChat(a: JSONObject, b: JSONObject): JSONObject {
    val keep = java.util.TreeMap<Long, JSONObject>()
    for (src in listOf(a, b)) { val ms = src.optJSONArray("messages") ?: continue; for (i in 0 until ms.length()) { val m = ms.getJSONObject(i); val id = m.optLong("id"); if (keep[id] == null || m.optBoolean("gone").not()) keep[id] = m } }
    val out = org.json.JSONArray(); keep.values.forEach { out.put(it) }
    return JSONObject(b.toString()).put("messages", out)
}

private object Local {
    fun get(key: String): JSONObject? = try { JSONObject(Api.prefs.getString("c_$key", null) ?: "") } catch (_: Exception) { null }
    fun put(key: String, v: JSONObject) { Api.prefs.edit().putString("c_$key", v.toString()).apply() }
    fun everything(): JSONObject {
        val o = JSONObject()
        Api.prefs.all.forEach { (k, v) -> if ((k.startsWith("c_chat_") || k.startsWith("c_groups_") || k.startsWith("c_convs_")) && v is String) o.put(k, v) }
        return o
    }
    fun restore(o: JSONObject): Int {
        var n = 0; val e = Api.prefs.edit()
        o.keys().forEach { k ->
            if ((k.startsWith("c_chat_") || k.startsWith("c_groups_") || k.startsWith("c_convs_")) && o.opt(k) is String) {
                var v = o.getString(k)
                try {
                    val mine = Api.prefs.getString(k, null)
                    if (mine != null && k.startsWith("c_chat_")) v = unionChat(JSONObject(mine), JSONObject(v)).toString()
                    else if (mine != null && k.startsWith("c_convs_")) v = mergeConvs(JSONObject(mine), JSONObject(v)).toString()
                } catch (_: Exception) {}
                e.putString(k, v); n++
            }
        }
        e.apply(); return n
    }
}

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

/** True while a chat is open: the bottom tab bar is hidden then. */
object ChatState { var open by mutableStateOf(false) }

/** The Chats tab: private chats, joined groups, a plus button to find and join, and the group page when one is opened. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupsPage(openProfile: (String, String) -> Unit, back: (() -> Unit)? = null) {
    var chat by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    // Kept here, not inside the list page, so closing a chat returns to the tab it was opened from (Chats, Groups or Notices).
    var tab by rememberSaveable { mutableStateOf("chats") }
    var email by remember { mutableStateOf(Api.prefs.getString("grpAcct", "") ?: "") }
    var sync by remember { mutableStateOf(Api.prefs.getBoolean("grpSync", false)) }
    var choices by remember { mutableStateOf(Local.get("choices")?.arr("choices") ?: emptyList()) }
    var accountSheet by remember { mutableStateOf(false) }
    var plus by remember { mutableStateOf(false) }
    var accQ by remember { mutableStateOf("") }
    val setSync = { on: Boolean -> sync = on; Api.prefs.edit().putBoolean("grpSync", on).apply() }
    val setEmail = { e: String -> email = e; Api.prefs.edit().putString("grpAcct", e).apply() }
    LaunchedEffect(Unit) {
        try { val g = Api.get("/api/grabber"); Local.put("choices", JSONObject().put("choices", g.optJSONArray("choices") ?: JSONArray())); choices = g.arr("choices") } catch (_: ApiError) {}
    }
    val c = chat
    SideEffect { ChatState.open = c != null }
    DisposableEffect(Unit) { onDispose { ChatState.open = false } }
    Box(Modifier.fillMaxSize()) {
        if (c != null) {
            BackHandler { chat = null }
            Box(Modifier.fillMaxSize().padding(bottom = LocalBottomInset.current)) { ChatPage(c.first, c.second, c.third, email, choices, { accountSheet = true }, sync) { chat = null } }
        } else {
            ChatsHome(email, choices, { accountSheet = true }, sync, setSync, plus, { plus = false }, openProfile, back, tab, { tab = it }) { id, name, img -> chat = Triple(id, name, img) }
            FloatingActionButton({ plus = true }, Modifier.align(Alignment.BottomEnd).padding(16.dp).padding(bottom = LocalBottomInset.current)) { Icon(Icons.Rounded.Add, "Find and join") }
        }
    }
    if (accountSheet) ModalBottomSheet(onDismissRequest = { accountSheet = false; accQ = "" }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxHeight(0.92f).imePadding().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text("Account", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
            val sortMode = rememberSortMode()
            val current = email.ifBlank { choices.firstOrNull()?.optString("email") ?: "" }
            val shown = sortAccts(choices.filter { matchesAcct(it, accQ) }, sortMode.value)
            AcctFilter(accQ, { accQ = it }, sortMode, shown.size, choices.size)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(shown.size) { i ->
                    val a = shown[i]; val em = a.optString("email"); val nm = a.optString("nickname").ifBlank { em }
                    Seg(i, shown.size, { setEmail(em); AcctRecent.touch(em); accountSheet = false; accQ = "" }) {
                        Avatar(a.optString("image"), nm, 40.dp); Spacer(Modifier.width(12.dp))
                        TitleSub(nm + if (a.optBoolean("main")) " (main)" else "", em)
                        RadioButton(em.equals(current, true), { setEmail(em); AcctRecent.touch(em); accountSheet = false; accQ = "" })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatsHome(
    email: String, choices: List<JSONObject>, onSwitch: () -> Unit, sync: Boolean, setSync: (Boolean) -> Unit,
    plus: Boolean, closePlus: () -> Unit, openProfile: (String, String) -> Unit, back: (() -> Unit)?, tab: String, setTab: (String) -> Unit, open: (String, String, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val key = "groups_$email"
    var notices by remember { mutableStateOf(listOf<JSONObject>()) }
    LaunchedEffect(tab) { if (tab == "notices" && notices.isEmpty()) try { notices = Api.get("/api/people/notices").arr("items") } catch (_: ApiError) {} }
    var data by remember(email) { mutableStateOf(Local.get(key)) }
    var notes by remember(email) { mutableStateOf(Local.get("notes_$email")) }
    var convs by remember(email) { mutableStateOf(Local.get("convs_$email")) }
    var job by remember { mutableStateOf<JSONObject?>(null) }
    var q by remember { mutableStateOf("") }
    var qRank by remember { mutableStateOf("") }
    var ask by remember { mutableStateOf("") }
    var cfg by remember { mutableStateOf(false) }
    var people by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf(listOf<JSONObject>()) }
    val q1 = if (email.isNotBlank()) "?email=" + enc(email) else ""

    suspend fun load() {
        try { val d = Api.get("/api/groups$q1"); if (d.toString() != data?.toString()) { data = d; Local.put(key, d) } } catch (_: ApiError) {}
        try { val n = Api.get("/api/groups/notices$q1"); if (n.toString() != notes?.toString()) { notes = n; Local.put("notes_$email", n) } } catch (_: ApiError) {}
        try { val n = mergeConvs(convs, Api.get("/api/groups/conversations$q1")); if (n.toString() != convs?.toString()) { convs = n; Local.put("convs_$email", n) } } catch (_: ApiError) {}
    }
    // Quiet loading: only when the switch is on (or the very first time, when nothing is saved yet). No spinner, the list just updates.
    LaunchedEffect(email, sync) {
        if (data == null || sync) load()
        while (sync) { delay(30000); load() }
    }
    LaunchedEffect(Unit) { try { job = Api.get("/api/groups/job") } catch (_: ApiError) {} }
    var polling by remember { mutableStateOf(false) }
    LaunchedEffect(polling) {
        while (polling) { delay(1500); try { job = Api.get("/api/groups/job") } catch (_: ApiError) {}; if (job?.optBoolean("running") != true) { polling = false; load() } }
    }
    fun join(ids: List<String>, emails: Any) = scope.launch {
        try { job = Api.post("/api/groups/join", obj("ids" to JSONArray(ids), "emails" to (if (emails is List<*>) JSONArray(emails) else emails))); polling = true }
        catch (e: ApiError) { toast(ctx, e.message ?: "Could not start") }
    }
    fun review(n: JSONObject, action: Int) = scope.launch {
        try { Api.post("/api/groups/review", obj("conv" to n.optString("conv"), "id" to n.optLong("id"), "action" to action, "email" to email)); load() }
        catch (e: ApiError) { toast(ctx, e.message ?: "Not accepted") }
    }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) try { ctx.contentResolver.openOutputStream(uri)?.use { it.write(Local.everything().toString().toByteArray()) }; toast(ctx, "Saved") } catch (_: Exception) { toast(ctx, "Could not save") }
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) try {
            val txt = ctx.contentResolver.openInputStream(uri)?.use { String(it.readBytes()) } ?: ""
            val n = Local.restore(JSONObject(txt)); data = Local.get(key); toast(ctx, "$n saved items added")
        } catch (_: Exception) { toast(ctx, "That file could not be read") }
    }

    val joined = data?.arr("joined") ?: emptyList()
    val rank = (data?.arr("rank") ?: emptyList()).filter { !it.optBoolean("joined") }
    val shownRank = rank.filter { qRank.isBlank() || it.optString("name").contains(qRank.trim(), true) }
    val shown = joined.filter { q.isBlank() || it.optString("name").contains(q.trim(), true) }
    val dms = (convs?.arr("items") ?: emptyList()).filter { it.optString("id").startsWith("sc_") }
    // Notices = Mobi's own messages (tags, followers, rewards) from the chat feed, plus its announcements.
    var cleared by remember { mutableStateOf(Api.prefs.getStringSet("notices_cleared", emptySet()).orEmpty()) }
    fun noteKey(n: JSONObject) = n.optString("title") + "|" + n.optString("text") + "|" + n.optLong("at")
    fun clearNotes(list: List<JSONObject>) { cleared = cleared + list.map { noteKey(it) }; Api.prefs.edit().putStringSet("notices_cleared", cleared.toList().takeLast(2000).toSet()).apply() }
    val allNotes = remember(convs, notices, cleared) {
        val feedNotes = (convs?.arr("items") ?: emptyList()).filter { val id = it.optString("id"); !id.startsWith("sc_") && !id.startsWith("gc_") && !id.startsWith("gsm_") && it.optString("text").isNotBlank() }
            .map { obj("title" to it.optString("text"), "text" to it.optString("sub"), "url" to it.optString("url"), "at" to it.optLong("at")) }
        (feedNotes + notices).filter { noteKey(it) !in cleared }
    }
        .filter { q.isBlank() || it.optString("id").contains(q.trim(), true) || it.optString("text").contains(q.trim(), true) }
    val pending = (notes?.arr("notices") ?: emptyList()).filter { (it.optJSONArray("actions")?.length() ?: 0) > 0 }
    val who = choices.firstOrNull { it.optString("email").equals(email, true) } ?: choices.firstOrNull()
    val running = job?.optBoolean("running") == true
    val acct = email.ifBlank { who?.optString("email") ?: "" }

    Screen("Chats", back, profile = false, actions = {
        IconButton({ cfg = true }) { Icon(Icons.Rounded.MoreVert, "Chat settings") }
        IconButton(onSwitch) { Avatar(who?.optString("image"), (who?.optString("nickname") ?: "").ifBlank { who?.optString("email") ?: "?" }, 32.dp) }
    }) {
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(tab == "chats", { setTab("chats"); q = "" }, SegmentedButtonDefaults.itemShape(0, 3)) { Text("Chats") }
                SegmentedButton(tab == "groups", { setTab("groups"); q = "" }, SegmentedButtonDefaults.itemShape(1, 3)) { Text("Groups") }
                SegmentedButton(tab == "notices", { setTab("notices"); q = "" }, SegmentedButtonDefaults.itemShape(2, 3)) { Text("Notices") }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text("Search") })
            Spacer(Modifier.height(6.dp))
        }
        if (tab == "notices") {
            if (pending.isNotEmpty()) {
                item { SectionTitle("Requests · ${pending.size}") }
                items(pending.size) { k ->
                    val n = pending[k]
                    val acts = n.arr("actions")
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text(n.optString("title"), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val line = n.optString("text").ifBlank { n.optJSONObject("user")?.optString("name") ?: "" }
                            if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (n.optString("remarks").isNotBlank()) Text(n.optString("remarks"), style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                acts.forEachIndexed { i, a ->
                                    val label = a.optString("label").ifBlank { if (i == 0) "Accept" else "Decline" }
                                    if (i == 0) Button({ review(n, a.optInt("action")) }) { Text(label, maxLines = 1) } else OutlinedButton({ review(n, a.optInt("action")) }) { Text(label, maxLines = 1) }
                                }
                            }
                        }
                    }
                }
            }
            if (allNotes.isEmpty() && pending.isEmpty()) item { Text("No notices", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            if (allNotes.isNotEmpty()) item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton({ clearNotes(allNotes) }) { Text("Clear all") } } }
            items(allNotes.size) { k ->
                val n = allNotes[k]; val link = n.optString("url")
                Seg(k, allNotes.size, if (link.isNotBlank()) ({ openLink(ctx, link, openProfile) }) else null) {
                    TitleSub(n.optString("title"), n.optString("text"))
                    if (link.isNotBlank()) Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else if (tab == "chats") {
            if (dms.isEmpty()) item { Text("No private chats yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            items(dms.size) { k ->
                val c = dms[k]
                val dmName = c.optString("name").ifBlank { c.optString("sub").ifBlank { when { c.optString("id").startsWith("nf_") -> "New followers"; c.optString("id").startsWith("csm_") || c.optString("id").startsWith("lsm_") -> "Notices"; else -> c.optString("id") } } }
                Seg(k, dms.size, { open(c.optString("id"), dmName, c.optString("image")) }) {
                    Avatar(c.optString("image"), dmName, 44.dp); Spacer(Modifier.width(12.dp))
                    TitleSub(dmName, c.optString("text"))
                }
            }
        } else {
            if (job != null && (running || (job?.optInt("done") ?: 0) > 0)) item {
                Seg(0, 1) {
                    TitleSub(if (running) "Joining" else "Joined", "${job?.optInt("done")} of ${job?.optInt("total")} · ${job?.optInt("ok")} joined · ${job?.optInt("failed")} failed")
                    if (running) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                }
            }
            items(shown.size) { k ->
                val g = shown[k]
                Seg(k, shown.size, { open(g.optString("id"), g.optString("name"), g.optString("image")) }) {
                    Avatar(g.optString("image"), g.optString("name"), 40.dp); Spacer(Modifier.width(12.dp))
                    TitleSub(g.optString("name").ifBlank { g.optString("id") })
                }
            }
        }
        item { Spacer(Modifier.height(88.dp)) }
    }

    if (cfg) AlertDialog(
        onDismissRequest = { cfg = false },
        title = { Text("Chat settings") },
        text = {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("Keep chats updated", Modifier.weight(1f)); Switch(sync, setSync) }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ exportFile.launch("kuku-chats.json") }, Modifier.weight(1f)) { Text("Export", maxLines = 1) }
                    OutlinedButton({ importFile.launch(arrayOf("application/json", "text/plain", "*/*")) }, Modifier.weight(1f)) { Text("Import", maxLines = 1) }
                }
            }
        },
        confirmButton = { TextButton({ cfg = false }) { Text("Done") } },
    )

    // The plus button: find a group to join, or a person to open.
    if (plus) ModalBottomSheet(onDismissRequest = closePlus, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxHeight(0.92f).imePadding().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(!people, { people = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Groups") }
                SegmentedButton(people, { people = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("People") }
            }
            Spacer(Modifier.height(8.dp))
            if (people) {
                SearchField(qRank, { qRank = it }, {
                    scope.launch { try { found = Api.get("/api/people/search?q=${Api.enc(qRank.trim())}&scope=all").arr("items") } catch (_: ApiError) { found = emptyList() } }
                })
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(found.size) { k ->
                        val u = found[k]
                        Seg(k, found.size, { closePlus(); openProfile(u.optString("id"), u.optString("name")) }) {
                            Avatar(u.optString("image"), u.optString("name"), 40.dp); Spacer(Modifier.width(12.dp)); TitleSub(u.optString("name"))
                        }
                    }
                }
            } else {
                OutlinedTextField(qRank, { qRank = it }, Modifier.fillMaxWidth(), singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text("Search groups") })
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ join(rank.filter { !it.optBoolean("full") }.map { it.optString("id") }, listOf(acct)) }, Modifier.weight(1f), enabled = !running && rank.isNotEmpty(), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Join all", maxLines = 1) }
                    OutlinedButton({ ask = "all" }, Modifier.weight(1f), enabled = !running && rank.isNotEmpty(), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("All accounts join all", maxLines = 1) }
                }
                if (rank.isEmpty()) Text("Nothing left to join.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(shownRank.size) { k ->
                        val g = shownRank[k]
                        Seg(k, shownRank.size) {
                            Text("#${g.optInt("rank")}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(40.dp))
                            Avatar(g.optString("image"), g.optString("name"), 40.dp); Spacer(Modifier.width(12.dp))
                            TitleSub(g.optString("name").ifBlank { g.optString("id") }, "${g.optInt("members")} members" + if (g.optBoolean("full")) " · full" else "")
                            FilledTonalButton({ join(listOf(g.optString("id")), listOf(acct)) }, enabled = !running && !g.optBoolean("full"), contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Join") }
                        }
                    }
                }
            }
        }
    }
    if (ask == "all") AlertDialog(
        onDismissRequest = { ask = "" },
        title = { Text("Every account joins every group?") },
        confirmButton = { TextButton({ ask = ""; join(rank.filter { !it.optBoolean("full") }.map { it.optString("id") }, "all") }) { Text("Join") } },
        dismissButton = { TextButton({ ask = "" }) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatPage(id: String, name: String, image: String, email: String, choices: List<JSONObject>, onSwitch: () -> Unit, sync: Boolean, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val key = "chat_${id}_$email"
    var data by remember(key) { mutableStateOf(Local.get(key)) }
    var text by remember { mutableStateOf("") }
    var find by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<JSONObject?>(null) }
    val list = rememberLazyListState()
    val who = choices.firstOrNull { it.optString("email").equals(email, true) } ?: choices.firstOrNull()
    suspend fun load() {
        try {
            val d = Api.get("/api/groups/chat?id=" + enc(id) + if (email.isNotBlank()) "&email=" + enc(email) else "")
            val merged = mergeChat(data, d)
            if (merged.optJSONArray("messages")?.toString() != data?.optJSONArray("messages")?.toString()) { data = merged; Local.put(key, merged) }
        } catch (_: ApiError) {}
    }
    // Quiet loading only while the switch is on (or once, when nothing is saved yet). Each account keeps its own saved copy.
    // The saved copy shows at once. One quiet refresh on opening; with nothing saved it retries a few times and shows a thin bar meanwhile.
    var loading by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key, sync) {
        var tries = 0
        while (true) {
            loading = true; load(); loading = false; tries++
            if (data != null || tries >= 4) break
            delay(2500L * tries)
        }
        while (sync) { delay(8000); load() }
    }

    // ---- voice: record to a file, then send it as a voice note
    var recording by remember { mutableStateOf(false) }
    var secs by remember { mutableIntStateOf(0) }
    var recorder by remember { mutableStateOf<android.media.MediaRecorder?>(null) }
    var locked by remember { mutableStateOf(false) }
    var slideX by remember { mutableFloatStateOf(0f) }
    var slideY by remember { mutableFloatStateOf(0f) }
    val file = remember { java.io.File(ctx.cacheDir, "voice.m4a") }
    fun stopRecorder(): Boolean {
        val r = recorder ?: return false
        recorder = null; recording = false; locked = false; slideX = 0f; slideY = 0f
        return try { r.stop(); r.release(); true } catch (_: Exception) { try { r.release() } catch (_: Exception) {}; false }
    }
    fun startRecorder() {
        try {
            val r = if (android.os.Build.VERSION.SDK_INT >= 31) android.media.MediaRecorder(ctx) else @Suppress("DEPRECATION") android.media.MediaRecorder()
            r.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(22050); r.setAudioEncodingBitRate(32000)
            r.setOutputFile(file.absolutePath)
            r.prepare(); r.start()
            recorder = r; recording = true; secs = 0
        } catch (_: Exception) { toast(ctx, "Could not start recording") }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) startRecorder() else toast(ctx, "Microphone is not allowed") }
    DisposableEffect(Unit) { onDispose { try { recorder?.release() } catch (_: Exception) {} } }
    fun sendVoice() = scope.launch {
        val len = secs
        if (!stopRecorder() || len < 1) { toast(ctx, "Hold the mic and speak"); file.delete(); return@launch }
        try {
            val bytes = file.readBytes()
            Api.post("/api/groups/voice", obj("id" to id, "email" to email, "dur" to len, "audio" to android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)))
            load()
        } catch (e: ApiError) { toast(ctx, e.message ?: "Not sent") }
    }

    LaunchedEffect(recording) { while (recording) { delay(1000); secs++; if (secs >= 60) { sendVoice(); break } } }

    // ---- pictures: pick one, shrink it, send it
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                val (bytes, w, h) = withContext(Dispatchers.IO) {
                    val raw = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    var bmp = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.size)
                    val m = maxOf(bmp.width, bmp.height)
                    if (m > 1280) bmp = android.graphics.Bitmap.createScaledBitmap(bmp, bmp.width * 1280 / m, bmp.height * 1280 / m, true)
                    var q = 85; var out: ByteArray
                    do { val bo = java.io.ByteArrayOutputStream(); bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, q, bo); out = bo.toByteArray(); q -= 15 } while (out.size > 600 * 1024 && q > 20)
                    Triple(out, bmp.width, bmp.height)
                }
                Api.post("/api/groups/image", obj("id" to id, "email" to email, "w" to w, "h" to h, "data" to android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)))
                load()
            } catch (e: ApiError) { toast(ctx, e.message ?: "Not sent") } catch (_: Exception) { toast(ctx, "Could not send that picture") }
        }
    }

    // ---- playing a received voice note
    var playing by remember { mutableStateOf("") }
    var player by remember { mutableStateOf<android.media.MediaPlayer?>(null) }
    DisposableEffect(Unit) { onDispose { try { player?.release() } catch (_: Exception) {} } }
    fun play(url: String) {
        try { player?.release() } catch (_: Exception) {}
        player = null
        if (playing == url) { playing = ""; return }
        val u = url.replace("http://", "https://")
        playing = url
        try {
            val p = android.media.MediaPlayer()
            p.setDataSource(u)
            p.setOnPreparedListener { it.start() }
            p.setOnCompletionListener { playing = "" }
            p.setOnErrorListener { _, _, _ -> playing = ""; true }
            p.prepareAsync(); player = p
        } catch (_: Exception) { playing = ""; toast(ctx, "Could not play it") }
    }

    var mem by remember(id, email) { mutableStateOf(Local.get("mem_$id")?.arr("items") ?: emptyList()) }
    LaunchedEffect(id, email) {
        if (mem.isEmpty() || sync) try {
            val d = Api.get("/api/groups/members?id=" + enc(id) + if (email.isNotBlank()) "&email=" + enc(email) else "")
            if (d.arr("items").isNotEmpty()) { Local.put("mem_$id", d); mem = d.arr("items") }
        } catch (_: ApiError) {}
    }
    val byId = remember(mem) { mem.associateBy { it.optString("id") } }
    val ownUid = data?.optString("me").orEmpty().ifBlank { (choices.firstOrNull { it.optString("email").equals(email, true) } ?: choices.firstOrNull())?.optString("uid").orEmpty() }
    val all = data?.arr("messages") ?: emptyList()
    val msgs = if (q.isBlank()) all else all.filter { it.optString("text").contains(q.trim(), true) }
    LaunchedEffect(msgs.size, q) { if (msgs.isNotEmpty() && q.isBlank()) list.scrollToItem(msgs.size - 1) }
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    if (find) OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search") })
                    else Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(image, name, 36.dp); Spacer(Modifier.width(10.dp))
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    }
                },
                navigationIcon = { IconButton({ if (find) { find = false; q = "" } else back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                actions = {
                    IconButton({ if (find) { find = false; q = "" } else find = true }) { Icon(if (find) Icons.Rounded.Close else Icons.Rounded.Search, "Search") }
                    IconButton({
                        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                        val txt = all.joinToString("\n") { m ->
                            val who2 = if (ownUid.isNotBlank() && m.optString("from") == ownUid) "Me" else byId[m.optString("from")]?.optString("name").orEmpty().ifBlank { m.optString("from") }
                            val body = m.optString("text").ifBlank { when (m.optInt("type")) { 3 -> "[Picture]"; 5 -> "[Voice]"; else -> m.optString("sub") } }
                            "${df.format(Date(m.optLong("at") * 1000))}  $who2: $body" + if (m.optBoolean("gone")) "  (removed by the sender)" else ""
                        }
                        ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, txt), "Export chat"))
                    }) { Icon(Icons.Rounded.Share, "Export chat") }
                    IconButton(onSwitch) { Avatar(null, (who?.optString("nickname") ?: "").ifBlank { who?.optString("email") ?: "?" }, 32.dp) }
                },
            )
        },
        bottomBar = {
            Surface(
                modifier = Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp).animateContentSize(),
                shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.86f), tonalElevation = 0.dp, shadowElevation = 6.dp,
            ) { Column(Modifier.fillMaxWidth()) {
                val r = replyTo
                if (r != null) Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.8f), modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 8.dp), shape = RoundedCornerShape(18.dp)) {
                    Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text("Reply", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text((byId[r.optString("from")]?.optString("name").orEmpty().ifBlank { "" }).let { if (it.isNotBlank()) "$it : " else "" } + r.optString("text").ifBlank { if (r.optInt("type") == 5) "Voice" else "Message" }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton({ replyTo = null }) { Icon(Icons.Rounded.Close, "Cancel") }
                    }
                }
                val tag = Regex("@([^\\s]*)$").find(text)
                if (tag != null && !recording) {
                    val qq = tag.groupValues[1]
                    val sug = mem.filter { it.optString("name").isNotBlank() && it.optString("name").contains(qq, true) }.take(10)
                    if (sug.isNotEmpty()) androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(sug.size) { j -> val u = sug[j]; AssistChip(onClick = { text = text.substring(0, tag.range.first) + "@" + u.optString("name") + " " }, label = { Text(u.optString("name"), maxLines = 1) }, leadingIcon = { Avatar(u.optString("image"), u.optString("name"), 20.dp) }) }
                    }
                }
                val dens = androidx.compose.ui.platform.LocalDensity.current
                val cancelPx = with(dens) { 110.dp.toPx() }
                val lockPx = with(dens) { 90.dp.toPx() }
                val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
                // hint that slides with the finger: lift up to lock the recording
                AnimatedVisibility(recording && !locked, Modifier.align(Alignment.End).padding(end = 12.dp, top = 6.dp), enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
                    val near = -slideY > lockPx * 0.7f
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                        Column(Modifier.padding(horizontal = 9.dp, vertical = 10.dp).graphicsLayer { translationY = slideY.coerceIn(-lockPx, 0f) * 0.4f }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Rounded.Lock, null, Modifier.size(18.dp), tint = if (near) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            Icon(Icons.Rounded.KeyboardArrowUp, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = (1f - (-slideY / lockPx)).coerceIn(0.2f, 1f)))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(6.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    AnimatedContent(recording, Modifier.weight(1f), transitionSpec = { (fadeIn() + slideInHorizontally { it / 4 }) togetherWith (fadeOut() + slideOutHorizontally { -it / 4 }) }, label = "bar") { rec ->
                        if (rec) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (locked) IconButton({ stopRecorder(); file.delete() }) { Icon(Icons.Rounded.Delete, "Delete voice", tint = MaterialTheme.colorScheme.error) } else Spacer(Modifier.width(14.dp))
                            val pulse by rememberInfiniteTransition(label = "rec").animateFloat(0.25f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dot")
                            Box(Modifier.size(10.dp).graphicsLayer { alpha = pulse }.background(MaterialTheme.colorScheme.error, androidx.compose.foundation.shape.CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Text("%d:%02d".format(secs / 60, secs % 60), style = MaterialTheme.typography.bodyLarge)
                            Spacer(Modifier.weight(1f))
                            if (!locked) Text("\u2039  Slide to cancel", Modifier.graphicsLayer { translationX = slideX * 0.5f; alpha = (1f - (-slideX / cancelPx)).coerceIn(0f, 1f) }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else Text("Recording", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(8.dp))
                        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            IconButton({ pick.launch("image/*") }) { Icon(Icons.Rounded.AttachFile, "Picture") }
                            OutlinedTextField(text, { text = it }, Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(24.dp), placeholder = { Text("Message") },
                                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.Transparent, unfocusedBorderColor = Color.Transparent))
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    val micScale by animateFloatAsState(if (recording && !locked) 1.5f else 1f, androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMedium), label = "mic")
                    if (text.isBlank()) {
                        if (recording && locked) FilledIconButton({ sendVoice() }) { Icon(Icons.AutoMirrored.Rounded.Send, "Send voice") }
                        else Box(
                            Modifier.size(48.dp)
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown()
                                        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                            ask.launch(android.Manifest.permission.RECORD_AUDIO); waitForUpOrCancellation(); return@awaitEachGesture
                                        }
                                        startRecorder()
                                        if (recorder == null) { waitForUpOrCancellation(); return@awaitEachGesture }
                                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                        var done = false
                                        while (!done) {
                                            val ev = awaitPointerEvent()
                                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                            if (ch.changedToUp()) { sendVoice(); done = true }
                                            else {
                                                slideX = (ch.position.x - down.position.x).coerceAtMost(0f)
                                                slideY = (ch.position.y - down.position.y).coerceAtMost(0f)
                                                ch.consume()
                                                if (slideX < -cancelPx) { stopRecorder(); file.delete(); haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); waitForUpOrCancellation(); done = true }
                                                else if (slideY < -lockPx) { locked = true; slideX = 0f; slideY = 0f; haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); waitForUpOrCancellation(); done = true }
                                            }
                                        }
                                        if (!done && recording && !locked) { stopRecorder(); file.delete() }
                                    }
                                }
                                .graphicsLayer { scaleX = micScale; scaleY = micScale }
                                .background(if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondaryContainer, androidx.compose.foundation.shape.CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Rounded.Mic, "Hold to record", tint = if (recording) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onSecondaryContainer) }
                    }
                    else FilledIconButton({
                        val t = text.trim()
                        val rp = replyTo
                        if (t.isNotEmpty()) scope.launch {
                            try {
                                val rn = if (rp != null) byId[rp.optString("from")]?.optString("name").orEmpty() else ""
                                val full = if (rp != null && rn.isNotBlank() && !t.startsWith("@")) "@$rn : $t" else t
                                val body = obj("id" to id, "text" to full, "email" to email)
                                if (rp != null) body.put("reply", obj("id" to rp.optLong("id"), "text" to rp.optString("text"), "type" to rp.optInt("type", 2)))
                                Api.post("/api/groups/send", body); text = ""; replyTo = null; load()
                            } catch (e: ApiError) { toast(ctx, e.message ?: "Not sent") }
                        }
                    }) { Icon(Icons.AutoMirrored.Rounded.Send, "Send") }
                }
            } }
        },
    ) { pad ->
        if (loading && data == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = pad.calculateTopPadding()))
        LazyColumn(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()), state = list, contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 12.dp + pad.calculateBottomPadding()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(msgs.size) { k ->
                val m = msgs[k]
                val type = m.optInt("type")
                val mine = ownUid.isNotBlank() && m.optString("from") == ownUid
                val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
                val sender = byId[m.optString("from")]
                val nm = sender?.optString("name").orEmpty().ifBlank { m.optString("from").takeLast(6) }
                if (type != 2 && type != 3 && type != 5 && type != 7) {
                    val note = m.optString("text").ifBlank { m.optString("sub") }
                    if (note.isNotBlank()) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                        Text(note, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)).padding(10.dp, 4.dp))
                    }
                } else {
                    var drag by remember { mutableFloatStateOf(0f) }
                    var menu by remember { mutableStateOf(false) }
                    val shift by animateFloatAsState(drag, label = "swipe")
                    val bubble by animateColorAsState(if (mine) (if (dark) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.primary) else MaterialTheme.colorScheme.surfaceContainerHighest, label = "bubble")
                    val onBubble = if (mine) (if (dark) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onPrimary) else MaterialTheme.colorScheme.onSurface
                    val accent = if (mine) onBubble else MaterialTheme.colorScheme.primary
                    Box(Modifier.fillMaxWidth()) {
                        if (shift > 24f) Icon(Icons.AutoMirrored.Rounded.Reply, null, Modifier.align(Alignment.CenterStart).padding(start = 6.dp), tint = MaterialTheme.colorScheme.primary)
                        Row(
                            Modifier.align(if (mine) Alignment.CenterEnd else Alignment.CenterStart).offset { IntOffset(shift.roundToInt(), 0) }
                                .pointerInput(Unit) { detectHorizontalDragGestures(onDragEnd = { if (drag > 110f) replyTo = m; drag = 0f }, onDragCancel = { drag = 0f }) { _, amount -> drag = (drag + amount).coerceIn(0f, 150f) } }
                                .pointerInput(Unit) { detectTapGestures(onLongPress = { menu = true }) },
                            verticalAlignment = Alignment.Top,
                        ) {
                            if (!mine) { Avatar(sender?.optString("image"), nm, 36.dp); Spacer(Modifier.width(8.dp)) }
                            Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                                if (!mine) Text(nm, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, bottom = 2.dp).widthIn(max = 240.dp))
                                Surface(shape = RoundedCornerShape(topStart = if (mine) 18.dp else 4.dp, topEnd = if (mine) 4.dp else 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp), color = bubble, modifier = Modifier.widthIn(max = 290.dp)) {
                                    Column(Modifier.padding(12.dp, 8.dp)) {
                                        val rp = m.optJSONObject("reply")
                                        if (rp != null) Row(Modifier.padding(bottom = 6.dp).clip(RoundedCornerShape(8.dp)).background(onBubble.copy(alpha = 0.10f)).padding(8.dp, 4.dp).height(IntrinsicSize.Min)) {
                                            Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(accent))
                                            Spacer(Modifier.width(8.dp))
                                            Text(rp.optString("text").ifBlank { if (rp.optInt("type") == 5) "Voice" else if (rp.optInt("type") == 3) "Picture" else "Message" }, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = onBubble.copy(alpha = 0.8f))
                                        }
                                        if (type == 5 && m.optString("media").isNotBlank()) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                IconButton({ play(m.optString("media")) }) { Icon(if (playing == m.optString("media")) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play", tint = onBubble) }
                                                Text("Voice  %d:%02d".format(m.optInt("dur") / 60, m.optInt("dur") % 60), style = MaterialTheme.typography.bodyMedium, color = onBubble)
                                            }
                                        } else if (type == 3 && m.optString("image").isNotBlank()) {
                                            AsyncImage(m.optString("image").replace("http://", "https://"), null, Modifier.widthIn(max = 240.dp).heightIn(max = 280.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Fit)
                                        } else if (type == 7) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Rounded.CardGiftcard, null, tint = accent); Spacer(Modifier.width(8.dp))
                                                Column { Text(m.optString("sub").ifBlank { "Gift box" }, style = MaterialTheme.typography.bodyMedium, color = onBubble); if (m.optString("text").isNotBlank()) Text(m.optString("text"), style = MaterialTheme.typography.bodySmall, color = onBubble.copy(alpha = 0.75f)) }
                                            }
                                        } else {
                                            val body = m.optString("text").ifBlank { "Message" }
                                            val tagColor = if (mine) onBubble else MaterialTheme.colorScheme.tertiary
                                            val shown = remember(body, mem, tagColor) {
                                                buildAnnotatedString {
                                                    append(body)
                                                    mem.map { it.optString("name") }.filter { it.length >= 2 }.sortedByDescending { it.length }.forEach { n ->
                                                        var from = 0
                                                        while (true) {
                                                            val i = body.indexOf("@$n", from); if (i < 0) break
                                                            addStyle(androidx.compose.ui.text.SpanStyle(color = tagColor, fontWeight = FontWeight.SemiBold), i, i + n.length + 1)
                                                            from = i + n.length + 1
                                                        }
                                                    }
                                                }
                                            }
                                            Text(shown, style = MaterialTheme.typography.bodyMedium, color = onBubble)
                                        }
                                        Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                                            if (m.optBoolean("gone")) { Icon(Icons.Rounded.DeleteOutline, "Removed by the sender", Modifier.size(12.dp), tint = onBubble.copy(alpha = 0.65f)); Spacer(Modifier.width(3.dp)) }
                                            Text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(m.optLong("at") * 1000)), style = MaterialTheme.typography.labelSmall, color = onBubble.copy(alpha = 0.65f))
                                        }
                                    }
                                }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem(text = { Text("Reply") }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Reply, null) }, onClick = { menu = false; replyTo = m })
                                    if (m.optString("text").isNotBlank()) DropdownMenuItem(text = { Text("Copy") }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) }, onClick = { menu = false; (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("message", m.optString("text"))); toast(ctx, "Copied") })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
