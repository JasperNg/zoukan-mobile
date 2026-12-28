package tachiyomi.anime.domain.custombuttons.interactor

import kotlinx.coroutines.flow.Flow
import tachiyomi.anime.domain.custombuttons.model.CustomButton
import tachiyomi.anime.domain.custombuttons.repository.CustomButtonRepository

class GetCustomButtons(
    private val customButtonRepository: CustomButtonRepository,
) {
    fun subscribeAll(): Flow<List<CustomButton>> {
        return customButtonRepository.subscribeAll()
    }

    suspend fun getAll(): List<CustomButton> {
        return customButtonRepository.getAll()
    }
}
