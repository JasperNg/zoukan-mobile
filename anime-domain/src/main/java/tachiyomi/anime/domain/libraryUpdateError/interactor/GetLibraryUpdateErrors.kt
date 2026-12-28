package tachiyomi.anime.domain.libraryUpdateError.interactor

import kotlinx.coroutines.flow.Flow
import tachiyomi.anime.domain.libraryUpdateError.model.LibraryUpdateError
import tachiyomi.anime.domain.libraryUpdateError.repository.LibraryUpdateErrorRepository

class GetLibraryUpdateErrors(
    private val libraryUpdateErrorRepository: LibraryUpdateErrorRepository,
) {

    fun subscribe(): Flow<List<LibraryUpdateError>> {
        return libraryUpdateErrorRepository.getAllAsFlow()
    }

    suspend fun await(): List<LibraryUpdateError> {
        return libraryUpdateErrorRepository.getAll()
    }
}
