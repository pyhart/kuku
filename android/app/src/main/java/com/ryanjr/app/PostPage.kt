package com.ryanjr.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** The post that was tapped, handed to the post page. */
object PostNav {
    var cur: JSONObject? = null
    var go: ((JSONObject) -> Unit)? = null
}

private fun agoText(t: Long): String {
    if (t <= 0) return ""
    val s = System.currentTimeMillis() / 1000 - t
    return when { s < 90 -> "now"; s < 3600 -> "${s / 60} m"; s < 86400 -> "${s / 3600} h"; else -> "${s / 86400} d" }
}

/** Text with the @names in the accent colour. */
@Composable
private fun Tagged(text: String, replyTo: String = "") {
    val color = MaterialTheme.colorScheme.primary
    val s = buildAnnotatedString {
        if (replyTo.isNotBlank() && !text.startsWith("@")) { withStyle(SpanStyle(color = color)) { append("@$replyTo ") } }
        var i = 0
        val re = Regex("@[^\\s@]+")
        for (m in re.findAll(text)) {
            append(text.substring(i, m.range.first)); withStyle(SpanStyle(color = color)) { append(m.value) }; i = m.range.last + 1
        }
        append(text.substring(i))
    }
    Text(s, style = MaterialTheme.typography.bodyMedium)
}

private class Target(val commentId: String, val replyId: String, val name: String)

/** One post in full, its comments and replies, and a box to comment, reply and tag people with @. */
@Composable
fun PostDetailScreen(back: () -> Unit, openProfile: (String, String) -> Unit) {
    val p = PostNav.cur
    if (p == null) { back(); return }
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val postId = p.optString("id")
    val u = p.optJSONObject("user")
    var comments by remember { mutableStateOf(listOf<JSONObject>()) }
    var loaded by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var liked by remember { mutableStateOf(p.optBoolean("liked")) }
    var likes by remember { mutableLongStateOf(p.optLong("likes")) }
    var text by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<Target?>(null) }
    var sending by remember { mutableStateOf(false) }
    val tags = remember { mutableStateListOf<Pair<String, String>>() }
    var found by remember { mutableStateOf(listOf<JSONObject>()) }
    val more = remember { mutableStateMapOf<String, List<JSONObject>>() }

    fun load() = scope.launch {
        try { comments = Api.get("/api/people/post/comments?id=" + Api.enc(postId)).arr("items"); err = "" } catch (e: ApiError) { err = e.message ?: "" }
        loaded = true
    }
    LaunchedEffect(postId) { load() }

    // Typing @ shows people to tag.
    val word = Regex("@([^\\s@]*)$").find(text)?.groupValues?.get(1)
    LaunchedEffect(word) {
        if (word == null || word.length < 2) { found = emptyList(); return@LaunchedEffect }
        delay(500)
        found = try { Api.get("/api/people/find?word=" + Api.enc(word)).arr("items").take(6) } catch (_: ApiError) { emptyList() }
    }

    var askDelete by remember { mutableStateOf(false) }
    if (askDelete) Confirm("Delete this post?", { askDelete = false; scope.launch { try { Api.post("/api/people/post/delete", obj("id" to postId)); toast(ctx, "Deleted"); back() } catch (e: ApiError) { toast(ctx, e.message ?: "Not accepted") } } }, { askDelete = false })
    val mine = u?.optString("id").orEmpty().isNotBlank() && u?.optString("id") == Me.uid
    Screen("Post", back, actions = { if (mine) IconButton({ askDelete = true }) { Icon(Icons.Rounded.DeleteOutline, "Delete") } }) {
        item {
            Column(Modifier.fillMaxWidth().hairline(RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(14.dp)) {
                Row(Modifier.clickable { openProfile(u?.optString("id").orEmpty(), u?.optString("name").orEmpty()) }, verticalAlignment = Alignment.CenterVertically) {
                    Avatar(u?.optString("image"), u?.optString("name").orEmpty().ifBlank { "?" }, 40.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(u?.optString("name").orEmpty().ifBlank { "User" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(agoText(p.optLong("at")), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val t = p.optString("text")
                if (t.isNotBlank()) { Spacer(Modifier.height(10.dp)); Tagged(t) }
                val imgs = p.optJSONArray("images")
                if (imgs != null) for (k in 0 until imgs.length()) { Spacer(Modifier.height(8.dp)); AsyncImage(imgs.optString(k), null, Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { Viewer.open((0 until imgs.length()).map { imgs.optString(it) }, k) }, contentScale = ContentScale.FillWidth) }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                    val on = !liked; liked = on; likes += if (on) 1 else -1
                    scope.launch { try { Api.post("/api/people/post/like", obj("id" to postId, "on" to on)) } catch (e: ApiError) { liked = !on; likes += if (on) -1 else 1; toast(ctx, e.message ?: "Not accepted") } }
                }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, null, Modifier.size(20.dp), tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp)); Text("$likes", style = MaterialTheme.typography.labelLarge)
                }
            }
            Spacer(Modifier.height(12.dp))
            val tg = target
            if (tg != null) Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Replying to ${tg.name}", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                IconButton({ target = null }, Modifier.size(28.dp)) { Icon(Icons.Rounded.Close, "Cancel", Modifier.size(18.dp)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text("Write a comment, @ to tag") }, maxLines = 4, shape = RoundedCornerShape(24.dp))
                Spacer(Modifier.width(8.dp))
                FilledIconButton({
                    if (text.isBlank() || sending) return@FilledIconButton
                    sending = true
                    scope.launch {
                        try {
                            val m = org.json.JSONArray(); tags.forEach { m.put(obj("name" to it.first, "id" to it.second)) }
                            Api.post("/api/people/post/comment", obj("postId" to postId, "text" to text.trim(), "commentId" to target?.commentId, "replyId" to target?.replyId, "mentions" to m))
                            text = ""; target = null; tags.clear(); more.clear(); load()
                        } catch (e: ApiError) { toast(ctx, e.message ?: "Not accepted") }
                        sending = false
                    }
                }, enabled = text.isNotBlank() && !sending) { Icon(Icons.Rounded.Send, "Send") }
            }
            if (found.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                found.take(3).forEach { f ->
                    AssistChip({
                        val nm = f.optString("name")
                        text = text.replace(Regex("@[^\\s@]*$"), "@$nm ")
                        tags.add(nm to f.optString("id")); found = emptyList()
                    }, { Text(f.optString("name"), maxLines = 1, overflow = TextOverflow.Ellipsis) }, leadingIcon = { Avatar(f.optString("image"), f.optString("name").ifBlank { "?" }, 20.dp) })
                }
            }
            ErrorLine(err)
            Spacer(Modifier.height(10.dp))
            Text(if (loaded) "Comments" else "Loading comments", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
        }
        if (loaded && comments.isEmpty() && err.isBlank()) item { Text("No comments yet", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp)) }
        items(comments.size) { k ->
            val c = comments[k]
            val cid = c.optString("id")
            CommentRow(c, postId, 36, openProfile, { target = Target(cid, "-1", c.optJSONObject("user")?.optString("name").orEmpty()); text = "@" + target!!.name + " "; tags.add(target!!.name to c.optJSONObject("user")?.optString("id").orEmpty()) })
            val shown = more[cid] ?: c.arr("recent")
            Column(Modifier.padding(start = 46.dp)) {
                shown.forEach { r ->
                    CommentRow(r, postId, 28, openProfile, { target = Target(cid, r.optString("id"), r.optJSONObject("user")?.optString("name").orEmpty()); text = "@" + target!!.name + " "; tags.add(target!!.name to r.optJSONObject("user")?.optString("id").orEmpty()) }, isReply = true, parent = cid)
                }
                val total = c.optInt("replies")
                if (total > shown.size && more[cid] == null) TextButton({
                    scope.launch { try { more[cid] = Api.get("/api/people/post/replies?post=" + Api.enc(postId) + "&id=" + Api.enc(cid)).arr("items") } catch (e: ApiError) { toast(ctx, e.message ?: "") } }
                }) { Text("View ${total - shown.size} more ${if (total - shown.size == 1) "reply" else "replies"}") }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun CommentRow(c: JSONObject, postId: String, size: Int, openProfile: (String, String) -> Unit, onReply: () -> Unit, isReply: Boolean = false, parent: String = "") {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val u = c.optJSONObject("user")
    var liked by remember(c) { mutableStateOf(c.optBoolean("liked")) }
    var likes by remember(c) { mutableLongStateOf(c.optLong("likes")) }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Box(Modifier.clickable { openProfile(u?.optString("id").orEmpty(), u?.optString("name").orEmpty()) }) { Avatar(u?.optString("image"), u?.optString("name").orEmpty().ifBlank { "?" }, size.dp) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(u?.optString("name").orEmpty().ifBlank { "User" }, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (c.optBoolean("author")) { Spacer(Modifier.width(6.dp)); Text("Author", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                Spacer(Modifier.width(8.dp)); Text(agoText(c.optLong("at")), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Tagged(c.optString("text"), if (isReply) c.optString("replyTo") else "")
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onReply, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Reply", style = MaterialTheme.typography.labelMedium) }
            }
        }
        Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable {
            val on = !liked; liked = on; likes += if (on) 1 else -1
            scope.launch { try { Api.post("/api/people/post/comment/like", obj("id" to c.optString("id"), "postId" to postId, "commentId" to parent, "on" to on, "reply" to isReply)) } catch (e: ApiError) { liked = !on; likes += if (on) -1 else 1; toast(ctx, e.message ?: "Not accepted") } }
        }.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, null, Modifier.size(18.dp), tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Text("$likes", style = MaterialTheme.typography.labelSmall)
        }
    }
}
