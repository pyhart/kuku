package com.ryanjr.app

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.painterResource
import androidx.activity.compose.BackHandler
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AccountsScreen(create: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val data by rememberPoll("/api/accounts", 3000)
    val bulk by rememberPoll("/api/accounts/create/bulk/status", 1500)
    var importDlg by remember { mutableStateOf(false) }
    var removeAsk by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<JSONObject?>(null) }
    fun act(path: String, body: JSONObject = JSONObject()) = scope.launch { try { Api.post(path, body) } catch (e: ApiError) { toast(ctx, e.message ?: "") } }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            try {
                val t = ctx.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) }
                val r = Api.post("/api/accounts/import", obj("text" to t)); toast(ctx, "Added ${r.optInt("added")}, updated ${r.optInt("updated")}")
            } catch (e: Exception) { toast(ctx, (e as? ApiError)?.message ?: "Could not read the file") }
        }
    }
    if (importDlg) {
        var t by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { importDlg = false }, title = { Text("Add accounts") },
            text = { Column { OutlinedTextField(t, { t = it }, minLines = 5, maxLines = 8, placeholder = { Text("email:password") }); TextButton({ pickFile.launch("text/*") }) { Text("From a file") } } },
            confirmButton = { TextButton({ act("/api/accounts/import", obj("text" to t, "login" to true)); importDlg = false }) { Text("Add") } })
    }
    removeAsk?.let { sc -> Confirm(if (sc == "all") "Remove ALL accounts?" else "Remove all failed accounts?", { act("/api/accounts/remove", obj("scope" to sc)); removeAsk = null }, { removeAsk = null }) }
    edit?.let { a -> AccountDialog(a) { edit = null } }
    val d = data
    val b = bulk
    NotifyOnFinish(b?.optBoolean("running") == true, "Account creation finished")
    var aq by remember { mutableStateOf("") }
    val sortMode = rememberSortMode()
    var stf by remember { mutableStateOf("all") }
    Screen("Accounts", profile = false, actions = {
        IconButton({ importDlg = true }) { Icon(Icons.Rounded.Add, "Add") }
        IconButton(create) { Icon(Icons.Rounded.PersonAdd, "Create") }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Log in pending") }, { menu = false; act("/api/accounts/login", obj("scope" to "pending")) })
                DropdownMenuItem({ Text("Log in failed again") }, { menu = false; act("/api/accounts/login", obj("scope" to "failed")) })
                DropdownMenuItem({ Text("Log in all again") }, { menu = false; act("/api/accounts/login", obj("scope" to "all")) })
                DropdownMenuItem({ Text("Stop logging in") }, { menu = false; act("/api/accounts/stop") })
                DropdownMenuItem({ Text("Remove failed") }, { menu = false; removeAsk = "failed" })
                DropdownMenuItem({ Text("Remove all") }, { menu = false; removeAsk = "all" })
            }
        }
    }) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Total", fmt(d?.optInt("total") ?: 0), Modifier.weight(1f))
                StatTile("Active", fmt(d?.optInt("active") ?: 0), Modifier.weight(1f))
                StatTile("Failed", fmt(d?.optInt("failed") ?: 0), Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
        }
        val every = d?.arr("accounts") ?: emptyList()
        val list = sortAccts(every.filter { matchesAcct(it, aq) && (stf == "all" || it.optString("status") == stf) }, sortMode.value)
        item {
            AcctFilter(aq, { aq = it }, sortMode, list.size, every.size)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("all" to "All", "ok" to "Active", "failed" to "Failed", "pending" to "Pending").forEach { (k, l) -> FilterChip(stf == k, { stf = k }, { Text(l) }) }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (list.isEmpty()) item { Text("No accounts yet. Add one with the + button.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        items(list.size) { i ->
            val a = list[i]
            Seg(i, list.size, onClick = { AcctRecent.touch(a.optString("email")); edit = a }, card = true) {
                Avatar(null, a.optString("nickname").ifBlank { a.optString("email") }, 40.dp)
                Spacer(Modifier.width(12.dp))
                TitleSub(a.optString("nickname").ifBlank { a.optString("email") }, if (a.optString("status") == "ok") a.optString("email") else a.optString("label").ifBlank { a.optString("status") })
                val st = a.optString("status")
                Icon(if (st == "ok") Icons.Rounded.CheckCircle else if (st == "failed") Icons.Rounded.ErrorOutline else Icons.Rounded.HourglassEmpty, st,
                    tint = if (st == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** Change a worker's name and picture, or remove it. */
@Composable
fun AccountDialog(a: JSONObject, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(a.optString("nickname")) }
    var err by remember { mutableStateOf("") }
    var image by remember { mutableStateOf("") }
    var imageName by remember { mutableStateOf("") }
    var owner by remember { mutableStateOf(a.optString("owner")) }
    var users by remember { mutableStateOf(listOf<JSONObject>()) }
    var ownerMenu by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (Access.admin) try { users = Api.get("/api/users").arr("users") } catch (_: ApiError) {} }
    fun assignTo(uid: String) { scope.launch { try { Api.post("/api/accounts/assign", obj("emails" to org.json.JSONArray(listOf(a.optString("email"))), "user" to uid)); owner = uid; toast(ctx, if (uid.isBlank()) "Back to admin pool" else "Given to $uid") } catch (e: ApiError) { err = e.message ?: "" } } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) try {
            image = Base64.encodeToString(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }, Base64.NO_WRAP); imageName = "picture.jpg"
        } catch (_: Exception) { err = "Could not read the picture" }
    }
    AlertDialog(onDismissRequest = close, title = { Text(a.optString("email"), maxLines = 1) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(30) }, singleLine = true, label = { Text("Name") })
                OutlinedButton({ pick.launch("image/*") }) { Icon(Icons.Rounded.Image, null); Spacer(Modifier.width(8.dp)); Text(if (image.isBlank()) "Choose a picture" else "Picture chosen") }
                if (Access.admin) {
                    val ownerLabel = if (owner.isBlank()) "Admin (shared)" else owner
                    Box {
                        OutlinedButton({ ownerMenu = true }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Person, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Owner: $ownerLabel", maxLines = 1) }
                        DropdownMenu(ownerMenu, { ownerMenu = false }) {
                            DropdownMenuItem({ Text("Admin (shared)") }, { ownerMenu = false; assignTo("") })
                            users.filter { it.optString("role") != "admin" }.forEach { u -> DropdownMenuItem({ Text(u.optString("id")) }, { ownerMenu = false; assignTo(u.optString("id")) }) }
                        }
                    }
                }
                ErrorLine(err)
            }
        },
        confirmButton = {
            TextButton({
                scope.launch {
                    try {
                        val r = Api.post("/api/accounts/profile", obj("email" to a.optString("email"), "nickname" to name, "image" to image, "imageName" to imageName))
                        if (r.has("ok") && !r.optBoolean("ok")) err = r.optString("message") else close()
                    } catch (e: ApiError) { err = e.message ?: "" }
                }
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton({ scope.launch { try { Api.post("/api/accounts/remove", obj("emails" to org.json.JSONArray(listOf(a.optString("email"))))); close() } catch (e: ApiError) { err = e.message ?: "" } } }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
        })
}

/** Create one or many accounts: the same form as the website. */
@Composable
fun CreateScreen(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var info by remember { mutableStateOf<JSONObject?>(null) }
    var name by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var count by remember { mutableStateOf("1") }
    var par by remember { mutableStateOf("1") }
    var err by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var src by remember { mutableStateOf("kuku") }
    var gm by remember { mutableStateOf<JSONObject?>(null) }
    var gmMail by remember { mutableStateOf("") }
    var gmPw by remember { mutableStateOf("") }
    var ownMail by remember { mutableStateOf("") }
    var ownCode by remember { mutableStateOf("") }
    var ownSent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val bulk by rememberPoll("/api/accounts/create/bulk/status", 1500)
    fun pick(k: String) { src = k; scope.launch { try { if (k != "own") gm = Api.post("/api/gmail", obj("use" to (k == "gmail"))) else gm = Api.post("/api/gmail", obj("use" to false)) } catch (_: ApiError) {} } }
    LaunchedEffect(Unit) { try { val g = Api.get("/api/gmail"); gm = g; gmMail = g.optString("email"); if (g.optBoolean("use")) src = "gmail" } catch (_: ApiError) {} }
    fun load() = scope.launch {
        try {
            val i = Api.get("/api/accounts/create/info"); info = i
            if (pass.isBlank()) pass = i.optString("password")
            if (domain.isBlank()) domain = i.optString("last")
        } catch (e: ApiError) { err = e.message ?: ""; info = null }
    }
    LaunchedEffect(Unit) { load() }
    val i = info
    val ready = i?.optBoolean("ready") == true
    val domains = i?.let { x -> x.strs("domains").filter { it !in x.strs("off") && it !in x.strs("blocked") } } ?: emptyList()
    val running = bulk?.optBoolean("running") == true
    NotifyOnFinish(running, "Account creation finished")
    Screen("Create accounts", back, actions = {
        Icon(if (ready) Icons.Rounded.Link else Icons.Rounded.LinkOff, if (ready) "Mail service connected" else "Mail service not connected", Modifier.padding(horizontal = 12.dp), tint = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
    }) {
        val b = bulk
        item {
            val srcs = listOf("kuku" to "Temp mail", "gmail" to "Gmail", "own" to "Own email")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) { srcs.forEachIndexed { k, (id, l) -> SegmentedButton(src == id, { pick(id) }, SegmentedButtonDefaults.itemShape(k, srcs.size)) { Text(l, maxLines = 1, style = MaterialTheme.typography.labelMedium) } } }
            Spacer(Modifier.height(12.dp))
            val gHas = gm?.optBoolean("has") == true
            if (src == "gmail" && !gHas) {
                OutlinedTextField(gmMail, { gmMail = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Gmail address") })
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(gmPw, { gmPw = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Google app password") }, visualTransformation = PasswordVisualTransformation())
                Spacer(Modifier.height(8.dp))
                Button({ busy = true; err = ""; scope.launch { try { gm = Api.post("/api/gmail", obj("email" to gmMail, "password" to gmPw)); gmPw = "" } catch (e: ApiError) { err = e.message ?: "" }; busy = false } }, Modifier.fillMaxWidth(), enabled = !busy && gmMail.isNotBlank() && gmPw.isNotBlank()) { Text(if (busy) "Checking" else "Save Gmail") }
                ErrorLine(err)
            } else if (src == "own") {
                OutlinedTextField(ownMail, { ownMail = it.trim(); ownSent = false }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Email") })
                Spacer(Modifier.height(8.dp))
                OutlinedButton({ busy = true; err = ""; scope.launch { try { Api.post("/api/accounts/create/manual/send", obj("email" to ownMail)); ownSent = true } catch (e: ApiError) { err = e.message ?: "" }; busy = false } }, Modifier.fillMaxWidth(), enabled = !busy && ownMail.contains("@")) { Text(if (ownSent) "Send the code again" else "Send code") }
                if (ownSent) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(ownCode, { ownCode = it.filter(Char::isDigit) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Code") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password for the account") })
                    Spacer(Modifier.height(8.dp))
                    Button({ busy = true; err = ""; scope.launch { try { val r = Api.post("/api/accounts/create/manual/finish", obj("email" to ownMail, "code" to ownCode, "password" to pass.trim())); toast(ctx, "Created " + r.optString("email")); ownSent = false; ownCode = ""; ownMail = "" } catch (e: ApiError) { err = e.message ?: "" }; busy = false } }, Modifier.fillMaxWidth(), enabled = !busy && ownCode.length >= 4) { Text(if (busy) "Creating" else "Create account") }
                }
                ErrorLine(err)
            }
            if (src == "kuku" && i != null && !ready) {
                ErrorLine(i.optString("problem").ifBlank { "The mail service is not connected." })
                OutlinedButton({ scope.launch { try { Api.post("/api/accounts/create/start", JSONObject()); load() } catch (e: ApiError) { err = e.message ?: "" } } }) { Text("Start the mail service") }
                Spacer(Modifier.height(8.dp))
            }
            val showForm = src == "kuku" || (src == "gmail" && gHas)
            if (showForm && src == "gmail") { IconRow(0, 1, Icons.Rounded.AlternateEmail, "Next address", (gm?.optString("email") ?: "").substringBefore("@") + "+" + gm?.optString("tag") + gm?.optInt("next") + "@gmail.com"); Spacer(Modifier.height(8.dp)) }
            if (showForm && src == "kuku") {
            if (count == "1") { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name (optional)") }); Spacer(Modifier.height(8.dp)) }
            Box {
                OutlinedButton({ menu = true }, Modifier.fillMaxWidth()) { Text(domain.ifBlank { "Pick a domain" }, maxLines = 1, modifier = Modifier.weight(1f)); Icon(Icons.Rounded.ArrowDropDown, null) }
                DropdownMenu(menu, { menu = false }) { domains.forEach { d -> DropdownMenuItem({ Text(d) }, { domain = d; menu = false }) } }
            }
            Spacer(Modifier.height(8.dp))
            }
            if (showForm) {
            OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password for new accounts") })
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(count, { count = it.filter(Char::isDigit) }, Modifier.weight(1f), singleLine = true, label = { Text("How many") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(par, { par = it.filter(Char::isDigit) }, Modifier.weight(1f), singleLine = true, label = { Text("At once") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            ErrorLine(err)
            Spacer(Modifier.height(12.dp))
            Button({
                err = ""
                scope.launch {
                    try {
                        if (running) Api.post("/api/accounts/create/bulk/stop")
                        else {
                            if (src == "kuku" && domain.isBlank()) { err = "Pick a domain (or switch one on in Settings)."; return@launch }
                            val n = (count.toIntOrNull() ?: 1).coerceIn(1, 200)
                            Api.post("/api/accounts/create/bulk", obj("count" to n, "parallel" to (par.toIntOrNull() ?: 1).coerceIn(1, 10), "name" to if (n == 1) name.trim() else "", "domain" to domain, "password" to pass.trim()))
                            name = ""
                        }
                    } catch (e: ApiError) { err = e.message ?: "" }
                }
            }, Modifier.fillMaxWidth(), enabled = running || ready || src == "gmail") { Text(if (running) "Stop" else "Create account") }
            }
        }
    }
}

@Composable
fun HistoryScreen(back: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf(listOf<JSONObject>()) }
    var ask by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { try { items = Api.get("/api/history").arr("items") } catch (_: ApiError) {} }
    if (ask) Confirm("Clear the history?", { ask = false; scope.launch { try { Api.post("/api/history/clear"); items = emptyList() } catch (_: ApiError) {} } }, { ask = false })
    val df = remember { SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()) }
    Screen("History", back, actions = { IconButton({ ask = true }) { Icon(Icons.Rounded.DeleteOutline, "Clear") } }) {
        if (items.isEmpty()) item { Text("Nothing here yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        items(items.size) { i ->
            val h = items[i]
            Seg(i, items.size) {
                Cover(h.optString("cover"), 40.dp, 54.dp)
                Spacer(Modifier.width(12.dp))
                TitleSub(h.optString("title").ifBlank { h.optString("kind") }, "${h.optString("kind")} · ${fmt(h.optLong("ok"))}/${fmt(h.optLong("total"))} · ${df.format(Date(h.optLong("at")))}")
            }
        }
    }
}

/** Profile: the Mobi session this app uses, the main account (search only), and numbers from your runs. */
@Composable
fun MeScreen(back: (() -> Unit)?, openList: (String) -> Unit = {}, go: (String) -> Unit = {}, startEdit: Boolean = false) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    // Start from the last saved copy so the profile shows at once and never blinks when nothing changed.
    var main by remember { mutableStateOf<JSONObject?>(runCatching { JSONObject(Api.prefs.getString("mine_main", "") ?: "") }.getOrNull()) }
    var sess by remember { mutableStateOf<JSONObject?>(null) }
    var prof by remember { mutableStateOf<JSONObject?>(null) }
    var hist by remember { mutableStateOf(listOf<JSONObject>()) }
    var people by remember { mutableIntStateOf(Api.prefs.getInt("mine_people", 0)) }
    var myInfo by remember(Me.uid) { mutableStateOf<JSONObject?>(runCatching { JSONObject(Api.prefs.getString("mine_info_" + Me.uid, "") ?: "") }.getOrNull()) }
    var token by remember { mutableStateOf("") }
    var loginDlg by remember { mutableStateOf(false) }
    var sessDlg by remember { mutableStateOf(false) }
    var editOpen by remember { mutableStateOf(startEdit) }
    var switchOpen by remember { mutableStateOf(false) }
    var nameDlg by remember { mutableStateOf(false) }
    var outAsk by remember { mutableStateOf(false) }
    var sessOut by remember { mutableStateOf(false) }
    fun load() = scope.launch {
        try { main = Api.get("/api/main").also { Api.prefs.edit().putString("mine_main", it.toString()).apply() } } catch (_: ApiError) {}
        try { people = Api.get("/api/people/members").optInt("people").also { Api.prefs.edit().putInt("mine_people", it).apply() } } catch (_: ApiError) {}
        Me.refresh()
        if (Me.uid.isNotBlank()) try { val fresh = Api.get("/api/people/user?id=" + Api.enc(Me.uid)); myInfo = fresh; Api.prefs.edit().putString("mine_info_" + Me.uid, fresh.toString()).apply() } catch (_: ApiError) {}
        try { hist = Api.get("/api/history").arr("items") } catch (_: ApiError) {}
    }
    LaunchedEffect(Unit) { load() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            try {
                val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                Api.post("/api/main/profile", obj("nickname" to (main?.optString("nickname") ?: ""), "image" to "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)))
                load()
            } catch (e: Exception) { toast(ctx, (e as? ApiError)?.message ?: "Could not save") }
        }
    }
    if (loginDlg) {
        var e by remember { mutableStateOf("") }; var p by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { loginDlg = false }, title = { Text("Main account") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(e, { e = it }, singleLine = true, label = { Text("Email") })
                OutlinedTextField(p, { p = it }, singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation())
                ErrorLine(err) } },
            confirmButton = { TextButton({ scope.launch { try { Api.post("/api/main/login", obj("email" to e, "password" to p)); loginDlg = false; load() } catch (x: ApiError) { err = x.message ?: "" } } }) { Text("Log in") } })
    }
    if (sessDlg) SessionDialog({ sessDlg = false; load() })
    if (switchOpen) AccountPicker(Me.email, { switchOpen = false }, main = true) { switchOpen = false; scope.launch { Me.refresh(); load() } }
    if (nameDlg) {
        var v by remember { mutableStateOf(main?.optString("nickname") ?: "") }
        AlertDialog(onDismissRequest = { nameDlg = false }, title = { Text("Name") }, text = { OutlinedTextField(v, { v = it.take(30) }, singleLine = true) },
            confirmButton = { TextButton({ scope.launch { try { Api.post("/api/main/profile", obj("nickname" to v)); nameDlg = false; load() } catch (x: ApiError) { toast(ctx, x.message ?: "") } } }) { Text("Save") } })
    }
    if (outAsk) Confirm("Log out of the main account?", { outAsk = false; scope.launch { try { Api.post("/api/main/logout"); load() } catch (_: ApiError) {} } }, { outAsk = false })
    if (sessOut) Confirm("Sign out of the Mobi session?", { sessOut = false; scope.launch { try { Api.post("/api/logout"); token = ""; load() } catch (_: ApiError) {} } }, { sessOut = false })
    val m = main
    val has = m?.optBoolean("has") == true
    val sIn = Me.signedIn
    BackHandler(editOpen && !startEdit) { editOpen = false }
    if (editOpen) Screen("Edit profile", { if (startEdit) back?.invoke() else editOpen = false }) {
        if (has) {
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(m!!.optString("image"), m.optString("nickname").ifBlank { "?" }, 64.dp)
                    Spacer(Modifier.width(14.dp))
                    Column { Text(m.optString("nickname").ifBlank { m.optString("email") }, style = MaterialTheme.typography.titleMedium); Text(m.optString("email"), style = MaterialTheme.typography.bodySmall) }
                }
            }
            item { IconRow(0, 5, Icons.Rounded.Edit, "Name") { nameDlg = true } }
            item { IconRow(1, 5, Icons.Rounded.Image, "Picture") { pick.launch("image/*") } }
            item { IconRow(2, 5, Icons.Rounded.Refresh, "Reload group members") { scope.launch { try { Api.post("/api/people/members/refresh"); toast(ctx, "Reading group members") } catch (_: ApiError) {} } } }
            item { IconRow(3, 5, Icons.Rounded.SwapHoriz, "Switch account") { loginDlg = true } }
            item { IconRow(4, 5, Icons.Rounded.Logout, "Log out of the main account", tint = MaterialTheme.colorScheme.error) { outAsk = true } }
        } else item { IconRow(0, 1, Icons.Rounded.Login, "Log in a main account") { loginDlg = true } }
    } else {
    Screen("Mine", back, profile = false, actions = { if (Access.can("chats")) IconButton({ go("chats") }) { Icon(Icons.Rounded.Forum, "Messages") }; IconButton({ go("settings") }) { Icon(Icons.Rounded.Settings, "Settings") } }) {
        item {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable { if (sIn) go("profile") }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(Me.avatar, Me.name.ifBlank { Me.email }.ifBlank { "?" }, 64.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (!Me.loaded) "..." else if (sIn) Me.name.ifBlank { Me.email } else "Not signed in", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (sIn) Text("ID " + Me.uid, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (sIn) Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (sIn) Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                Column(Modifier.clickable { openList("follows") }, horizontalAlignment = Alignment.CenterHorizontally) { Text(myInfo?.let { fmt(it.optLong("following")) } ?: "-", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold); Text("Following", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Column(Modifier.clickable { openList("followers") }, horizontalAlignment = Alignment.CenterHorizontally) { Text(myInfo?.let { fmt(it.optLong("followers")) } ?: "-", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold); Text("Followers", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(fmt(Me.points.toLong()), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold); Text("Points", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (sIn) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("Daily bonus", "Claim", Modifier.weight(1f)) { scope.launch { try { val r = Api.post("/api/daily"); toast(ctx, if (r.optInt("total") == 0) "Nothing to claim" else "Daily coupons claimed") } catch (e: ApiError) { toast(ctx, e.message ?: "") } } }
                StatTile("Grabber", "Gift boxes", Modifier.weight(1f)) { go("set/grabber") }
            }
            Spacer(Modifier.height(8.dp))
        }
        cardGrid(listOfNotNull(
            CardItem(Icons.Rounded.SwapHoriz, "Switch account") { switchOpen = true },
            if (Access.can("chats")) CardItem(Icons.Rounded.Forum, "Messages", "Chats and groups") { go("chats") } else null,
            CardItem(Icons.Rounded.Bookmarks, "Library") { go("library") },
            CardItem(Icons.Rounded.PersonAdd, "Following") { openList("follows") },
            CardItem(Icons.Rounded.Group, "Followers") { openList("followers") },
            CardItem(Icons.Rounded.Favorite, "Favourites") { go("favs") },
            CardItem(Icons.Rounded.Block, "Blocked") { go("blocked") },
            if (Access.can("views")) CardItem(Icons.Rounded.Search, "Search") { go("search") } else null,
            if (Access.can("views")) CardItem(Icons.Rounded.History, "History") { go("history") } else null,
        ))
        if (!sIn) item { IconRow(0, 1, Icons.Rounded.Login, "Sign in") { sessDlg = true } }
    }
    }
}

/** Sign in to Mobi with email and password, an access token, or create an account with an emailed code. */
@Composable
fun SessionDialog(close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("creds") }
    var email by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var tok by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, title = { Text("Sign in") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val o = listOf("creds" to "Email", "register" to "Register", "token" to "Token")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) { o.forEachIndexed { i, (k, l) -> SegmentedButton(mode == k, { mode = k; err = ""; info = "" }, SegmentedButtonDefaults.itemShape(i, o.size)) { Text(l, maxLines = 1) } } }
                if (mode == "token") OutlinedTextField(tok, { tok = it }, singleLine = true, label = { Text("Access token") })
                else {
                    OutlinedTextField(email, { email = it }, singleLine = true, label = { Text("Email") })
                    if (mode == "register") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(code, { code = it }, Modifier.weight(1f), singleLine = true, label = { Text("Code") })
                            TextButton({ scope.launch { try { Api.post("/api/register/send-code", obj("email" to email.trim())); info = "Code sent to ${email.trim()}." } catch (e: ApiError) { err = e.message ?: "" } } }) { Text("Send code", maxLines = 1) }
                        }
                    }
                    OutlinedTextField(pw, { pw = it }, singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation())
                }
                if (info.isNotBlank()) Text(info, style = MaterialTheme.typography.bodySmall)
                ErrorLine(err)
            }
        },
        confirmButton = {
            TextButton({
                err = ""
                scope.launch {
                    try {
                        when (mode) {
                            "token" -> Api.post("/api/login", obj("token" to tok.trim()))
                            "register" -> Api.post("/api/register", obj("email" to email.trim(), "code" to code.trim(), "password" to pw))
                            else -> Api.post("/api/login", obj("email" to email.trim(), "password" to pw))
                        }
                        close()
                    } catch (e: ApiError) { err = e.message ?: "" }
                }
            }) { Text("Sign in") }
        })
}
