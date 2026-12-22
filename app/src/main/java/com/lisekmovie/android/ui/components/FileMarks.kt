package com.lisekmovie.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.FileMark
import com.lisekmovie.android.data.FileMarks
import com.lisekmovie.android.ui.theme.Tokens

/** The library's file marks, for the cards. */
val LocalFileMarks = compositionLocalOf { FileMarks() }

/** "Unavailable" or "Re-uploaded" on a dark chip (web `CardFlag`). */
@Composable
fun FileChip(mark: FileMark, modifier: Modifier = Modifier) {
    val color = if (mark == FileMark.Missing) Tokens.Warning else Tokens.Success
    Text(
        stringResource(if (mark == FileMark.Missing) R.string.file_missing else R.string.file_reuploaded),
        modifier = modifier
            .clip(Tokens.RadiusSm)
            .background(Color(0xBF000000))
            .border(1.dp, color.copy(alpha = 0.5f), Tokens.RadiusSm)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        color = color,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
    )
}
