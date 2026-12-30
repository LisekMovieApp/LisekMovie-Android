package com.lisekmovie.android.ui.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ApiClient
import com.lisekmovie.android.data.ApiException
import com.lisekmovie.android.data.Session
import com.lisekmovie.android.panel.PanelActivity
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.max

/** Longest side of an uploaded picture; the server makes its own small version anyway. */
private const val AVATAR_SIDE = 1024

/** Who is signed in, with the account's picture, and the admin panel for administrators. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccountHeader(app: LisekApp, session: Session) {
    val account by app.account.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isTv = LocalDimens.current.isTv
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var games by remember { mutableStateOf(false) }
    LaunchedEffect(session.server.id) {
        runCatching { app.refreshAccount() }
        // Games are older than `image_variants` and have no feature of their own.
        games = runCatching { "image_variants" in app.api.features() }.getOrDefault(false)
    }

    fun change(picture: suspend () -> ByteArray?) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                app.setAvatar(picture())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = avatarError(e)
            } finally {
                busy = false
            }
        }
    }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) change { readPicture(context, uri) }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(session.username, account?.avatarUrl?.let(app.api::absolute))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.account_signed_in, session.username, session.server.name),
                style = MaterialTheme.typography.bodyLarge,
                color = Tokens.TextPrimary,
            )
            // A TV has no photos to pick and usually no browser.
            if (!isTv && account != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LisekButton(
                        stringResource(R.string.avatar_change),
                        onClick = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                        primary = false,
                        enabled = !busy,
                    )
                    if (account?.avatarUrl != null) {
                        LisekButton(stringResource(R.string.avatar_remove), onClick = { change { null } }, primary = false, enabled = !busy)
                    }
                    if (games) {
                        LisekButton(
                            stringResource(R.string.games_open),
                            onClick = { context.openUrl(ApiClient.join(session.baseUrl, "games").toString()) },
                            primary = false,
                        )
                    }
                    if (account?.isAdmin == true) {
                        LisekButton(
                            stringResource(R.string.panel_title),
                            onClick = { context.startActivity(PanelActivity.intent(context)) },
                            primary = false,
                        )
                    }
                }
            }
            error?.let { Text(stringResource(it), color = Tokens.Error, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/** A round account picture; without one, the first letter of the name on gold (web Avatar.svelte). */
@Composable
internal fun Avatar(username: String, url: String?, size: Dp = 64.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(Tokens.Gold, Tokens.GoldDim))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            (username.trim().firstOrNull() ?: '?').uppercase(),
            style = if (size < 48.dp) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = Tokens.OnGold,
        )
        if (url != null) AsyncImage(url, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

private fun avatarError(e: Throwable): Int = when {
    e !is ApiException -> R.string.avatar_invalid
    e.code == "avatar_too_large" -> R.string.avatar_too_large
    e.code == "avatar_invalid_image" -> R.string.avatar_invalid
    else -> R.string.save_failed
}

/**
 * A picked photo as an upright JPEG the server accepts. Phones also keep photos as HEIC, which
 * it does not read, and full-size photos can be over its limit.
 */
internal suspend fun readPicture(context: Context, uri: Uri, side: Int = AVATAR_SIDE): ByteArray = withContext(Dispatchers.IO) {
    val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val scale = side.toFloat() / max(info.size.width, info.size.height)
            if (scale < 1f) {
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1),
                )
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        decodeOld(context, uri, side)
    }
    ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        out.toByteArray()
    }
}

/** Before Android 9: the size and the rotation of the photo are handled by hand. */
private fun decodeOld(context: Context, uri: Uri, side: Int): Bitmap {
    fun <T> read(block: (InputStream) -> T): T =
        (context.contentResolver.openInputStream(uri) ?: throw IOException("no picture")).use(block)

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    read { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= side) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = read { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("not a picture")
    val degrees = when (read { ExifInterface(it) }.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
}
