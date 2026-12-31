package com.ryanjr.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.compose.runtime.*
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Settings: the theme stays on this phone, the rest follows your license like on the website. */
object Prefs {
    var theme by mutableStateOf("auto")
    var palette by mutableStateOf("crimson")
    var momentCols by mutableIntStateOf(2)   // Moments layout: 1 = one below another, 2 = two side by side
    var retries by mutableIntStateOf(4)
    var defViews by mutableStateOf("100")
    var defProcs by mutableStateOf("20")
    var notify by mutableStateOf(false)
    var followWorker by mutableStateOf("")   // "" = all workers, otherwise that one worker's email

    fun init() {
        theme = Api.prefs.getString("theme", "auto") ?: "auto"
        palette = Api.prefs.getString("palette", "crimson") ?: "crimson"
        momentCols = Api.prefs.getInt("momentCols", 2)
        retries = Api.prefs.getInt("retries", 4)
        defViews = Api.prefs.getString("defViews", "100") ?: "100"
        defProcs = Api.prefs.getString("defProcs", "20") ?: "20"
        notify = Api.prefs.getBoolean("notify", false)
        followWorker = Api.prefs.getString("followWorker", "") ?: ""
    }

    suspend fun sync() {
        try {
            val p = Api.get("/api/prefs").optJSONObject("prefs") ?: return
            retries = p.optInt("retries", retries)
            defViews = p.optInt("defViews", defViews.toIntOrNull() ?: 100).toString()
            defProcs = p.optInt("defProcs", defProcs.toIntOrNull() ?: 20).toString()
            notify = p.optBoolean("notify", notify)
            followWorker = p.optString("followWorker", followWorker)
            saveLocal()
        } catch (_: ApiError) {}
    }

    private fun saveLocal() {
        Api.prefs.edit().putString("theme", theme).putString("palette", palette).putInt("momentCols", momentCols).putInt("retries", retries).putString("defViews", defViews)
            .putString("defProcs", defProcs).putBoolean("notify", notify).putString("followWorker", followWorker).apply()
    }

    fun save(scope: CoroutineScope) {
        saveLocal()
        scope.launch {
            try {
                Api.post("/api/prefs", obj("prefs" to obj("retries" to retries, "defViews" to (defViews.toIntOrNull() ?: 100), "defProcs" to (defProcs.toIntOrNull() ?: 20), "notify" to notify, "followWorker" to followWorker)))
            } catch (_: ApiError) {}
        }
    }
}

/** Per-chat choices kept on this phone: which chats sit at the top, and which are silenced. */
object ChatPrefs {
    var pinned by mutableStateOf(setOf<String>())
    var muted by mutableStateOf(setOf<String>())
    var dmNotify by mutableStateOf(true)
    var groupNotify by mutableStateOf(true)

    fun init() {
        pinned = Api.prefs.getStringSet("chat_pinned", emptySet()).orEmpty()
        muted = Api.prefs.getStringSet("chat_muted", emptySet()).orEmpty()
        dmNotify = Api.prefs.getBoolean("dmNotify", true)
        groupNotify = Api.prefs.getBoolean("groupNotify", true)
    }
    fun pin(id: String, on: Boolean) { pinned = if (on) pinned + id else pinned - id; Api.prefs.edit().putStringSet("chat_pinned", pinned).apply() }
    fun mute(id: String, on: Boolean) { muted = if (on) muted + id else muted - id; Api.prefs.edit().putStringSet("chat_muted", muted).apply() }
    fun saveNotify() { Api.prefs.edit().putBoolean("dmNotify", dmNotify).putBoolean("groupNotify", groupNotify).apply() }
}

object Notifier {
    fun send(ctx: Context, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("done", "Finished", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(text.hashCode(), NotificationCompat.Builder(ctx, "done").setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle("LIWOO").setContentText(text).setAutoCancel(true).build())
    }
}

/** Tells you when a run you are watching has finished (if switched on in Settings). */
@Composable
fun NotifyOnFinish(running: Boolean, text: String) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var was by remember { mutableStateOf(false) }
    LaunchedEffect(running) {
        if (was && !running && Prefs.notify) Notifier.send(ctx, text)
        was = running
    }
}
