package com.ryanjr.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A picture of your own behind the app, and a separate one behind chats and groups. Stored on this phone only. */
class Bg(val key: String) {
    var image by mutableStateOf<ImageBitmap?>(null)
    var fit by mutableStateOf("crop")          // crop = fill the screen and cut the edges, fit = whole picture
    var alpha by mutableFloatStateOf(0.45f)    // how strongly the picture shows

    fun load(ctx: Context) {
        fit = Api.prefs.getString("bg_${key}_fit", "crop") ?: "crop"
        alpha = Api.prefs.getFloat("bg_${key}_alpha", 0.45f)
        val f = File(ctx.filesDir, "bg_$key.jpg")
        image = if (f.exists()) try { BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() } catch (_: Throwable) { null } else null
    }

    fun save() { Api.prefs.edit().putString("bg_${key}_fit", fit).putFloat("bg_${key}_alpha", alpha).apply() }

    fun pick(ctx: Context, uri: Uri) {
        try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            var sample = 1; while (max(o.outWidth, o.outHeight) / sample > 1600) sample *= 2
            val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return
            File(ctx.filesDir, "bg_$key.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 86, it) }
            image = bmp.asImageBitmap(); save()
        } catch (_: Throwable) { toast(ctx, "Could not use that picture") }
    }

    fun clear(ctx: Context) { File(ctx.filesDir, "bg_$key.jpg").delete(); image = null }
}

object Backdrops {
    val app = Bg("app")
    val chat = Bg("chat")
    fun init(ctx: Context) { app.load(ctx); chat.load(ctx) }
}

fun DrawScope.drawBg(b: Bg) {
    val img = b.image ?: return
    val iw = img.width.toFloat(); val ih = img.height.toFloat()
    if (b.fit == "fit") {
        val sc = min(size.width / iw, size.height / ih)
        val w = (iw * sc).roundToInt(); val h = (ih * sc).roundToInt()
        drawImage(img, dstOffset = IntOffset(((size.width - w) / 2).roundToInt(), ((size.height - h) / 2).roundToInt()), dstSize = IntSize(w, h), alpha = b.alpha)
    } else {
        val sc = max(size.width / iw, size.height / ih)
        val sw = (size.width / sc).roundToInt(); val sh = (size.height / sc).roundToInt()
        drawImage(img, srcOffset = IntOffset(((iw - sw) / 2).roundToInt(), ((ih - sh) / 2).roundToInt()), srcSize = IntSize(sw, sh), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = b.alpha)
    }
}
