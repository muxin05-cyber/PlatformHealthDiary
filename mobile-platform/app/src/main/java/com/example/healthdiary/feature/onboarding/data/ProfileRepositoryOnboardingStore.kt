package com.example.healthdiary.feature.onboarding.data

import com.example.healthdiary.data.repository.ProfileRepository
import com.example.healthdiary.feature.onboarding.domain.OnboardingProfileStore
import com.example.healthdiary.feature.profile.domain.model.UserProfile

/**
 * Профиль для онбординга — тонкая обёртка над [ProfileRepository].
 *
 * Отдельный класс, а не наследование интерфейса самим репозиторием:
 * `data` не должен знать о `feature`, а проверка владельца аккаунта,
 * шифрование полей и пометка «изменён для синхронизации» остаются
 * ровно те же, что при сохранении из профиля.
 */
class ProfileRepositoryOnboardingStore(
    private val repository: ProfileRepository
) : OnboardingProfileStore {

    override suspend fun load(accountId: String): UserProfile =
        repository.load(accountId)

    override suspend fun save(accountId: String, profile: UserProfile) {
        repository.save(accountId, profile)
    }
}
