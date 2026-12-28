package tachiyomi.anime.domain.libraryUpdateError.repository

import kotlinx.coroutines.flow.Flow
import tachiyomi.anime.domain.libraryUpdateError.model.LibraryUpdateErrorWithRelations

interface LibraryUpdateErrorWithRelationsRepository {

    fun subscribeAll(): Flow<List<LibraryUpdateErrorWithRelations>>
}
