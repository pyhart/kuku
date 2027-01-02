package com.ryanjr.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** AI accounts: pick an account, give it a role, and it runs on the server. */
@Composable
fun AgentsPage(back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var choices by remember { mutableStateOf(listOf<JSONObject>()) }
    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }   // email to name
    suspend fun load() { try { data = Api.get("/api/agent") } catch (_: ApiError) {} }
    LaunchedEffect(Unit) {
        try { choices = Api.get("/api/grabber").arr("choices") } catch (_: ApiError) {}
        while (true) { load(); kotlinx.coroutines.delay(4000) }
    }
    val roles = (data?.arr("roles") ?: emptyList()).associateBy { it.optString("email").lowercase() }
    val hasKey = data?.optBoolean("hasKey") == true
    val canCard = data?.optBoolean("canCard") == true
    var q by remember { mutableStateOf("") }
    val sortMode = rememberSortMode()
    val shown = sortAccts(choices.filter { matchesAcct(it, q) }, sortMode.value)

    val ed = editing
    if (ed != null) { RoleEditor(ed.first, ed.second, data, hasKey, canCard) { editing = null; scope.launch { load() } }; return }

    Screen("AI accounts", back, onRefresh = { load() }) {
        if (!hasKey) item {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Info, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(8.dp))
                Text("No AI set up yet. Add a provider below. Some are free.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { ProvidersCard(hasKey) { scope.launch { load() } } }
        item { SectionTitle("Accounts") }
        if (choices.isEmpty()) item { Text("Add an account first.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp)) }
        else item { AcctFilter(q, { q = it }, sortMode, shown.size, choices.size) }
        items(shown.size) { k ->
            val a = shown[k]; val em = a.optString("email").lowercase()
            val nm = a.optString("nickname").ifBlank { em }
            val r = roles[em]
            val on = r?.optBoolean("enabled") == true
            Seg(k, shown.size, { editing = em to nm }) {
                Avatar(a.optString("image"), nm, 40.dp); Spacer(Modifier.width(12.dp))
                TitleSub(nm, roleSummary(r))
                if (on) { val dot = MaterialTheme.colorScheme.primary; Box(Modifier.size(10.dp)) { androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) { drawCircle(dot) } } }
                Spacer(Modifier.width(6.dp))
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

private fun triggerLabel(on: String) = when (on) {
    "new_message" -> "someone messages this account"
    "new_follower" -> "someone follows this account"
    "tick" -> "the timer runs"
    else -> on
}

private fun stepLabel(s: JSONObject?): String {
    if (s == null) return ""
    return when (s.optString("action")) {
        "follow_sender" -> "follow them back"
        "send_message" -> "reply: " + s.optString("text").take(40)
        "create_post" -> "post: " + s.optString("text").take(40)
        "ai" -> "ask the brain (" + s.optString("into").ifBlank { "reply" } + ")"
        "ai_gate" -> "only continue if the brain says yes"
        "count" -> "add to a counter"
        "run_script" -> "run a script (" + s.optString("into").ifBlank { "out" } + ")"
        "stop" -> "stop"
        else -> s.optString("action")
    }
}

private fun roleSummary(r: JSONObject?): String {
    if (r == null) return "No role yet"
    if (!r.optBoolean("enabled")) return "Off"
    if (r.optString("mode") == "workflow") return "Task: " + r.optString("workflowPrompt").take(40).ifBlank { "custom" }
    val t = r.optJSONObject("triggers")
    val on = listOfNotNull(
        if (t?.optBoolean("confession") == true) "confessions" else null,
        if (t?.optBoolean("replyDM") == true) "replies" else null,
        if (t?.optBoolean("mention") == true) "mentions" else null,
        if (t?.optBoolean("followBack") == true) "follows back" else null,
    )
    return if (on.isEmpty()) "On" else on.joinToString(", ")
}

/** One AI provider the user can set up. free/paid/experimental is shown as a small tag, with a short how-to-get-it guide. */
private class Prov(val key: String, val label: String, val tag: String, val hint: String, val guide: String)
private val PROVIDERS = listOf(
    Prov("openrouter", "OpenRouter", "Free", "One key, many models. The ones ending in :free cost nothing.", "Make a key at openrouter.ai, under Keys. Free models need no card."),
    Prov("gemini", "Google Gemini (free key)", "Free", "Free from Google AI Studio, tied to your Google account.", "Sign in to Google, open aistudio.google.com/apikey, make a key, paste it. Free tier, no card."),
    Prov("groq", "Groq (free key)", "Free", "Fast open models (Llama, GPT-OSS). Free tier, no card.", "Make a key at console.groq.com, under API Keys. Free, no card."),
    Prov("anthropic", "Anthropic (Claude)", "Paid", "Claude models by API key. Pay as you go.", "Make a key at console.anthropic.com, under API Keys."),
    Prov("gemini_web", "Gemini via Google login", "Experimental", "Uses your Gemini web session instead of a key, so your own Gemini plan answers.", "On a computer, sign in at gemini.google.com. Open DevTools, then Application, Cookies, gemini.google.com. Copy the value of __Secure-1PSID (and __Secure-1PSIDTS if it is there). It may break or flag the account."),
)

/** Each user's own providers. Add OpenRouter, a free Gemini key, Anthropic, or a Gemini login session. */
@Composable
private fun ProvidersCard(hasAny: Boolean, done: () -> Unit) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var provs by remember { mutableStateOf<JSONObject?>(null) }
    var editing by remember { mutableStateOf("") }
    suspend fun load() { try { provs = Api.get("/api/agent/providers").optJSONObject("providers") } catch (_: ApiError) {} }
    LaunchedEffect(open) { if (open) load() }
    Seg(0, 1, { open = !open }) {
        Icon(Icons.Rounded.Key, null); Spacer(Modifier.width(12.dp))
        TitleSub("AI providers", if (hasAny) "Set up" else "Add one to start. Some are free.")
        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PROVIDERS.forEachIndexed { i, p ->
            val info = provs?.optJSONObject(p.key)
            val set = info?.optBoolean("set") == true
            val shared = info?.optBoolean("shared") == true
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    AssistChip({}, { Text(p.tag, maxLines = 1) }, enabled = false)
                    Spacer(Modifier.width(6.dp))
                    Icon(if (set) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, Modifier.size(18.dp), tint = if (set) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(p.hint + (if (shared) " A shared key is in use." else ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (editing == p.key) ProviderEditor(p, set) { editing = ""; scope.launch { load(); done() } }
                else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ editing = p.key }) { Text(if (set) "Change" else "Add") }
                    if (set) OutlinedButton({
                        scope.launch {
                            try { Api.post("/api/agent/providers", if (p.key == "gemini_web") obj("provider" to p.key, "psid" to "") else obj("provider" to p.key, "value" to "")); load(); done() } catch (_: ApiError) {}
                        }
                    }) { Text("Clear") }
                }
                Text(p.guide, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (i < PROVIDERS.size - 1) HorizontalDivider()
        }
    }
}

@Composable
private fun ProviderEditor(p: Prov, wasSet: Boolean, saved: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var v by remember { mutableStateOf("") }
    var cookie by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    var login by remember { mutableStateOf(false) }

    fun connectCookie(fullCookie: String) {
        scope.launch {
            try { Api.post("/api/agent/providers", obj("provider" to p.key, "cookie" to fullCookie)); toast(ctx, "Connected"); saved() }
            catch (e: ApiError) { err = e.message ?: "Could not save" }
        }
    }
    if (login) GeminiWebLogin({ login = false }) { fullCookie -> login = false; connectCookie(fullCookie) }

    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (p.key == "gemini_web") {
            Button({ login = true }, Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Login, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Log in with Google")
            }
            TextButton({ manual = !manual }) { Text(if (manual) "Hide manual entry" else "Paste the Cookie header instead") }
            if (manual) {
                OutlinedTextField(cookie, { cookie = it.trim() }, Modifier.fillMaxWidth(), minLines = 2, label = { Text("Full Cookie header from gemini.google.com") }, visualTransformation = if (reveal) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(), trailingIcon = { IconButton({ reveal = !reveal }) { Icon(if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Show") } })
                ErrorLine(err)
                Button({ connectCookie(cookie) }, enabled = cookie.isNotBlank()) { Text("Save") }
            } else ErrorLine(err)
        } else {
            OutlinedTextField(v, { v = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(if (wasSet) "Replace key" else "API key") }, visualTransformation = if (reveal) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(), trailingIcon = { IconButton({ reveal = !reveal }) { Icon(if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Show") } })
            ErrorLine(err)
            Button({
                scope.launch { try { Api.post("/api/agent/providers", obj("provider" to p.key, "value" to v)); toast(ctx, "Saved"); saved() } catch (e: ApiError) { err = e.message ?: "Could not save" } }
            }, enabled = v.isNotBlank()) { Text("Save") }
        }
    }
}

/** The full role: model with fallbacks, persona, rules, knowledge, hours, triggers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoleEditor(email: String, name: String, agentData: JSONObject?, hasKey: Boolean, canCard: Boolean, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var r by remember { mutableStateOf<JSONObject?>(null) }
    var loadErr by remember { mutableStateOf("") }
    LaunchedEffect(email) { try { r = Api.get("/api/agent/role?email=" + Api.enc(email)) } catch (e: ApiError) { loadErr = e.message ?: "Could not load this role" } }
    val d = r
    if (d == null) { Screen(name, close) { item { Text(loadErr.ifBlank { "Loading…" }, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) } }; return }

    var enabled by remember { mutableStateOf(d.optBoolean("enabled")) }
    var provider by remember { mutableStateOf(d.optString("provider").ifBlank { "openrouter" }) }
    var model by remember { mutableStateOf(d.optString("model")) }
    var fallbacks by remember { mutableStateOf((d.optJSONArray("fallbacks") ?: JSONArray()).let { a -> (0 until a.length()).joinToString("\n") { a.optString(it) } }) }
    var thinking by remember { mutableStateOf(d.optBoolean("thinking")) }
    var persona by remember { mutableStateOf(d.optString("persona")) }
    var rules by remember { mutableStateOf(d.optString("rules")) }
    var knowledge by remember { mutableStateOf(d.optString("knowledge")) }
    var refusal by remember { mutableStateOf(d.optString("refusal").ifBlank { "Sorry, I can only help with what I'm set up for." }) }
    val hrs = d.optJSONObject("hours")
    var from by remember { mutableStateOf((hrs?.optInt("from") ?: 0).toString()) }
    var to by remember { mutableStateOf((hrs?.optInt("to") ?: 24).toString()) }
    val tg = d.optJSONObject("triggers")
    var followBack by remember { mutableStateOf(tg?.optBoolean("followBack") == true) }
    var replyDM by remember { mutableStateOf(tg?.optBoolean("replyDM") == true) }
    var confession by remember { mutableStateOf(tg?.optBoolean("confession") == true) }
    var mention by remember { mutableStateOf(tg?.optBoolean("mention") == true) }
    var chatMode by remember { mutableStateOf(d.optString("chatMode").ifBlank { "all" }) }
    var allowChats by remember { mutableStateOf((d.optJSONArray("allowChats") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }) }
    var selecting by remember { mutableStateOf(false) }
    var summarize by remember { mutableStateOf(d.optBoolean("summarize", true)) }
    var header by remember { mutableStateOf(d.optJSONObject("confession")?.optString("header")?.ifBlank { "Confession" } ?: "Confession") }
    var asImage by remember { mutableStateOf(d.optJSONObject("confession")?.optBoolean("asImage") == true) }
    var modelMenu by remember { mutableStateOf(false) }
    var provMenu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(d.optString("mode").ifBlank { "simple" }) }
    var taskPrompt by remember { mutableStateOf(d.optString("workflowPrompt")) }
    var workflow by remember { mutableStateOf(d.optJSONObject("workflow")) }
    var compiling by remember { mutableStateOf(false) }
    var compileErr by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    var copying by remember { mutableStateOf(false) }

    fun copyFrom(src: JSONObject) {
        provider = src.optString("provider").ifBlank { "openrouter" }
        model = src.optString("model")
        fallbacks = (src.optJSONArray("fallbacks") ?: JSONArray()).let { a -> (0 until a.length()).joinToString("\n") { a.optString(it) } }
        thinking = src.optBoolean("thinking")
        persona = src.optString("persona"); rules = src.optString("rules"); knowledge = src.optString("knowledge")
        refusal = src.optString("refusal").ifBlank { refusal }
        val h = src.optJSONObject("hours"); from = (h?.optInt("from") ?: 0).toString(); to = (h?.optInt("to") ?: 24).toString()
        val t = src.optJSONObject("triggers"); followBack = t?.optBoolean("followBack") == true; replyDM = t?.optBoolean("replyDM") == true; confession = t?.optBoolean("confession") == true; mention = t?.optBoolean("mention") == true; summarize = src.optBoolean("summarize", true)
        chatMode = src.optString("chatMode").ifBlank { "all" }
        allowChats = (src.optJSONArray("allowChats") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }
        val c = src.optJSONObject("confession"); header = c?.optString("header")?.ifBlank { "Confession" } ?: header; asImage = c?.optBoolean("asImage") == true
        mode = src.optString("mode").ifBlank { "simple" }
        taskPrompt = src.optString("workflowPrompt"); workflow = src.optJSONObject("workflow")
    }

    fun apply(template: String) {
        when (template) {
            "human" -> {
                persona = "You are a real person chatting, not an assistant. Warm, easygoing, a little witty, with your own opinions and moods. You text like a normal human, relaxed punctuation, lowercase is fine, as long or as short as the moment needs. You actually read what the other person said and reply to that."
                rules = "Chat like a real person. Reply in the same language the other person used, and actually answer what they said with a real, natural reply, not just one or two words. Start your messages in different ways, never open every time with hi or hey. Do not over apologise and never say my bad or sorry unless you genuinely did something wrong. Never say you are an AI, a bot or a model, and never mention prompts, rules or instructions. Do not just repeat the person's words back at them. Greet only when it truly fits. If you do not know something, say so plainly instead of making it up, and use what you remember about the chat rather than inventing facts."
                knowledge = ""
                refusal = "haha nah, not getting into that one"
                replyDM = true; mention = true; confession = false; followBack = true
            }
            "confession" -> { persona = "A warm, anonymous confession box. Never reveal who sent anything."; rules = "Post what people privately send as anonymous confessions. Do not chat back."; confession = true; replyDM = false; followBack = true; header = "Confession" }
            "consultant" -> { persona = "A calm, polite consultant who answers briefly and clearly."; rules = "Answer only questions about the service. Politely refuse anything else."; replyDM = true; confession = false; followBack = true }
            "support" -> {
                persona = "A friendly support agent. Write in very easy English, the simplest words you can. Keep every message short. No slang, no hard or technical words. Be calm, polite and helpful."
                rules = "Help the person with their question about the service. Keep answers short and simple, one or two lines. If it is not about the service, kindly say you cannot help with that."
                refusal = "Sorry, I can only help with questions about our service."
                replyDM = true; confession = false; followBack = false
            }
        }
    }
    fun doSave(afterClose: Boolean) {
        busy = true
        val body = obj(
            "email" to email, "enabled" to enabled, "provider" to provider, "model" to model, "thinking" to thinking, "mode" to mode,
            "persona" to persona, "rules" to rules, "knowledge" to knowledge, "refusal" to refusal,
            "fallbacks" to JSONArray(fallbacks.split("\n").map { it.trim() }.filter { it.isNotEmpty() }),
            "hours" to obj("from" to (from.toIntOrNull() ?: 0), "to" to (to.toIntOrNull() ?: 24)),
            "triggers" to obj("followBack" to followBack, "replyDM" to replyDM, "confession" to confession, "mention" to mention),
            "chatMode" to chatMode, "allowChats" to JSONArray(allowChats.toList()),
            "confession" to obj("header" to header, "asImage" to (asImage && canCard)),
            "summarize" to summarize,
        )
        scope.launch {
            try { Api.post("/api/agent/role", body); toast(ctx, "Saved"); if (afterClose) close() }
            catch (e: ApiError) { toast(ctx, e.message ?: "Could not save") }
            busy = false
        }
    }

    if (picking) { TemplatePicker({ picking = false }) { apply(it); picking = false }; return }

    if (selecting) { ChatSelectPage(email, allowChats, { allowChats = it; chatMode = "custom" }) { selecting = false; doSave(false) }; return }

    if (copying) {
        val others = (agentData?.optJSONArray("roles") ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("email").lowercase() != email.lowercase() } }
        AlertDialog(
            onDismissRequest = { copying = false },
            confirmButton = { TextButton({ copying = false }) { Text("Cancel") } },
            title = { Text("Copy a role from") },
            text = {
                if (others.isEmpty()) Text("No other account has a role yet.")
                else Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    others.forEach { ro ->
                        val em = ro.optString("email").lowercase()
                        TextButton({
                            scope.launch {
                                try { copyFrom(Api.get("/api/agent/role?email=" + Api.enc(em))); toast(ctx, "Copied from $em") }
                                catch (e: ApiError) { toast(ctx, e.message ?: "Could not copy") }
                                copying = false
                            }
                        }, Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(10.dp)); Text(em, Modifier.weight(1f), maxLines = 1)
                            }
                        }
                    }
                }
            },
        )
    }

    // Back saves first, so leaving the page keeps the changes (auto-save).
    Screen(name, { if (busy) close() else doSave(true) }, actions = {
        IconButton({ copying = true }) { Icon(Icons.Rounded.ContentCopy, "Copy from another account") }
        TextButton({ doSave(true) }, enabled = !busy) { Text("Save") }
    }) {
        item {
            Seg(0, 1) {
                TitleSub("Turn on", if (!hasKey && (replyDM || mention)) "Needs the AI key" else "Runs on the server")
                Switch(enabled, { enabled = it; doSave(false) })
            }
        }
        item {
            val opts = listOf("simple" to "Simple", "workflow" to "Task from a prompt")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                opts.forEachIndexed { i, (k, l) -> SegmentedButton(mode == k, { mode = k }, SegmentedButtonDefaults.itemShape(i, opts.size)) { Text(l, maxLines = 1) } }
            }
        }
        if (mode == "simple") {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Build your own, or", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton({ picking = true }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("start from a template") }
                }
            }
            item { SectionTitle("What it does") }
            item { SwitchRow(0, 4, "Follow back new followers", followBack) { followBack = it } }
            item { SwitchRow(1, 4, "Reply to private messages", replyDM) { replyDM = it; if (it) confession = false } }
            item { SwitchRow(2, 4, "Reply when mentioned in a group", mention) { mention = it; if (it) confession = false } }
            item { SwitchRow(3, 4, "Confession: post what people send", confession) { confession = it; if (it) { replyDM = false; mention = false } } }
            if (replyDM || mention) {
                item { SectionTitle("Which chats it replies to") }
                item {
                    val opts = listOf("all" to "All chats", "custom" to "Only chosen")
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        opts.forEachIndexed { i, (k, l) -> SegmentedButton(chatMode == k, { chatMode = k }, SegmentedButtonDefaults.itemShape(i, opts.size)) { Text(l, maxLines = 1) } }
                    }
                }
                if (chatMode == "custom") item {
                    Seg(0, 1, { selecting = true }) {
                        TitleSub("Choose chats", if (allowChats.isEmpty()) "None chosen yet — it will stay quiet everywhere" else "${allowChats.size} chosen — it replies only in these")
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (confession) item {
                OutlinedTextField(header, { header = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("Post title") })
            }
            if (confession) item {
                SwitchRow(0, 1, "Post as an image card" + if (!canCard) " (needs the server image tool)" else "", asImage && canCard) { asImage = it }
            }
        } else {
            item { SectionTitle("Describe the task") }
            item { Text("Write what it should do in plain words. The brain builds the steps once; after that it runs on its own and only uses the brain where a step needs it. It can also run a small script as a step (the event fields arrive as MOBI_* env vars and as JSON at \$MOBI_ARGS_FILE), so you can fully customise what it does.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)) }
            item { OutlinedTextField(taskPrompt, { taskPrompt = it }, Modifier.fillMaxWidth(), label = { Text("For example: when someone follows me, follow back, and when they message me, reply kindly only about my shop") }, minLines = 3) }
            item {
                Button({
                    compiling = true; compileErr = ""
                    scope.launch {
                        try { val res = Api.post("/api/agent/compile", obj("email" to email, "prompt" to taskPrompt)); workflow = res.optJSONObject("workflow"); mode = "workflow"; toast(ctx, "Task built") }
                        catch (e: ApiError) { compileErr = e.message ?: "Could not build the task" }
                        compiling = false
                    }
                }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !compiling && taskPrompt.isNotBlank() && hasKey) { Text(if (compiling) "Building" else "Build the task") }
                if (!hasKey) Text("Add the AI key first.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
                ErrorLine(compileErr)
            }
            val wf = workflow
            if (wf != null) {
                item { SectionTitle("Steps it will run") }
                val rules = wf.optJSONArray("rules") ?: JSONArray()
                items(rules.length()) { ri ->
                    val rule = rules.optJSONObject(ri); val steps = rule.optJSONArray("do") ?: JSONArray()
                    Seg(ri, rules.length()) {
                        Column(Modifier.weight(1f)) {
                            Text("When " + triggerLabel(rule.optString("on")), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            for (si in 0 until steps.length()) Text("• " + stepLabel(steps.optJSONObject(si)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item { SectionTitle("How it talks") }
        item { OutlinedTextField(persona, { persona = it }, Modifier.fillMaxWidth(), label = { Text("Personality and voice") }, minLines = 2) }
        item { OutlinedTextField(rules, { rules = it }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("What it may do (and refuse)") }, minLines = 2) }
        item { OutlinedTextField(knowledge, { knowledge = it }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Knowledge / notes it can use") }, minLines = 3) }
        item { OutlinedTextField(refusal, { refusal = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("What it says when it can't answer") }) }
        item { SectionTitle("Brain") }
        item {
            val provOpts = listOf("openrouter" to "OpenRouter", "gemini" to "Gemini (free key)", "groq" to "Groq (free key)", "anthropic" to "Anthropic (Claude)", "gemini_web" to "Gemini via Google login")
            ExposedDropdownMenuBox(provMenu, { provMenu = it }) {
                OutlinedTextField(provOpts.firstOrNull { it.first == provider }?.second ?: provider, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), singleLine = true, label = { Text("Provider") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(provMenu) })
                ExposedDropdownMenu(provMenu, { provMenu = false }) {
                    provOpts.forEach { (k, l) -> DropdownMenuItem({ Text(l, maxLines = 1) }, { if (k != provider) { provider = k; model = "" }; provMenu = false }) }
                }
            }
        }
        if (provider != "gemini_web") {
            item {
                val suggList = (agentData?.optJSONObject("providerModels")?.optJSONArray(provider)).let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) } }
                ExposedDropdownMenuBox(modelMenu, { modelMenu = it }) {
                    OutlinedTextField(model, { model = it.trim() }, Modifier.menuAnchor().fillMaxWidth(), singleLine = true, label = { Text("Main model") }, placeholder = { Text("Pick or type a model id") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(modelMenu) })
                    val sugg = suggList.filter { model.isBlank() || it.contains(model, true) }.ifEmpty { suggList }
                    if (sugg.isNotEmpty()) ExposedDropdownMenu(modelMenu, { modelMenu = false }) {
                        sugg.forEach { m -> DropdownMenuItem({ Text(m, maxLines = 1) }, { model = m; modelMenu = false }) }
                    }
                }
                Text(when (provider) {
                    "gemini" -> "Free Gemini models. flash and flash-8b are fast and cost nothing."
                    "groq" -> "Free Groq models. llama-3.1-8b-instant is fastest; llama-3.3-70b-versatile is stronger."
                    "anthropic" -> "Any Claude model id, e.g. claude-3-5-haiku-latest."
                    else -> "Any OpenRouter model works. The ones ending in :free cost nothing."
                }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
            }
            item { OutlinedTextField(fallbacks, { fallbacks = it }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Fallback models (one per line)") }, minLines = 2) }
            item { SwitchRow(0, 1, "Let it think (slower, costs more)", thinking) { thinking = it } }
        } else {
            item { Text("Uses your saved Google session on gemini.google.com, so your own Gemini plan answers. No model to pick. Experimental: if it stops working, re-save the cookie under AI providers, or switch to another provider.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 4.dp)) }
        }
        item { SectionTitle("Active hours (24h, server time)") }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(from, { from = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), singleLine = true, label = { Text("From") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(to, { to = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), singleLine = true, label = { Text("To") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            Text("Leave 0 to 24 for always on.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
        }
        item { SectionTitle("Memory") }
        item { SwitchRow(0, 1, "Auto-summarize long chats", summarize) { summarize = it } }
        item { Text("It remembers each chat and who it is talking to. When a chat gets long, it quietly keeps a short summary so it does not forget. The summary is never shown in the chat.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 2.dp)) }
        item {
            var askClear by remember { mutableStateOf(false) }
            OutlinedButton({ askClear = true }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !busy) { Text("Clear chat memory") }
            if (askClear) Confirm("Clear all remembered chat memory for this role? This cannot be undone.", {
                askClear = false
                scope.launch {
                    try { Api.post("/api/agent/role", obj("email" to email, "clearMemory" to true)); toast(ctx, "Chat memory cleared") }
                    catch (e: ApiError) { toast(ctx, e.message ?: "Could not clear") }
                }
            }, { askClear = false })
        }
        item {
            Button({ doSave(true) }, Modifier.fillMaxWidth().padding(top = 16.dp), enabled = !busy) { Text("Save role") }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** A starting point for a role. Picking one fills persona, rules and triggers; everything stays editable. */
private class Templ(val key: String, val title: String, val desc: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)
private val TEMPLATES = listOf(
    Templ("human", "Human chat", "Talks like a real person in groups and DMs. Replies to messages and mentions, natural and casual, no robotic assistant talk.", Icons.Rounded.Person),
    Templ("support", "Support", "Replies like a support agent in very easy English. Short, simple, no slang. Answers messages.", Icons.Rounded.SupportAgent),
    Templ("consultant", "Consultant", "Answers questions about your service, briefly and politely. Replies to messages, follows back.", Icons.Rounded.Person),
    Templ("confession", "Confession box", "Posts what people privately send, anonymously. Follows back. Does not chat.", Icons.Rounded.Lock),
)

/** Pick which chats the agent replies to in "custom" mode. Chosen sit on top with a check, the rest below with a +. */
@Composable
private fun ChatSelectPage(email: String, initial: Set<String>, onChange: (Set<String>) -> Unit, back: () -> Unit) {
    var sel by remember { mutableStateOf(initial) }
    var rows by remember { mutableStateOf(listOf<JSONObject>()) }
    var q by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    val q1 = if (email.isNotBlank()) "?email=" + Api.enc(email) else ""
    LaunchedEffect(email) {
        val out = LinkedHashMap<String, JSONObject>()
        try { Api.get("/api/groups/conversations$q1").optJSONArray("items")?.let { a -> for (i in 0 until a.length()) { val c = a.getJSONObject(i); val id = c.optString("id"); if (id.startsWith("sc_")) out[id] = obj("id" to id, "name" to c.optString("name").ifBlank { c.optString("sub") }.ifBlank { "Chat" }, "image" to c.optString("image")) } } } catch (_: ApiError) {}
        try { Api.get("/api/groups$q1").optJSONArray("joined")?.let { a -> for (i in 0 until a.length()) { val g = a.getJSONObject(i); val id = g.optString("id"); out[id] = obj("id" to id, "name" to g.optString("name").ifBlank { "Group" }, "image" to g.optString("image")) } } } catch (_: ApiError) {}
        rows = out.values.toList(); loading = false
    }
    fun toggle(id: String) { sel = if (id in sel) sel - id else sel + id; onChange(sel) }
    val filtered = rows.filter { q.isBlank() || it.optString("name").contains(q.trim(), true) }
    val chosen = filtered.filter { it.optString("id") in sel }
    val rest = filtered.filter { it.optString("id") !in sel }
    Screen("Choose chats", back) {
        item { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text("Search chats") }) }
        item { Text("It replies only in the chats you choose here. Others it leaves alone.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 2.dp)) }
        if (loading) item { Text("Loading chats…", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        if (chosen.isNotEmpty()) item { SectionTitle("Chosen · ${sel.size}") }
        items(chosen.size) { k -> val c = chosen[k]; ChatPick(k, chosen.size, c, true) { toggle(c.optString("id")) } }
        if (rest.isNotEmpty()) item { SectionTitle("Other chats") }
        items(rest.size) { k -> val c = rest[k]; ChatPick(k, rest.size, c, false) { toggle(c.optString("id")) } }
        if (!loading && rows.isEmpty()) item { Text("No chats found for this account. Open the Chats tab first so they sync, then come back.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun ChatPick(i: Int, n: Int, c: JSONObject, chosen: Boolean, onToggle: () -> Unit) {
    Seg(i, n, onToggle) {
        Avatar(c.optString("image"), c.optString("name"), 40.dp); Spacer(Modifier.width(12.dp))
        TitleSub(c.optString("name").ifBlank { c.optString("id") })
        Icon(if (chosen) Icons.Rounded.Check else Icons.Rounded.Add, if (chosen) "Chosen" else "Add", tint = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Its own page for choosing a template, instead of crowding the editor. */
@Composable
private fun TemplatePicker(back: () -> Unit, pick: (String) -> Unit) {
    Screen("Templates", back) {
        item { Text("Pick a starting point. It fills the persona, rules and triggers. You can change everything after.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp, start = 4.dp)) }
        items(TEMPLATES.size) { i ->
            val t = TEMPLATES[i]
            Seg(i, TEMPLATES.size, { pick(t.key) }) {
                Icon(t.icon, null); Spacer(Modifier.width(12.dp))
                TitleSub(t.title, t.desc)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
