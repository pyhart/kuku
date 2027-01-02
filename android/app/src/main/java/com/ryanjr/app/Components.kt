package com.ryanjr.app

import androidx.compose.ui.res.painterResource
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import org.json.JSONObject

/** One thin, soft outline used on every card so edges stay crisp in light and dark. */
@Composable
fun Modifier.hairline(shape: androidx.compose.ui.graphics.Shape): Modifier = this.border(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape)

/** Frosted card: a see-through fill that is brighter at the top, with a thin light edge. Content behind it shows softly. */
@Composable
fun Modifier.glass(shape: androidx.compose.ui.graphics.Shape): Modifier {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.5f
    val base = cs.surfaceContainerHigh
    val fill = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(
        androidx.compose.ui.graphics.lerp(base, androidx.compose.ui.graphics.Color.White, if (dark) 0.07f else 0.4f).copy(alpha = if (dark) 0.66f else 0.84f),
        base.copy(alpha = if (dark) 0.52f else 0.70f),
    ))
    val edge = androidx.compose.ui.graphics.Brush.linearGradient(listOf(
        androidx.compose.ui.graphics.Color.White.copy(alpha = if (dark) 0.26f else 0.95f),
        cs.primary.copy(alpha = if (dark) 0.10f else 0.12f),
        androidx.compose.ui.graphics.Color.White.copy(alpha = if (dark) 0.05f else 0.45f),
    ))
    return this.background(fill, shape).border(0.8.dp, edge, shape)
}

/** The page background: the plain page colour with two soft glows of the accent, so glass has something to catch. */
@Composable
fun Modifier.glassBackdrop(chat: Boolean = false): Modifier {
    val bg = if (chat && Backdrops.chat.image != null) Backdrops.chat else Backdrops.app
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.5f
    val a = cs.primary.copy(alpha = if (dark) 0.20f else 0.15f)
    val b = cs.tertiary.copy(alpha = if (dark) 0.10f else 0.08f)
    return this.background(cs.background).drawBehind {
        drawBg(bg)
        drawRect(androidx.compose.ui.graphics.Brush.radialGradient(listOf(a, androidx.compose.ui.graphics.Color.Transparent), center = androidx.compose.ui.geometry.Offset(size.width * 0.1f, size.height * 0.04f), radius = size.width * 0.95f))
        drawRect(androidx.compose.ui.graphics.Brush.radialGradient(listOf(b, androidx.compose.ui.graphics.Color.Transparent), center = androidx.compose.ui.geometry.Offset(size.width * 0.95f, size.height * 0.92f), radius = size.width * 0.9f))
    }
}

/** Cards that dip slightly while pressed, then spring back. */
@Composable
fun Modifier.pressable(shape: androidx.compose.ui.graphics.Shape, onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.985f else 1f, spring(stiffness = Spring.StiffnessMedium), label = "press")
    return this.graphicsLayer { scaleX = scale; scaleY = scale }.clip(shape).clickable(interactionSource = src, indication = null, onClick = onClick)
}

fun toast(ctx: android.content.Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

/** Gift boxes keep one warm, festive look everywhere, whatever theme is on. */
val GiftA = androidx.compose.ui.graphics.Color(0xFFEE6A2A)
val GiftB = androidx.compose.ui.graphics.Color(0xFFC53A12)
val GiftInk = androidx.compose.ui.graphics.Color(0xFFD9541C)

/** Height of the bottom tab bar. Pages scroll underneath it (glass look) and keep this much room at the end. */
val LocalBottomInset = compositionLocalOf { 0.dp }
val LocalOpenProfile = compositionLocalOf<(() -> Unit)?> { null }

/** One screen = one page. A small fixed top bar like Metrolist's, so nothing jumps while you scroll. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    profile: Boolean = true,
    onRefresh: (suspend () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val openProfile = LocalOpenProfile.current
    val inset = LocalBottomInset.current
    val glass = MaterialTheme.colorScheme.background.copy(alpha = 0.84f)
    val listState = rememberLazyListState()
    val refreshScope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 4 } }
    val lineAlpha = if (scrolled) 1f else 0f   // static: the divider is just there, no fade
    Scaffold(
        modifier = Modifier.glassBackdrop(),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                actions = {
                    actions()
                    if (profile && onBack == null && openProfile != null) IconButton(onClick = openProfile) { Avatar(Me.avatar, Me.name.ifBlank { Api.user }, 32.dp) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = glass, scrolledContainerColor = glass),
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize()) {
            val col: @Composable () -> Unit = {
                LazyColumn(
                    Modifier.fillMaxSize(), state = listState,
                    contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, 24.dp + inset),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    content = content,
                )
            }
            if (onRefresh != null) {
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = { refreshScope.launch { refreshing = true; try { onRefresh() } finally { refreshing = false } } },
                    modifier = Modifier.fillMaxSize(),
                ) { col() }
            } else col()
            Box(Modifier.fillMaxWidth().padding(top = pad.calculateTopPadding()).height(0.6.dp).graphicsLayer { alpha = lineAlpha }.background(MaterialTheme.colorScheme.outlineVariant))
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 8.dp))
}

/** A small tappable (i) that opens a popup with the details, instead of printing a long description on the page. */
@Composable
fun InfoEye(text: String, title: String = "Details") {
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }, Modifier.size(30.dp)) {
        Icon(Icons.Rounded.Info, "Details", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        confirmButton = { TextButton({ open = false }) { Text("Got it") } },
        title = { Text(title) },
        text = { Text(text) },
    )
}

fun segShape(i: Int, n: Int, outer: Dp = 20.dp, inner: Dp = 5.dp) = RoundedCornerShape(
    topStart = if (i == 0) outer else inner, topEnd = if (i == 0) outer else inner,
    bottomStart = if (i == n - 1) outer else inner, bottomEnd = if (i == n - 1) outer else inner,
)

/** One row of a rounded, grouped list (Metrolist's settings look): corners soften and the row darkens while pressed. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Seg(i: Int, n: Int, onClick: (() -> Unit)? = null, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, card: Boolean = false, content: @Composable RowScope.() -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val corner = spring<Dp>(stiffness = Spring.StiffnessMediumLow)
    // card: every item is its own fully rounded tile with a gap; otherwise items join into one panel
    val top by animateDpAsState(if (card || i == 0 || pressed) 20.dp else 5.dp, corner, label = "segTop")
    val bottom by animateDpAsState(if (card || i == n - 1 || pressed) 20.dp else 5.dp, corner, label = "segBottom")
    val shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
    val tint by animateColorAsState(
        if (pressed && onClick != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else androidx.compose.ui.graphics.Color.Transparent,
        label = "segFill",
    )
    val haptic = LocalHapticFeedback.current
    Row(
        modifier.fillMaxWidth().then(if (card) Modifier.padding(bottom = 10.dp) else Modifier).clip(shape).glass(shape).background(tint)
            .then(if (onClick != null || onLongClick != null) Modifier.combinedClickable(interactionSource = src, indication = null,
                onClick = { if (onClick != null) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() } },
                onLongClick = if (onLongClick != null) ({ haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() }) else null) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, content = content,
    )
}

@Composable
fun RowScope.TitleSub(title: String, sub: String = "") {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Avatar(url: String?, name: String, size: Dp = 44.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer).hairline(CircleShape), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
        if (!url.isNullOrBlank()) AsyncImage(url.replace("http://", "https://"), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
fun Cover(url: String?, w: Dp = 48.dp, h: Dp = 64.dp) {
    Box(Modifier.size(w, h).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.secondaryContainer).hairline(RoundedCornerShape(10.dp))) {
        if (!url.isNullOrBlank()) AsyncImage(url.replace("http://", "https://"), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier, icon: Int? = null, onClick: (() -> Unit)? = null) {
    Surface(
        shape = RoundedCornerShape(20.dp), color = androidx.compose.ui.graphics.Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.glass(RoundedCornerShape(20.dp)).then(if (onClick != null) Modifier.pressable(RoundedCornerShape(20.dp), onClick) else Modifier),
    ) {
        val word = value.any { !it.isDigit() && it !in ".,KkMm+-" }
        Column(Modifier.fillMaxWidth().padding(vertical = if (word) 12.dp else 16.dp, horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = if (word) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, color = MaterialTheme.colorScheme.onSurface, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, onGo: () -> Unit, hint: String = "Search", modifier: Modifier = Modifier) {
    OutlinedTextField(
        value, onChange, modifier = modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(hint) },
        shape = RoundedCornerShape(28.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onGo() }),
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
    )
}

// Keeps the last answer per path in memory, so returning to a screen shows it at once with no blank
// flash, and the list only changes when the data actually changed (new items just appear in place).
private val pollCache = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
@Composable
fun rememberPoll(path: String, ms: Long = 1500): State<JSONObject?> = produceState<JSONObject?>(pollCache[path], path) {
    while (true) {
        try { val v = Api.get(path); if (v.toString() != value?.toString()) { pollCache[path] = v; value = v } } catch (_: Exception) {}
        delay(ms)
    }
}

@Composable
fun Confirm(text: String, onYes: () -> Unit, onNo: () -> Unit) {
    AlertDialog(onDismissRequest = onNo, text = { Text(text) },
        confirmButton = { TextButton(onClick = onYes) { Text("Yes") } }, dismissButton = { TextButton(onClick = onNo) { Text("No") } })
}

@Composable
fun ErrorLine(msg: String) { if (msg.isNotBlank()) Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp)) }

/** Live progress of a running job: one bar, small numbers, a stop button. Nothing else. */
@Composable
fun LiveCard(text: String, done: Number, total: Number, ok: Number, already: Number, failed: Number, onStop: (() -> Unit)?) {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                if (onStop != null) FilledTonalIconButton(onClick = onStop) { Icon(Icons.Rounded.Stop, "Stop") }
            }
            val t = total.toFloat(); val d = done.toFloat()
            LinearProgressIndicator(progress = { if (t > 0f) (d / t).coerceIn(0f, 1f) else 0f }, Modifier.fillMaxWidth())
            Text("${fmt(done)}/${fmt(total)}  ·  ok ${fmt(ok)}  ·  already ${fmt(already)}  ·  failed ${fmt(failed)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}
