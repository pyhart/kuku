package com.ryanjr.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ApiError(message: String, val status: Int = 0) : Exception(message)

class App : Application(), coil.ImageLoaderFactory {
    // Cap the image cache so avatars and pictures can't keep growing the app's storage forever:
    // at most ~48 MB on disk and ~15% of RAM, with the oldest images dropped first.
    override fun newImageLoader(): coil.ImageLoader =
        coil.ImageLoader.Builder(this)
            .crossfade(true)
            .memoryCache { coil.memory.MemoryCache.Builder(this).maxSizePercent(0.15).build() }
            .diskCache { coil.disk.DiskCache.Builder().directory(cacheDir.resolve("image_cache")).maxSizeBytes(48L * 1024 * 1024).build() }
            .build()

    override fun onCreate() {
        super.onCreate()
        Api.init(this)
        // First launch defaults to the backend built into this phone. The embedded
        // Node server starts automatically whenever the chosen backend is local.
        val p = getSharedPreferences("ryan", Context.MODE_PRIVATE)
        if (!p.contains("base")) Api.changeBase(NodeService.LOCAL_URL)
        if (Api.base.contains("127.0.0.1") || Api.base.contains("localhost")) {
            try { NodeService.start(this) } catch (_: Throwable) {}
        }
        Prefs.init(); ChatPrefs.init(); Backdrops.init(this); Me.hydrate()
    }
}

/** Talks to the Ryan Jr server (directly or through the relay). Same routes the website uses. */
object Api {
    private lateinit var app: Application
    val context: Context get() = app
    val prefs get() = app.getSharedPreferences("ryan", Context.MODE_PRIVATE)

    var base by mutableStateOf("https://mobi-suite.pages.dev")
    var signedIn by mutableStateOf(false)
    var user by mutableStateOf("")

    private val jarStore = HashMap<String, MutableList<Cookie>>()
    private val jar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            synchronized(jarStore) {
                val l = jarStore.getOrPut(url.host) { mutableListOf() }
                for (c in cookies) { l.removeAll { it.name == c.name }; if (c.expiresAt > System.currentTimeMillis()) l.add(c) }
                prefs.edit().putStringSet("cookies:" + url.host, l.map { it.toString() }.toSet()).apply()
            }
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(jarStore) {
            val l = jarStore.getOrPut(url.host) {
                (prefs.getStringSet("cookies:" + url.host, emptySet()) ?: emptySet()).mapNotNull { Cookie.parse(url, it) }.toMutableList()
            }
            l.filter { it.expiresAt > System.currentTimeMillis() }
        }
    }
    private val client = OkHttpClient.Builder().cookieJar(jar)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()

    fun init(a: Application) {
        app = a
        base = prefs.getString("base", base) ?: base
        user = prefs.getString("user", "") ?: ""
        signedIn = prefs.getBoolean("signedIn", false)
    }

    fun changeBase(v: String) {
        base = normBase(v)
        prefs.edit().putString("base", base).apply()
    }

    private fun markSigned(v: Boolean, name: String = "") {
        signedIn = v; user = name
        prefs.edit().putBoolean("signedIn", v).putString("user", name).apply()
    }

    private suspend fun run(req: Request): JSONObject = withContext(Dispatchers.IO) {
        try {
            client.newCall(req).execute().use { r ->
                val text = r.body?.string().orEmpty()
                val j = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
                if (r.code == 401 && j.optBoolean("auth")) { markSigned(false); throw ApiError("Signed out", 401) }
                if (!r.isSuccessful) throw ApiError(j.optString("error").ifBlank { j.optString("message") }.ifBlank { "Error ${r.code}" }, r.code)
                j
            }
        } catch (e: ApiError) { throw e } catch (e: Exception) { throw ApiError("Cannot reach the app. Is it running?") }
    }

    /** Streams a file from the server to [out]; used by the updater. Reports progress 0..100. */
    suspend fun download(path: String, out: java.io.OutputStream, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        try {
            client.newCall(Request.Builder().url("$base$path").get().build()).execute().use { r ->
                if (!r.isSuccessful) throw ApiError(try { JSONObject(r.body?.string().orEmpty()).optString("error") } catch (_: Exception) { "" }.ifBlank { "Error ${r.code}" }, r.code)
                val body = r.body ?: throw ApiError("Empty download")
                val total = body.contentLength(); var got = 0L; var last = -1
                body.byteStream().use { inp ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); got += n
                        if (total > 0) { val p = (got * 100 / total).toInt(); if (p != last) { last = p; onProgress(p) } }
                    }
                }
            }
        } catch (e: ApiError) { throw e } catch (e: Exception) { throw ApiError("The download stopped. Try again.") }
    }

    suspend fun get(path: String): JSONObject = run(Request.Builder().url("$base$path").get().build())
    suspend fun text(path: String): String = withContext(Dispatchers.IO) {
        try { client.newCall(Request.Builder().url("$base$path").get().build()).execute().use { r -> if (!r.isSuccessful) throw ApiError("Error ${r.code}", r.code); r.body?.string().orEmpty() } }
        catch (e: ApiError) { throw e } catch (e: Exception) { throw ApiError("Cannot reach the app. Is it running?") }
    }
    suspend fun post(path: String, body: JSONObject = JSONObject()): JSONObject =
        run(Request.Builder().url("$base$path").post(body.toString().toRequestBody("application/json".toMediaType())).build())

    suspend fun login(id: String, password: String) {
        post("/api/auth/login", JSONObject().put("id", id).put("password", password))
        markSigned(true, id.trim())
    }
    suspend fun logout() { try { post("/api/auth/logout") } catch (_: Exception) {}; markSigned(false) }
    fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
}

fun JSONObject.arr(k: String): List<JSONObject> {
    val a: JSONArray = optJSONArray(k) ?: return emptyList()
    return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
}
fun JSONObject.strs(k: String): List<String> {
    val a: JSONArray = optJSONArray(k) ?: return emptyList()
    return (0 until a.length()).map { a.optString(it) }
}
fun obj(vararg p: Pair<String, Any?>): JSONObject { val o = JSONObject(); p.forEach { o.put(it.first, it.second) }; return o }

/** Normalise a backend address. Adds a scheme if missing: http for a bare IP or localhost (a LAN box),
 *  https otherwise (a domain). An address that already has http(s):// is kept as typed. */
fun normBase(v: String): String {
    val s = v.trim().trimEnd('/')
    if (s.startsWith("http://") || s.startsWith("https://")) return s
    val host = s.substringBefore('/').substringBefore(':')
    val local = host == "localhost" || host.endsWith(".local") || Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(host)
    return (if (local) "http://" else "https://") + s
}
fun fmt(n: Number): String = java.text.NumberFormat.getIntegerInstance().format(n)

/** The signed-in Mobi profile. Kept on this phone so the name and picture still show when the server is
 *  unreachable or offline, instead of flashing "Not signed in". The server's answer always wins when it replies. */
object Me {
    var loaded by mutableStateOf(false)
    var signedIn by mutableStateOf(false)
    var name by mutableStateOf("")
    var email by mutableStateOf("")
    var uid by mutableStateOf("")
    var avatar by mutableStateOf("")
    var points by mutableStateOf(0)

    /** Load the last known profile from this phone, so something shows at once even before (or without) the server. */
    fun hydrate() {
        val p = Api.prefs
        signedIn = p.getBoolean("me_signedIn", false)
        name = p.getString("me_name", "") ?: ""
        email = p.getString("me_email", "") ?: ""
        uid = p.getString("me_uid", "") ?: ""
        avatar = p.getString("me_avatar", "") ?: ""
        points = p.getInt("me_points", 0)
        if (signedIn || name.isNotBlank()) loaded = true
    }
    private fun persist() {
        Api.prefs.edit().putBoolean("me_signedIn", signedIn).putString("me_name", name).putString("me_email", email)
            .putString("me_uid", uid).putString("me_avatar", avatar).putInt("me_points", points).apply()
    }

    suspend fun refresh() {
        try {
            val s = Api.get("/api/session")                 // server reached: whatever it says is the truth
            signedIn = s.optBoolean("loggedIn")
            email = s.optString("email"); uid = s.optString("uid"); name = s.optString("nickname")
            if (signedIn) {
                try {
                    val p = Api.get("/api/profile")
                    name = p.optString("nickname").ifBlank { name }; avatar = p.optString("avatar")
                    points = p.optInt("points"); email = p.optString("email").ifBlank { email }
                } catch (_: ApiError) {}
            } else { avatar = ""; points = 0 }
            persist()
        } catch (_: ApiError) {
            hydrate()                                        // server down: keep showing the last known profile
        }
        loaded = true
    }
}
