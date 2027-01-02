package com.vgege.nasmanager.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The pictures of the apps, which are in internet and not in the NAS. Only asked for if the user wants them. */
object AppIcons {
    private const val MOST_BYTES = 2_000_000

    /** In pixels, enough for the densest screens. */
    private const val SIDE = 160
    private val few = Dispatchers.IO.limitedParallelism(4)
    private val ready = LruCache<String, Bitmap>(200)

    /** Not to insist until the app starts again. */
    private val failed = mutableSetOf<String>()

    fun known(address: String): Bitmap? = ready[address]

    suspend fun load(context: Context, address: String): Bitmap? = withContext(few) {
        ready[address]?.let { return@withContext it }
        if (synchronized(failed) { address in failed }) return@withContext null
        val name = MessageDigest.getInstance("SHA-256").digest(address.encodeToByteArray()).joinToString("") { "%02x".format(it) }
        // Android empties it when it needs the room.
        val file = File(File(context.cacheDir, "icons").apply { mkdirs() }, name)
        val picture = try {
            val bytes = if (file.exists()) file.readBytes() else download(address).also(file::writeBytes)
            decode(bytes)
        } catch (_: IOException) {
            null
        }
        if (picture == null) {
            file.delete()
            synchronized(failed) { failed += address }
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
                val bytes = java.io.ByteArrayOutputStream()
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

    fun decode(bytes: ByteArray): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth <= 0 || size.outHeight <= 0) return null
        var less = 1
        while (minOf(size.outWidth, size.outHeight) / (less * 2) >= SIDE) less *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = less })
    }
}

/** Its picture or, without one, its initial. */
@Composable
fun AppPicture(title: String, address: String?) {
    val context = LocalContext.current
    val picture by produceState(address?.let(AppIcons::known), address) { value = address?.let { AppIcons.load(context, it) } }
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.size(40.dp).clip(shape).background(if (picture == null) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent), Alignment.Center) {
        val ready = picture
        if (ready == null) {
            Text(title.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
        } else {
            Image(ready.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
}
