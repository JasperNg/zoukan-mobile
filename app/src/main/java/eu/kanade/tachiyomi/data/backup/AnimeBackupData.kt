package eu.kanade.tachiyomi.data.backup

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import tachiyomi.anime.data.AndroidAnimeDatabaseHandler
import tachiyomi.anime.data.AnimeDatabase
import tachiyomi.anime.data.AnimeDatabaseFactory
import tachiyomi.anime.data.AnimeDatabaseHandler
import tachiyomi.anime.data.manga.CustomMangaRepositoryImpl
import tachiyomi.anime.domain.manga.repository.CustomMangaRepository
import tachiyomi.anime.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import java.io.Closeable

/** Reuse the app's anime database when registered. Only close a driver opened here. */
internal class AnimeBackupData(private val context: Context) : Closeable {
    private var ownedDriver: SqlDriver? = null
    val database by lazy {
        Injekt.getInstanceOrNull<AnimeDatabase>(AnimeDatabase::class.java)
            ?: (
                Injekt.getInstanceOrNull<AnimeDatabaseHandler>(AnimeDatabaseHandler::class.java)
                    as? AndroidAnimeDatabaseHandler
                )?.db
            ?: AnimeDatabaseFactory.create(AnimeDatabaseFactory.createDriver(context).also { ownedDriver = it })
    }
    val edits by lazy {
        Injekt.getInstanceOrNull<CustomMangaRepository>(CustomMangaRepository::class.java)
            ?: CustomMangaRepositoryImpl(context.applicationContext)
    }

    override fun close() {
        ownedDriver?.close()
    }

    companion object {
        val sourceManager: SourceManager?
            get() = Injekt.getInstanceOrNull<SourceManager>(SourceManager::class.java)
    }
}
