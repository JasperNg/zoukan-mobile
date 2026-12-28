package tachiyomi.anime.data

import android.content.Context
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.cash.sqldelight.db.SqlDriver
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteConfiguration
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteConnectionFactory
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteDatabaseType
import com.eygraber.sqldelight.androidx.driver.AndroidxSqliteDriver
import com.eygraber.sqldelight.androidx.driver.FileProvider
import com.eygraber.sqldelight.androidx.driver.SqliteJournalMode

object AnimeDatabaseFactory {

    /** Keep a single driver for the anime database, separate from the manga database. */
    fun createDriver(context: Context, name: String = "tachiyomi.animedb"): SqlDriver = AndroidxSqliteDriver(
        connectionFactory = object : AndroidxSqliteConnectionFactory {
            override val driver: SQLiteDriver = BundledSQLiteDriver()

            override fun createConnection(name: String): SQLiteConnection {
                return driver.open(name).apply { execSQL("PRAGMA busy_timeout = 3000") }
            }
        },
        databaseType = AndroidxSqliteDatabaseType.FileProvider(context.applicationContext, name),
        schema = AnimeDatabase.Schema,
        configuration = AndroidxSqliteConfiguration(
            isForeignKeyConstraintsEnabled = true,
            journalMode = SqliteJournalMode.WAL,
        ),
    )

    fun create(driver: SqlDriver): AnimeDatabase = AnimeDatabase(
        driver = driver,
        animesAdapter = Animes.Adapter(
            genreAdapter = StringListColumnAdapter,
            update_strategyAdapter = UpdateStrategyColumnAdapter,
            fetch_typeAdapter = FetchTypeColumnAdapter,
        ),
        historyAdapter = History.Adapter(last_seenAdapter = DateColumnAdapter),
    )
}
