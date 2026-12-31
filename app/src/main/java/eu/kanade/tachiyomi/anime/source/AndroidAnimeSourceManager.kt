package eu.kanade.tachiyomi.anime.source

import eu.kanade.tachiyomi.anime.extension.AnimeExtensionManager
import eu.kanade.tachiyomi.anime.preferences.AnimeSourcePreferences
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.anime.domain.manga.interactor.GetMergedReferencesById
import tachiyomi.anime.domain.source.model.StubSource
import tachiyomi.anime.domain.source.repository.StubSourceRepository
import tachiyomi.core.common.util.system.logcat
import tachiyomi.source.local.entries.anime.LocalAnimeSource
import java.util.concurrent.ConcurrentHashMap

typealias AnimeSourceManager = tachiyomi.anime.domain.source.service.SourceManager

class AndroidAnimeSourceManager(
    local: LocalAnimeSource,
    private val extensions: AnimeExtensionManager,
    private val repository: StubSourceRepository,
    private val preferences: AnimeSourcePreferences,
    private val mergedReferences: GetMergedReferencesById,
    private val renameSource: (AnimeSource, AnimeSource) -> Unit,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : AnimeSourceManager {

    private val initialized = MutableStateFlow(false)
    override val isInitialized = initialized.asStateFlow()
    private val sources = MutableStateFlow<Map<Long, AnimeSource>>(mapOf(local.id to local))
    private val stubs = ConcurrentHashMap<Long, StubSource>()

    private val loaded = MutableStateFlow(false)
    val stubsLoaded = loaded.asStateFlow()

    override val catalogueSources = combine(sources, stubsLoaded) { current, _ ->
        current.values.filterIsInstance<AnimeCatalogueSource>()
    }

    init {
        scope.launch {
            try {
                repository.subscribeAll().first().forEach { stubs[it.id] = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
            }
            loaded.value = true
            extensions.isInitialized.first { it }
            extensions.installedExtensionsFlow.collect { installed ->
                val current = buildMap<Long, AnimeSource> {
                    put(local.id, local)
                    installed.forEach { extension ->
                        extension.sources.forEach { putIfAbsent(it.id, it) }
                    }
                }
                sources.value = current
                initialized.value = true
                for (source in current.values) {
                    if (source.id == local.id) continue
                    try {
                        remember(source)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logcat(LogPriority.ERROR, e) { "Could not save anime source ${source.id}" }
                    }
                }
            }
        }
    }

    private suspend fun remember(source: AnimeSource) {
        val previous = stubs[source.id]
        if (previous?.name == source.name && previous.lang == source.lang) return
        val stub = StubSource.from(source)
        repository.upsertStubSource(stub.id, stub.lang, stub.name)
        stubs[stub.id] = stub
        if (previous != null) renameSource(previous, stub)
    }

    override fun get(sourceKey: Long) = sources.value[sourceKey]

    // No blocking database calls from a composable. Saved names are restored before isInitialized.
    override fun getOrStub(sourceKey: Long): AnimeSource = get(sourceKey)
        ?: stubs[sourceKey]
        ?: extensions.getSourceData(sourceKey)
        ?: StubSource(sourceKey, "", "")

    override fun getStubSources() = stubs.values.filter { it.id !in sources.value }

    override fun getAll() = sources.value.values.toList()

    override fun getOnlineSources() = sources.value.values.filterIsInstance<AnimeHttpSource>()

    override fun getCatalogueSources() = sources.value.values.filterIsInstance<AnimeCatalogueSource>()

    override fun getVisibleOnlineSources() = getVisibleCatalogueSources().filterIsInstance<AnimeHttpSource>()

    override fun getVisibleCatalogueSources(): List<AnimeCatalogueSource> {
        val disabled = preferences.disabledAnimeSources().get()
        val languages = preferences.enabledLanguages().get()
        return getCatalogueSources().filter {
            it.id.toString() !in disabled && (it is LocalAnimeSource || it.lang in languages)
        }
    }

    override suspend fun getMergedSources(mangaId: Long) = mergedReferences.await(mangaId)
        .distinctBy { it.animeSourceId }
        .map { getOrStub(it.animeSourceId) }
}
