package com.ryanjr.app

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Minimal running indicator: a small monochrome pill with three dots that pulse in sequence
 *  (typing-style, fitting a messaging app) and how many jobs are live. Replaces the old cat. */
@Composable
fun CatLoader(count: Int) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 2.dp,
    ) {
        Row(
            Modifier.padding(start = 13.dp, end = 15.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            val t = rememberInfiniteTransition(label = "dots")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (i in 0..2) {
                    val a by t.animateFloat(
                        initialValue = 0.3f, targetValue = 0.3f,
                        animationSpec = infiniteRepeatable(
                            keyframes { durationMillis = 1050; 0.3f at 0; 1f at (180 + i * 180); 0.3f at (420 + i * 180) },
                        ), label = "dot$i",
                    )
                    Box(Modifier.size(6.dp).graphicsLayer { alpha = a; scaleX = 0.7f + a * 0.3f; scaleY = 0.7f + a * 0.3f }) {
                        Surface(Modifier.matchParentSize(), shape = CircleShape, color = MaterialTheme.colorScheme.onSurface) {}
                    }
                }
            }
            Text(if (count > 1) "$count running" else "Running", fontSize = 12.sp, maxLines = 1)
        }
    }
}
