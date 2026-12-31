package com.ryanjr.app

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage

/** Tap a picture anywhere in the app to open it full screen, swipe between a post's pictures, and save one to Downloads. */
object Viewer {
    var urls by mutableStateOf<List<String>>(emptyList())
    var index by mutableIntStateOf(0)
    fun open(list: List<String>, at: Int) { if (list.isNotEmpty()) { urls = list; index = at.coerceIn(0, list.size - 1) } }
}

private fun save(ctx: Context, url: String) {
    try {
        val name = "LIWOO-" + System.currentTimeMillis() + (url.substringBefore('?').substringAfterLast('.', "jpg").takeIf { it.length in 3..4 } ?: "jpg").let { "." + it }
        val req = DownloadManager.Request(Uri.parse(url)).setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        (ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
        Toast.makeText(ctx, "Saving to Downloads", Toast.LENGTH_SHORT).show()
    } catch (e: Exception) { Toast.makeText(ctx, "Could not save the picture", Toast.LENGTH_SHORT).show() }
}

@Composable
fun ViewerHost() {
    if (Viewer.urls.isEmpty()) return
    val ctx = LocalContext.current
    val pager = rememberPagerState(Viewer.index) { Viewer.urls.size }
    Dialog({ Viewer.urls = emptyList() }, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize()) { k ->
                AsyncImage(Viewer.urls[k], null, Modifier.fillMaxSize().clickable { Viewer.urls = emptyList() }, contentScale = ContentScale.Fit)
            }
            Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)) {
                IconButton({ save(ctx, Viewer.urls[pager.currentPage]) }) { Icon(Icons.Rounded.Download, "Save", tint = Color.White) }
                IconButton({ Viewer.urls = emptyList() }) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
            }
            if (Viewer.urls.size > 1) Text("${pager.currentPage + 1}/${Viewer.urls.size}", Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp), color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
    }
}
