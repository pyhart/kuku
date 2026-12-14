package com.ryanjr.app

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** One long job as the app shows it: title, numbers and how to stop it. */
class Proc(val key: String, val title: String, val done: Int, val total: Int, val ok: Int, val already: Int, val failed: Int, val running: Boolean, val stop: String)

private fun JSONObject?.procs(): List<Proc> = this?.let { s ->
    val out = ArrayList<Proc>()
    fun g(k: String) = s.optJSONObject(k)
    g("views")?.let { v -> if (v.optInt("total") > 0 || v.optBoolean("running")) out += Proc("views", v.optJSONObject("novel")?.optString("title").orEmpty().ifBlank { "Views" }, v.optInt("done"), v.optInt("total"), v.optInt("ok"), 0, v.optInt("fail"), v.optBoolean("running"), "/api/stop") }
    g("likes")?.let { l -> if (l.optInt("actionsTotal") > 0 || l.optBoolean("running")) out += Proc("likes", l.optJSONObject("novel")?.optString("title").orEmpty().ifBlank { "Likes" }, l.optInt("actionsDone"), l.optInt("actionsTotal"), l.optInt("liked"), l.optInt("already"), l.optInt("failed"), l.optBoolean("running"), "/api/likes/stop") }
    g("social")?.let { x -> if (x.optInt("actionsTotal") > 0 || x.optBoolean("running")) out += Proc("social", x.optString("label").ifBlank { x.optString("kind") }, x.optInt("actionsDone"), x.optInt("actionsTotal"), x.optInt("ok"), x.optInt("already"), x.optInt("failed"), x.optBoolean("running"), "/api/social/stop") }
    g("bulk")?.let { b -> if (b.optInt("total") > 0 || b.optBoolean("running")) out += Proc("bulk", "Creating accounts", b.optInt("ok") + b.optInt("fail"), b.optInt("total"), b.optInt("ok"), 0, b.optInt("fail"), b.optBoolean("running"), "/api/accounts/create/bulk/stop") }
    out
}.orEmpty()

/** All four job statuses in one poll, so the floating button and the Processes page agree. */
@Composable
fun rememberProcs(ms: Long = 1500): State<List<Proc>> = produceState(emptyList<Proc>()) {
    while (true) {
        val o = JSONObject()
        suspend fun add(k: String, p: String) { try { o.put(k, Api.get(p)) } catch (_: Exception) {} }
        add("views", "/api/status"); add("likes", "/api/likes/status"); add("social", "/api/social/status"); add("bulk", "/api/accounts/create/bulk/status")
        value = o.procs(); delay(ms)
    }
}

/** A small round button above the tab bar that shows only while something runs. Tap it to see the running jobs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoxScope.ProcessBubble(bottom: androidx.compose.ui.unit.Dp) {
    val all by rememberProcs()
    val running = all.filter { it.running }
    var open by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AnimatedVisibility(running.isNotEmpty(), Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = bottom + 12.dp), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
        BadgedBox(badge = { Badge { Text("${running.size}") } }) {
            SmallFloatingActionButton({ open = true }, containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
            }
        }
    }
    LaunchedEffect(running.isEmpty()) { if (running.isEmpty()) open = false }
    if (open) ModalBottomSheet({ open = false }) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            running.forEach { p ->
                LiveCard(p.title, p.done, p.total, p.ok, p.already, p.failed) { scope.launch { try { Api.post(p.stop) } catch (_: ApiError) {} } }
            }
        }
    }
}

/** Settings > Processes: the last run of every kind of job, finished or stopped. */
@Composable
fun ProcessesPage(back: () -> Unit) {
    val all by rememberProcs(3000)
    val scope = rememberCoroutineScope()
    Screen("Processes", onBack = back, profile = false) {
        if (all.isEmpty()) item { Text("Nothing has run yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        all.forEach { p -> item(p.key) { LiveCard(p.title, p.done, p.total, p.ok, p.already, p.failed, if (p.running) ({ scope.launch { try { Api.post(p.stop) } catch (_: ApiError) {} } }) else null); Spacer(Modifier.height(10.dp)) } }
    }
}
