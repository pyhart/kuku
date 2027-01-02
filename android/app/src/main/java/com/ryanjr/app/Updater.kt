package com.ryanjr.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

/** In-app updates: the server hands over the newest signed build, it is saved in Downloads, and Android's installer opens on it. */
object Updater {
    fun installedCode(ctx: Context): Long =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode } catch (_: Exception) { 0L }

    /** The newest build if it is newer than this one, else null. */
    suspend fun newer(ctx: Context): JSONObject? {
        val j = Api.get("/api/app/update")
        return if (j.optLong("code") > installedCode(ctx)) j else null
    }

    /** Saves the build to Downloads/LIWOO.apk and returns where it is. */
    suspend fun download(ctx: Context, onProgress: (Int) -> Unit): Uri {
        if (Build.VERSION.SDK_INT < 29) throw ApiError("Updating inside the app needs Android 10 or newer.")
        val cr = ctx.contentResolver
        try { cr.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf("LIWOO.apk")) } catch (_: Exception) {}
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "LIWOO.apk")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw ApiError("Could not save the file.")
        try {
            (cr.openOutputStream(uri) ?: throw ApiError("Could not save the file.")).use { Api.download("/api/app/apk", it, onProgress) }
        } catch (e: Exception) { try { cr.delete(uri, null, null) } catch (_: Exception) {}; throw e }
        cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }

    /** Opens Android's installer. The first time, Android asks to allow installs from this app. */
    fun install(ctx: Context, uri: Uri): Boolean {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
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
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf<JSONObject?>(null) }
    var pct by remember { mutableIntStateOf(-1) }
    LaunchedEffect(Unit) { if (Api.signedIn) found = Updater.autoCheck(ctx) }
    val f = found ?: return
    AlertDialog(
        onDismissRequest = { if (pct < 0) found = null },
        title = { Text("Update available") },
        text = { Text(if (pct >= 0) "Downloading $pct%" else "Build ${f.optLong("code")} is ready (${f.optLong("size") / 1048576} MB).") },
        confirmButton = {
            TextButton({
                scope.launch {
                    try { val u = Updater.download(ctx) { pct = it }; found = null; pct = -1; Updater.install(ctx, u) }
                    catch (e: ApiError) { pct = -1; toast(ctx, e.message ?: "Update failed") }
                }
            }, enabled = pct < 0) { Text("Update") }
        },
        dismissButton = { TextButton({ found = null }, enabled = pct < 0) { Text("Later") } },
    )
}

@Composable
fun UpdatePage(back: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf("") }
    var latest by remember { mutableStateOf<JSONObject?>(null) }
    var pct by remember { mutableIntStateOf(-1) }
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
            val newer = (latest?.optLong("code") ?: 0L) > mine
            Button({
                scope.launch {
                    state = ""
                    try {
                        if (!newer) { latest = Api.get("/api/app/update"); state = if (latest!!.optLong("code") > mine) "" else "You have the newest build." }
                        else { val u = Updater.download(ctx) { pct = it }; pct = -1; if (!Updater.install(ctx, u)) state = "Allow installs from this app, then press Update again." }
                    } catch (e: ApiError) { pct = -1; state = e.message ?: "Could not check" }
                }
            }, Modifier.fillMaxWidth(), enabled = pct < 0) { Text(if (pct >= 0) "Downloading $pct%" else if (newer) "Update" else "Check") }
            if (pct >= 0) LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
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
