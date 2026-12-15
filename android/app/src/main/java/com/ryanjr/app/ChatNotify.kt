package com.ryanjr.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Background message notifications. Off by default. When on, a WorkManager job wakes about every
 * 15 minutes (battery friendly, no always-on service), reads the chat list, and shows a notification
 * for a chat whose newest message is newer than the last one we saw, honouring mute and the DM/group
 * switches. There is no foreground service, so it never runs non-stop.
 */
object ChatNotify {
    private const val WORK = "chatNotify"
    private const val CHANNEL = "chats"

    fun isEnabled(): Boolean = Api.prefs.getBoolean("chatNotify", false)

    fun setEnabled(ctx: Context, on: Boolean) {
        Api.prefs.edit().putBoolean("chatNotify", on).apply()
        val wm = WorkManager.getInstance(ctx.applicationContext)
        if (on) {
            val req = PeriodicWorkRequestBuilder<ChatNotifyWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
        } else {
            wm.cancelUniqueWork(WORK)
        }
    }

    fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH))
    }

    fun show(ctx: Context, id: String, title: String, text: String) {
        channel(ctx)
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        val pi = if (open != null) android.app.PendingIntent.getActivity(ctx, id.hashCode(), open, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT) else null
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_chat).setContentTitle(title).setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).apply { if (pi != null) setContentIntent(pi) }.build()
        try { NotificationManagerCompat.from(ctx).notify(id.hashCode(), n) } catch (_: SecurityException) {}
    }
}

class ChatNotifyWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        try {
            Api.init(ctx as Application); ChatPrefs.init()
        } catch (_: Throwable) { return Result.success() }
        if (!ChatNotify.isEnabled() || !Api.signedIn) return Result.success()
        val data = try { Api.get("/api/groups/conversations") } catch (_: Throwable) { return Result.retry() }
        val items = data.arr("items")
        val prefs = Api.prefs
        for (c in items) {
            val id = c.optString("id"); if (id.isBlank()) continue
            val at = c.optLong("at")
            val key = "notifseen_$id"
            val seen = prefs.getLong(key, -1L)
            prefs.edit().putLong(key, at).apply()
            if (seen < 0L || at <= seen) continue                 // first sight, or nothing newer
            if (ChatPrefs.muted.contains(id)) continue
            val isDm = id.startsWith("sc_")
            if (isDm && !ChatPrefs.dmNotify) continue
            if (!isDm && !ChatPrefs.groupNotify) continue
            val title = c.optString("name").ifBlank { if (isDm) "New message" else "Group" }
            val text = c.optString("text").ifBlank { "New message" }
            ChatNotify.show(ctx, id, title, text)
        }
        return Result.success()
    }
}
