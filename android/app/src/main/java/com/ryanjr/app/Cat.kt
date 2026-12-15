package com.ryanjr.app

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A cat peeking over a line (the top of the tab bar), paws on a small sign that says Loading. It blinks, twitches an ear and the sign bobs. */
@Composable
fun CatLoader(count: Int) {
    val t = rememberInfiniteTransition(label = "cat")
    val bob by t.animateFloat(-1f, 1f, infiniteRepeatable(tween(1300, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bob")
    val blink by t.animateFloat(1f, 1f, infiniteRepeatable(keyframes { durationMillis = 3600; 1f at 0; 1f at 3300; 0.1f at 3400; 1f at 3500 }), label = "blink")
    val ear by t.animateFloat(0f, 0f, infiniteRepeatable(keyframes { durationMillis = 4800; 0f at 0; 0f at 4000; -14f at 4150; 0f at 4300; -10f at 4450; 0f at 4600 }), label = "ear")
    val ink = Color(0xFF4A3A33); val fur = Color(0xFFF6E7D4); val pink = Color(0xFFF4A5B5)
    val line = MaterialTheme.colorScheme.primary
    Box(Modifier.width(96.dp).height(70.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val s = size.width / 96f
            fun p(x: Float, y: Float) = Offset(x * s, y * s)
            // ears
            val lEar = Path().apply { moveTo(20f * s, 26f * s); lineTo(22f * s, 4f * s); lineTo(40f * s, 17f * s); close() }
            val rEar = Path().apply { moveTo(76f * s, 26f * s); lineTo(74f * s, 4f * s); lineTo(56f * s, 17f * s); close() }
            drawPath(lEar, fur); drawPath(lEar, ink, style = Stroke(3f * s, join = StrokeJoin.Round))
            rotate(ear, p(75f, 24f)) { drawPath(rEar, fur); drawPath(rEar, ink, style = Stroke(3f * s, join = StrokeJoin.Round)) }
            val lIn = Path().apply { moveTo(25f * s, 22f * s); lineTo(26f * s, 11f * s); lineTo(34f * s, 17f * s); close() }
            drawPath(lIn, pink)
            // head
            drawOval(fur, p(14f, 12f), Size(68f * s, 54f * s))
            drawOval(ink, p(14f, 12f), Size(68f * s, 54f * s), style = Stroke(3f * s))
            // cheeks, eyes, nose
            drawOval(pink.copy(alpha = 0.7f), p(20f, 38f), Size(12f * s, 7f * s)); drawOval(pink.copy(alpha = 0.7f), p(64f, 38f), Size(12f * s, 7f * s))
            drawOval(ink, p(30f, 28f + (1f - blink) * 3f), Size(7f * s, 11f * s * blink)); drawOval(ink, p(59f, 28f + (1f - blink) * 3f), Size(7f * s, 11f * s * blink))
            val nose = Path().apply { moveTo(44f * s, 39f * s); lineTo(52f * s, 39f * s); lineTo(48f * s, 44f * s); close() }
            drawPath(nose, pink); drawPath(nose, ink, style = Stroke(1.6f * s, join = StrokeJoin.Round))
            for (dy in listOf(-1f, 2f)) { drawLine(ink, p(13f, 40f + dy), p(2f, 38f + dy * 2), 1.6f * s, StrokeCap.Round); drawLine(ink, p(83f, 40f + dy), p(94f, 38f + dy * 2), 1.6f * s, StrokeCap.Round) }
            // the line it sits behind
            drawLine(line, p(0f, 68f), p(96f, 68f), 3f * s, StrokeCap.Round)
        }
        Surface(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).graphicsLayer { translationY = bob * 1.5.dp.toPx() },
            shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primary, shadowElevation = 3.dp,
        ) { Text(if (count > 1) "Loading $count" else "Loading", Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onPrimary, fontSize = 11.sp, maxLines = 1) }
        Canvas(Modifier.fillMaxSize()) {
            val s = size.width / 96f
            // paws on the sign's top corners
            for (x in listOf(24f, 64f)) { drawOval(fur, Offset(x * s, 36f * s + bob * 1.5f * s), Size(14f * s, 11f * s)); drawOval(ink, Offset(x * s, 36f * s + bob * 1.5f * s), Size(14f * s, 11f * s), style = Stroke(2.4f * s)) }
        }
    }
}
