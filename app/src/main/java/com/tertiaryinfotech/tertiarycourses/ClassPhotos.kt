package com.tertiaryinfotech.tertiarycourses

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One photo in the class's Google Drive folder (/mobileapi/trainer/photos). */
data class ClassPhoto(val name: String, val uploadedAt: String, val mine: Boolean) {
    companion object {
        fun from(j: JSONObject) = ClassPhoto(j.str("name"), j.str("uploaded_at"), j.bool("mine"))
    }

    /** "30 Nov 2026, 2:28 pm" in the phone's time zone. */
    val whenText: String
        get() = try {
            DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.getDefault())
                .format(Instant.parse(uploadedAt.replace("+00:00", "Z")).atZone(ZoneId.systemDefault()))
        } catch (e: Exception) {
            ""
        }
}

/** enabled = false: the site has no Google Drive connection, so the card is hidden. */
data class ClassPhotos(val enabled: Boolean, val photos: List<ClassPhoto>) {
    companion object {
        fun from(j: JSONObject) = ClassPhotos(j.bool("enabled"), j.list("photos", ClassPhoto::from))
    }
}

suspend fun AppViewModel.classPhotos(runId: Int): ClassPhotos =
    ClassPhotos.from(api.getAsync("trainer/photos", mapOf("run_id" to "$runId")))

/** Sends one photo (made upright and at most 2000 px here) to the class's Drive folder. */
suspend fun AppViewModel.uploadClassPhoto(context: Context, runId: Int, photo: Uri): ClassPhotos {
    val jpeg = withContext(Dispatchers.IO) {
        val bitmap = classPhotoBitmap(context, photo) ?: throw ApiException("That photo could not be opened.")
        val out = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)) throw ApiException("That photo could not be used.")
        out.toByteArray()
    }
    return ClassPhotos.from(
        api.postAsync("trainer/photos", JSONObject().put("run_id", runId).put("image", Base64.encodeToString(jpeg, Base64.NO_WRAP)))
    )
}

/** Upright pixels (the server keeps no orientation tag), at most [side] px on the long side. */
fun classPhotoBitmap(context: Context, photo: Uri, side: Int = 2000): Bitmap? = try {
    fun sampleFor(width: Int, height: Int): Int {
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= side) sample *= 2
        return sample
    }
    val resolver = context.contentResolver
    val decoded: Bitmap? = if (Build.VERSION.SDK_INT >= 28) {
        // ImageDecoder applies the EXIF rotation itself.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, photo)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(sampleFor(info.size.width, info.size.height))
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(photo)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply { inSampleSize = sampleFor(bounds.outWidth, bounds.outHeight) }
        val raw = resolver.openInputStream(photo)?.use { BitmapFactory.decodeStream(it, null, options) }
        val degrees = resolver.openInputStream(photo)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
        if (raw == null || degrees == 0f) raw
        else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(degrees) }, true)
    }
    if (decoded == null || decoded.width <= 0 || decoded.height <= 0) null else {
        val scale = minOf(1f, side.toFloat() / maxOf(decoded.width, decoded.height))
        if (scale >= 1f) decoded
        else Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1), true)
    }
} catch (e: Exception) {
    null
}

/**
 * The trainer's Class Photos card: take photos with the camera or pick them from the gallery;
 * each one is saved to the class's folder on the academy's Google Drive, next to the
 * attendance sheets. Hidden on a site without a Drive connection.
 */
@Composable
fun ClassPhotosCard(vm: AppViewModel, runId: Int, open: MutableState<Set<String>>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember(runId) { mutableStateOf<ClassPhotos?>(null) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    // Where the camera writes the photo it takes (kept across the camera activity).
    var cameraFile by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(runId) { try { state = vm.classPhotos(runId) } catch (_: Exception) { } }

    fun upload(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            notice = null; problem = null
            var saved = 0
            for ((i, uri) in uris.withIndex()) {
                progress = i to uris.size
                try {
                    state = vm.uploadClassPhoto(context, runId, uri)
                    saved++
                } catch (e: Exception) {
                    problem = e.message ?: "The photo could not be saved. Please try again."
                    break
                }
            }
            progress = null
            cameraFile?.let { File(it).delete() }
            cameraFile = null
            if (saved > 0) notice = if (saved == 1) "Photo saved to the class folder." else "$saved photos saved to the class folder."
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val path = cameraFile
        if (ok && path != null) upload(listOf(Uri.fromFile(File(path))))
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris -> upload(uris) }

    val s = state ?: return
    if (!s.enabled) return
    FoldCard(
        "Class Photos", Icons.Filled.PhotoCamera, "Class Photos" in open.value, { open.toggle("Class Photos") },
        trailing = s.photos.size.takeIf { it > 0 }?.toString(),
        footer = "Photos are saved to this class's folder on the academy's Google Drive, with the attendance sheets.",
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(
                "Take Photo", Icons.Filled.PhotoCamera, enabled = progress == null,
                modifier = Modifier.weight(1f).testTag("takeClassPhoto"),
            ) {
                val dir = File(context.cacheDir, "photos").apply { mkdirs() }
                val file = File(dir, "class-photo-${System.currentTimeMillis()}.jpg")
                cameraFile = file.absolutePath
                try {
                    camera.launch(FileProvider.getUriForFile(context, context.packageName + ".files", file))
                } catch (e: Exception) {
                    problem = "No camera app is available on this phone. Use Choose Photos instead."
                }
            }
            TonalButton(
                "Choose Photos", Icons.Filled.PhotoLibrary, enabled = progress == null,
                modifier = Modifier.weight(1f).testTag("chooseClassPhotos"),
            ) { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        }
        progress?.let { (done, total) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(strokeWidth = 2.dp, color = Theme.accent, modifier = Modifier.size(18.dp))
                Text(if (total > 1) "Saving photo ${minOf(done + 1, total)} of $total…" else "Saving photo…", fontSize = 14.sp)
            }
        }
        notice?.let {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = Theme.success, modifier = Modifier.size(18.dp))
                Text(it, fontSize = 14.sp, color = Theme.success)
            }
        }
        problem?.let { Text(it, fontSize = 13.sp, color = Theme.danger) }
        if (s.photos.isEmpty()) {
            Text("No photos yet.", fontSize = 14.sp, color = Theme.secondaryText)
        } else {
            HorizontalDivider(color = Theme.cardBorder)
            s.photos.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.Photo, contentDescription = null, tint = Theme.accent, modifier = Modifier.size(20.dp))
                    Column {
                        Text(p.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Text(listOfNotNull(p.whenText.ifBlank { null }, if (p.mine) "You" else null).joinToString(" · "),
                            fontSize = 12.sp, color = Theme.secondaryText)
                    }
                }
            }
        }
    }
}
