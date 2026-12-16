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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A clean, minimal cat peeking over the tab-bar line, holding a small "Loading" sign between its paws,
 * drawn in the flat line-art style of the reference art. It blinks, twitches an ear and the sign bobs.
 */
@Composable
fun CatLoader(count: Int) {
    val t = rememberInfiniteTransition(label = "cat")
    val bob by t.animateFloat(-1f, 1f, infiniteRepeatable(tween(1300, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bob")
    val blink by t.animateFloat(1f, 1f, infiniteRepeatable(keyframes { durationMillis = 3600; 1f at 0; 1f at 3300; 0.08f at 3400; 1f at 3520 }), label = "blink")
    val ear by t.animateFloat(0f, 0f, infiniteRepeatable(keyframes { durationMillis = 5200; 0f at 0; 0f at 4200; -13f at 4360; 0f at 4520; -8f at 4660; 0f at 4820 }), label = "ear")

    val fur = Color(0xFFFBF3E8)         // soft cream, reads on dark and light
    val ink = Color(0xFF3A3330)         // dark outline
    val pink = Color(0xFFF3A9B6)
    val line = MaterialTheme.colorScheme.primary

    Box(Modifier.width(104.dp).height(74.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val s = size.width / 104f
            fun p(x: Float, y: Float) = Offset(x * s, y * s)
            val stroke = Stroke(3.2f * s, join = StrokeJoin.Round, cap = StrokeCap.Round)

            // ears: rounded triangles with a pink inner, the right one twitches
            fun ear(cx: Float, dir: Float): Path = Path().apply {
                moveTo((cx - 12f * dir) * s, 26f * s); lineTo((cx - 3f * dir) * s, 4f * s); lineTo((cx + 11f * dir) * s, 20f * s); close()
            }
            val lEar = ear(34f, 1f); val rEar = ear(70f, -1f)
            val lIn = Path().apply { moveTo(28f * s, 22f * s); lineTo(32f * s, 10f * s); lineTo(39f * s, 19f * s); close() }
            val rIn = Path().apply { moveTo(76f * s, 22f * s); lineTo(72f * s, 10f * s); lineTo(65f * s, 19f * s); close() }
            drawPath(lEar, fur); drawPath(lIn, pink); drawPath(lEar, ink, style = stroke)
            rotate(ear, p(70f, 22f)) { drawPath(rEar, fur); drawPath(rIn, pink); drawPath(rEar, ink, style = stroke) }

            // head: a soft rounded square, like the reference
            val hx = 24f * s; val hy = 12f * s; val hw = 56f * s; val hh = 46f * s; val r = CornerRadius(24f * s, 22f * s)
            drawRoundRect(fur, Offset(hx, hy), Size(hw, hh), r)
            drawRoundRect(ink, Offset(hx, hy), Size(hw, hh), r, style = stroke)

            // eyes: round dots that squeeze shut on a blink
            val eyeR = 4.6f * s
            for (ex in listOf(40f, 64f)) drawOval(ink, Offset(ex * s - eyeR, 32f * s - eyeR * blink), Size(eyeR * 2, eyeR * 2 * blink))
            // cheeks
            drawOval(pink.copy(alpha = 0.55f), p(30f, 40f), Size(11f * s, 6f * s)); drawOval(pink.copy(alpha = 0.55f), p(63f, 40f), Size(11f * s, 6f * s))
            // nose + tiny smile
            val nose = Path().apply { moveTo(49f * s, 40f * s); lineTo(55f * s, 40f * s); lineTo(52f * s, 44f * s); close() }
            drawPath(nose, pink); drawPath(nose, ink, style = Stroke(1.6f * s, join = StrokeJoin.Round))
            val smile = Path().apply { moveTo(52f * s, 44f * s); quadraticBezierTo(47f * s, 49f * s, 43f * s, 45f * s); moveTo(52f * s, 44f * s); quadraticBezierTo(57f * s, 49f * s, 61f * s, 45f * s) }
            drawPath(smile, ink, style = Stroke(1.8f * s, cap = StrokeCap.Round))
            // whiskers
            for (dy in listOf(-1f, 3f)) {
                drawLine(ink, p(24f, 38f + dy), p(8f, 36f + dy * 1.6f), 1.6f * s, StrokeCap.Round)
                drawLine(ink, p(80f, 38f + dy), p(96f, 36f + dy * 1.6f), 1.6f * s, StrokeCap.Round)
            }
            // the line it peeks over
            drawLine(line, p(0f, 70f), p(104f, 70f), 3.4f * s, StrokeCap.Round)
        }
        // the sign the cat holds
        Surface(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).graphicsLayer { translationY = bob * 1.4.dp.toPx() },
            shape = RoundedCornerShape(9.dp), color = MaterialTheme.colorScheme.primary, shadowElevation = 3.dp,
        ) { Text(if (count > 1) "Loading $count" else "Loading", Modifier.padding(horizontal = 13.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onPrimary, fontSize = 11.sp, maxLines = 1) }
        // two paws resting on the sign's top corners
        Canvas(Modifier.fillMaxSize()) {
            val s = size.width / 104f
            val stroke = Stroke(2.6f * s, join = StrokeJoin.Round)
            for (x in listOf(26f, 64f)) {
                val top = 44f * s + bob * 1.4f * s
                drawRoundRect(Color(0xFFFBF3E8), Offset(x * s, top), Size(15f * s, 12f * s), CornerRadius(7f * s, 7f * s))
                drawRoundRect(Color(0xFF3A3330), Offset(x * s, top), Size(15f * s, 12f * s), CornerRadius(7f * s, 7f * s), style = stroke)
            }
        }
    }
}
