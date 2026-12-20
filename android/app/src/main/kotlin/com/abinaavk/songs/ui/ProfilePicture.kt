package com.abinaavk.songs.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** A person's picture in a circle, or their initial when they have none (or it doesn't load). */
@Composable
fun AvatarImage(name: String, avatarId: Long?, size: Int, modifier: Modifier = Modifier) {
    val e = LocalEcho.current
    val ctx = LocalContext.current
    Box(modifier.size(size.dp).clip(CircleShape).background(e.teal), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase().ifBlank { "?" }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size * 0.42f).sp)
        val url = remember(avatarId, size) { ctx.graph.api.coverUrl(avatarId, if (size <= 48) 96 else 300) }
        if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

/** The picture on the Account page with buttons to change or remove it. Changing opens the photo picker, then a
 *  square crop to drag and zoom. */
@Composable
fun ProfilePictureEditor(name: String, avatarId: Long?) {
    val app = LocalApp.current
    val e = LocalEcho.current
    var picked by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) picked = uri }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        AvatarImage(name, avatarId, 96, Modifier.testTag("account-avatar"))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !busy,
                modifier = Modifier.testTag("avatar-change")) { Text(if (avatarId != null) "Change picture" else "Add a picture", color = e.text) }
            if (avatarId != null) TextButton(onClick = {
                busy = true
                app.graph.scope.launch {
                    try { app.graph.api.removeAvatar()?.let { app.graph.userUpdated(it) }; app.graph.toast("Profile picture removed") }
                    catch (x: ApiException) { app.graph.toast(x.message) } finally { busy = false }
                }
            }, enabled = !busy) { Text("Remove", color = e.muted) }
        }
    }
    picked?.let { uri ->
        CropDialog(uri, busy, onCancel = { picked = null }) { bytes, mime, x, y, s ->
            busy = true
            app.graph.scope.launch {
                try {
                    app.graph.api.uploadAvatar(bytes, mime, x, y, s)?.let { app.graph.userUpdated(it) }
                    app.graph.toast("Profile picture updated"); picked = null
                } catch (x: ApiException) { app.graph.toast(x.message) } finally { busy = false }
            }
        }
    }
}

/** Drag and pinch the photo inside the circle; Save sends the photo with the square that was chosen. */
@Composable
private fun CropDialog(uri: Uri, busy: Boolean, onCancel: () -> Unit, onSave: (ByteArray, String, Double, Double, Double) -> Unit) {
    val ctx = LocalContext.current
    val e = LocalEcho.current
    // A copy at most 2048 px on its long side: enough for a 300 px picture, and small to send.
    var photo by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(uri) { mutableStateOf(false) }
    LaunchedEffect(uri) {
        photo = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
                val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
                bmp?.let { rotateForExif(ctx, uri, it) }
            }.getOrNull()
        }
        if (photo == null) failed = true
    }
    val boxDp = 260.dp
    val box = with(LocalDensity.current) { boxDp.toPx() }
    var zoom by remember(uri) { mutableFloatStateOf(1f) }
    var off by remember(uri) { mutableStateOf(Offset.Zero) }
    val bmp = photo
    fun scaleFor(z: Float) = if (bmp == null) 1f else box * z / min(bmp.width, bmp.height)
    fun clamp(o: Offset, z: Float): Offset {
        if (bmp == null) return o
        val s = scaleFor(z)
        val mx = max(0f, (bmp.width * s - box) / 2)
        val my = max(0f, (bmp.height * s - box) / 2)
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = { Text("Choose your profile picture") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                if (failed) Text("That photo couldn't be opened. Try another one.", color = e.muted)
                else {
                    Text("Drag the photo to place it in the circle, and pinch or use the slider to zoom.", color = e.muted, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(12.dp))
                    Box(
                        Modifier.size(boxDp).clip(RoundedCornerShape(16.dp)).background(Color.Black)
                            .pointerInput(bmp) {
                                detectTransformGestures { _, pan, z, _ ->
                                    val nz = (zoom * z).coerceIn(1f, 4f)
                                    zoom = nz
                                    off = clamp(off + pan, nz)
                                }
                            }
                            .semantics { contentDescription = "Photo position. Drag to move it and pinch to zoom." }
                            .testTag("avatar-crop"),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bmp != null) {
                            val s = scaleFor(zoom)
                            val density = LocalDensity.current
                            Image(
                                bmp.asImageBitmap(), null, contentScale = ContentScale.FillBounds,
                                modifier = Modifier.size(with(density) { (bmp.width * s).toDp() }, with(density) { (bmp.height * s).toDp() })
                                    .graphicsLayer { translationX = off.x; translationY = off.y },
                            )
                        }
                        // dim outside the circle
                        Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                            drawRect(Color.Black.copy(alpha = 0.55f))
                            drawCircle(Color.Transparent, radius = size.minDimension / 2, blendMode = BlendMode.Clear)
                        })
                        Box(Modifier.fillMaxSize().border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape))
                    }
                    Spacer(Modifier.height(12.dp))
                    Slider(zoom, { zoom = it; off = clamp(off, it) }, valueRange = 1f..4f,
                        colors = SliderDefaults.colors(thumbColor = e.mustard, activeTrackColor = e.mustard), modifier = Modifier.padding(horizontal = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = bmp != null && !busy, onClick = {
                val b = bmp ?: return@TextButton
                val s = scaleFor(zoom)
                val dw = b.width * s; val dh = b.height * s
                val left = (dw / 2 - off.x - box / 2) / s
                val top = (dh / 2 - off.y - box / 2) / s
                val side = box / s
                // the copy that was cropped (already turned upright), so the server crops exactly what was shown
                val bytes = java.io.ByteArrayOutputStream().use { out -> b.compress(Bitmap.CompressFormat.JPEG, 90, out); out.toByteArray() }
                onSave(bytes, "image/jpeg", (left / b.width).toDouble(), (top / b.height).toDouble(), (side / b.width).toDouble())
            }, modifier = Modifier.testTag("avatar-crop-save")) { Text(if (busy) "Saving…" else "Save picture") }
        },
        dismissButton = { TextButton(onClick = onCancel, enabled = !busy) { Text("Cancel") } },
    )
}

/** Turns a decoded photo the way the camera meant it (photos keep their turn in their EXIF data). */
private fun rotateForExif(ctx: android.content.Context, uri: Uri, bmp: Bitmap): Bitmap {
    val deg = runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { s ->
            when (android.media.ExifInterface(s).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
    }.getOrDefault(0f)
    if (deg == 0f) return bmp
    val m = android.graphics.Matrix().apply { postRotate(deg) }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
}
