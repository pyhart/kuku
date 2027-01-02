package com.ryanjr.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.ui.res.painterResource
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
    // Save a chat but keep only its most recent [max] messages on disk, so a long conversation's cache
    // can't keep growing. Messages arrive oldest-first, so the tail is the newest.
    fun putChat(key: String, v: JSONObject, max: Int = 300) {
        val msgs = v.optJSONArray("messages")
        if (msgs != null && msgs.length() > max) {
            val trimmed = JSONArray()
            for (i in msgs.length() - max until msgs.length()) trimmed.put(msgs.get(i))
            v.put("messages", trimmed)
        }
        put(key, v)
    }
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

// A chat message that is really an operator command for the agent (handled privately, never sent to the other person).
private val AGENT_CMDS = setOf("cc", "flow", "style", "ccall", "persona", "allchats", "active", "hours", "pause", "mute", "stop", "resume", "unmute", "start", "help", "commands")
private fun isAgentCmd(t: String): Boolean {
    if (!t.startsWith("/")) return false
    val word = t.drop(1).trimStart().substringBefore(' ').lowercase()
    return word in AGENT_CMDS
}

/** True while a chat is open: the bottom tab bar is hidden then. */
object ChatState { var open by mutableStateOf(false) }

/** The Chats tab: private chats, joined groups, a plus button to find and join, and the group page when one is opened. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupsPage(openProfile: (String, String) -> Unit, back: (() -> Unit)? = null) {
    var chat by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    // Kept here, not inside the list page, so closing a chat returns to the tab it was opened from (Chats, Groups or Notices).
    var tab by rememberSaveable { mutableStateOf("chats") }
    var focus by remember { mutableLongStateOf(0L) }
    var email by remember { mutableStateOf(Api.prefs.getString("grpAcct", "") ?: "") }
    var sync by remember { mutableStateOf(Api.prefs.getBoolean("grpSync", false)) }
    var choices by remember { mutableStateOf(Local.get("choices")?.arr("choices") ?: emptyList()) }
    var accountSheet by remember { mutableStateOf(false) }
    var plus by remember { mutableStateOf(false) }
    var fabOpen by remember { mutableStateOf(false) }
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
            Box(Modifier.fillMaxSize().padding(bottom = LocalBottomInset.current)) { ChatPage(c.first, c.second, c.third, email, choices, { accountSheet = true }, sync, focus, openProfile) { chat = null } }
        } else {
            ChatsHome(email, choices, { accountSheet = true }, sync, setSync, plus, { plus = false }, openProfile, back, tab, { tab = it }, { id, name, img, f -> focus = f; chat = Triple(id, name, img) }) { id, name, img -> focus = 0L; chat = Triple(id, name, img) }
            val fabInset = maxOf(LocalBottomInset.current, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
            Column(Modifier.align(Alignment.BottomEnd).padding(16.dp).padding(bottom = fabInset), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (fabOpen) {
                    SmallFloatingActionButton({ fabOpen = false; tab = "mentions" }) { Icon(Icons.Rounded.AlternateEmail, "Mentions") }
                    SmallFloatingActionButton({ fabOpen = false; plus = true }) { Icon(Icons.Rounded.Groups, "Find and join groups") }
                }
                FloatingActionButton({ fabOpen = !fabOpen }) { Icon(if (fabOpen) Icons.Rounded.Close else Icons.Rounded.Add, if (fabOpen) "Close" else "More") }
            }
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

/** Every saved message, in every group and chat, that tagged this account. Read from the phone's saved copies, so old ones are included. */
private fun scanMentions(email: String, names: Map<String, Pair<String, String>>): List<JSONObject> {
    val out = ArrayList<JSONObject>()
    for ((k, v) in Api.prefs.all) {
        if (!k.startsWith("c_chat_") || !k.endsWith("_$email") || v !is String) continue
        val conv = k.removePrefix("c_chat_").removeSuffix("_$email")
        val d = try { JSONObject(v) } catch (_: Exception) { continue }
        val me = d.optString("me"); if (me.isBlank()) continue
        val ms = d.optJSONArray("messages") ?: continue
        val mem = Local.get("mem_$conv")?.arr("items")?.associateBy { it.optString("id") } ?: emptyMap()
        for (i in 0 until ms.length()) {
            val m = ms.getJSONObject(i); val a = m.optJSONArray("mentions") ?: continue
            var hit = false
            for (j in 0 until a.length()) if (a.optString(j) == me) hit = true
            if (!hit || m.optString("from") == me) continue
            val s = mem[m.optString("from")]
            val who = m.optString("name").ifBlank { s?.optString("name").orEmpty() }.ifBlank { "Someone" }
            val pic = m.optString("senderImage").ifBlank { s?.optString("image").orEmpty() }
            out += obj("conv" to conv, "id" to m.optLong("id"), "at" to m.optLong("at"), "text" to m.optString("text"),
                "group" to (names[conv]?.first?.takeIf { it.isNotBlank() } ?: "a group"), "gimage" to (names[conv]?.second ?: ""),
                "from" to who, "image" to pic)
        }
    }
    return out.sortedByDescending { it.optLong("at") }
}

// A full screen to drop a gift box: a live preview, then the amount, people, split and message.
@Composable
private fun DropBoxScreen(convId: String, email: String, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var amount by remember { mutableStateOf("") }
    var count by remember { mutableStateOf("") }
    var lucky by remember { mutableStateOf(true) }
    var desc by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val amt = amount.toIntOrNull() ?: 0; val cnt = count.toIntOrNull() ?: 0
    BackHandler { close() }
    Screen("Drop a gift box", onBack = close, profile = false) {
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Brush.verticalGradient(listOf(GiftA, GiftB))).padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(painterResource(R.drawable.ic_gift), null, tint = Color.White, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(10.dp))
                Text(if (amt > 0) "$amt points" else "Gift box", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Text((if (cnt > 0) "$cnt people" else "set the people") + "  ·  " + (if (lucky) "Random" else "Equal"), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.9f))
                if (amt > 0 && cnt > 0 && !lucky) Text("${amt / cnt} each", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f))
                if (desc.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(desc, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.9f), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            Spacer(Modifier.height(18.dp))
            OutlinedTextField(amount, { v -> amount = v.filter { it.isDigit() } }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp), label = { Text("Total points") }, leadingIcon = { Icon(painterResource(R.drawable.ic_gift), null, tint = GiftInk) })
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(count, { v -> count = v.filter { it.isDigit() } }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp), label = { Text("How many people") })
            Spacer(Modifier.height(12.dp))
            Text("How it splits", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(lucky, { lucky = true }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Random (lucky)", maxLines = 1) }
                SegmentedButton(!lucky, { lucky = false }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Equal", maxLines = 1) }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(desc, { desc = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp), label = { Text("Message (optional)") })
            Spacer(Modifier.height(18.dp))
            Button({
                if (amt <= 0 || cnt <= 0) { toast(ctx, "Enter points and people"); return@Button }
                busy = true
                scope.launch {
                    try { Api.post("/api/groups/box/drop", obj("conv" to convId, "amount" to amt, "count" to cnt, "type" to (if (lucky) 1 else 2), "desc" to desc, "email" to email)); toast(ctx, "Gift box dropped"); close() }
                    catch (e: ApiError) { busy = false; toast(ctx, e.message ?: "Could not drop the box") }
                }
            }, Modifier.fillMaxWidth().height(52.dp), enabled = !busy, shape = RoundedCornerShape(16.dp)) { Text(if (busy) "Dropping…" else "Drop gift box", style = MaterialTheme.typography.titleMedium) }
            Spacer(Modifier.height(10.dp))
            Text("Random gives each person a random share; equal splits it the same. Uses this account's coins.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
        }
    }
}

// Who took the box and how much, with the totals, and a thank-you you can word yourself.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoxDetailsSheet(info: JSONObject?, boxId: Long, convId: String, email: String, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var thanks by remember { mutableStateOf("Thank you for the gift box") }
    var sending by remember { mutableStateOf(false) }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).imePadding()) {
            Text("Gift box", style = MaterialTheme.typography.titleLarge)
            if (info == null) { Text("Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp)); return@Column }
            Text("${info.optInt("opened")} of ${info.optInt("total")} taken   ·   ${info.optInt("taken")} of ${info.optInt("amount")} points", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
            val recs = info.optJSONArray("records")
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (recs == null || recs.length() == 0) item { Text("No one has taken it yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                else items(recs.length()) { k ->
                    val r = recs.getJSONObject(k)
                    Seg(k, recs.length()) {
                        Avatar(r.optString("image"), r.optString("name"), 36.dp); Spacer(Modifier.width(12.dp))
                        Text(r.optString("name").ifBlank { "Someone" }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${r.optInt("value")} pts", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(thanks, { thanks = it.take(500) }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp), label = { Text("Thank-you message") })
            Spacer(Modifier.height(8.dp))
            Button({
                if (thanks.isBlank()) return@Button
                sending = true
                scope.launch { try { Api.post("/api/groups/box/thank", obj("conv" to convId, "box" to boxId, "content" to thanks, "email" to email)); toast(ctx, "Thanks sent"); close() } catch (e: ApiError) { sending = false; toast(ctx, e.message ?: "Could not send") } }
            }, Modifier.fillMaxWidth().height(48.dp), enabled = !sending, shape = RoundedCornerShape(16.dp)) { Text(if (sending) "Sending…" else "Say thanks") }
        }
    }
}

// A small count of new messages. Grey when the chat is muted, like a normal messenger.
@Composable
private fun UnreadPill(n: Int, muted: Boolean) {
    if (n <= 0) return
    Spacer(Modifier.width(8.dp))
    Surface(color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary, shape = CircleShape) {
        Text(if (n > 99) "99+" else "$n", Modifier.padding(horizontal = 7.dp, vertical = 1.dp), color = if (muted) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatsHome(
    email: String, choices: List<JSONObject>, onSwitch: () -> Unit, sync: Boolean, setSync: (Boolean) -> Unit,
    plus: Boolean, closePlus: () -> Unit, openProfile: (String, String) -> Unit, back: (() -> Unit)?, tab: String, setTab: (String) -> Unit, openAt: (String, String, String, Long) -> Unit, open: (String, String, String) -> Unit,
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
    // "Server" = the language region Mobi answers from. Each one has its own ranking of groups.
    var srv by remember { mutableStateOf("") }
    var srvRank by remember { mutableStateOf(listOf<JSONObject>()) }
    var srvBusy by remember { mutableStateOf(false) }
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
        var tries = 0
        while (true) { load(); tries++; if (data != null || tries >= 4) break; delay(2500L * tries) }
        while (sync) { delay(30000); load() }
    }
    LaunchedEffect(Unit) { try { job = Api.get("/api/groups/job") } catch (_: ApiError) {} }
    LaunchedEffect(srv, email) {
        if (srv.isBlank()) return@LaunchedEffect
        srvBusy = true; srvRank = emptyList()
        try { srvRank = Api.get("/api/groups?lang=$srv" + if (email.isNotBlank()) "&email=" + enc(email) else "").arr("rank").filter { !it.optBoolean("joined") } } catch (_: ApiError) {}
        srvBusy = false
    }
    var polling by remember { mutableStateOf(false) }
    LaunchedEffect(polling) {
        while (polling) { delay(1500); try { job = Api.get("/api/groups/job") } catch (_: ApiError) {}; if (job?.optBoolean("running") != true) { polling = false; load() } }
    }
    fun join(ids: List<String>, emails: Any) = scope.launch {
        try { job = Api.post("/api/groups/join", obj("ids" to JSONArray(ids), "emails" to (if (emails is List<*>) JSONArray(emails) else emails), "lang" to srv)); polling = true }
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

    val lastAt = remember(convs) { (convs?.arr("items") ?: emptyList()).associate { it.optString("id") to it.optLong("at") } }
    val joined = (data?.arr("joined") ?: emptyList()).sortedWith(compareByDescending<JSONObject> { it.optString("id") in ChatPrefs.pinned }.thenByDescending { lastAt[it.optString("id")] ?: 0L })
    val rank0 = (data?.arr("rank") ?: emptyList()).filter { !it.optBoolean("joined") }
    val rank = if (srv.isBlank()) rank0 else srvRank
    val shownRank = rank.filter { qRank.isBlank() || it.optString("name").contains(qRank.trim(), true) }
    val shown = joined.filter { q.isBlank() || it.optString("name").contains(q.trim(), true) }
    val dms = (convs?.arr("items") ?: emptyList()).filter { it.optString("id").startsWith("sc_") }.sortedWith(compareByDescending<JSONObject> { it.optString("id") in ChatPrefs.pinned }.thenByDescending { it.optLong("at") })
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
    var rowMenu by remember { mutableStateOf("") }
    fun RowMute(cid: String, isGroupRow: Boolean) {
        val on = cid !in ChatPrefs.muted
        ChatPrefs.mute(cid, on)
        if (isGroupRow) scope.launch { try { Api.post("/api/groups/config", obj("id" to cid, "mute" to on, "email" to email)) } catch (_: ApiError) {} }
    }
    val nameMap = remember(joined, dms) { (joined.map { it.optString("id") to (it.optString("name") to it.optString("image")) } + dms.map { it.optString("id") to (it.optString("name") to it.optString("image")) }).toMap() }
    // How many new messages each chat has since we last looked inside it.
    val unread = remember(joined, dms, convs) {
        val m = HashMap<String, Int>()
        for (g in joined + dms) {
            val gid = g.optString("id")
            val seen = Api.prefs.getLong("seen_${gid}_$email", 0L)
            if (seen == 0L) continue
            val cached = Local.get("chat_${gid}_$email")?.optJSONArray("messages") ?: continue
            var c = 0
            for (i in 0 until cached.length()) if (cached.getJSONObject(i).optLong("at") > seen) c++
            if (c > 0) m[gid] = c
        }
        m
    }
    var mentionRows by remember(email) { mutableStateOf(listOf<JSONObject>()) }
    LaunchedEffect(tab, email) {
        if (tab != "mentions") return@LaunchedEffect
        val local = withContext(Dispatchers.Default) { scanMentions(email, nameMap) }
        if (mentionRows.isEmpty()) mentionRows = local      // show saved ones at once, only when the list is empty, so it does not reshuffle
        // the server scans every joined group's live feed, so mentions show without opening each chat
        val server = try {
            Api.get("/api/groups/mentions$q1").arr("items").map { m ->
                val conv = m.optString("conv")
                val mem = Local.get("mem_$conv")?.arr("items")?.firstOrNull { it.optString("id") == m.optString("from") }
                val who = m.optString("name").ifBlank { mem?.optString("name").orEmpty() }.ifBlank { "Someone" }
                val pic = m.optString("image").ifBlank { mem?.optString("image").orEmpty() }
                obj("conv" to conv, "id" to m.optLong("id"), "at" to m.optLong("at"), "text" to m.optString("text"),
                    "group" to (nameMap[conv]?.first?.takeIf { it.isNotBlank() } ?: "a group"), "gimage" to (nameMap[conv]?.second ?: ""),
                    "from" to who, "image" to pic)
            }
        } catch (_: ApiError) { emptyList() }
        val merged = (server + local).distinctBy { it.optString("conv") + ":" + it.optLong("id") }.sortedByDescending { it.optLong("at") }
        if (merged.isNotEmpty()) mentionRows = merged
    }
    val commentMentions = allNotes.filter { Regex("mention|tagged|@", RegexOption.IGNORE_CASE).containsMatchIn(it.optString("title") + " " + it.optString("text")) }
    val pending = (notes?.arr("notices") ?: emptyList()).filter { (it.optJSONArray("actions")?.length() ?: 0) > 0 }
    val who = choices.firstOrNull { it.optString("email").equals(email, true) } ?: choices.firstOrNull()
    val running = job?.optBoolean("running") == true
    val acct = email.ifBlank { who?.optString("email") ?: "" }

    Screen("Chats", back, profile = false, onRefresh = { load() }, actions = {
        IconButton({ setTab("mentions"); q = "" }) { Icon(Icons.Rounded.AlternateEmail, "Mentions", tint = if (tab == "mentions") MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Unspecified) }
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
        if (tab == "mentions") {
            if (mentionRows.isEmpty() && commentMentions.isEmpty()) item { Text("No mentions yet", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            items(mentionRows.size, key = { "m_" + mentionRows[it].optString("conv") + "_" + mentionRows[it].optLong("id") }) { k ->
                val m = mentionRows[k]
                Seg(k, mentionRows.size, { openAt(m.optString("conv"), m.optString("group"), m.optString("gimage"), m.optLong("id")) }) {
                    Avatar(m.optString("image"), m.optString("from"), 40.dp); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(m.optString("from"), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
                            Text("  ·  " + m.optString("group"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(m.optString("text").ifBlank { "mentioned you" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(m.optLong("at") * 1000)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (commentMentions.isNotEmpty()) {
                item { SectionTitle("In comments and posts") }
                items(commentMentions.size) { k ->
                    val n = commentMentions[k]; val link = n.optString("url")
                    Seg(k, commentMentions.size, if (link.isNotBlank()) ({ openLink(ctx, link, openProfile) }) else null) {
                        TitleSub(n.optString("title"), n.optString("text"))
                        if (link.isNotBlank()) Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else if (tab == "notices") {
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
            items(dms.size, key = { "d_" + dms[it].optString("id") }) { k ->
                val c = dms[k]
                val dmName = c.optString("name").ifBlank { c.optString("sub").ifBlank { when { c.optString("id").startsWith("nf_") -> "New followers"; c.optString("id").startsWith("csm_") || c.optString("id").startsWith("lsm_") -> "Notices"; else -> "Chat" } } }
                val cid = c.optString("id")
                Box {
                    Seg(k, dms.size, { open(cid, dmName, c.optString("image")) }, Modifier.animateItem(), onLongClick = { rowMenu = cid }) {
                        Avatar(c.optString("image"), dmName, 44.dp); Spacer(Modifier.width(12.dp))
                        TitleSub(dmName, c.optString("text"))
                        if (cid in ChatPrefs.muted) Icon(Icons.Rounded.NotificationsOff, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (cid in ChatPrefs.pinned) Icon(Icons.Rounded.PushPin, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        UnreadPill(unread[cid] ?: 0, cid in ChatPrefs.muted)
                    }
                    RowMenu(rowMenu == cid, { rowMenu = "" }, cid, false) { RowMute(it, false) }
                }
            }
        } else {
            // Joining shows in Processes (the floating button), not here.
            if (shown.isEmpty()) item { Text("No groups yet. Tap + to find and join one.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            items(shown.size, key = { "g_" + shown[it].optString("id") }) { k ->
                val g = shown[k]
                val gid = g.optString("id")
                Box {
                    Seg(k, shown.size, { open(gid, g.optString("name"), g.optString("image")) }, Modifier.animateItem(), onLongClick = { rowMenu = gid }) {
                        Avatar(g.optString("image"), g.optString("name"), 40.dp); Spacer(Modifier.width(12.dp))
                        TitleSub(g.optString("name").ifBlank { "Group" })
                        if (gid in ChatPrefs.muted) Icon(Icons.Rounded.NotificationsOff, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (gid in ChatPrefs.pinned) Icon(Icons.Rounded.PushPin, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        UnreadPill(unread[gid] ?: 0, gid in ChatPrefs.muted)
                    }
                    RowMenu(rowMenu == gid, { rowMenu = "" }, gid, true) { RowMute(it, true) }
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
                    OutlinedButton({ exportFile.launch("liwoo-chats.json") }, Modifier.weight(1f)) { Text("Export", maxLines = 1) }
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
            if (!people) {
                val servers = listOf("" to "My server", "en" to "English", "id" to "Indonesian", "es" to "Spanish", "pt" to "Portuguese", "fr" to "French", "de" to "German", "th" to "Thai", "vi" to "Vietnamese", "ar" to "Arabic")
                androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(servers.size) { i -> FilterChip(srv == servers[i].first, { srv = servers[i].first; qRank = "" }, { Text(servers[i].second, maxLines = 1) }) }
                }
                if (srvBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 6.dp))
            }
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
                if (rank.isEmpty() && !srvBusy) Text("Nothing left to join.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(shownRank.size) { k ->
                        val g = shownRank[k]
                        Seg(k, shownRank.size) {
                            Text("#${g.optInt("rank")}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(40.dp))
                            Avatar(g.optString("image"), g.optString("name"), 40.dp); Spacer(Modifier.width(12.dp))
                            TitleSub(g.optString("name").ifBlank { "Group" }, "${g.optInt("members")} members" + if (g.optBoolean("full")) " · full" else "")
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
private fun ChatPage(id: String, name: String, image: String, email: String, choices: List<JSONObject>, onSwitch: () -> Unit, sync: Boolean, focus: Long, onProfile: (String, String) -> Unit, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val key = "chat_${id}_$email"
    var details by remember { mutableStateOf(false) }
    var focused by remember(id, focus) { mutableLongStateOf(0L) }
    var didFocus by remember(id, focus) { mutableStateOf(false) }
    var data by remember(key) { mutableStateOf(Local.get(key)) }
    // Remember the newest message we have shown, so the chats list knows what counts as new.
    LaunchedEffect(data) {
        val ms = data?.optJSONArray("messages") ?: return@LaunchedEffect
        var mx = 0L; for (i in 0 until ms.length()) mx = maxOf(mx, ms.getJSONObject(i).optLong("at"))
        if (mx > 0) Api.prefs.edit().putLong("seen_${id}_$email", mx).apply()
    }
    var text by remember { mutableStateOf("") }
    var find by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<JSONObject?>(null) }
    val list = rememberLazyListState()
    val who = choices.firstOrNull { it.optString("email").equals(email, true) } ?: choices.firstOrNull()
    // Gift boxes: what we have taken (value, or -1 while opening), the counts per box, the open sheet, the drop sheet.
    val boxClaims = remember(key) { mutableStateMapOf<Long, Int>() }
    val boxInfos = remember(key) { mutableStateMapOf<Long, JSONObject>() }
    var showBox by remember { mutableLongStateOf(0L) }
    var dropOpen by remember { mutableStateOf(false) }
    fun loadBox(boxId: Long) { if (boxId == 0L) return; scope.launch { try { boxInfos[boxId] = Api.get("/api/groups/box?id=$boxId" + if (email.isNotBlank()) "&email=" + enc(email) else "") } catch (_: ApiError) {} } }
    fun claimBox(boxId: Long) {
        if (boxId == 0L || boxClaims.containsKey(boxId)) return
        boxClaims[boxId] = -1
        scope.launch {
            try { val r = Api.post("/api/groups/box/open", obj("id" to boxId, "conv" to id, "email" to email)); val v = r.optInt("value"); boxClaims[boxId] = v; toast(ctx, if (v > 0) "Got $v points" else "Opened"); loadBox(boxId) }
            catch (e: ApiError) { boxClaims.remove(boxId); toast(ctx, e.message ?: "Could not open the box") }
        }
    }
    suspend fun load() {
        try {
            val d = Api.get("/api/groups/chat?id=" + enc(id) + if (email.isNotBlank()) "&email=" + enc(email) else "")
            val merged = mergeChat(data, d)
            if (merged.optJSONArray("messages")?.toString() != data?.optJSONArray("messages")?.toString()) { data = merged; Local.putChat(key, merged) }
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
        if (mem.isEmpty() || sync || mem.firstOrNull()?.has("role") != true) try {
            val d = Api.get("/api/groups/members?id=" + enc(id) + if (email.isNotBlank()) "&email=" + enc(email) else "")
            if (d.arr("items").isNotEmpty()) { Local.put("mem_$id", d); mem = d.arr("items") }
        } catch (_: ApiError) {}
    }
    val byId = remember(mem) { mem.associateBy { it.optString("id") } }
    val ownUid = data?.optString("me").orEmpty().ifBlank { (choices.firstOrNull { it.optString("email").equals(email, true) } ?: choices.firstOrNull())?.optString("uid").orEmpty() }
    if (details) GroupDetails(id, name, image, email, mem, ownUid, { details = false }, onProfile) { mem = it }
    if (dropOpen) DropBoxScreen(id, email) { dropOpen = false }
    if (showBox != 0L) BoxDetailsSheet(boxInfos[showBox], showBox, id, email) { showBox = 0L }
    val isGroup = id.startsWith("gc_")
    val myRole = mem.firstOrNull { it.optString("id") == ownUid }?.optInt("role") ?: 0
    val canModerate = isGroup && myRole >= 1
    fun act(path: String, body: JSONObject, okMsg: String) { scope.launch { try { Api.post(path, body); toast(ctx, okMsg); data = Local.get(key) } catch (e: ApiError) { toast(ctx, e.message ?: "Mobi refused that") } } }
    val all = data?.arr("messages") ?: emptyList()
    val msgs = if (q.isBlank()) all else all.filter { it.optString("text").contains(q.trim(), true) }
    LaunchedEffect(msgs.size, q) {
        if (msgs.isEmpty() || q.isNotBlank()) return@LaunchedEffect
        if (focus > 0L && !didFocus) {
            val i = msgs.indexOfFirst { it.optLong("id") == focus }
            if (i >= 0) { didFocus = true; list.scrollToItem(maxOf(0, i - 1)); focused = focus; delay(2600); focused = 0L; return@LaunchedEffect }
        }
        if (focus <= 0L || didFocus.not() && msgs.none { it.optLong("id") == focus }) list.scrollToItem(msgs.size - 1)
    }
    Scaffold(
        modifier = Modifier.glassBackdrop(chat = true),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background.copy(alpha = 0.84f)),
                title = {
                    if (find) OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search") })
                    else Row(Modifier.clip(RoundedCornerShape(14.dp)).clickable { if (id.startsWith("gc_")) details = true }.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(image, name, 36.dp); Spacer(Modifier.width(10.dp))
                        Column {
                            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            if (id.startsWith("gc_") && mem.isNotEmpty()) Text("${mem.size} members", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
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
                if (text.trimStart().startsWith("/") && !recording) {
                    val cmd = isAgentCmd(text.trim())
                    Surface(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Shield, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                            Spacer(Modifier.width(6.dp))
                            Text(if (cmd) "Private command — steers the agent, not sent to them" else "/cc <how to handle this chat> · /ccall · /active 9-23 · /pause · /resume", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 2)
                        }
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
                            IconButton({ dropOpen = true }) { Icon(painterResource(R.drawable.ic_gift), "Drop a gift box", tint = GiftInk) }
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
                        // An operator command (/cc, /ccall, /active, /pause, /resume, /help) steers the agent
                        // privately: it is NOT sent to the other person. Everything else is a normal message.
                        if (isAgentCmd(t)) scope.launch {
                            try {
                                val r = Api.post("/api/agent/cmd", obj("email" to email, "conv" to id, "text" to t))
                                toast(ctx, r.optString("message").ifBlank { if (r.optBoolean("ok")) "Done" else "Not a command" })
                                if (r.optBoolean("ok")) text = ""
                            } catch (e: ApiError) { toast(ctx, e.message ?: "Command failed") }
                        } else if (t.isNotEmpty()) scope.launch {
                            try {
                                val rn = if (rp != null) byId[rp.optString("from")]?.optString("name").orEmpty() else ""
                                val full = if (rp != null && rn.isNotBlank() && !t.startsWith("@")) "@$rn : $t" else t
                                val body = obj("id" to id, "text" to full, "email" to email)
                                if (rp != null) body.put("reply", obj("id" to rp.optLong("id"), "text" to rp.optString("text"), "type" to rp.optInt("type", 2)))
                                Api.post("/api/groups/send", body); text = ""; replyTo = null; load()
                            } catch (e: ApiError) { toast(ctx, e.message ?: "Not sent") }
                        }
                    }) { Icon(if (isAgentCmd(text.trim())) Icons.Rounded.Shield else Icons.AutoMirrored.Rounded.Send, if (isAgentCmd(text.trim())) "Run command" else "Send") }
                }
            } }
        },
    ) { pad ->
        if (loading && data == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = pad.calculateTopPadding()))
        LazyColumn(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()), state = list, contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 12.dp + pad.calculateBottomPadding()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (msgs.isEmpty() && !(loading && data == null)) item {
                Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                    Text(if (q.isNotBlank()) "No messages match." else "No messages yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(msgs.size, key = { val mi = msgs[it].optString("id"); if (mi.isNotBlank()) mi else "row_$it" }) { k ->
                val m = msgs[k]
                val type = m.optInt("type")
                val mine = ownUid.isNotBlank() && m.optString("from") == ownUid
                val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
                val sender = byId[m.optString("from")]
                val nm = m.optString("name").ifBlank { sender?.optString("name").orEmpty() }.ifBlank { "User" }
                val senderImg = m.optString("senderImage").ifBlank { sender?.optString("image").orEmpty() }
                if (type != 2 && type != 3 && type != 5 && type != 7) {
                    val note = m.optString("text").ifBlank { m.optString("sub") }
                    if (note.isNotBlank()) Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                        Text(note, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)).padding(10.dp, 4.dp))
                    }
                } else {
                    var drag by remember { mutableFloatStateOf(0f) }
                    var menu by remember { mutableStateOf(false) }
                    var retractAsk by remember { mutableStateOf(false) }
                    val shift by animateFloatAsState(drag, label = "swipe")
                    val hl = m.optLong("id") == focused
                    val bubble by animateColorAsState(if (hl) MaterialTheme.colorScheme.tertiaryContainer else if (mine) (if (dark) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.primary) else MaterialTheme.colorScheme.surfaceContainerHighest, label = "bubble")
                    val onBubble = if (hl) MaterialTheme.colorScheme.onTertiaryContainer else if (mine) (if (dark) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onPrimary) else MaterialTheme.colorScheme.onSurface
                    val accent = if (mine) onBubble else MaterialTheme.colorScheme.primary
                    Box(Modifier.fillMaxWidth()) {
                        if (shift > 24f) Icon(Icons.AutoMirrored.Rounded.Reply, null, Modifier.align(Alignment.CenterStart).padding(start = 6.dp), tint = MaterialTheme.colorScheme.primary)
                        Row(
                            Modifier.align(if (mine) Alignment.CenterEnd else Alignment.CenterStart).offset { IntOffset(shift.roundToInt(), 0) }
                                .pointerInput(Unit) { detectHorizontalDragGestures(onDragEnd = { if (drag > 110f) replyTo = m; drag = 0f }, onDragCancel = { drag = 0f }) { _, amount -> drag = (drag + amount).coerceIn(0f, 150f) } }
                                .pointerInput(type) { detectTapGestures(onLongPress = { menu = true }, onTap = { if (type == 7) { val b = m.optLong("box"); if (b != 0L) claimBox(b) } }) },
                            verticalAlignment = Alignment.Top,
                        ) {
                            if (!mine) { Box(Modifier.clip(CircleShape).clickable { val fid = m.optString("from"); if (fid.isNotBlank()) onProfile(fid, nm) }) { Avatar(senderImg, nm, 36.dp) }; Spacer(Modifier.width(8.dp)) }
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
                                            val boxId = m.optLong("box")
                                            val got = boxClaims[boxId]
                                            val info = boxInfos[boxId]
                                            LaunchedEffect(boxId) { if (boxId != 0L && info == null) loadBox(boxId) }
                                            Column(
                                                Modifier.clip(RoundedCornerShape(14.dp))
                                                    .background(Brush.verticalGradient(listOf(GiftA, GiftB)))
                                                    .clickable(enabled = boxId != 0L && got == null) { claimBox(boxId) }
                                                    .padding(14.dp, 12.dp).widthIn(min = 170.dp),
                                            ) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Box(Modifier.size(42.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_gift), null, tint = Color.White, modifier = Modifier.size(26.dp)) }
                                                    Spacer(Modifier.width(12.dp))
                                                    Column(Modifier.weight(1f)) {
                                                        Text(m.optString("sub").ifBlank { "Gift box" }, style = MaterialTheme.typography.titleSmall, color = Color.White)
                                                        Text(when { got != null && got > 0 -> "You got $got points"; got == -1 -> "Opening…"; got != null -> "Opened"; else -> m.optString("text").ifBlank { "Tap to open" } }, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.9f))
                                                    }
                                                }
                                                if (info != null) {
                                                    Spacer(Modifier.height(8.dp))
                                                    Text("${info.optInt("opened")}/${info.optInt("total")} taken · ${info.optInt("taken")}/${info.optInt("amount")} pts", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.85f))
                                                }
                                                Spacer(Modifier.height(6.dp))
                                                Text("See who got what", style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { loadBox(boxId); showBox = boxId }.padding(vertical = 2.dp))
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
                                    if (isGroup && canModerate && !m.optBoolean("gone")) DropdownMenuItem(text = { Text(if (m.optBoolean("pinned")) "Unpin" else "Pin") }, leadingIcon = { Icon(Icons.Rounded.PushPin, null) }, onClick = { menu = false; act("/api/groups/pin", obj("id" to id, "messageId" to m.optLong("id"), "on" to !m.optBoolean("pinned"), "email" to email), "Done") })
                                    if (isGroup && (mine || canModerate) && !m.optBoolean("gone")) DropdownMenuItem(text = { Text("Delete for everyone", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) }, onClick = { menu = false; retractAsk = true })
                                }
                                if (retractAsk) AlertDialog({ retractAsk = false }, title = { Text("Delete for everyone?") }, text = { Text("This message will be removed for everyone in the group. This cannot be undone.") },
                                    confirmButton = { TextButton({ retractAsk = false; act("/api/groups/retract", obj("id" to id, "messageId" to m.optLong("id"), "email" to email), "Deleted") }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
                                    dismissButton = { TextButton({ retractAsk = false }) { Text("Cancel") } })
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Tap the header of a group: its picture, name and id, the owner and admins first, then everyone else.
 *  The owner and admins can tap a member to make them admin, remove them, or open their profile. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupDetails(id: String, name: String, image: String, email: String, members: List<JSONObject>, ownUid: String, close: () -> Unit, onProfile: (String, String) -> Unit, setMembers: (List<JSONObject>) -> Unit) {
    var q by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val myRole = members.firstOrNull { it.optString("id") == ownUid }?.optInt("role") ?: 0
    val canModerate = myRole >= 1
    val owners = members.filter { it.optInt("role") == 1 }
    val admins = members.filter { it.optInt("role") > 1 }
    val rest = members.filter { it.optInt("role") <= 0 && (q.isBlank() || it.optString("name").contains(q.trim(), true)) }
    var leaveAsk by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<JSONObject?>(null) }
    fun refreshMem() { scope.launch { try { setMembers(Api.get("/api/groups/members?id=" + enc(id) + if (email.isNotBlank()) "&email=" + enc(email) else "").arr("items")) } catch (_: ApiError) {} } }
    fun run(path: String, body: JSONObject, okMsg: String) { scope.launch { try { Api.post(path, body); toast(ctx, okMsg); refreshMem() } catch (e: ApiError) { toast(ctx, e.message ?: "Mobi refused that") } }; picked = null }

    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxHeight(0.94f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(image, name, 88.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(name, style = MaterialTheme.typography.titleLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text(if (members.isEmpty()) "Loading members" else "${members.size} members" + if (canModerate) (if (myRole == 1) " · you are the owner" else " · you are an admin") else "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("ID " + id.removePrefix("gc_"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clickable {
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("group id", id.removePrefix("gc_"))); toast(ctx, "Copied")
                    }.padding(6.dp))
                    Spacer(Modifier.height(4.dp))
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val pinned = id in ChatPrefs.pinned
                        val muted = id in ChatPrefs.muted
                        OutlinedButton({ ChatPrefs.pin(id, !pinned) }, Modifier.weight(1f)) { Icon(Icons.Rounded.PushPin, null, Modifier.size(18.dp), tint = if (pinned) MaterialTheme.colorScheme.primary else LocalContentColor.current); Spacer(Modifier.width(6.dp)); Text(if (pinned) "Pinned" else "Pin to top", maxLines = 1) }
                        OutlinedButton({ val on = !muted; ChatPrefs.mute(id, on); scope.launch { try { Api.post("/api/groups/config", obj("id" to id, "mute" to on, "email" to email)) } catch (_: ApiError) {} } }, Modifier.weight(1f)) { Icon(if (muted) Icons.Rounded.NotificationsOff else Icons.Rounded.Notifications, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (muted) "Muted" else "Mute", maxLines = 1) }
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton({ leaveAsk = true }) { Icon(Icons.AutoMirrored.Rounded.Logout, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Leave group") }
                }
            }
            if (owners.isNotEmpty()) { item { SectionTitle("Owner") }; items(owners.size) { k -> MemberRow(owners[k], k, owners.size, Icons.Rounded.Star, ownUid, canModerate, myRole) { picked = it } } }
            if (admins.isNotEmpty()) { item { SectionTitle("Admins") }; items(admins.size) { k -> MemberRow(admins[k], k, admins.size, Icons.Rounded.Shield, ownUid, canModerate, myRole) { picked = it } } }
            item {
                SectionTitle("Members")
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(bottom = 6.dp), singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text("Search members") })
            }
            items(rest.size, key = { "mb_" + rest[it].optString("id") }) { k -> MemberRow(rest[k], k, rest.size, null, ownUid, canModerate, myRole) { picked = it } }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    val u = picked
    if (u != null) {
        val uid = u.optString("id"); val uname = u.optString("name").ifBlank { uid }; val urole = u.optInt("role")
        var kickAsk by remember { mutableStateOf(false) }
        ModalBottomSheet({ picked = null }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) { Avatar(u.optString("image"), uname, 48.dp); Spacer(Modifier.width(12.dp)); Text(uname, style = MaterialTheme.typography.titleMedium) }
                Seg(0, if (canModerate && myRole == 1 && uid != ownUid) 3 else 1, { picked = null; onProfile(uid, uname) }) { Icon(Icons.Rounded.Person, null); Spacer(Modifier.width(12.dp)); Text("Open profile") }
                // only the owner can set or remove admins and remove members
                if (canModerate && myRole == 1 && uid != ownUid) {
                    Seg(1, 3, { run("/api/groups/admin", obj("id" to id, "userIds" to uid, "on" to (urole <= 0), "email" to email), "Done") }) { Icon(Icons.Rounded.Shield, null); Spacer(Modifier.width(12.dp)); Text(if (urole > 0) "Remove as admin" else "Make admin") }
                    Seg(2, 3, { kickAsk = true }) { Icon(Icons.Rounded.PersonRemove, null, tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(12.dp)); Text("Remove from group", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        if (kickAsk) AlertDialog({ kickAsk = false }, title = { Text("Remove from group?") }, text = { Text("$uname will be removed from this group.") },
            confirmButton = { TextButton({ kickAsk = false; run("/api/groups/kick", obj("id" to id, "userIds" to uid, "email" to email), "Removed") }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ kickAsk = false }) { Text("Cancel") } })
    }
    if (leaveAsk) AlertDialog({ leaveAsk = false }, title = { Text("Leave this group?") }, text = { Text("You will stop getting its messages. You can join again later.") },
        confirmButton = { TextButton({ leaveAsk = false; scope.launch { try { Api.post("/api/groups/quit", obj("id" to id, "email" to email)); toast(ctx, "Left the group"); close() } catch (e: ApiError) { toast(ctx, e.message ?: "Mobi refused that") } } }) { Text("Leave", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ leaveAsk = false }) { Text("Cancel") } })
}

@Composable
private fun MemberRow(u: JSONObject, i: Int, n: Int, badge: androidx.compose.ui.graphics.vector.ImageVector?, ownUid: String, canModerate: Boolean, myRole: Int, onPick: (JSONObject) -> Unit) {
    Seg(i, n, { onPick(u) }) {
        Avatar(u.optString("image"), u.optString("name"), 40.dp); Spacer(Modifier.width(12.dp))
        TitleSub(u.optString("name").ifBlank { u.optString("id") } + if (u.optString("id") == ownUid) " (you)" else "", if (u.optInt("level") > 0) "Level ${u.optInt("level")}" else "")
        if (badge != null) Icon(badge, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

/** Long-press a chat or group row: pin it to the top, or silence it. */
@Composable
private fun RowMenu(open: Boolean, close: () -> Unit, id: String, isGroup: Boolean, onMute: (String) -> Unit) {
    DropdownMenu(open, close) {
        val pinned = id in ChatPrefs.pinned
        val muted = id in ChatPrefs.muted
        DropdownMenuItem(text = { Text(if (pinned) "Unpin from top" else "Pin to top") }, leadingIcon = { Icon(Icons.Rounded.PushPin, null) }, onClick = { close(); ChatPrefs.pin(id, !pinned) })
        DropdownMenuItem(text = { Text(if (muted) "Unmute" else "Mute") }, leadingIcon = { Icon(if (muted) Icons.Rounded.Notifications else Icons.Rounded.NotificationsOff, null) }, onClick = { close(); onMute(id) })
    }
}
