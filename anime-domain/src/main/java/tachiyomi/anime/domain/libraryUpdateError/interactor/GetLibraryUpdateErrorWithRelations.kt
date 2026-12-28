package tachiyomi.anime.domain.libraryUpdateError.interactor

import kotlinx.coroutines.flow.Flow
import tachiyomi.anime.domain.libraryUpdateError.model.LibraryUpdateErrorWithRelations
import tachiyomi.anime.domain.libraryUpdateError.repository.LibraryUpdateErrorWithRelationsRepository

class GetLibraryUpdateErrorWithRelations(
    private val libraryUpdateErrorWithRelationsRepository: LibraryUpdateErrorWithRelationsRepository,
) {

    fun subscribeAll(): Flow<List<LibraryUpdateErrorWithRelations>> {
        return libraryUpdateErrorWithRelationsRepository.subscribeAll()
    }
}
