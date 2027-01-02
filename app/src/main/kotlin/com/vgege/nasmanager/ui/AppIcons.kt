package com.vgege.nasmanager.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.createBitmap
import com.caverock.androidsvg.SVG
import com.vgege.nasmanager.R
import com.vgege.nasmanager.tr
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The pictures of the apps, which are in internet and not in the NAS. Only asked for if the user wants them. */
object AppIcons {
    private const val MOST_BYTES = 8_000_000

    /** In pixels, enough for the densest screens. */
    const val ICON = 160

    /** The shortest side of a screenshot, to be read when it fills the screen. */
    const val SCREENSHOT = 720
    private const val INSIST_MILLIS = 60_000
    private val few = Dispatchers.IO.limitedParallelism(4)
    private val ready = object : LruCache<String, Bitmap>(40_000_000) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** When, not to insist each time it is scrolled past. */
    private val failed = ConcurrentHashMap<String, Long>()

    fun known(address: String): Bitmap? = ready[address]

    suspend fun load(context: Context, address: String, side: Int): Bitmap? = withContext(few) {
        ready[address]?.let { return@withContext it }
        failed[address]?.let { if (SystemClock.elapsedRealtime() - it < INSIST_MILLIS) return@withContext null }
        val name = MessageDigest.getInstance("SHA-256").digest(address.encodeToByteArray()).joinToString("") { "%02x".format(it) }
        // Android empties it when it needs the room.
        val file = File(File(context.cacheDir, "icons").apply { mkdirs() }, name)
        val picture = try {
            val bytes = if (file.exists()) file.readBytes() else download(address).also(file::writeBytes)
            decode(bytes, side)
        } catch (_: IOException) {
            null
        }
        if (picture == null) {
            file.delete()
            failed[address] = SystemClock.elapsedRealtime()
        } else {
            ready.put(address, picture)
        }
        picture
    }

    private fun download(address: String): ByteArray {
        val connection = URL(address).openConnection() as? HttpsURLConnection ?: throw IOException("Not https")
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            // Otherwise it tells the model of the phone.
            connection.setRequestProperty("User-Agent", "NAS Manager")
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.use { input ->
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(16_384)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    bytes.write(buffer, 0, read)
                    if (bytes.size() > MOST_BYTES) throw IOException("Too big")
                }
                bytes.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    /** @param side about what its shortest one has to measure. Null if it is not a picture. */
    fun decode(bytes: ByteArray, side: Int): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth <= 0 || size.outHeight <= 0) return drawing(bytes, side)
        var less = 1
        while (minOf(size.outWidth, size.outHeight) / (less * 2) >= side) less *= 2
        // One very long would still be huge.
        while (maxOf(size.outWidth, size.outHeight) / less > side * 6) less *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = less })
    }

    /** How light what is drawn in it is, from 0 to 1, or null if it has a background of its own. */
    fun tone(picture: Bitmap): Float? {
        var seen = 0
        var drawn = 0
        var light = 0f
        for (y in 0 until picture.height step 5) for (x in 0 until picture.width step 5) {
            val pixel = picture.getPixel(x, y)
            seen++
            if (android.graphics.Color.alpha(pixel) > 128) {
                drawn++
                light += Color(pixel).luminance()
            }
        }
        return if (drawn == 0 || drawn > seen * 0.9f) null else light / drawn
    }

    private fun drawing(bytes: ByteArray, side: Int): Bitmap? = try {
        val svg = SVG.getFromInputStream(bytes.inputStream())
        // Without this it would be drawn at its own size, whatever that of the picture.
        if (svg.documentViewBox == null && svg.documentWidth > 0 && svg.documentHeight > 0) svg.setDocumentViewBox(0f, 0f, svg.documentWidth, svg.documentHeight)
        svg.setDocumentWidth("100%")
        svg.setDocumentHeight("100%")
        createBitmap(side, side).also { svg.renderToCanvas(Canvas(it)) }
    } catch (_: Exception) {
        // Besides not being one, it may be one the library stumbles on.
        null
    } catch (_: StackOverflowError) {
        null
    }
}

@Composable
private fun picture(address: String?, side: Int): Bitmap? {
    val context = LocalContext.current
    val picture by produceState(address?.let(AppIcons::known), address) { value = address?.let { AppIcons.load(context, it, side) } }
    return picture
}

/** Its picture or, without one, its initial. */
@Composable
fun AppPicture(title: String, address: String?, size: Dp = 40.dp) {
    val ready = picture(address, AppIcons.ICON)
    val tone = remember(ready) { ready?.let(AppIcons::tone) }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    // Black over black, or white over white, would not be seen.
    val plate = tone != null && if (dark) tone < 0.08f else tone > 0.8f
    val background = if (ready == null) MaterialTheme.colorScheme.secondaryContainer else if (plate) MaterialTheme.colorScheme.inverseSurface else Color.Transparent
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(background), Alignment.Center) {
        if (ready == null) {
            Text(title.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
        } else {
            Image(ready.asImageBitmap(), null, Modifier.fillMaxSize().padding(if (plate) 4.dp else 0.dp), contentScale = ContentScale.Fit)
        }
    }
}

/** Side by side, and filling the screen when tapped. */
@Composable
fun Screenshots(addresses: List<String>) {
    var open by remember { mutableStateOf<Bitmap?>(null) }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(addresses) { index, address ->
            val ready = picture(address, AppIcons.SCREENSHOT)
            val frame = Modifier.height(190.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            val name = tr(R.string.screenshot_x, index + 1)
            if (ready == null) {
                Box(frame.width(300.dp))
            } else {
                Image(ready.asImageBitmap(), name, frame.clickable { open = ready }, contentScale = ContentScale.FillHeight)
            }
        }
    }
    open?.let { picture ->
        Dialog({ open = null }, DialogProperties(usePlatformDefaultWidth = false)) {
            Image(picture.asImageBitmap(), tr(R.string.close), Modifier.fillMaxSize().clickable { open = null }, contentScale = ContentScale.Fit)
        }
    }
}

/** Before asking internet for anything, since it tells of the user. */
@Composable
fun IconsQuestion(onAnswer: (Boolean) -> Unit) = Panel(title = tr(R.string.show_the_icon_of_each_app)) {
    Text(tr(R.string.icons_hint), style = MaterialTheme.typography.bodyMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ onAnswer(true) }) { Text(tr(R.string.show_them)) }
        OutlinedButton({ onAnswer(false) }) { Text(tr(R.string.no_thanks)) }
    }
}
