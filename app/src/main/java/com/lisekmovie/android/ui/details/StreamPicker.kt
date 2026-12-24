package com.lisekmovie.android.ui.details

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.ItemDetails
import com.lisekmovie.android.player.label
import com.lisekmovie.android.ui.components.ChoiceChip
import com.lisekmovie.android.ui.components.LisekButton
import com.lisekmovie.android.ui.components.labelWidth
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens

/**
 * Web `StreamPicker`: the file's picture as a line, then audio and subtitles to pick
 * before playing. A row shows the current choice; selecting it opens the options
 * below it as chips (easy with a remote). [audio] null and [subtitle] null mean
 * "as in settings"; [subtitle] "" means off.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StreamPicker(
    details: ItemDetails,
    audio: Int?,
    subtitle: String?,
    onAudio: (Int?) -> Unit,
    onSubtitle: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    if (details.video == null && details.audioTracks.isEmpty() && details.subtitleTracks.isEmpty()) return
    val field = if (LocalDimens.current.isTv) Modifier else Modifier
        .fillMaxWidth().heightIn(min = 44.dp).background(Tokens.White10, Tokens.RadiusMd)
    Column(modifier.widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        details.video?.label?.takeIf { it.isNotBlank() }?.let { label ->
            PickerRow(stringResource(R.string.pick_video)) {
                Text(label, color = Tokens.TextBody, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
        if (details.audioTracks.size > 1) {
            val auto = stringResource(R.string.pick_audio_auto)
            val current = details.audioTracks.firstOrNull { it.index == audio }?.label(context) ?: auto
            PickerRow(stringResource(R.string.audio_track)) {
                LisekButton(current, { open = if (open == "audio") null else "audio" }, modifier = field, primary = false)
            }
            if (open == "audio") {
                Options {
                    ChoiceChip(auto, audio == null, { onAudio(null); open = null })
                    details.audioTracks.forEach { track ->
                        ChoiceChip(track.label(context), audio == track.index, { onAudio(track.index); open = null }, maxLines = 2)
                    }
                }
            }
        }
        if (details.subtitleTracks.isNotEmpty()) {
            val auto = stringResource(R.string.pick_subtitles_auto)
            val off = stringResource(R.string.pick_subtitles_off)
            val current = when (subtitle) {
                null -> auto
                "" -> off
                else -> details.subtitleTracks.firstOrNull { it.id == subtitle }?.label(context) ?: auto
            }
            PickerRow(stringResource(R.string.pick_subtitles)) {
                LisekButton(current, { open = if (open == "subs") null else "subs" }, modifier = field, primary = false)
            }
            if (open == "subs") {
                Options {
                    ChoiceChip(auto, subtitle == null, { onSubtitle(null); open = null })
                    ChoiceChip(off, subtitle == "", { onSubtitle(""); open = null })
                    details.subtitleTracks.forEach { track ->
                        ChoiceChip(track.label(context), subtitle == track.id, { onSubtitle(track.id); open = null }, maxLines = 2)
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerRow(label: String, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Tokens.TextMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(labelWidth(96.dp)))
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Options(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(start = if (LocalDimens.current.isTv) 96.dp else 0.dp, bottom = 4.dp),
    ) { content() }
}
