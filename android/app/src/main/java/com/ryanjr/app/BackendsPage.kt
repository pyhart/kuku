package com.ryanjr.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Add, pick and health-check the backends this phone can connect to. One at a time; falls back if one is down. */
@Composable
fun BackendsPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var items by remember { mutableStateOf(Backends.all()) }
    var active by remember { mutableStateOf(Api.base) }
    var addUrl by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // Peer sync key (admin) state: declared here in the composable body, not inside the LazyListScope below.
    var syncKey by remember { mutableStateOf("") }
    var keySet by remember { mutableStateOf(false) }
    var keyBusy by remember { mutableStateOf(false) }
    LaunchedEffect(active) { if (Access.admin) try { keySet = Api.get("/api/agent/synckey").optBoolean("set") } catch (_: ApiError) {} }
    // url -> device name (online), "" (offline), or "?" (still checking)
    val status = remember { mutableStateMapOf<String, String>() }

    fun check(url: String) {
        if (status[url] == null) status[url] = "?"
        scope.launch { status[url] = Backends.probe(url) ?: "" }
    }
    LaunchedEffect(items, active) {
        check(active)
        items.forEach { check(it.optString("url")) }
    }

    Screen("Backends", back) {
        item {
            Text(
                "Connect to one backend at a time. If it is down, the app falls back to another saved one that is up. Each backend keeps its own sign-in.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }

        item { SectionTitle("Connected") }
        item {
            val n = status[active]
            Seg(0, 1) {
                Icon(Icons.Rounded.Dns, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(12.dp))
                TitleSub(if (!n.isNullOrBlank() && n != "?") n else shortUrl(active), active)
                StatusDot(n)
            }
        }

        item { SectionTitle("Saved backends") }
        val others = items.filter { it.optString("url") != active }
        if (others.isEmpty()) item {
            Text("No other backends saved yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
        }
        items(others.size) { i ->
            val b = others[i]; val u = b.optString("url"); val n = status[u]
            Seg(i, others.size, onClick = {
                Backends.connect(u); active = Api.base
                scope.launch { Me.refresh() }
                toast(ctx, "Connected to ${if (!n.isNullOrBlank() && n != "?") n else shortUrl(u)}")
            }, onLongClick = { if (!b.optBoolean("local")) { Backends.remove(u); items = Backends.all() } }) {
                Icon(Icons.Rounded.Dns, null); Spacer(Modifier.width(12.dp))
                TitleSub(b.optString("name").ifBlank { shortUrl(u) }, u)
                StatusDot(n)
            }
        }

        item { SectionTitle("Sync") }
        item {
            var syncing by remember { mutableStateOf(false) }
            Button({
                syncing = true
                scope.launch {
                    try { val r = Api.post("/api/sync/now"); toast(ctx, if (r.optBoolean("ok")) "Synced. ${r.optInt("total")} accounts" else r.optString("error").ifBlank { "Sync failed" }) }
                    catch (e: ApiError) { toast(ctx, e.message ?: "Sync failed") }
                    syncing = false
                }
            }, Modifier.fillMaxWidth(), enabled = !syncing) { Text(if (syncing) "Syncing…" else "Sync this backend from the cloud") }
            Spacer(Modifier.height(6.dp))
            Text("Pulls the latest shared accounts, mailboxes and settings from the cloud and merges them in. Do it whenever you want the servers to match.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
        }

        // Admin: a shared sync key lets this backend pull another backend's agents/roles directly, even with no license.
        if (Access.admin) {
            // The backend never sends the key back, only whether one is set (loaded in the body above).
            item { SectionTitle("Peer sync key") }
            item { InfoEye("Each backend (this phone, the always-on PC, any other) can copy another backend's agents and roles. The sync key is just a shared password that lets them trust each other to do it. Tap \"Generate a key\" once, then type that SAME key on your other backends. Leave it blank and pulling still works between backends on this one device. The key is never shown again after it is saved.", "What is the sync key?") }
            item {
                OutlinedTextField(
                    syncKey, { syncKey = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp),
                    label = { Text(if (keySet) "A key is set — type or generate a new one to change it" else "Shared key (same on every backend)") },
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton({ val pool = "abcdefghijkmnpqrstuvwxyz23456789"; syncKey = buildString { repeat(12) { append(pool[pool.indices.random()]) } } }, Modifier.fillMaxWidth()) { Text("Generate a key") }
                Spacer(Modifier.height(8.dp))
                Button({
                    keyBusy = true
                    scope.launch {
                        try { val r = Api.post("/api/agent/synckey", obj("key" to syncKey.trim())); keySet = r.optBoolean("set"); toast(ctx, "Key saved") }
                        catch (e: ApiError) { toast(ctx, e.message ?: "Could not save key") }
                        keyBusy = false
                    }
                }, Modifier.fillMaxWidth(), enabled = !keyBusy && syncKey.isNotBlank()) { Text(if (keyBusy) "Saving…" else "Save key") }
                Spacer(Modifier.height(12.dp))
            }
            val peers = items.filter { it.optString("url") != active }
            if (peers.isNotEmpty()) item { Text("Pull agents and roles into this backend from:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)) }
            items(peers.size) { i ->
                val p = peers[i]; val u = p.optString("url")
                var pulling by remember(u) { mutableStateOf(false) }
                OutlinedButton({
                    pulling = true
                    scope.launch {
                        try { val r = Api.post("/api/sync/now", obj("from" to u, "key" to syncKey.trim())); toast(ctx, if (r.optBoolean("ok")) "Pulled. ${r.optInt("total")} accounts" else r.optString("error").ifBlank { "Pull failed" }) }
                        catch (e: ApiError) { toast(ctx, e.message ?: "Pull failed") }
                        pulling = false
                    }
                }, Modifier.fillMaxWidth().padding(bottom = 6.dp), enabled = !pulling) { Text(if (pulling) "Pulling…" else "Pull from ${p.optString("name").ifBlank { shortUrl(u) }}") }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }

        item { SectionTitle("Add a backend") }
        item {
            OutlinedTextField(
                addUrl, { addUrl = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp),
                label = { Text("Address, e.g. 192.168.1.68:8799") },
            )
            Spacer(Modifier.height(8.dp))
            Button({
                val u = addUrl.trim()
                if (u.isBlank()) return@Button
                busy = true
                scope.launch {
                    val n = Backends.probe(u)
                    if (n == null) toast(ctx, "Could not reach that backend")
                    else { Backends.add(u, n); items = Backends.all(); addUrl = ""; toast(ctx, "Added $n") }
                    busy = false
                }
            }, Modifier.fillMaxWidth(), enabled = !busy) { Text(if (busy) "Checking…" else "Check and add") }
            Spacer(Modifier.height(6.dp))
            Text("Long-press a saved backend to remove it.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun shortUrl(u: String) = u.removePrefix("https://").removePrefix("http://")

/** A small dot: grey while checking, red when offline, accent when the backend answered. */
@Composable
private fun StatusDot(name: String?) {
    val cs = MaterialTheme.colorScheme
    val color = when {
        name == null || name == "?" -> cs.onSurfaceVariant.copy(alpha = 0.5f)
        name.isBlank() -> cs.error
        else -> cs.primary
    }
    Box(Modifier.size(9.dp).clip(CircleShape).background(color))
}
