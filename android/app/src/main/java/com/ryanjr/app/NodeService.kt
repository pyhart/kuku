package com.ryanjr.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.system.Os
import androidx.core.app.NotificationCompat
import java.io.File

/**
 * Runs the real LIWOO Node server in-process via the embedded nodejs-mobile runtime.
 * On first launch it copies the bundled server (assets/nodejs-project) to the app's
 * files dir, then starts Node on a background thread. The server listens on
 * 127.0.0.1:8799, so the app talks to it exactly like any other backend.
 */
class NodeService : Service() {

    companion object {
        const val PORT = 8799
        const val LOCAL_URL = "http://127.0.0.1:$PORT"
        private const val CHANNEL = "liwoo-backend"
        @Volatile var started = false; private set
        @Volatile var running = false; private set
        @Volatile private var nodeAttempted = false
        private var thread: Thread? = null

        init { System.loadLibrary("node"); System.loadLibrary("native-lib") }

        fun start(ctx: Context) {
            val i = Intent(ctx, NodeService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, NodeService::class.java)) }
    }

    // JNI entry defined in native-lib.cpp.
    private external fun startNodeWithArguments(args: Array<String>): Int

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 26) {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr.createNotificationChannel(NotificationChannel(CHANNEL, "LIWOO backend", NotificationManager.IMPORTANCE_LOW))
        }
        val note: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("LIWOO")
            .setContentText("Running on this device")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .build()
        startForeground(1, note)
        launch()
        return START_STICKY
    }

    private fun launch() {
        if (started || nodeAttempted) return
        started = true
        nodeAttempted = true
        thread = Thread {
            try {
                val projectDir = File(filesDir, "nodejs-project")
                extractProject(projectDir)
                val server = File(projectDir, "server.js")
                // The server reads these; HOME/TMPDIR must be writable on the phone.
                Os.setenv("PORT", PORT.toString(), true)
                Os.setenv("NODE_ENV", "production", true)
                Os.setenv("HOME", filesDir.absolutePath, true)
                Os.setenv("TMPDIR", cacheDir.absolutePath, true)
                Os.setenv("LIWOO_NAME", Build.MODEL ?: "This phone", true)
                Os.setenv("LIWOO_LOCAL", "1", true)
                running = true
                startNodeWithArguments(arrayOf("node", server.absolutePath))
            } catch (e: Throwable) {
                android.util.Log.e("liwoo-node", "node failed: ${e.message}", e)
            } finally {
                running = false
                started = false
            }
        }.apply { isDaemon = true; start() }
    }

    /** Copy assets/nodejs-project -> filesDir/nodejs-project. Re-copies when the bundled version changes. */
    private fun extractProject(dest: File) {
        val stamp = File(dest, ".bundle-version")
        val current = "$PORT-${packageManager.getPackageInfo(packageName, 0).versionCode}"
        if (dest.exists() && stamp.exists() && stamp.readText() == current) return
        dest.deleteRecursively(); dest.mkdirs()
        copyAsset("nodejs-project", dest)
        stamp.writeText(current)
    }

    private fun copyAsset(path: String, outDir: File) {
        val am = assets
        val children = am.list(path) ?: emptyArray()
        if (children.isEmpty()) {
            // It's a file.
            outDir.parentFile?.mkdirs()
            am.open(path).use { input -> outDir.outputStream().use { input.copyTo(it) } }
            return
        }
        outDir.mkdirs()
        for (c in children) copyAsset("$path/$c", File(outDir, c))
    }

    override fun onDestroy() {
        super.onDestroy()
        // nodejs-mobile has no clean stop; the process-level daemon thread ends with the app.
        running = false
    }
}
