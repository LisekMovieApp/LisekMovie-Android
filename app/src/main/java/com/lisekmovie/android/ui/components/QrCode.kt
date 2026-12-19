package com.lisekmovie.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.lisekmovie.android.ui.theme.Tokens

/** The modules of a QR code for [text], or null when it does not fit. */
internal fun qrMatrix(text: String): BitMatrix? = runCatching {
    QRCodeWriter().encode(
        text,
        BarcodeFormat.QR_CODE,
        0,
        0,
        mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
    )
}.getOrNull()

/**
 * A QR code of [text], black on white with a quiet zone, so a phone camera
 * reads it on a dark screen. Nothing is drawn when the text does not fit.
 */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { qrMatrix(text) } ?: return
    Canvas(modifier.background(Color.White, Tokens.RadiusMd).padding(12.dp)) {
        val n = matrix.width
        val cell = size.minDimension / n
        // A hair wider than the cell, so no seams show between modules.
        val module = Size(cell + 0.5f, cell + 0.5f)
        for (y in 0 until n) {
            for (x in 0 until n) {
                if (matrix[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), module)
            }
        }
    }
}
