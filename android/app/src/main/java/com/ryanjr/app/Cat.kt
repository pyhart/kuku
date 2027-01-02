package com.ryanjr.app

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Running indicator: the cat sticker gently bobs while jobs run, with how many are live.
 *  The artwork is res/drawable/loader_cat.png (lifted from the sticker sheet). */
@Composable
fun CatLoader(count: Int) {
    val t = rememberInfiniteTransition(label = "cat")
    val bob by t.animateFloat(-1f, 1f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bob")
    val breathe by t.animateFloat(0.97f, 1.03f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathe")
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 3.dp,
    ) {
        Row(
            Modifier.padding(start = 6.dp, end = 15.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Image(
                painterResource(R.drawable.loader_cat), contentDescription = null,
                modifier = Modifier.size(38.dp).graphicsLayer {
                    translationY = bob * 2.2.dp.toPx(); scaleX = breathe; scaleY = breathe
                },
            )
            Text(if (count > 1) "$count running" else "Running", fontSize = 12.sp, maxLines = 1)
        }
    }
}
