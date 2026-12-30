package eu.kanade.tachiyomi.anime.ui.detail

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import coil3.Image
import coil3.asDrawable
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.anime.components.AnimeCategoryDialog
import eu.kanade.presentation.anime.components.AnimeConfirmDialog
import eu.kanade.presentation.anime.detail.AnimeDetailContent
import eu.kanade.presentation.anime.detail.AnimeInfoDialog
import eu.kanade.presentation.anime.detail.AnimeMergeSettings
import eu.kanade.presentation.anime.detail.AnimeMigrationSheet
import eu.kanade.presentation.anime.detail.AnimeNotesDialog
import eu.kanade.presentation.anime.detail.AnimeSuggestionSection
import eu.kanade.presentation.anime.detail.AnimeTrackingSheet
import eu.kanade.presentation.anime.detail.DetailAction
import eu.kanade.presentation.anime.detail.EpisodeSettings
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.anime.ui.AnimeRoutes
import eu.kanade.tachiyomi.data.coil.getBestColor
import eu.kanade.tachiyomi.ui.setting.SettingsScreen
import eu.kanade.tachiyomi.ui.webview.WebViewScreen
import eu.kanade.tachiyomi.util.system.getBitmapOrNull
import eu.kanade.tachiyomi.util.system.toShareIntent
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

data class AnimeScreen(val animeId: Long, val fromSource: Boolean = false) : Screen() {
    @Composable
    override fun Content() {
        val model = rememberScreenModel { AnimeScreenModel(animeId) }
        val state by model.state.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val preferences = remember { Injekt.get<UiPreferences>() }
        val themeFromCover by preferences.themeCoverBased.collectAsState()
        val anime = state.details?.anime
        val palette = remember(anime?.coverLastModified, anime?.thumbnailUrl) { mutableStateOf<Color?>(null) }
        val scope = rememberCoroutineScope()
        val onCover: ((Image) -> Unit)? = if (themeFromCover) {
            { image ->
                scope.launch {
                    if (palette.value != null) return@launch
                    palette.value = withContext(Dispatchers.Default) {
                        val bitmap = image.asDrawable(context.resources).getBitmapOrNull()
                        bitmap?.let { Palette.from(it).generate().getBestColor() }?.let { Color(it) }
                    }
                }
            }
        } else {
            null
        }
        LifecycleResumeEffect(model) {
            model.invalidateDownloads()
            onPauseOrDispose { }
        }

        var dialog by rememberSaveable { mutableStateOf<DetailAction?>(null) }
        val dismiss = { dialog = null }
        val search: (String) -> Unit = { query ->
            AnimeRoutes.animeGlobalSearchScreen?.invoke(query)?.let { navigator.push(it) }
        }
        val open: (Long) -> Unit = { id ->
            if (id != animeId) navigator.push(AnimeScreen(id))
        }
        val url = state.details?.webUrl
        TachiyomiTheme(seedColor = palette.value.takeIf { themeFromCover }) {
            AnimeDetailContent(
                state = state,
                fromSource = fromSource,
                snackbarHost = rememberAnimeSnackbar(model),
                onBack = { navigator.pop() },
                onCover = onCover,
                onRefresh = { if (anime == null) model.load() else model.refresh() },
                onAction = { action ->
                    when (action) {
                        DetailAction.Favorite -> if (anime?.favorite == true) {
                            dialog = DetailAction.Favorite
                        } else {
                            val changes = model.defaultCategoryChanges()
                            if (changes == null) dialog = DetailAction.Categories else model.favorite(true, changes)
                        }
                        DetailAction.Web -> url?.let {
                            navigator.push(
                                WebViewScreen(
                                    url = it,
                                    initialTitle = anime?.title,
                                    sourceId = state.details?.data?.infoAnime?.source,
                                    isAnimeSource = true,
                                ),
                            )
                        }
                        DetailAction.Share -> {
                            try {
                                val intent = url?.toUri()?.toShareIntent(context, type = "text/plain")
                                    ?: Intent.createChooser(
                                        Intent(Intent.ACTION_SEND).setType("text/plain")
                                            .putExtra(Intent.EXTRA_TEXT, anime?.title),
                                        null,
                                    )
                                context.startActivity(intent)
                            } catch (error: Exception) {
                                context.toast(error.message)
                            }
                        }
                        else -> dialog = action
                    }
                },
                onOpen = open,
                onSearch = search,
                onPlay = { id -> model.play(animeId, id) },
                onToggleSeen = model::toggleSeen,
                onBatch = model::applySelection,
                onToggleBookmark = model::toggleBookmark,
                onToggleFiller = model::toggleFiller,
                onDownload = model::download,
                suggestions = {
                    val info = state.details?.data?.infoAnime
                    if (info != null && (state.canSuggest || state.tracks.isNotEmpty())) {
                        AnimeSuggestionSection(
                            anime = info,
                            tracks = state.tracks,
                            suggestions = rememberScreenModel { AnimeSuggestions() },
                            initiallyExpanded = preferences.expandRelatedMangas.get(),
                            onRelated = model::openSuggestion,
                            onGlobalSearch = search,
                        )
                    }
                },
            )
            state.details?.let { details ->
                val entry = details.anime
                when (dialog) {
                    DetailAction.Favorite -> AnimeConfirmDialog(
                        title = stringResource(MR.strings.remove_from_library),
                        text = entry.title,
                        tag = "anime.detail.remove",
                        onDismiss = dismiss,
                    ) {
                        dismiss()
                        model.favorite(false)
                    }
                    DetailAction.Categories -> AnimeCategoryDialog(
                        categories = state.categories,
                        memberships = listOf(state.memberships),
                        onDismiss = dismiss,
                        onEdit = AnimeRoutes.animeCategoryScreen?.let { route ->
                            {
                                dismiss()
                                navigator.push(route())
                            }
                        },
                        onConfirm = {
                            dismiss()
                            model.favorite(true, it)
                        },
                    )
                    DetailAction.Tracking -> AnimeTrackingSheet(
                        model = rememberScreenModel { AnimeTrackingScreenModel(animeId) },
                        anime = entry,
                        tracks = state.tracks,
                        lastSeen = details.data.episodes.filter { it.seen && it.isRecognizedNumber }
                            .maxOfOrNull { it.episodeNumber } ?: 0.0,
                        onSettings = {
                            dismiss()
                            navigator.push(SettingsScreen(SettingsScreen.Destination.Tracking))
                        },
                        onDismiss = dismiss,
                    )
                    DetailAction.Info -> AnimeInfoDialog(entry, dismiss) {
                        dismiss()
                        model.saveInfo(it)
                    }
                    DetailAction.Notes -> AnimeNotesDialog(entry, dismiss) {
                        dismiss()
                        model.saveNotes(it)
                    }
                    DetailAction.Merge -> AnimeMergeSettings(
                        data = details.data,
                        onDismiss = dismiss,
                        onOpen = {
                            dismiss()
                            open(it)
                        },
                        onSave = {
                            dismiss()
                            model.saveMergeSettings(it)
                        },
                    )
                    DetailAction.Migrate -> AnimeMigrationSheet(
                        model = rememberScreenModel { AnimeMigrationScreenModel(animeId) },
                        anime = entry,
                        onDismiss = dismiss,
                        onCompleted = {
                            dismiss()
                            navigator.replace(AnimeScreen(it))
                        },
                    )
                    DetailAction.Episodes -> EpisodeSettings(details, model, dismiss)
                    else -> Unit
                }
            }
        }
    }
}
