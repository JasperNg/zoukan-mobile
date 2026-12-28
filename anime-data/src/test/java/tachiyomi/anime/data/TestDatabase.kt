package tachiyomi.anime.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver

internal suspend fun withAnimeDatabase(block: suspend (AndroidAnimeDatabaseHandler) -> Unit) {
    JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
        driver.execute(null, "PRAGMA foreign_keys = ON", 0)
        AnimeDatabase.Schema.create(driver)
        block(AndroidAnimeDatabaseHandler(AnimeDatabaseFactory.create(driver), driver))
    }
}
