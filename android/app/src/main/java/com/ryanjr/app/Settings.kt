package com.ryanjr.app

import androidx.compose.ui.res.painterResource
import androidx.activity.compose.BackHandler
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SwitchRow(i: Int, n: Int, title: String, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Seg(i, n) { TitleSub(title); Switch(on, change, enabled = enabled) }
}

@Composable
fun IconRow(i: Int, n: Int, icon: ImageVector, title: String, sub: String = "", tint: Color = Color.Unspecified, onClick: (() -> Unit)? = null) {
    Seg(i, n, onClick) {
        Icon(icon, null, tint = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else tint)
        Spacer(Modifier.width(16.dp))
        TitleSub(title, sub)
    }
}

private fun LazyListScope.gap() = item { Spacer(Modifier.height(16.dp)) }

private val menu = listOf(
    Triple("grabber", "Grabber", Icons.Rounded.Inventory2),
    Triple("follow", "Follow", Icons.Rounded.PersonAdd),
    Triple("agents", "AI accounts", Icons.Rounded.SmartToy),
    Triple("procs", "Processes", Icons.Rounded.HourglassTop),
    Triple("newacct", "New accounts", Icons.Rounded.AddCircle),
    Triple("kuku", "Temp mail account", Icons.Rounded.MarkEmailRead),
    Triple("gmail", "Gmail for new accounts", Icons.Rounded.AlternateEmail),
    Triple("proxies", "Proxies", Icons.Rounded.VpnLock),
    Triple("workers", "Export and import", Icons.Rounded.SwapVert),
    Triple("backends", "Backends", Icons.Rounded.Dns),
    Triple("look", "Appearance", Icons.Rounded.ColorLens),
    Triple("notify", "Notifications", Icons.Rounded.Notifications),
    Triple("storylang", "Story language", Icons.Rounded.Language),
    Triple("bonus", "Bonus regions", Icons.Rounded.Public),
    Triple("speed", "Performance", Icons.Rounded.Speed),
    Triple("update", "Update", Icons.Rounded.SystemUpdate),
    Triple("license", "License", Icons.Rounded.Key),
    Triple("backup", "Backup and restore", Icons.Rounded.Backup),
    Triple("login", "App login", Icons.Rounded.Lock),
    Triple("users", "Users", Icons.Rounded.SupervisedUserCircle),
    Triple("logs", "Logs", Icons.Rounded.Article),
)

/** The menu in four groups; the owner-only entries stay hidden for everyone else. */
private val menuGroups = listOf(
    "Tools" to listOf("grabber", "follow", "agents", "procs"),
    "Accounts" to listOf("newacct", "kuku", "gmail", "proxies", "workers"),
    "App" to listOf("backends", "look", "notify", "storylang", "bonus", "speed", "update"),
    "Access" to listOf("license", "backup", "login", "users", "logs"),
)

@Composable
fun SettingsScreen(open: (String) -> Unit, me: () -> Unit, back: (() -> Unit)? = null) {
    LaunchedEffect(Unit) { Access.refresh() }
    val needs = mapOf("grabber" to "grabber", "follow" to "follow", "agents" to "ai", "newacct" to "create", "proxies" to "proxies")
    val ownerOnly = listOf("logs", "workers", "users", "gmail", "backup")
    Screen("Settings", back) {
        item { IconRow(0, 1, Icons.Rounded.AccountCircle, "Profile", Api.user, onClick = me) }
        item { Spacer(Modifier.height(6.dp)) }
        menuGroups.forEach { (title, keys) ->
            val rows = menu.filter { it.first in keys && (Access.admin || it.first !in ownerOnly) && (needs[it.first]?.let { f -> Access.can(f) } ?: true) }
            if (rows.isNotEmpty()) {
                item("t_$title") { SectionTitle(title) }
                rows.forEachIndexed { i, r -> item("row_${r.first}") { IconRow(i, rows.size, r.third, r.second) { open(r.first) } } }
            }
        }
    }
}

@Composable
fun SettingsPage(id: String, back: () -> Unit) {
    when (id) {
        "look" -> LookPage(back)
        "notify" -> NotifyPage(back)
        "storylang" -> StoryLanguagePage(back)
        "bonus" -> BonusRegionsPage(back)
        "procs" -> ProcessesPage(back)
        "speed" -> SpeedPage(back)
        "grabber" -> GrabberPage(back)
        "backends" -> BackendsPage(back)
        "follow" -> FollowSettingsPage(back)
        "agents" -> AgentsPage(back)
        "proxies" -> ProxiesPage(back)
        "license" -> LicensePage(back)
        "update" -> UpdatePage(back)
        "newacct" -> NewAcctPage(back)
        "kuku" -> KukuPage(back)
        "gmail" -> GmailPage(back)
        "login" -> LoginPage(back)
        "logs" -> LogsScreen(back)
        "workers" -> WorkersPage(back)
        "users" -> UsersPage(back)
        "backup" -> BackupPage(back)
    }
}

/** Backup and restore by feature. Tick what to export, and on import tick what to restore (defaults on),
 *  like Tachiyomi. The license is never included, so this machine keeps its own and the check still runs. */
@Composable
fun BackupPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var catalog by remember { mutableStateOf(listOf<Pair<String, String>>()) }   // key to label
    LaunchedEffect(Unit) { try { catalog = Api.get("/api/backup/catalog").arr("categories").map { it.optString("key") to it.optString("label") } } catch (_: ApiError) {} }

    var exportSel by remember { mutableStateOf<Set<String>?>(null) }              // non-null while the export dialog is open
    var pending by remember { mutableStateOf("") }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val data = pending; pending = ""
        if (uri != null && data.isNotEmpty()) scope.launch {
            try { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(data.toByteArray()) }; toast(ctx, "Backup saved") }
            catch (e: Exception) { toast(ctx, "Could not save the file") }
        }
    }

    var importObj by remember { mutableStateOf<JSONObject?>(null) }               // the parsed backup while the import dialog is open
    var importSel by remember { mutableStateOf(setOf<String>()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                val t = ctx.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) }
                val o = JSONObject(t)
                if (o.optString("app") != "kuku-backup") { toast(ctx, "That is not a LIWOO backup file."); return@launch }
                val cats = o.optJSONArray("categories")
                importSel = if (cats != null) (0 until cats.length()).map { cats.optString(it) }.toSet() else catalog.map { it.first }.toSet()
                importObj = o
            } catch (e: Exception) { toast(ctx, "Could not read the file.") }
        }
    }

    exportSel?.let { sel ->
        AlertDialog(
            onDismissRequest = { exportSel = null },
            confirmButton = { TextButton({ val chosen = sel; exportSel = null; scope.launch { try { pending = Api.text("/api/backup/export?cats=" + chosen.joinToString(",")); create.launch("liwoo-backup.json") } catch (e: ApiError) { toast(ctx, e.message ?: "Could not export") } } }, enabled = sel.isNotEmpty()) { Text("Export") } },
            dismissButton = { TextButton({ exportSel = null }) { Text("Cancel") } },
            title = { Text("What to export") },
            text = { Column { catalog.forEach { (k, l) -> Row(Modifier.fillMaxWidth().clickable { exportSel = if (k in sel) sel - k else sel + k }, verticalAlignment = Alignment.CenterVertically) { Checkbox(k in sel, { on -> exportSel = if (on) sel + k else sel - k }); Text(l, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium) } } } },
        )
    }

    importObj?.let { o ->
        val present = o.optJSONArray("categories").let { a -> if (a != null) (0 until a.length()).map { a.optString(it) }.toSet() else catalog.map { it.first }.toSet() }
        val rows = catalog.filter { it.first in present }
        AlertDialog(
            onDismissRequest = { importObj = null },
            confirmButton = { TextButton({ val chosen = importSel; val data = o; importObj = null; scope.launch { busy = true; try { val r = Api.post("/api/backup/import", obj("backup" to data, "cats" to JSONArray(chosen.toList()))); toast(ctx, "Restored ${r.optJSONArray("restored")?.length() ?: 0} files. Restart the server to apply.") } catch (e: ApiError) { toast(ctx, e.message ?: "Could not restore") }; busy = false } }, enabled = importSel.isNotEmpty()) { Text("Restore") } },
            dismissButton = { TextButton({ importObj = null }) { Text("Cancel") } },
            title = { Text("What to restore") },
            text = {
                Column {
                    if (rows.isEmpty()) Text("This file has nothing we can restore.")
                    rows.forEach { (k, l) -> Row(Modifier.fillMaxWidth().clickable { importSel = if (k in importSel) importSel - k else importSel + k }, verticalAlignment = Alignment.CenterVertically) { Checkbox(k in importSel, { on -> importSel = if (on) importSel + k else importSel - k }); Text(l, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium) } }
                }
            },
        )
    }

    Screen("Backup and restore", back) {
        item { Text("Back up your setup to a file and restore it later. Tick what to include when you export, and what to put back when you import. The license is never included, so this computer keeps its own and the license check still works. A restore takes effect after a server restart.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp)) }
        item { IconRow(0, 2, Icons.Rounded.Upload, "Export a backup", "Choose what to save") { if (!busy && catalog.isNotEmpty()) exportSel = catalog.map { it.first }.toSet() } }
        item { IconRow(1, 2, Icons.Rounded.Download, "Restore from a backup", if (busy) "Restoring…" else "Pick a file, then choose") { if (!busy) pick.launch("application/json") } }
    }
}

@Composable
fun LookPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    Screen("Appearance", back) {
        item {
            Text("Mode", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(4.dp))
            val o = listOf("auto" to "Auto", "light" to "Light", "dark" to "Dark")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                o.forEachIndexed { i, (k, l) -> SegmentedButton(Prefs.theme == k, { Prefs.theme = k; Prefs.save(scope) }, SegmentedButtonDefaults.itemShape(i, o.size)) { Text(l) } }
            }
        }
        gap()
        item {
            Text("Colour", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(4.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Palettes.forEach { p ->
                    val sel = Prefs.palette == p.id
                    val ring by animateFloatAsState(if (sel) 1f else 0f, label = "ring")
                    Column(Modifier.clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) { Prefs.palette = p.id; Prefs.save(scope) }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(54.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(p.light, p.dark)))
                                .border((0.8f + 2.4f * ring).dp, if (sel) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { if (sel) Icon(Icons.Rounded.Check, null, tint = androidx.compose.ui.graphics.Color.White) }
                        Spacer(Modifier.height(4.dp))
                        Text(p.label, style = MaterialTheme.typography.labelMedium, color = if (sel) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        gap()
        item {
            Text("Moments layout", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(4.dp))
            val o = listOf(1 to "One column", 2 to "Two columns")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                o.forEachIndexed { i, (k, l) -> SegmentedButton(Prefs.momentCols == k, { Prefs.momentCols = k; Prefs.save(scope) }, SegmentedButtonDefaults.itemShape(i, o.size)) { Text(l) } }
            }
            Text("How posts are shown in Moments: one below another, or two side by side.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
        }
        gap()
        item { BgEditor("Background", Backdrops.app) }
        gap()
        item { BgEditor("Chats and groups", Backdrops.chat) }
    }
}

@Composable
fun NotifyPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    var bg by remember { mutableStateOf(ChatNotify.isEnabled()) }
    Screen("Notifications", back) {
        item { SectionTitle("Messages") }
        item {
            SwitchRow(0, 1, "Background notifications", bg) {
                bg = it; ChatNotify.setEnabled(ctx, it)
                if (it && android.os.Build.VERSION.SDK_INT >= 33) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        item { Text(if (bg) "Checks for new messages about every 15 minutes. No always-on service, so it is easy on the battery." else "Off. Turn on to be told about new messages while the app is closed.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 4.dp)) }
        if (bg) item { SwitchRow(0, 2, "Private messages", ChatPrefs.dmNotify) { ChatPrefs.dmNotify = it; ChatPrefs.saveNotify() } }
        if (bg) item { SwitchRow(1, 2, "Group messages", ChatPrefs.groupNotify) { ChatPrefs.groupNotify = it; ChatPrefs.saveNotify() } }
        item { Text("Mute a single chat by holding it in the list.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, top = 6.dp)) }
        gap()
        item { SectionTitle("Work") }
        item {
            SwitchRow(0, 1, "Notify when a job finishes", Prefs.notify) {
                Prefs.notify = it; Prefs.save(scope)
                if (it && android.os.Build.VERSION.SDK_INT >= 33) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@Composable
fun SpeedPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    Screen("Performance", back) {
        item {
            Text("Retries per view: ${Prefs.retries}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(4.dp))
            Slider(Prefs.retries.toFloat(), { Prefs.retries = it.toInt() }, valueRange = 0f..8f, steps = 7, onValueChangeFinished = { Prefs.save(scope) })
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(Prefs.defViews, { Prefs.defViews = it.filter(Char::isDigit); Prefs.save(scope) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Default views") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(Prefs.defProcs, { Prefs.defProcs = it.filter(Char::isDigit); Prefs.save(scope) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Default concurrency") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
    }
}

@Composable
fun ProxiesPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(false) }
    var fallback by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf("failover") }
    var text by remember { mutableStateOf("") }
    var count by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf(listOf<JSONObject>()) }
    var busy by remember { mutableStateOf(false) }
    var prog by remember { mutableStateOf<JSONObject?>(null) }
    var cleaning by remember { mutableStateOf(false) }
    var fetching by remember { mutableStateOf(false) }
    var auto by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            val c = Api.get("/api/proxy")
            enabled = c.optBoolean("enabled"); fallback = c.optBoolean("fallbackDirect"); mode = c.optString("mode", "failover")
            count = c.optInt("count"); text = c.strs("proxies").joinToString("\n")
        } catch (_: ApiError) {}
        try { auto = Api.get("/api/proxy/fetch/status").optBoolean("auto") } catch (_: ApiError) {}
    }
    suspend fun save(quiet: Boolean) {
        try {
            val r = Api.post("/api/proxy", obj("enabled" to enabled, "mode" to mode, "fallbackDirect" to fallback, "text" to text))
            count = r.optInt("count"); text = r.strs("proxies").joinToString("\n")
            if (!quiet) toast(ctx, "Saved $count" + if (r.optInt("invalid") > 0) " · ${r.optInt("invalid")} skipped" else "")
        } catch (e: ApiError) { toast(ctx, e.message ?: "") }
    }
    Screen("Proxies", back) {
        item { SwitchRow(0, 2, "Route views through proxies", enabled) { enabled = it; scope.launch { save(true) } } }
        item { SwitchRow(1, 2, "Fall back to a direct connection", fallback) { fallback = it; scope.launch { save(true) } } }
        item {
            Spacer(Modifier.height(12.dp))
            val o = listOf("failover" to "Switch over", "rotate" to "Rotate")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                o.forEachIndexed { i, (k, l) -> SegmentedButton(mode == k, { mode = k; scope.launch { save(true) } }, SegmentedButtonDefaults.itemShape(i, o.size)) { Text(l) } }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Proxy list ($count)") }, minLines = 5, maxLines = 10)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ scope.launch { save(false) } }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Save", maxLines = 1) }
                FilledTonalButton({
                    busy = true; results = emptyList()
                    scope.launch {
                        try {
                            val r = Api.post("/api/proxy/test", obj("text" to text)); results = r.arr("results")
                            toast(ctx, "${results.count { it.optBoolean("ok") }} of ${results.size} working")
                        } catch (e: ApiError) { toast(ctx, e.message ?: "") }
                        busy = false
                    }
                }, Modifier.weight(1f), enabled = !busy && !cleaning, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(if (busy) "Testing…" else "Test all", maxLines = 1) }
                FilledTonalButton({
                    if (cleaning) { scope.launch { try { Api.post("/api/proxy/clean/stop") } catch (_: ApiError) {} }; return@FilledTonalButton }
                    cleaning = true; results = emptyList()
                    scope.launch {
                        try {
                            val st = Api.post("/api/proxy/clean", obj("text" to text))
                            var res = st.optJSONObject("result")
                            if (st.optBoolean("started")) {
                                var j: JSONObject
                                do { delay(700); j = Api.get("/api/proxy/clean/status"); prog = j } while (j.optBoolean("running"))
                                if (j.optString("error").isNotBlank()) throw ApiError(j.optString("error"))
                                res = j.optJSONObject("result")
                            }
                            if (res != null) {
                                results = res.arr("results")
                                if (res.optBoolean("stopped")) toast(ctx, "Stopped. Your list was not changed.")
                                else if (res.optBoolean("none")) toast(ctx, "None worked, so nothing was removed.")
                                else { text = res.strs("proxies").joinToString("\n"); count = res.optInt("count"); toast(ctx, "Kept ${res.optInt("kept")}, removed ${res.optInt("removed")}") }
                            }
                        } catch (e: ApiError) { toast(ctx, e.message ?: "") }
                        cleaning = false; prog = null
                    }
                }, Modifier.weight(1f), enabled = !busy, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(if (cleaning) "Stop" else "Test and clean", maxLines = 1) }
            }
            prog?.let {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { if (it.optInt("total") > 0) it.optInt("done").toFloat() / it.optInt("total") else 0f }, Modifier.fillMaxWidth())
                Text("${it.optInt("done")} of ${it.optInt("total")} tested", style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            SectionTitle("Get proxies automatically")
            InfoEye("Pulls fresh proxies from free public lists (no sign-up, only free sources), tests each one against Mobi, and adds only the ones that actually work. Turn on the switch to keep doing this on its own in the background.", "Auto proxy fetch")
            FilledTonalButton({
                fetching = true
                scope.launch {
                    try {
                        Api.post("/api/proxy/fetch")
                        var j = Api.get("/api/proxy/fetch/status")
                        while (j.optBoolean("running")) { delay(1000); j = Api.get("/api/proxy/fetch/status") }
                        val c = Api.get("/api/proxy"); count = c.optInt("count"); text = c.strs("proxies").joinToString("\n")
                        if (j.optString("error").isNotBlank()) toast(ctx, j.optString("error"))
                        else toast(ctx, "Added ${j.optInt("lastAdded")} working of ${j.optInt("lastTested")} tested")
                    } catch (e: ApiError) { toast(ctx, e.message ?: "") }
                    fetching = false
                }
            }, Modifier.fillMaxWidth(), enabled = !fetching) { Text(if (fetching) "Fetching and testing…" else "Fetch working proxies now") }
            Spacer(Modifier.height(10.dp))
            SwitchRow(0, 1, "Keep fetching new ones automatically", auto) {
                auto = it
                scope.launch { try { Api.post("/api/proxy/fetch/auto", obj("on" to it)); toast(ctx, if (it) "Auto-fetch on" else "Auto-fetch off") } catch (e: ApiError) { auto = !it; toast(ctx, e.message ?: "") } }
            }
            Spacer(Modifier.height(12.dp))
        }
        items(results.size) { i ->
            val r = results[i]
            Seg(i, results.size) {
                Icon(if (r.optBoolean("ok")) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, tint = if (r.optBoolean("ok")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(12.dp))
                TitleSub(r.optString("proxy"), if (r.optBoolean("ok")) "${if (r.optInt("passed") > 0) "${r.optInt("passed")}/3 · " else ""}${r.optString("proto", "ok")} · ${r.optInt("ms")}ms" else r.optString("error", "failed"))
            }
        }
    }
}

@Composable
fun LicensePage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var lic by remember { mutableStateOf(JSONObject()) }
    var key by remember { mutableStateOf("") }
    var off by remember { mutableStateOf(false) }
    fun load() = scope.launch {
        try { lic = Api.get("/api/license") } catch (_: ApiError) {}
        try { key = Api.get("/api/license/key").optString("key") } catch (_: ApiError) {}
    }
    LaunchedEffect(Unit) { load() }
    if (off) Confirm("Remove the license from this computer?", { off = false; scope.launch { try { Api.post("/api/license/deactivate"); load() } catch (e: ApiError) { toast(ctx, e.message ?: "") } } }, { off = false })
    val valid = lic.optBoolean("valid")
    val df = remember { DateFormat.getDateInstance() }
    Screen("License", back) {
        item { IconRow(0, 5, Icons.Rounded.VerifiedUser, "Status", if (valid) (if (lic.optBoolean("offline")) "Valid (offline)" else "Valid") else "Not active") }
        item { IconRow(1, 5, Icons.Rounded.Person, "Owner", lic.optString("owner").ifBlank { "-" }) }
        item { IconRow(2, 5, Icons.Rounded.Star, "Plan", if (valid) (if (lic.optString("type") == "timer") "Timed" else "Standard") else "-") }
        item { IconRow(3, 5, Icons.Rounded.Event, "Expires", if (valid) (if (lic.optLong("expiresAt") > 0) df.format(Date(lic.optLong("expiresAt"))) else "Lifetime") else "-") }
        item { IconRow(4, 5, Icons.Rounded.Computer, "This computer", lic.optString("device").ifBlank { "-" }) }
        item {
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("License key") })
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button({ scope.launch { try { Api.post("/api/license/activate", obj("key" to key.trim())); load() } catch (e: ApiError) { toast(ctx, e.message ?: "") } } }, Modifier.weight(1f)) { Text("Save key", maxLines = 1) }
                OutlinedButton({ off = true }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Remove", maxLines = 1) }
            }
        }
    }
}

@Composable
fun NewAcctPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var info by remember { mutableStateOf<JSONObject?>(null) }
    var prefix by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    fun load() = scope.launch {
        try {
            val i = Api.get("/api/accounts/create/info"); info = i
            if (!loaded) { prefix = i.optString("prefix"); next = i.optString("next"); loaded = true }
        } catch (e: ApiError) { toast(ctx, e.message ?: "") }
    }
    LaunchedEffect(Unit) { load() }
    LaunchedEffect(prefix, next) { if (loaded) { delay(600); try { Api.post("/api/accounts/create/settings", obj("prefix" to prefix, "next" to next)) } catch (_: ApiError) {} } }
    fun setting(vararg p: Pair<String, Any?>) = scope.launch { try { Api.post("/api/accounts/create/settings", obj(*p)); load() } catch (e: ApiError) { toast(ctx, e.message ?: "") } }
    val i = info
    val domains = i?.strs("domains") ?: emptyList()
    val off = i?.strs("off") ?: emptyList()
    val blocked = i?.strs("blocked") ?: emptyList()
    Screen("New accounts", back) {
        item {
            val o = listOf("kuku" to "kuku", "mailtm" to "mail.tm")
            val cur = i?.optString("provider").orEmpty().ifBlank { "kuku" }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                o.forEachIndexed { k, (v, l) -> SegmentedButton(cur == v, { setting("provider" to v) }, SegmentedButtonDefaults.itemShape(k, o.size)) { Text(l) } }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(prefix, { prefix = it }, Modifier.weight(2f), singleLine = true, label = { Text("Name prefix") })
                OutlinedTextField(next, { next = it.filter(Char::isDigit) }, Modifier.weight(1f), singleLine = true, label = { Text("Next") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            Spacer(Modifier.height(12.dp))
        }
        item { SwitchRow(0, 2, "Sign up through my proxies", i?.optBoolean("proxy", true) ?: true) { setting("proxy" to it) } }
        item { SwitchRow(1, 2, "Give new accounts a name and picture", i?.optBoolean("randomProfile", true) ?: true) { setting("randomProfile" to it) } }
        item {
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Domains", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton({ setting("off" to JSONArray()) }) { Text("All on", maxLines = 1) }
                TextButton({ setting("off" to JSONArray(domains)) }) { Text("All off", maxLines = 1) }
                IconButton({
                    scope.launch {
                        try { val r = Api.post("/api/accounts/create/check-domains"); toast(ctx, "Checked ${r.optInt("checked")}, blocked ${r.optJSONArray("blocked")?.length() ?: 0}"); load() }
                        catch (e: ApiError) { toast(ctx, e.message ?: "") }
                    }
                }) { Icon(Icons.Rounded.FactCheck, "Check domains") }
            }
            if (domains.isEmpty()) ErrorLine(i?.optString("problem").orEmpty())
        }
        items(domains.size) { k ->
            val d = domains[k]; val bl = d in blocked
            SwitchRow(k, domains.size, d, !bl && d !in off, enabled = !bl) { on -> setting("off" to JSONArray(if (on) off - d else off + d)) }
        }
    }
}

@Composable
fun KukuPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var acct by remember { mutableStateOf<JSONObject?>(null) }
    var id by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var needCode by remember { mutableStateOf(false) }
    var keep by remember { mutableStateOf(true) }
    var show by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(listOf<String>()) }
    fun load() = scope.launch {
        try { acct = Api.get("/api/accounts/create/mailbox-account"); if (id.isBlank()) id = acct?.optString("id").orEmpty() } catch (_: ApiError) { acct = null }
        try { saved = Api.get("/api/accounts/create/info").arr("saved").map { it.optString("id") } } catch (_: ApiError) {}
    }
    LaunchedEffect(Unit) { load() }
    val a = acct
    Screen("Mailbox account (kuku)", back) {
        if (a != null && a.optBoolean("ok")) {
            item { IconRow(0, 3, Icons.Rounded.Badge, "ID", a.optString("id")) }
            item {
                Seg(1, 3, { show = !show }) {
                    Icon(Icons.Rounded.Key, null); Spacer(Modifier.width(16.dp))
                    TitleSub("Password", if (show) a.optString("password") else "••••••••")
                    Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, null)
                }
            }
            item { IconRow(2, 3, Icons.Rounded.Mail, "Recovery email", a.optString("recovery").ifBlank { "None" }) }
            gap()
        }
        if (saved.isNotEmpty()) {
            item { SectionTitle("Saved on your account") }
            items(saved.size) { k ->
                val sid = saved[k]
                Seg(k, saved.size, {
                    scope.launch { try { val r = Api.post("/api/accounts/create/mailbox-login", obj("id" to sid)); if (r.optBoolean("ok")) { toast(ctx, "Logged in as $sid"); load() } else err = "kuku needs more: ${r.optString("need")}" } catch (e: ApiError) { err = e.message ?: "" } }
                }) { Icon(Icons.Rounded.Mail, null, tint = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(16.dp)); TitleSub(sid, if (a?.optString("id") == sid) "In use" else "Tap to use") }
            }
            gap()
        }
        item {
            OutlinedTextField(id, { id = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("ID") })
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(pw, { pw = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation())
            if (needCode) { Spacer(Modifier.height(8.dp)); OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Verification code") }) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(keep, { keep = it }); Text("Remember on this computer", style = MaterialTheme.typography.bodyMedium) }
            ErrorLine(err)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button({
                    err = ""
                    scope.launch {
                        try {
                            val r = Api.post("/api/accounts/create/mailbox-login", obj("id" to id.trim(), "password" to pw, "remember" to keep, "confirmcode" to code.trim()))
                            if (r.optString("need") == "2fa") { needCode = true; err = r.optString("message").ifBlank { "Enter the verification code." } }
                            else if (!r.optBoolean("ok")) err = "kuku needs a choice we did not expect: ${r.optString("need")}"
                            else { needCode = false; code = ""; pw = ""; load(); toast(ctx, "Logged in") }
                        } catch (e: ApiError) { err = e.message ?: "" }
                    }
                }, Modifier.weight(1f), enabled = id.isNotBlank()) { Text("Log in", maxLines = 1) }
                OutlinedButton({
                    scope.launch { try { Api.post("/api/accounts/create/mailbox-login", obj("logout" to true)); acct = null; toast(ctx, "Logged out") } catch (e: ApiError) { err = e.message ?: "" } }
                }, Modifier.weight(1f)) { Text("Log out", maxLines = 1) }
            }
        }
    }
}

@Composable
fun LoginPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var cur by remember { mutableStateOf("") }
    var nw by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var out by remember { mutableStateOf(false) }
    if (out) Confirm("Sign out?", { out = false; scope.launch { Api.logout() } }, { out = false })
    Screen("App login", back) {
        item { IconRow(0, 1, Icons.Rounded.AccountCircle, "Signed in as", Api.user) }
        item {
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(cur, { cur = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Current password") }, visualTransformation = PasswordVisualTransformation())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(nw, { nw = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("New password") }, visualTransformation = PasswordVisualTransformation())
            ErrorLine(err)
            Spacer(Modifier.height(8.dp))
            Button({
                err = ""
                scope.launch { try { Api.post("/api/auth/password", obj("current" to cur, "next" to nw)); cur = ""; nw = ""; toast(ctx, "Password changed") } catch (e: ApiError) { err = e.message ?: "" } }
            }, Modifier.fillMaxWidth(), enabled = cur.isNotBlank() && nw.isNotBlank()) { Text("Change password") }
            Spacer(Modifier.height(8.dp))
            OutlinedButton({ out = true }, Modifier.fillMaxWidth()) { Text("Sign out") }
        }
    }
}

@Composable
fun LogsScreen(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var items by remember { mutableStateOf(listOf<JSONObject>()) }
    var kind by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var clear by remember { mutableStateOf(false) }
    fun load() = scope.launch {
        try { items = Api.get("/api/logs?limit=300" + if (kind.isNotBlank()) "&kind=$kind" else "").arr("items"); err = "" } catch (e: ApiError) { err = e.message ?: "" }
    }
    LaunchedEffect(kind) { load() }
    if (clear) Confirm("Delete all saved logs?", { clear = false; scope.launch { try { Api.post("/api/logs/clear"); load() } catch (_: ApiError) {} } }, { clear = false })
    val df = remember { SimpleDateFormat("d MMM HH:mm:ss", Locale.getDefault()) }
    Screen("Logs", back, actions = {
        IconButton({ load() }) { Icon(Icons.Rounded.Refresh, "Refresh") }
        IconButton({
            scope.launch {
                try { val t = Api.text("/api/logs/export"); ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "Logs")) }
                catch (e: ApiError) { toast(ctx, e.message ?: "") }
            }
        }) { Icon(Icons.Rounded.Download, "Download") }
        IconButton({ clear = true }) { Icon(Icons.Rounded.DeleteOutline, "Clear") }
    }) {
        item {
            val o = listOf("" to "All", "create" to "Create", "login" to "Login", "likes" to "Likes", "views" to "Views")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { o.forEach { (k, l) -> FilterChip(kind == k, { kind = k }, { Text(l, maxLines = 1) }) } }
            ErrorLine(err); Spacer(Modifier.height(8.dp))
        }
        if (items.isEmpty()) item { Text("No logs yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        items(items.size) { i -> val l = items[i]; Seg(i, items.size) { TitleSub(l.optString("message"), "${l.optString("kind")} · ${df.format(Date(l.optLong("t")))}") } }
    }
}

@Composable
fun WorkersPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                val t = ctx.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) }
                val r = Api.post("/api/accounts/import", obj("text" to t)); toast(ctx, "Added ${r.optInt("added")}, updated ${r.optInt("updated")}")
            } catch (e: Exception) { toast(ctx, (e as? ApiError)?.message ?: "Could not read the file") }
        }
    }
    Screen("Export and import", back) {
        item {
            IconRow(0, 2, Icons.Rounded.Upload, "Export workers", "email:password") {
                scope.launch {
                    try { val t = Api.text("/api/accounts/export"); ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "Workers")) }
                    catch (e: ApiError) { toast(ctx, e.message ?: "") }
                }
            }
        }
        item { IconRow(1, 2, Icons.Rounded.Download, "Import workers", "text file") { pick.launch("text/*") } }
    }
}

@Composable
fun UsersPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var users by remember { mutableStateOf(listOf<JSONObject>()) }
    var newId by remember { mutableStateOf("") }
    var newPw by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var dlg by remember { mutableStateOf<Pair<String, JSONObject>?>(null) }
    var editing by remember { mutableStateOf<JSONObject?>(null) }
    fun load() = scope.launch { try { users = Api.get("/api/users").arr("users") } catch (_: ApiError) {} }
    LaunchedEffect(Unit) { load() }
    dlg?.let { (act, u) ->
        var v by remember { mutableStateOf(if (act == "rename") u.optString("id") else "") }
        if (act == "remove") Confirm("Remove ${u.optString("id")}? They will not be able to sign in.", {
            dlg = null; scope.launch { try { Api.post("/api/users/remove", obj("id" to u.optString("id"))); load() } catch (e: ApiError) { toast(ctx, e.message ?: "") } }
        }, { dlg = null })
        else AlertDialog(onDismissRequest = { dlg = null }, title = { Text(if (act == "rename") "Change ID" else "Set a new password") },
            text = { OutlinedTextField(v, { v = it }, singleLine = true, visualTransformation = if (act == "rename") VisualTransformation.None else PasswordVisualTransformation()) },
            confirmButton = {
                TextButton({
                    scope.launch {
                        try {
                            if (act == "rename") Api.post("/api/users/rename", obj("from" to u.optString("id"), "to" to v)) else Api.post("/api/users/password", obj("id" to u.optString("id"), "password" to v))
                            dlg = null; load()
                        } catch (e: ApiError) { toast(ctx, e.message ?: "") }
                    }
                }) { Text("OK") }
            })
    }
    editing?.let { u -> AccessSheet(u, { editing = null }) { editing = null; load() } }
    Screen("Users", back) {
        items(users.size) { i ->
            val u = users[i]
            val isAdmin = u.optString("role") == "admin"
            val pj = u.optJSONArray("perms")
            Seg(i, users.size) {
                TitleSub(u.optString("id"), if (isAdmin) "Admin, full access" else if (pj == null) "Full access" else "${pj.length()} of ${Features.size} areas")
                if (!isAdmin) IconButton({ editing = u }, Modifier.size(34.dp)) { Icon(Icons.Rounded.AdminPanelSettings, "Access", Modifier.size(20.dp)) }
                IconButton({ dlg = "rename" to u }, Modifier.size(34.dp)) { Icon(Icons.Rounded.Edit, "Change ID", Modifier.size(20.dp)) }
                IconButton({ dlg = "password" to u }, Modifier.size(34.dp)) { Icon(Icons.Rounded.Key, "Password", Modifier.size(20.dp)) }
                if (u.optString("role") != "admin") IconButton({ dlg = "remove" to u }, Modifier.size(34.dp)) { Icon(Icons.Rounded.DeleteOutline, "Remove", Modifier.size(20.dp)) }
            }
        }
        item {
            Spacer(Modifier.height(16.dp))
            Text("Add a person", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(4.dp))
            OutlinedTextField(newId, { newId = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("ID") })
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(newPw, { newPw = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation())
            ErrorLine(msg)
            Spacer(Modifier.height(8.dp))
            Button({
                msg = ""
                scope.launch { try { Api.post("/api/users/create", obj("id" to newId, "password" to newPw)); newId = ""; newPw = ""; load() } catch (e: ApiError) { msg = e.message ?: "" } }
            }, Modifier.fillMaxWidth(), enabled = newId.isNotBlank() && newPw.isNotBlank()) { Text("Add") }
        }
    }
}

/** Follow, unfollow and comment are done by all workers, or by just the one you pick here. */
@Composable
fun FollowSettingsPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var accounts by remember { mutableStateOf(listOf<JSONObject>()) }
    LaunchedEffect(Unit) { try { accounts = Api.get("/api/accounts").arr("accounts").filter { it.optString("status") == "ok" } } catch (_: ApiError) {} }
    var q by remember { mutableStateOf("") }
    val sortMode = rememberSortMode()
    val shown = sortAccts(accounts.filter { matchesAcct(it, q) }, sortMode.value)
    val n = shown.size + (if (q.isBlank()) 1 else 0)
    Screen("Follow", back) {
        item { AcctFilter(q, { q = it }, sortMode, shown.size, accounts.size) }
        item { SectionTitle("Who follows") }
        if (q.isBlank()) item {
            Seg(0, n, { Prefs.followWorker = ""; Prefs.save(scope) }) {
                TitleSub("All workers", "${accounts.size} logged in")
                RadioButton(Prefs.followWorker.isBlank(), { Prefs.followWorker = ""; Prefs.save(scope) })
            }
        }
        items(shown.size) { k ->
            val a = shown[k]; val em = a.optString("email").lowercase()
            Seg(k + (if (q.isBlank()) 1 else 0), n, { Prefs.followWorker = em; AcctRecent.touch(em); Prefs.save(scope) }) {
                Avatar(null, a.optString("nickname").ifBlank { em }, 36.dp); Spacer(Modifier.width(12.dp))
                TitleSub(a.optString("nickname").ifBlank { em }, em)
                RadioButton(Prefs.followWorker == em, { Prefs.followWorker = em; Prefs.save(scope) })
            }
        }
    }
}

private val LANG_DISPLAY = mapOf(
    "en" to "English", "id" to "Indonesian", "es" to "Spanish", "pt" to "Portuguese", "fr" to "French",
    "de" to "German", "th" to "Thai", "vi" to "Vietnamese", "ar" to "Arabic", "cn" to "Chinese",
    "hant" to "Chinese (TW)", "hi" to "Hindi", "ru" to "Russian", "ja" to "Japanese", "ko" to "Korean",
    "it" to "Italian", "nl" to "Dutch", "fa" to "Persian", "bn" to "Bengali", "tr" to "Turkish", "ms" to "Malay",
)
// The grabber learns which code each server number is (from the group rankings). Until it has,
// we show the number, so nothing is ever mislabelled by a guess.
private fun serverName(st: JSONObject?, num: Int): String {
    val code = st?.optJSONObject("langNames")?.optString(num.toString()).orEmpty()
    val name = LANG_DISPLAY[code]
    return if (name != null) "$name (server $num)" else "Server $num"
}

@Composable
fun GrabberPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var g by remember { mutableStateOf<JSONObject?>(null) }
    var q by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    suspend fun load() { try { g = Api.get("/api/grabber") } catch (_: ApiError) {} }
    LaunchedEffect(Unit) { while (true) { if (!busy) load(); delay(2000) } }
    fun save(enabled: Boolean, old: Boolean, accounts: List<String>, noWorker: List<String>, mode: String = g?.optString("mode")?.ifBlank { "first" } ?: "first", exclude: List<String> = g?.strs("exclude") ?: emptyList(), oldOnly: Boolean = g?.optBoolean("oldOnly") ?: false) = scope.launch {
        busy = true
        try { g = Api.post("/api/grabber", obj("enabled" to enabled, "old" to old, "oldOnly" to oldOnly, "mode" to mode, "exclude" to JSONArray(exclude), "accounts" to JSONArray(accounts), "noWorker" to JSONArray(noWorker))) } catch (_: ApiError) {}
        busy = false
    }
    var skipOpen by remember { mutableStateOf(false) }
    var askReset by remember { mutableStateOf(false) }
    var logOpen by remember { mutableStateOf(false) }
    var safeOpen by remember { mutableStateOf(false) }
    var onlyOpen by remember { mutableStateOf(false) }
    var langOpen by remember { mutableStateOf(false) }
    var lookOpen by remember { mutableStateOf(false) }
    fun saveLang(l: Int) = scope.launch { busy = true; try { g = Api.post("/api/grabber", obj("lang" to l)) } catch (_: ApiError) {}; busy = false }
    var onlyQ by remember { mutableStateOf("") }
    fun saveScope(sc: String, only: List<String>) = scope.launch {
        busy = true
        try { g = Api.post("/api/grabber", obj("scope" to sc, "only" to JSONArray(only))) } catch (_: ApiError) {}
        busy = false
    }
    val ctx = LocalContext.current
    val safe = g?.optJSONObject("safe")
    fun saveSafe(patch: JSONObject) = scope.launch {
        busy = true
        try { g = Api.post("/api/grabber", obj("safe" to patch)) } catch (_: ApiError) {}
        busy = false
    }
    var skipQ by remember { mutableStateOf("") }
    var groups by remember { mutableStateOf(listOf<JSONObject>()) }
    LaunchedEffect(Unit) { try { groups = Api.get("/api/grabber/groups").arr("items") } catch (_: ApiError) {} }
    val d = g
    val enabled = d?.optBoolean("enabled") ?: false
    val old = d?.optBoolean("old") ?: false
    val chosen = d?.strs("accounts") ?: emptyList()
    val noW = d?.strs("noWorker") ?: emptyList()
    val st = d?.optJSONObject("stats")
    val allChoices = d?.arr("choices") ?: emptyList()
    val sortMode = rememberSortMode()
    val choices = sortAccts(allChoices.filter { matchesAcct(it, q) }, sortMode.value)
    if (lookOpen) {
        var lq by remember { mutableStateOf("") }
        val cur = d?.optString("lookout").orEmpty()
        val rows = sortAccts(allChoices.filter { matchesAcct(it, lq) }, sortMode.value)
        AlertDialog(
            onDismissRequest = { lookOpen = false },
            confirmButton = { TextButton({ lookOpen = false }) { Text("Done") } },
            title = { Text("Lookout account") },
            text = {
                Column {
                    AcctFilter(lq, { lq = it }, sortMode, rows.size, allChoices.size)
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        if (lq.isBlank()) item {
                            Row(Modifier.fillMaxWidth().clickable { scope.launch { busy = true; try { g = Api.post("/api/grabber", obj("lookout" to "")) } catch (_: ApiError) {}; busy = false; lookOpen = false } }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(cur.isBlank(), null); Spacer(Modifier.width(10.dp)); Text("Automatic (first grabbing account)")
                            }
                        }
                        items(rows.size) { k ->
                            val em = rows[k].optString("email").lowercase(); val nm = rows[k].optString("nickname").ifBlank { em }
                            Row(Modifier.fillMaxWidth().clickable { AcctRecent.touch(em); scope.launch { busy = true; try { g = Api.post("/api/grabber", obj("lookout" to em)) } catch (_: ApiError) {}; busy = false; lookOpen = false } }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(cur == em, null); Spacer(Modifier.width(10.dp)); Text(nm, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        )
    }
    if (onlyOpen) {
        val only = d?.strs("only") ?: emptyList()
        var srv by remember { mutableStateOf("") }          // "" = the grabbing accounts' own server
        var srvGroups by remember { mutableStateOf(groups) }
        var srvBusy by remember { mutableStateOf(false) }
        LaunchedEffect(srv) {
            if (srv.isBlank()) { srvGroups = groups; return@LaunchedEffect }
            srvBusy = true; srvGroups = emptyList()
            try { srvGroups = Api.get("/api/grabber/groups?lang=$srv").arr("items") } catch (_: ApiError) {}
            srvBusy = false
        }
        val servers = listOf("" to "My server", "en" to "English", "id" to "Indonesian", "es" to "Spanish", "pt" to "Portuguese", "fr" to "French", "de" to "German", "th" to "Thai", "vi" to "Vietnamese", "ar" to "Arabic")
        AlertDialog(
            onDismissRequest = { onlyOpen = false },
            confirmButton = { TextButton({ onlyOpen = false }) { Text("Done") } },
            title = { Text("Chosen groups") },
            text = {
                Column {
                    androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(servers.size) { i -> FilterChip(srv == servers[i].first, { srv = servers[i].first; onlyQ = "" }, { Text(servers[i].second, maxLines = 1) }) }
                    }
                    OutlinedTextField(onlyQ, { onlyQ = it }, Modifier.fillMaxWidth(), singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text("Search") })
                    Spacer(Modifier.height(8.dp))
                    if (srvBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 6.dp))
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        // groups already chosen but not in this server's list still show, so you can turn them off
                        val base = srvGroups.filter { onlyQ.isBlank() || it.optString("name").contains(onlyQ.trim(), true) }
                        val extra = only.filter { id -> base.none { it.optString("id") == id } }.map { obj("id" to it, "name" to it, "joined" to false) }
                        val rows = (if (srv.isBlank() && onlyQ.isBlank()) extra else emptyList()) + base
                        items(rows.size) { k ->
                            val gr = rows[k]; val id = gr.optString("id"); val on = id in only
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(gr.optString("name"), maxLines = 2, style = MaterialTheme.typography.bodyMedium); if (!gr.optBoolean("joined", true)) Text("Not joined · lookout will join it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                Switch(on, { v -> saveScope("only", if (v) only + id else only - id) })
                            }
                        }
                        if (rows.isEmpty() && !srvBusy) item { Text("No groups found on this server.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp)) }
                    }
                }
            }
        )
    }
    if (skipOpen) {
        val skip = d?.strs("exclude") ?: emptyList()
        AlertDialog(
            onDismissRequest = { skipOpen = false },
            confirmButton = { TextButton({ skipOpen = false }) { Text("Done") } },
            title = { Text("Skip groups") },
            text = {
                Column {
                    OutlinedTextField(skipQ, { skipQ = it }, Modifier.fillMaxWidth(), singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text("Search") })
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        val rows = groups.filter { skipQ.isBlank() || it.optString("name").contains(skipQ.trim(), true) }
                        items(rows.size) { k ->
                            val gr = rows[k]; val id = gr.optString("id"); val on = id in skip
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(gr.optString("name"), maxLines = 2, style = MaterialTheme.typography.bodyMedium); if (!gr.optBoolean("joined", true)) Text("Not joined", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                Switch(on, { v -> save(enabled, old, chosen, noW, exclude = if (v) skip + id else skip - id) })
                            }
                        }
                    }
                }
            },
        )
    }
    BackHandler(safeOpen || langOpen) { safeOpen = false; langOpen = false }
    if (safeOpen && safe != null) {
        val names = listOf("delayMin" to "Pause before grab, min (s)", "delayMax" to "Pause before grab, max (s)", "maxBoxes" to "Boxes per day (0 = no limit)", "maxPoints" to "Points per day (0 = no limit)", "restEvery" to "Rest after every (boxes)", "restMin" to "Rest for (minutes)", "skip" to "Leave alone (%)")
        val vals = remember { mutableStateMapOf<String, String>().also { m -> names.forEach { (k, _) -> m[k] = safe.optInt(k).toString() } } }
        val used = safe.optJSONObject("used")
        Screen("Safe mode", { safeOpen = false }) {
            item { SwitchRow(0, 1, "Safe mode", safe.optBoolean("on")) { saveSafe(obj("on" to it)) } }
            item {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Boxes today", "${used?.optInt("boxes") ?: 0}", Modifier.weight(1f))
                    StatTile("Points today", "${used?.optInt("points") ?: 0}", Modifier.weight(1f))
                }
            }
            items(names.size) { k ->
                val (key, label) = names[k]
                OutlinedTextField(vals[key] ?: "", { vals[key] = it.filter(Char::isDigit) }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            item {
                Button({ val p = JSONObject(); names.forEach { (k, _) -> p.put(k, (vals[k] ?: "").toIntOrNull() ?: 0) }; saveSafe(p); toast(ctx, "Saved") }, Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("Save") }
            }
        }
    } else if (logOpen) {
        val log = d?.arr("log") ?: emptyList()
        Screen("Grabber log", { logOpen = false }, profile = false) {
            if (log.isEmpty()) item { Text("Nothing yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            items(log.size) { k ->
                val e = log[k]
                val t = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(e.optLong("at")))
                val txt = when {
                    e.has("info") -> e.optString("info")
                    e.optBoolean("ok") -> "Grabbed ${e.optInt("value")} points · ${e.optString("why")}" + (if (e.has("ms")) " · ${e.optInt("ms")} ms" else "")
                    e.optBoolean("missed") -> "Missed · ${e.optString("why")}" + e.optString("msg").let { if (it.isBlank()) "" else " · $it" }
                    else -> "Failed · ${e.optString("msg").ifBlank { e.optString("why") }}"
                }
                Seg(k, log.size) { TitleSub(txt, t) }
            }
        }
    } else if (langOpen) {
        val by = st?.optJSONObject("byLang")
        val cur = d?.optInt("lang") ?: 0
        val codes = (listOf(cur) + (by?.keys()?.asSequence()?.mapNotNull { it.toIntOrNull() }?.toList() ?: emptyList())).filter { it > 0 }.distinct().sorted()
        Screen("Points from", { langOpen = false }) {
            item { Seg(0, codes.size + 1, { saveLang(0) }) { TitleSub("Any server"); if (cur == 0) Icon(Icons.Rounded.Check, null) } }
            items(codes.size) { k ->
                val c = codes[k]; val o = by?.optJSONObject(c.toString())
                Seg(k + 1, codes.size + 1, { saveLang(c) }) {
                    TitleSub(serverName(st, c), if (o != null) "${o.optInt("boxes")} boxes · ${o.optInt("points")} points · ${o.optInt("missed")} missed" else "")
                    if (cur == c) Icon(Icons.Rounded.Check, null)
                }
            }
        }
    } else
    Screen("Grabber", back) {
        item {
            val ms = st?.optInt("lastMs") ?: 0
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatTile("Grabbed", "${st?.optInt("grabbed") ?: 0}", Modifier.weight(1f))
                StatTile("Points", "${st?.optInt("points") ?: 0}", Modifier.weight(1f))
                StatTile("Missed", "${st?.optInt("missed") ?: 0}", Modifier.weight(1f))
                StatTile("Reaction", if (ms > 0) "$ms ms" else "-", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                val oldEmpty = st?.optInt("oldMissed") ?: 0
                Text(if (oldEmpty > 0) "Old boxes already empty: $oldEmpty" else "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(start = 8.dp))
                TextButton({ logOpen = true }) { Text("Log") }
                TextButton({ askReset = true }) { Text("Reset") }
            }
            if (askReset) Confirm("Set Grabbed, Points and Missed back to zero?", { askReset = false; scope.launch { try { Api.post("/api/grabber/reset") } catch (_: ApiError) {} } }, { askReset = false })
        }
        item {
            val live = d?.optBoolean("running") == true
            Seg(0, 2) {
                TitleSub("Grabber", if (!enabled) "Off" else if (live) "Running on the server" else "Starting")
                Switch(enabled, { on -> if (on && chosen.isEmpty()) toast(ctx, "Pick at least one account to grab with first") else save(on, old, chosen, noW) })
            }
        }
        item {
            val safeOn = safe?.optBoolean("on") ?: false
            Seg(1, 2, { safeOpen = true }) {
                                TitleSub("Safe mode", if (safe != null) "${safe.optInt("maxBoxes")} boxes a day" else "")
                Switch(safeOn, { saveSafe(obj("on" to it)) })
            }
        }
        item {
            val mode = d?.optString("mode")?.ifBlank { "first" } ?: "first"
            val oldNow = d?.optBoolean("oldOnly") == true
            val oldSel = if (oldNow) "only" else if (old) "also" else "off"
            val sc = d?.optString("scope")?.ifBlank { "all" } ?: "all"
            val only = d?.strs("only") ?: emptyList()
            val skip = d?.strs("exclude") ?: emptyList()
            @Composable fun choice(title: String, opts: List<Pair<String, String>>, cur: String, set: (String) -> Unit) {
                Row(Modifier.padding(start = 4.dp, top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    opts.forEachIndexed { i, (k, label) -> SegmentedButton(cur == k, { set(k) }, SegmentedButtonDefaults.itemShape(i, opts.size)) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium) } }
                }
            }
            choice("Take",  listOf("last" to "Last", "first" to "First", "middle" to "Middle", "random" to "Random"), mode) { save(enabled, old, chosen, noW, it) }
            choice("From",  listOf("all" to "All", "joined" to "Joined", "only" to "Chosen"), sc) { saveScope(it, only) }
            choice("Old boxes",  listOf("off" to "Off", "also" to "Also", "only" to "Only old"), oldSel) { k -> save(enabled, k == "also", chosen, noW, oldOnly = k == "only") }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ skipOpen = true }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Skip · ${skip.size}", maxLines = 1) }
                OutlinedButton({ langOpen = true }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) { Text(if ((d?.optInt("lang") ?: 0) > 0) serverName(st, d?.optInt("lang") ?: 0) else "Any server", maxLines = 1) }
                if (sc == "only") OutlinedButton({ onlyOpen = true }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Chosen · ${only.size}", maxLines = 1) }
            }
            if (sc == "only") {
                Spacer(Modifier.height(8.dp))
                OutlinedButton({ lookOpen = true }, Modifier.fillMaxWidth()) { Text("Lookout · " + (d?.optString("lookout").orEmpty().ifBlank { "automatic" }), maxLines = 1) }
                val ln = d?.optString("lookoutNote").orEmpty()
                if (ln.isNotBlank()) Text(ln, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { SectionTitle(if (enabled) (if (d?.optBoolean("running") == true) "Accounts · running" else "Accounts · starting") else "Accounts") }
        item { AcctFilter(q, { q = it }, sortMode, choices.size, allChoices.size) }
        items(choices.size) { k ->
            val a = choices[k]; val em = a.optString("email").lowercase()
            val nm = a.optString("nickname").ifBlank { em }
            val main = a.optBoolean("main")
            Seg(k, choices.size) {
                TitleSub(nm + if (main) " (main)" else "")
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Grab", style = MaterialTheme.typography.labelSmall)
                    Switch(chosen.contains(em), { on ->
                        val next = if (on) chosen + em else chosen - em
                        if (on) AcctRecent.touch(em)
                        save(enabled && next.isNotEmpty(), old, next, noW)
                    })
                }
                if (!main) {
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Worker", style = MaterialTheme.typography.labelSmall)
                        Switch(!noW.contains(em), { on -> save(enabled, old, chosen, if (on) noW - em else noW + em) })
                    }
                }
            }
        }
    }
}

/** Gmail with plus addresses as the mailbox for new accounts; the code is read with an app password. */
@Composable
fun GmailPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var st by remember { mutableStateOf<JSONObject?>(null) }
    var mail by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { try { val g = Api.get("/api/gmail"); st = g; mail = g.optString("email") } catch (_: ApiError) {} }
    val has = st?.optBoolean("has") == true
    Screen("Gmail for new accounts", back) {
        item {
            OutlinedTextField(mail, { mail = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Gmail address") })
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(pw, { pw = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(if (has) "App password (saved)" else "App password") }, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
            ErrorLine(err)
            Spacer(Modifier.height(8.dp))
            Button({
                busy = true; err = ""
                scope.launch { try { st = Api.post("/api/gmail", obj("email" to mail, "password" to pw)); pw = "" } catch (e: ApiError) { err = e.message ?: "Could not connect" }; busy = false }
            }, Modifier.fillMaxWidth(), enabled = !busy && mail.isNotBlank() && pw.isNotBlank()) { Text(if (busy) "Checking" else "Save") }
        }
        if (has) {
            item { Spacer(Modifier.height(12.dp)) }
            item { SwitchRow(0, 2, "Use Gmail for new accounts", st?.optBoolean("use") == true) { on -> scope.launch { try { st = Api.post("/api/gmail", obj("use" to on)) } catch (e: ApiError) { err = e.message ?: "" } } } }
            item { IconRow(1, 2, Icons.Rounded.AlternateEmail, "Next address", (st?.optString("email") ?: "").substringBefore("@") + "+" + st?.optString("tag") + st?.optInt("next") + "@gmail.com") }
            item { Spacer(Modifier.height(12.dp)) }
            item { IconRow(0, 1, Icons.Rounded.Delete, "Remove Gmail", tint = MaterialTheme.colorScheme.error) { scope.launch { try { st = Api.post("/api/gmail", obj("remove" to true)); mail = ""; pw = "" } catch (_: ApiError) {} } } }
        }
    }
}

/** Each language server has its own daily bonus. Pick which ones are collected once a day. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BonusRegionsPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val all = listOf("en" to "English", "id" to "Indonesian", "es" to "Spanish", "pt" to "Portuguese", "fr" to "French", "de" to "German", "th" to "Thai", "vi" to "Vietnamese", "ar" to "Arabic")
    var picked by remember { mutableStateOf(Api.prefs.getString("bonus_regions", "en").orEmpty().split(",").filter { it.isNotBlank() }.toSet()) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    fun save(s: Set<String>) { picked = s; Api.prefs.edit().putString("bonus_regions", s.ifEmpty { setOf("en") }.joinToString(",")).apply() }
    Screen("Bonus regions", back) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                all.forEach { (k, n) -> FilterChip(k in picked, { save(if (k in picked) picked - k else picked + k) }, { Text(n) }) }
            }
            Spacer(Modifier.height(16.dp))
            Button({
                busy = true; result = ""
                scope.launch {
                    try {
                        val r = Api.post("/api/daily?regions=${picked.ifEmpty { setOf("en") }.joinToString(",")}")
                        result = r.arr("regions").joinToString("  ") { "${it.optString("region")}: ${if (it.optBoolean("ok")) "claimed" else it.optString("message").ifBlank { "not accepted" }}" }
                    } catch (e: ApiError) { toast(ctx, e.message ?: "Failed") }
                    busy = false
                }
            }, Modifier.fillMaxWidth(), enabled = !busy) { Text(if (busy) "Claiming" else "Claim now") }
            if (result.isNotBlank()) { Spacer(Modifier.height(10.dp)); Text(result, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** The admin picks which areas one person can see and use. Switched off areas disappear for them and the server refuses them too. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccessSheet(u: JSONObject, close: () -> Unit, saved: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val pj = u.optJSONArray("perms")
    var on by remember { mutableStateOf(if (pj == null) Features.map { it.key }.toSet() else (0 until pj.length()).map { pj.getString(it) }.toSet()) }
    var busy by remember { mutableStateOf(false) }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxHeight(0.9f).padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text("Access for ${u.optString("id")}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
            Text("Switched off areas are hidden and cannot be used.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 10.dp))
            androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(Features.size) { i ->
                    val f = Features[i]
                    Seg(i, Features.size) {
                        Icon(f.icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(14.dp))
                        TitleSub(f.label, f.sub)
                        Switch(f.key in on, { v -> on = if (v) on + f.key else on - f.key })
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ on = Features.map { it.key }.toSet() }, Modifier.weight(1f)) { Text("All") }
                OutlinedButton({ on = emptySet() }, Modifier.weight(1f)) { Text("None") }
                Button({
                    busy = true
                    scope.launch { try { Api.post("/api/users/perms", obj("id" to u.optString("id"), "perms" to org.json.JSONArray(on.toList()))); saved() } catch (e: ApiError) { toast(ctx, e.message ?: "Not saved") }; busy = false }
                }, Modifier.weight(1.4f), enabled = !busy) { Text(if (busy) "Saving" else "Save") }
            }
        }
    }
}

/** Pick a picture, choose crop or whole picture, and how strongly it shows. */
@Composable
private fun BgEditor(title: String, bg: Bg) {
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u -> if (u != null) bg.pick(ctx, u) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 64.dp, height = 96.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).clickable { pick.launch("image/*") }, contentAlignment = Alignment.Center) {
                val im = bg.image
                if (im != null) androidx.compose.foundation.Image(im, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) else Icon(Icons.Rounded.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ pick.launch("image/*") }) { Text(if (bg.image == null) "Choose" else "Change") }
                    if (bg.image != null) TextButton({ bg.clear(ctx) }) { Text("Remove") }
                }
                if (bg.image != null) {
                    val o = listOf("crop" to "Fill", "fit" to "Whole")
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        o.forEachIndexed { i, (k, l) -> SegmentedButton(bg.fit == k, { bg.fit = k; bg.save() }, SegmentedButtonDefaults.itemShape(i, o.size)) { Text(l) } }
                    }
                    Slider(bg.alpha, { bg.alpha = it }, valueRange = 0.1f..1f, onValueChangeFinished = { bg.save() })
                }
            }
        }
    }
}
