package com.lisekmovie.android.ui.browse

import com.lisekmovie.android.ui.components.LocalFocusMemory
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import com.lisekmovie.android.ui.components.IconAction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.lisekmovie.android.LisekApp
import com.lisekmovie.android.R
import com.lisekmovie.android.data.SearchResults
import com.lisekmovie.android.ui.components.LandscapeCard
import com.lisekmovie.android.ui.components.LisekTextField
import com.lisekmovie.android.ui.components.Loading
import com.lisekmovie.android.ui.components.MediaRow
import com.lisekmovie.android.ui.components.NavKey
import com.lisekmovie.android.ui.components.PersonCard
import com.lisekmovie.android.ui.components.PosterCard
import com.lisekmovie.android.ui.components.TopBar
import com.lisekmovie.android.ui.home.Nav
import com.lisekmovie.android.ui.theme.LocalDimens
import com.lisekmovie.android.ui.theme.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private sealed interface SearchState {
    data object Idle : SearchState
    data object Searching : SearchState
    data object Failed : SearchState
    data class Done(val results: SearchResults) : SearchState
}

/**
 * Search (the web panel's SearchOverlay): one field, results grouped into
 * films, series, episodes, collections and people. Searches as you type,
 * after a short pause, from 2 characters on.
 */
@Composable
fun SearchScreen(app: LisekApp, nav: Nav, initialQuery: String = "") {
    val dimens = LocalDimens.current
    val libraries = rememberLibraries(app)
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    // A new search from the system (voice search on the TV) replaces the field.
    LaunchedEffect(initialQuery) { if (initialQuery.isNotBlank()) query = initialQuery }
    val context = LocalContext.current
    val voice = remember { voiceIntent(context) }
    val listen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { query = it }
    }
    var state by remember { mutableStateOf<SearchState>(SearchState.Idle) }
    val fieldFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val memory = LocalFocusMemory.current
    LaunchedEffect(Unit) { if (memory?.wanted == null) runCatching { fieldFocus.requestFocus() } }
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) {
            state = SearchState.Idle
            return@LaunchedEffect
        }
        delay(350)
        state = SearchState.Searching
        state = try {
            SearchState.Done(app.api.search(q.take(100)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SearchState.Failed
        }
    }

    LazyColumn(Modifier.fillMaxSize().background(Tokens.Base), verticalArrangement = Arrangement.spacedBy(dimens.rowGap / 2)) {
        item { TopBar(libraries, NavKey.NONE, nav) }
        item {
            Row(
                Modifier.padding(horizontal = dimens.pageX).widthIn(max = 800.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LisekTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = stringResource(R.string.search),
                    placeholder = stringResource(R.string.search_placeholder),
                    imeAction = ImeAction.Done,
                    onDone = { focusManager.clearFocus() },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(fieldFocus),
                )
                if (voice != null) {
                    IconAction(R.drawable.ic_mic, stringResource(R.string.search_voice), { runCatching { listen.launch(voice) } })
                }
            }
        }
        when (val s = state) {
            SearchState.Idle -> item { Note(stringResource(R.string.search_hint)) }
            SearchState.Searching -> item { Box(Modifier.fillMaxWidth().height(160.dp)) { Loading() } }
            SearchState.Failed -> item { Note(stringResource(R.string.search_failed), error = true) }
            is SearchState.Done -> {
                val r = s.results
                if (r.isEmpty) item { Note(stringResource(R.string.search_nothing, r.query.ifEmpty { query.trim() })) }
                for ((title, list) in listOf(R.string.search_movies to r.movies, R.string.search_series to r.series)) {
                    if (list.isEmpty()) continue
                    item(key = "row-$title") {
                        MediaRow(stringResource(title)) {
                            items(list, key = { it.id }) { item ->
                                PosterCard(app.api.absolute(item.posterUrl), item.title, item.year?.toString(), { nav.details(item.id) }, itemId = item.id)
                            }
                        }
                    }
                }
                if (r.episodes.isNotEmpty()) {
                    item(key = "episodes") {
                        MediaRow(stringResource(R.string.search_episodes)) {
                            items(r.episodes, key = { it.id }) { ep ->
                                LandscapeCard(
                                    imageUrl = app.api.absolute(ep.thumbUrl),
                                    title = ep.title,
                                    caption = ep.seriesTitle + " · " + stringResource(R.string.episode_short, ep.season, ep.episode),
                                    progress = null,
                                    onClick = { nav.details(ep.id) },
                                    itemId = ep.id,
                                )
                            }
                        }
                    }
                }
                if (r.collections.isNotEmpty()) {
                    item(key = "collections") {
                        MediaRow(stringResource(R.string.search_collections)) {
                            items(r.collections, key = { it.id }) { c ->
                                PosterCard(
                                    app.api.absolute(c.posterUrl),
                                    c.title,
                                    c.itemCount?.let { stringResource(R.string.collection_film_count, it.toInt()) },
                                    { nav.collection(c.id) },
                                )
                            }
                        }
                    }
                }
                if (r.people.isNotEmpty()) {
                    item(key = "people") {
                        MediaRow(stringResource(R.string.search_people)) {
                            items(r.people, key = { it.personId }) { p ->
                                PersonCard(
                                    imageUrl = p.imageUrl?.let { app.api.absolute(it) },
                                    name = p.name,
                                    role = p.character?.takeIf { it.isNotBlank() } ?: roleLabel(p.role),
                                    onClick = { nav.person(p.personId) },
                                )
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}

/** The system's speech recognizer, or null when this device has none. */
private fun voiceIntent(context: Context): Intent? {
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PROMPT, context.getString(R.string.search_voice_prompt))
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    return intent.takeIf { it.resolveActivity(context.packageManager) != null }
}

@Composable
internal fun Note(text: String, error: Boolean = false) {
    Text(
        text,
        color = if (error) Tokens.Error else Tokens.TextMuted,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = LocalDimens.current.pageX, vertical = 16.dp),
    )
}

/** "Actor", "Director", "Writer" from the server, in the interface language. */
@Composable
internal fun roleLabel(role: String): String? = when (role) {
    "Actor" -> stringResource(R.string.role_actor)
    "Director" -> stringResource(R.string.role_director)
    "Writer" -> stringResource(R.string.role_writer)
    else -> role.ifBlank { null }
}
