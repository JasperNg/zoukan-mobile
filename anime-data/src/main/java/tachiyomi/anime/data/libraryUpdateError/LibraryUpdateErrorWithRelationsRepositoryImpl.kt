package tachiyomi.anime.data.libraryUpdateError

import kotlinx.coroutines.flow.Flow
import tachiyomi.anime.data.AnimeDatabaseHandler
import tachiyomi.anime.domain.libraryUpdateError.model.LibraryUpdateErrorWithRelations
import tachiyomi.anime.domain.libraryUpdateError.repository.LibraryUpdateErrorWithRelationsRepository

class LibraryUpdateErrorWithRelationsRepositoryImpl(
    private val handler: AnimeDatabaseHandler,
) : LibraryUpdateErrorWithRelationsRepository {

    override fun subscribeAll(): Flow<List<LibraryUpdateErrorWithRelations>> {
        return handler.subscribeToList {
            libraryUpdateErrorViewQueries.errors(
                libraryUpdateErrorWithRelationsMapper,
            )
        }
    }
}
