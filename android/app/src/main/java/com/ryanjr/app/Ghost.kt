package com.ryanjr.app

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A small sleeping-awake ghost with a pink bow. It floats up and down a little and sways, nothing spins. */
@Composable
fun GhostIcon(box: Dp = 34.dp) {
    val t = rememberInfiniteTransition(label = "ghost")
    val bob by t.animateFloat(-1f, 1f, infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bob")
    val sway by t.animateFloat(-4f, 4f, infiniteRepeatable(tween(2100, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "sway")
    val blink by t.animateFloat(1f, 1f, infiniteRepeatable(keyframes { durationMillis = 3200; 1f at 0; 1f at 2900; 0.1f at 3000; 1f at 3100 }), label = "blink")
    Canvas(Modifier.size(box).graphicsLayer { translationY = bob * box.toPx() * 0.05f }.rotate(sway)) {
        val s = this.size.minDimension / 100f
        fun p(x: Float, y: Float) = Offset(x * s, y * s)
        val ink = Color(0xFF5A4636)
        val body = Path().apply {
            moveTo(20f * s, 84f * s)
            cubicTo(13f * s, 44f * s, 25f * s, 12f * s, 50f * s, 12f * s)
            cubicTo(75f * s, 12f * s, 87f * s, 44f * s, 80f * s, 84f * s)
            cubicTo(77f * s, 94f * s, 69f * s, 94f * s, 65f * s, 86f * s)
            cubicTo(61f * s, 94f * s, 54f * s, 94f * s, 50f * s, 86f * s)
            cubicTo(46f * s, 94f * s, 39f * s, 94f * s, 35f * s, 86f * s)
            cubicTo(31f * s, 94f * s, 23f * s, 94f * s, 20f * s, 84f * s)
            close()
        }
        drawPath(body, Color(0xFFFFF6EA))
        drawPath(body, ink, style = Stroke(width = 3.2f * s, join = StrokeJoin.Round))
        // blush
        drawOval(Color(0xFFF7A8B8).copy(alpha = 0.75f), p(25f, 56f), Size(13f * s, 8f * s))
        drawOval(Color(0xFFF7A8B8).copy(alpha = 0.75f), p(62f, 56f), Size(13f * s, 8f * s))
        // eyes (blink now and then)
        drawOval(ink, p(34f, 44f + (1f - blink) * 3f), Size(7f * s, 10f * s * blink))
        drawOval(ink, p(59f, 44f + (1f - blink) * 3f), Size(7f * s, 10f * s * blink))
        // smile
        val smile = Path().apply { moveTo(44f * s, 60f * s); cubicTo(47f * s, 65f * s, 53f * s, 65f * s, 56f * s, 60f * s) }
        drawPath(smile, ink, style = Stroke(width = 2.6f * s, cap = StrokeCap.Round))
        // bow
        val pink = Color(0xFFF48FB1)
        val left = Path().apply { moveTo(66f * s, 14f * s); lineTo(53f * s, 4f * s); lineTo(53f * s, 24f * s); close() }
        val right = Path().apply { moveTo(66f * s, 14f * s); lineTo(79f * s, 4f * s); lineTo(79f * s, 24f * s); close() }
        drawPath(left, pink); drawPath(right, pink)
        drawPath(left, Color(0xFFD86A8E), style = Stroke(width = 1.4f * s, join = StrokeJoin.Round))
        drawPath(right, Color(0xFFD86A8E), style = Stroke(width = 1.4f * s, join = StrokeJoin.Round))
        drawCircle(Color(0xFFEC6F98), 4.5f * s, p(66f, 14f))
    }
}
