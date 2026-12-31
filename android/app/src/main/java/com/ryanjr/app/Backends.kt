package com.ryanjr.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * The backends you can connect to: the one on this phone by default, or any remote one you add
 * (a VPS, a Raspberry Pi, a desktop, a host). You connect to one at a time; if it is down, the app
 * can fall back to another saved one that is up. Each backend keeps its own sign-in (cookies are per host).
 */
object Backends {
    // A short-timeout client just for health checks, so a dead backend fails fast.
    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).callTimeout(7, TimeUnit.SECONDS).build()

    private fun norm(u: String) = normBase(u)

    val LOCAL_URL = NodeService.LOCAL_URL
    fun isLocal(u: String) = u.contains("127.0.0.1") || u.contains("localhost")

    /** The always-present backend built into this phone. */
    fun local(): JSONObject = obj("url" to LOCAL_URL, "name" to "This phone", "local" to true)

    /** The saved remote list. Each entry is { url, name }. */
    fun list(): List<JSONObject> {
        val raw = Api.prefs.getString("backends", "[]") ?: "[]"
        return try { val a = JSONArray(raw); (0 until a.length()).mapNotNull { a.optJSONObject(it) } } catch (_: Exception) { emptyList() }
    }

    /** The on-device backend first, then every saved remote one. This is what the UI shows. */
    fun all(): List<JSONObject> = listOf(local()) + list().filter { !isLocal(it.optString("url")) }

    private fun save(items: List<JSONObject>) {
        Api.prefs.edit().putString("backends", JSONArray(items).toString()).apply()
    }

    fun add(url: String, name: String) {
        val u = norm(url)
        val items = list().filter { it.optString("url") != u }.toMutableList()
        items.add(0, obj("url" to u, "name" to name.ifBlank { u }))
        save(items)
    }

    fun remove(url: String) {
        val u = norm(url)
        save(list().filter { it.optString("url") != u })
    }

    /** Switch the app to this backend. Starts the on-device server when going local, stops it otherwise. */
    fun connect(url: String) {
        val u = norm(url)
        Api.changeBase(u)
        try { if (isLocal(u)) NodeService.start(Api.context) else NodeService.stop(Api.context) } catch (_: Throwable) {}
    }

    /** Ask a backend who it is. Returns its device name, or null if it is unreachable or not a LIWOO backend. */
    suspend fun probe(url: String): String? = withContext(Dispatchers.IO) {
        try {
            probeClient.newCall(Request.Builder().url(norm(url) + "/api/whoami").get().build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val j = JSONObject(r.body?.string().orEmpty())
                val name = j.optString("name").ifBlank { j.optString("host") }
                if (name.isBlank()) null else name
            }
        } catch (_: Exception) { null }
    }

    /**
     * If the current backend answers, keep it. Otherwise switch to the first saved backend that answers.
     * Returns true when the app is now pointed at a reachable backend.
     */
    suspend fun ensureReachable(): Boolean {
        if (probe(Api.base) != null) return true
        for (b in list()) {
            val u = b.optString("url")
            if (norm(u) == norm(Api.base)) continue
            if (probe(u) != null) { connect(u); return true }
        }
        // Nothing remote answered: fall back to the backend built into this phone.
        connect(LOCAL_URL)
        return true
    }
}
