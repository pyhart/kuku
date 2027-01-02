package com.ryanjr.app

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** In-app updates: the server hands over the newest signed build, it is saved in Downloads, and Android's installer opens on it. */
object Updater {
    fun installedCode(ctx: Context): Long =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode } catch (_: Exception) { 0L }

    private fun dm(ctx: Context) = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    /** The newest build if it is newer than this one, else null. Carries code, size, name, url. */
    suspend fun newer(ctx: Context): JSONObject? {
        val j = Api.get("/api/app/update")
        return if (j.optLong("code") > installedCode(ctx)) j else null
    }

    // The current download is remembered on the phone, so it keeps running and its progress still
    // shows after you leave this screen. Android draws its own download notification while it runs.
    fun dlId(ctx: Context): Long = Api.prefs.getLong("dlId", -1L)
    fun dlCode(ctx: Context): Long = Api.prefs.getLong("dlCode", -1L)

    /** Start a background download of [code] from [url] (the public GitHub release, no server load). */
    fun start(ctx: Context, code: Long, url: String) {
        reset(ctx)
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle("LIWOO build $code")
            .setDescription("Downloading the update")
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "LIWOO-$code.apk")
        val id = dm(ctx).enqueue(req)
        Api.prefs.edit().putLong("dlId", id).putLong("dlCode", code).apply()
    }

    /** [status, percent]. status is a DownloadManager.STATUS_* value, or -1 when nothing is queued. */
    fun progress(ctx: Context): IntArray {
        val id = dlId(ctx); if (id < 0) return intArrayOf(-1, -1)
        return try {
            dm(ctx).query(DownloadManager.Query().setFilterById(id)).use { c ->
                if (c == null || !c.moveToFirst()) return intArrayOf(-1, -1)
                val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val so = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val tot = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                intArrayOf(st, if (tot > 0) (so * 100 / tot).toInt() else -1)
            }
        } catch (_: Exception) { intArrayOf(-1, -1) }
    }

    /** An installable content link to the finished download, or null. */
    fun downloadedUri(ctx: Context): Uri? {
        val id = dlId(ctx); if (id < 0) return null
        return try { dm(ctx).getUriForDownloadedFile(id) } catch (_: Exception) { null }
    }

    /** Opens Android's installer. The first time, Android asks to allow installs from this app. */
    fun install(ctx: Context, uri: Uri): Boolean {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    /** Forget and delete any queued or finished download, so the next Update starts fresh. */
    fun reset(ctx: Context) {
        val id = dlId(ctx); if (id >= 0) try { dm(ctx).remove(id) } catch (_: Exception) {}
        Api.prefs.edit().remove("dlId").remove("dlCode").apply()
    }

    /** Looks at most once every 6 hours, so it never slows the app. */
    suspend fun autoCheck(ctx: Context): JSONObject? {
        val last = Api.prefs.getLong("updChecked", 0L)
        if (System.currentTimeMillis() - last < 6 * 3600_000L) return null
        return try { newer(ctx).also { Api.prefs.edit().putLong("updChecked", System.currentTimeMillis()).apply() } } catch (_: ApiError) { null }
    }
}

/** Shown on start when a newer build exists. */
@Composable
fun UpdatePrompt() {
    val ctx = LocalContext.current
    var found by remember { mutableStateOf<JSONObject?>(null) }
    var prog by remember { mutableIntStateOf(-1) }
    var working by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (Api.signedIn) found = Updater.autoCheck(ctx) }
    val f = found ?: return
    val code = f.optLong("code")
    // Follow the background download and install the moment it finishes. Leaving the dialog does not
    // stop it: Android keeps downloading and shows its own notification.
    LaunchedEffect(working) {
        while (working) {
            val p = Updater.progress(ctx); prog = p[1]
            when {
                p[0] == DownloadManager.STATUS_SUCCESSFUL -> { working = false; Updater.downloadedUri(ctx)?.let { Updater.install(ctx, it) }; found = null }
                p[0] == DownloadManager.STATUS_FAILED || p[0] < 0 -> { working = false; toast(ctx, "Download stopped. Tap Update to retry.") }
            }
            delay(700)
        }
    }
    AlertDialog(
        onDismissRequest = { if (!working) found = null },
        title = { Text("Update available") },
        text = { Text(if (working) (if (prog >= 0) "Downloading $prog%" else "Starting…") else "Build $code is ready (${f.optLong("size") / 1048576} MB).") },
        confirmButton = {
            TextButton({
                // Already downloaded this build? install the saved file instead of fetching it again.
                if (Updater.dlCode(ctx) == code && Updater.progress(ctx)[0] == DownloadManager.STATUS_SUCCESSFUL) {
                    Updater.downloadedUri(ctx)?.let { Updater.install(ctx, it) }; found = null
                } else {
                    val url = f.optString("url")
                    if (url.isBlank()) toast(ctx, "No download link.") else { Updater.start(ctx, code, url); working = true }
                }
            }, enabled = !working) { Text("Update") }
        },
        dismissButton = { TextButton({ found = null }, enabled = !working) { Text("Later") } },
    )
}

@Composable
fun UpdatePage(back: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf("") }
    var latest by remember { mutableStateOf<JSONObject?>(null) }
    var prog by remember { mutableIntStateOf(-1) }
    var working by remember { mutableStateOf(false) }
    // Backend (admin) section state: declared here in the composable body, not inside the LazyListScope below.
    var ver by remember { mutableStateOf<JSONObject?>(null) }
    var bstate by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    val mine = Updater.installedCode(ctx)
    Screen("Update", back) {
        item { Seg(0, 2) { TitleSub("This build"); Text("$mine", style = MaterialTheme.typography.titleMedium) } }
        item { Seg(1, 2) { TitleSub("Newest build"); Text(latest?.optLong("code")?.toString() ?: "-", style = MaterialTheme.typography.titleMedium) } }
        item {
            Spacer(Modifier.height(12.dp))
            val lcode = latest?.optLong("code") ?: 0L
            val newer = lcode > mine
            val dlDone = Updater.dlCode(ctx) == lcode && lcode > 0 && Updater.progress(ctx)[0] == DownloadManager.STATUS_SUCCESSFUL
            // The download runs in the background; poll it so the bar and percent keep moving here too.
            LaunchedEffect(working) {
                while (working) {
                    val p = Updater.progress(ctx); prog = p[1]
                    when {
                        p[0] == DownloadManager.STATUS_SUCCESSFUL -> { working = false; state = "Downloaded. Tap Install." }
                        p[0] == DownloadManager.STATUS_FAILED || p[0] < 0 -> { working = false; state = "The download stopped. Tap Re-download." }
                    }
                    delay(600)
                }
            }
            Button({
                scope.launch {
                    state = ""
                    try {
                        when {
                            dlDone -> { Updater.downloadedUri(ctx)?.let { if (!Updater.install(ctx, it)) state = "Allow installs from this app, then tap Install again." } }
                            newer -> { val url = latest!!.optString("url"); if (url.isBlank()) state = "No download link." else { Updater.start(ctx, lcode, url); working = true } }
                            else -> { latest = Api.get("/api/app/update"); if (latest!!.optLong("code") <= mine) state = "You have the newest build." }
                        }
                    } catch (e: ApiError) { state = e.message ?: "Could not check" }
                }
            }, Modifier.fillMaxWidth(), enabled = !working) {
                Text(when { working -> if (prog >= 0) "Downloading $prog%" else "Starting…"; dlDone -> "Install"; newer -> "Update"; else -> "Check" })
            }
            if (working) {
                if (prog >= 0) LinearProgressIndicator(progress = { prog / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            // If a download is corrupt or stuck, clear it and pull a fresh copy.
            if (Updater.dlCode(ctx) >= 0 || working) {
                TextButton({ Updater.reset(ctx); working = false; prog = -1; state = "Cleared. Tap Update to download again." }, Modifier.padding(top = 4.dp)) { Text("Reset / re-download") }
            }
            ErrorLine(state)
        }

        // Admin only: the version the connected backend is running, and a button to update it from
        // GitHub and restart it. A backend bundled inside the app reports that it updates with the app.
        if (Access.admin) {
            // On demand only: nothing is fetched until you tap Check, so it never polls in the background.
            item { Spacer(Modifier.height(20.dp)); SectionTitle("Backend") }
            item {
                Seg(0, 2) {
                    TitleSub("Running version")
                    val v = ver
                    Text(if (v == null) "Tap Check" else if (v.optBoolean("repo")) "${v.optString("sha")} · ${v.optString("date")}" else "Bundled build", style = MaterialTheme.typography.titleMedium)
                    if (v != null && v.optString("subject").isNotBlank()) Text(v.optString("subject"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton({
                        checking = true
                        scope.launch { try { ver = Api.get("/api/version") } catch (e: ApiError) { bstate = e.message ?: "Could not check" }; checking = false }
                    }, enabled = !checking) { Text(if (checking) "Checking…" else "Check version") }
                }
            }
            item {
                Seg(1, 2) {
                    Button({
                        busy = true; bstate = ""
                        scope.launch {
                            try { val r = Api.post("/api/update"); bstate = r.optString("message"); if (r.optBoolean("updated")) { kotlinx.coroutines.delay(4000); try { ver = Api.get("/api/version") } catch (_: ApiError) {} } }
                            catch (e: ApiError) { bstate = e.message ?: "Update failed" }
                            busy = false
                        }
                    }, Modifier.fillMaxWidth(), enabled = !busy) { Text(if (busy) "Updating…" else "Update backend") }
                    Spacer(Modifier.height(6.dp))
                    Text("Pulls the latest code from GitHub and restarts this backend. The always-on PC comes back on its own in a few seconds.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ErrorLine(bstate)
                }
            }
        }
    }
}
