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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

/** Cards that dip slightly while pressed, then spring back. */
@Composable
fun Modifier.pressable(shape: androidx.compose.ui.graphics.Shape, onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.985f else 1f, spring(stiffness = Spring.StiffnessMedium), label = "press")
    return this.graphicsLayer { scaleX = scale; scaleY = scale }.clip(shape).clickable(interactionSource = src, indication = null, onClick = onClick)
}

fun toast(ctx: android.content.Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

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
    content: LazyListScope.() -> Unit,
) {
    val openProfile = LocalOpenProfile.current
    val inset = LocalBottomInset.current
    val glass = MaterialTheme.colorScheme.background.copy(alpha = 0.92f)
    val listState = rememberLazyListState()
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 4 } }
    val lineAlpha by animateFloatAsState(if (scrolled) 1f else 0f, tween(180), label = "topLine")
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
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
            LazyColumn(
                Modifier.fillMaxSize(), state = listState,
                contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, 24.dp + inset),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                content = content,
            )
            Box(Modifier.fillMaxWidth().padding(top = pad.calculateTopPadding()).height(0.6.dp).graphicsLayer { alpha = lineAlpha }.background(MaterialTheme.colorScheme.outlineVariant))
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 8.dp))
}

fun segShape(i: Int, n: Int, outer: Dp = 20.dp, inner: Dp = 5.dp) = RoundedCornerShape(
    topStart = if (i == 0) outer else inner, topEnd = if (i == 0) outer else inner,
    bottomStart = if (i == n - 1) outer else inner, bottomEnd = if (i == n - 1) outer else inner,
)

/** One row of a rounded, grouped list (Metrolist's settings look): corners soften and the row darkens while pressed. */
@Composable
fun Seg(i: Int, n: Int, onClick: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val corner = spring<Dp>(stiffness = Spring.StiffnessMediumLow)
    val top by animateDpAsState(if (i == 0 || pressed) 20.dp else 5.dp, corner, label = "segTop")
    val bottom by animateDpAsState(if (i == n - 1 || pressed) 20.dp else 5.dp, corner, label = "segBottom")
    val shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
    val fill by animateColorAsState(
        if (pressed && onClick != null) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerHigh,
        label = "segFill",
    )
    val haptic = LocalHapticFeedback.current
    Row(
        Modifier.fillMaxWidth().clip(shape).background(fill).hairline(shape)
            .then(if (onClick != null) Modifier.clickable(interactionSource = src, indication = null, onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() }) else Modifier)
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
        shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.hairline(RoundedCornerShape(20.dp)).then(if (onClick != null) Modifier.pressable(RoundedCornerShape(20.dp), onClick) else Modifier),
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

@Composable
fun rememberPoll(path: String, ms: Long = 1500): State<JSONObject?> = produceState<JSONObject?>(null, path) {
    while (true) { try { value = Api.get(path) } catch (_: Exception) {}; delay(ms) }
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
