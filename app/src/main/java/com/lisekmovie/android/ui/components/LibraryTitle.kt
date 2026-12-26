package com.lisekmovie.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.data.Library
import com.lisekmovie.android.ui.theme.Tokens

/** The heading of a library's page: its name, then the subtitle behind a gold line (web LibraryTitle "page"). */
@Composable
fun LibraryTitle(library: Library?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(library?.name.orEmpty(), style = MaterialTheme.typography.headlineMedium, color = Tokens.TextPrimary)
        library?.subtitleText?.let { subtitle ->
            Row(
                Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(2.dp, 12.dp).background(Tokens.Gold.copy(alpha = 0.5f)))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Tokens.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
