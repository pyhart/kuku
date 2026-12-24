package com.ryanjr.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** One thing the admin can switch on or off for a person. The key is the same one the server checks. */
class Feature(val key: String, val label: String, val sub: String, val icon: ImageVector)

val Features = listOf(
    Feature("views", "Views", "Home page, view runs, search and history", Icons.Rounded.Visibility),
    Feature("likes", "Likes", "Like runs on the home page", Icons.Rounded.ThumbUp),
    Feature("follow", "Follow", "Follow, unfollow and comment workers", Icons.Rounded.PersonAdd),
    Feature("moments", "Moments", "The feed, posts and profiles", Icons.Rounded.DynamicFeed),
    Feature("chats", "Chats and groups", "Messages, groups and notices", Icons.Rounded.Forum),
    Feature("grabber", "Grabber", "Gift box grabber", Icons.Rounded.Inventory2),
    Feature("accounts", "Accounts", "The accounts tab", Icons.Rounded.Groups),
    Feature("create", "Create accounts", "Make new accounts", Icons.Rounded.AddCircle),
    Feature("proxies", "Proxies", "Proxy list and tests", Icons.Rounded.VpnLock),
    Feature("ai", "AI accounts", "AI replies and tasks, and the AI keys", Icons.Rounded.SmartToy),
)

/** What the signed-in person may open. No list from the server means everything. */
object Access {
    var admin by mutableStateOf(false)
    var perms by mutableStateOf<Set<String>?>(null)
    fun can(key: String) = admin || perms?.contains(key) != false

    suspend fun refresh() {
        try {
            val s = Api.get("/api/auth/state")
            admin = s.optBoolean("admin")
            val a = s.optJSONArray("perms")
            perms = if (a == null) null else (0 until a.length()).map { a.getString(it) }.toSet()
        } catch (_: ApiError) {}
    }
}

/** A tile on a card page: an icon, a title and an optional line under it. */
class CardItem(val icon: ImageVector, val title: String, val sub: String = "", val onClick: () -> Unit)

/** Rises and fades in one after another, springs a little when pressed. */
@Composable
fun ActionCard(c: CardItem, index: Int, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(22.dp)
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(index * 40L); a.animateTo(1f, tween(340, easing = FastOutSlowInEasing)) }
    Column(
        modifier.graphicsLayer { alpha = a.value; scaleX = 0.94f + 0.06f * a.value; scaleY = 0.94f + 0.06f * a.value; translationY = (1f - a.value) * 28f }
            .pressable(shape, c.onClick).glass(shape).padding(14.dp).heightIn(min = 92.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(c.icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.height(10.dp))
        Column {
            Text(c.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (c.sub.isNotBlank()) Text(c.sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Two tiles per row instead of one long list. */
fun LazyListScope.cardGrid(cards: List<CardItem>, offset: Int = 0) {
    val rows = cards.chunked(2)
    items(rows.size) { r ->
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            rows[r].forEachIndexed { k, c -> ActionCard(c, offset + r * 2 + k, Modifier.weight(1f)) }
            if (rows[r].size == 1) Spacer(Modifier.weight(1f))
        }
    }
}
