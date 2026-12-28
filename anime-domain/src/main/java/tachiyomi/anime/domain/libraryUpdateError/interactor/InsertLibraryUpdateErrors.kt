package tachiyomi.anime.domain.libraryUpdateError.interactor

import logcat.LogPriority
import tachiyomi.anime.domain.libraryUpdateError.interactor.DeleteLibraryUpdateErrors.Result
import tachiyomi.anime.domain.libraryUpdateError.model.LibraryUpdateError
import tachiyomi.anime.domain.libraryUpdateError.repository.LibraryUpdateErrorRepository
import tachiyomi.core.common.util.lang.withNonCancellableContext
import tachiyomi.core.common.util.system.logcat

class InsertLibraryUpdateErrors(
    private val libraryUpdateErrorRepository: LibraryUpdateErrorRepository,
) {
    suspend fun upsert(libraryUpdateError: LibraryUpdateError) = withNonCancellableContext {
        try {
            libraryUpdateErrorRepository.upsert(libraryUpdateError)
            Result.Success
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            return@withNonCancellableContext Result.InternalError(e)
        }
    }

    suspend fun insert(libraryUpdateError: LibraryUpdateError) = withNonCancellableContext {
        try {
            libraryUpdateErrorRepository.insert(libraryUpdateError)
            Result.Success
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            return@withNonCancellableContext Result.InternalError(e)
        }
    }

    suspend fun insertAll(libraryUpdateErrors: List<LibraryUpdateError>) = withNonCancellableContext {
        try {
            libraryUpdateErrorRepository.insertAll(libraryUpdateErrors)
            Result.Success
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            return@withNonCancellableContext Result.InternalError(e)
        }
    }
}
