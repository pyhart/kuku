package com.ryanjr.app

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.Close
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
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
    g("join")?.let { j -> if (j.optInt("total") > 0 || j.optBoolean("running")) out += Proc("join", "Joining groups", j.optInt("done"), j.optInt("total"), j.optInt("ok"), j.optInt("already"), j.optInt("failed"), j.optBoolean("running"), "/api/groups/join/stop") }
    out
}.orEmpty()

/** All four job statuses in one poll, so the floating button and the Processes page agree. */
@Composable
fun rememberProcs(ms: Long = 1500): State<List<Proc>> = produceState(emptyList<Proc>()) {
    while (true) {
        val o = JSONObject()
        suspend fun add(k: String, p: String) { try { o.put(k, Api.get(p)) } catch (_: Exception) {} }
        add("views", "/api/status"); add("likes", "/api/likes/status"); add("social", "/api/social/status"); add("bulk", "/api/accounts/create/bulk/status"); add("join", "/api/groups/job")
        value = o.procs(); delay(ms)
    }
}

/** The cat on the tab bar line while something runs. Tap: the running jobs. Hold and drag: a cross appears, drop it there to hide the ghost until the next run. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoxScope.ProcessBubble(bottomIn: androidx.compose.ui.unit.Dp) {
    // never lower than the system bar, whether or not the app tab bar is on this page
    val sys = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottom = maxOf(bottomIn, sys)
    val all by rememberProcs()
    val running = all.filter { it.running }
    var open by remember { mutableStateOf(false) }
    var hidden by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dx by remember { mutableFloatStateOf(0f) }
    var dy by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val screenW = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    // The ghost sits 38dp from the right edge and the cross sits in the middle of the same row.
    val tx = with(density) { (screenW / 2f - (screenW - 58f)).dp.toPx() }
    val reach = with(density) { 64.dp.toPx() }
    val over = dragging && Math.hypot((dx - tx).toDouble(), dy.toDouble()) < reach
    val ox by animateFloatAsState(if (dragging || hidden) dx else 0f, if (dragging) snap() else spring(stiffness = Spring.StiffnessMediumLow), label = "gx")
    val oy by animateFloatAsState(if (dragging || hidden) dy else 0f, if (dragging) snap() else spring(stiffness = Spring.StiffnessMediumLow), label = "gy")
    val sc by animateFloatAsState(if (over) 0.7f else if (dragging) 1.18f else 1f, spring(stiffness = Spring.StiffnessMedium), label = "gs")
    AnimatedVisibility(dragging, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + 6.dp), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
        val s by animateFloatAsState(if (over) 1.3f else 1f, spring(stiffness = Spring.StiffnessMedium), label = "cross")
        Surface(Modifier.size(56.dp).graphicsLayer { scaleX = s; scaleY = s }, shape = CircleShape, color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 6.dp) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Close, "Hide", tint = if (over) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    AnimatedVisibility(running.isNotEmpty() && !hidden, Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = bottom), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
        Box(
            Modifier
                .pointerInput(Unit) { detectTapGestures(onTap = { open = true }) }
                .pointerInput(Unit) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { dragging = true; dx = 0f; dy = 0f; haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress) },
                        onDrag = { c, d -> c.consume(); dx += d.x; dy += d.y },
                        onDragEnd = {
                            if (Math.hypot((dx - tx).toDouble(), dy.toDouble()) < reach) { dx = tx; dy = 0f; hidden = true }
                            dragging = false
                        },
                        onDragCancel = { dragging = false },
                    )
                }
                .offset { IntOffset(ox.roundToInt(), oy.roundToInt()) }
                .graphicsLayer { scaleX = sc; scaleY = sc },
        ) {
            CatLoader(running.size)
        }
    }
    LaunchedEffect(running.isEmpty()) { if (running.isEmpty()) { open = false; hidden = false; dragging = false; dx = 0f; dy = 0f } }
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
