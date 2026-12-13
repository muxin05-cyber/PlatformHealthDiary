package com.example.healthdiary.data.repository

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.example.healthdiary.core.security.AccountAccess
import com.example.healthdiary.core.security.CryptoManager
import com.example.healthdiary.core.session.AccountAlert
import com.example.healthdiary.core.session.AccountAlerts
import com.example.healthdiary.core.storage.AppDatabase
import com.example.healthdiary.core.storage.MediaStorage
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.data.remote.RemoteOutcome
import com.example.healthdiary.data.remote.api.ProfileApi
import com.example.healthdiary.data.remote.dto.MedicationDto
import com.example.healthdiary.data.remote.dto.ProfileDto
import com.example.healthdiary.data.remote.remoteOutcome
import com.example.healthdiary.data.sync.ProfileConflict
import com.example.healthdiary.data.sync.ProfileConflictDecision
import com.example.healthdiary.data.sync.ProfileSyncGateway
import com.example.healthdiary.feature.profile.domain.model.ProfileMedication
import com.example.healthdiary.feature.profile.domain.model.UserProfile
import com.example.healthdiary.core.util.AppDispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import java.io.File

/** Тег для сообщений о неожиданных ответах сервера при сохранении профиля. */
private const val TAG = "ProfileRepository"

/**
 * Результат попытки восстановить профиль с сервера.
 */
enum class ProfileRestoreResult {
    /** На сервере профиля ещё нет — отправим локальный. */
    NoServerData,

    /** Данные с сервера применены к локальной базе. */
    Restored,

    /** Локальные правки новее: они отправлены на сервер. */
    LocalWasNewer,

    /** Сервер недоступен — остаёмся на локальных данных. */
    Offline
}

/**
 * Исход отправки локальных правок профиля.
 *
 * Значения нужны, чтобы вызывающий код отличал успешную отправку
 * от победы серверной версии и от сетевой ошибки: в последнем случае
 * флаг PENDING остаётся до следующей попытки.
 */
enum class ProfilePushResult {

    /** Локальные данные успешно сохранены на сервере. */
    Sent,

    /**
     * Сервер менялся с другого устройства и оказался новее:
     * локальные правки заменены серверной версией, пользователь
     * получил предупреждение. PENDING снят.
     *
     * Так же заканчивается PUT, отвергнутый сервером с `412`
     * (гонка между GET и PUT): профиль перечитывается и применяется.
     */
    ServerWon,

    /** Сеть/сервер недоступны: профиль остался PENDING. */
    Offline,

    /** Локальной записи профиля нет — отправлять нечего. */
    NothingToPush
}

/**
 * Профиль и медицинские данные.
 *
 * Все текстовые поля шифруются перед записью. Фото профиля
 * хранится файлом в приватной папке, в БД лежит только путь.
 *
 * Синхронизация:
 *  • любое сохранение помечает профиль как PENDING;
 *  • перед отправкой клиент читает серверную версию (GET) и решает
 *    конфликт «кто новее» (`ProfileConflict`): если сервер менялся
 *    с другого устройства и его правка не старше локальной —
 *    применяется серверная версия, а пользователь видит
 *    предупреждение; иначе локальные данные уходят на сервер (PUT);
 *  • PUT несёт `If-Match` с версией из этого GET, а сервер хранит
 *    версию профиля и отвергает устаревшую запись (`412`): окно гонки
 *    между GET и PUT больше не теряет правку, проигравший перечитывает
 *    профиль и показывает предупреждение;
 *  • при входе на новом устройстве профиль скачивается (GET) —
 *    так данные возвращаются после переустановки приложения.
 */
class ProfileRepository(
    private val database: AppDatabase,
    private val crypto: CryptoManager,
    private val mediaStorage: MediaStorage,
    private val preferences: PreferencesStore,
    private val profileApi: ProfileApi,
    /** Предупреждения об аккаунте: конфликт профиля показывается на Главной. */
    private val alerts: AccountAlerts,
    /**
     * Аккаунт, открытый на устройстве. Профиль другого аккаунта не
     * читается и не перезаписывается: даже если экран передаст чужой
     * идентификатор, хранилище ответит отказом (см. [AccountAccess]).
     */
    private val currentAccountId: () -> String? = { preferences.accountId }
) : ProfileSyncGateway {

    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Сигнал «профиль изменился извне» — например, после загрузки
     * с сервера. Экраны подписываются и перечитывают данные.
     */
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    private fun notifyChanged() {
        _changes.tryEmit(Unit)
    }

    // ── Чтение ──────────────────────────────────────────────────────

    private fun owns(accountId: String): Boolean =
        AccountAccess.isOwner(accountId, currentAccountId())

    suspend fun load(accountId: String): UserProfile =
        withContext(AppDispatchers.io) {

            if (!owns(accountId)) return@withContext UserProfile()

            val db = database.readableDatabase

            val base = db.rawQuery(
                "SELECT first_name_encrypted, second_name_encrypted, " +
                        "age_encrypted, place_encrypted, allergies_encrypted, " +
                        "notes_encrypted, photo_path " +
                        "FROM ${AppDatabase.TABLE_PROFILE} WHERE account_id = ? LIMIT 1",
                arrayOf(accountId)
            ).use { cursor ->
                if (!cursor.moveToFirst()) {
                    null
                } else {
                    UserProfile(
                        firstName = crypto.decryptFor(accountId, cursor.getString(0)).orEmpty(),
                        secondName = crypto.decryptFor(accountId, cursor.getString(1)).orEmpty(),
                        age = crypto.decryptFor(accountId, cursor.getString(2)).orEmpty(),
                        placeOfInhabit = crypto.decryptFor(accountId, cursor.getString(3)).orEmpty(),
                        allergies = crypto.decryptFor(accountId, cursor.getString(4)).orEmpty(),
                        healthNotes = crypto.decryptFor(accountId, cursor.getString(5)).orEmpty(),
                        photoPath = cursor.getString(6)
                    )
                }
            } ?: UserProfile()

            base.copy(
                chronicDiseases = loadDiseases(db, accountId),
                medications = loadMedications(db, accountId)
            )
        }

    suspend fun loadAvatar(path: String?): Bitmap? =
        withContext(AppDispatchers.io) { mediaStorage.loadAvatar(path) }

    // ── Запись ──────────────────────────────────────────────────────

    suspend fun save(
        accountId: String,
        profile: UserProfile
    ) = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext

        val db = database.writableDatabase

        db.beginTransaction()

        try {
            val existing = readSyncMeta(accountId)

            db.insertWithOnConflict(
                AppDatabase.TABLE_PROFILE,
                null,
                profileValues(
                    accountId = accountId,
                    profile = profile,
                    photoPath = existing.photoPath,
                    syncState = AppDatabase.SYNC_PENDING,
                    serverUpdatedAt = existing.serverUpdatedAt
                ),
                SQLiteDatabase.CONFLICT_REPLACE
            )

            replaceDiseases(db, accountId, profile.chronicDiseases)
            replaceMedications(db, accountId, profile.medications)

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        notifyChanged()
    }

    suspend fun saveAvatar(
        accountId: String,
        source: Uri
    ): String? = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext null

        val previousPath = currentPhotoPath(accountId)

        val newPath = mediaStorage.saveAvatar(accountId, source)
            ?: return@withContext null

        updatePhotoPath(accountId, newPath)

        if (previousPath != null && previousPath != newPath) {
            mediaStorage.deleteAvatar(previousPath)
        }

        newPath
    }

    suspend fun removeAvatar(accountId: String) =
        withContext(AppDispatchers.io) {

            if (!owns(accountId)) return@withContext

            val previousPath = currentPhotoPath(accountId)

            updatePhotoPath(accountId, null)

            mediaStorage.deleteAvatar(previousPath)
        }

    // ── Состояние синхронизации ─────────────────────────────────────

    override suspend fun hasPendingChanges(accountId: String): Boolean =
        withContext(AppDispatchers.io) {

            if (!owns(accountId)) return@withContext false

            readSyncMeta(accountId).syncState == AppDatabase.SYNC_PENDING
        }

    /**
     * Отправка локальных правок с разрешением конфликта.
     *
     * 1. Читаем серверную версию (GET): без неё нельзя понять,
     *    не правили ли профиль с другого устройства. 404 — профиля
     *    на сервере ещё нет, отправляем локальный.
     * 2. Если сервер с прошлой синхронизации не менялся — отправляем
     *    локальные данные (PUT).
     * 3. Если сервер менялся: локальная правка строго новее — она
     *    уходит на сервер; иначе применяем серверную версию и
     *    поднимаем предупреждение — локальные правки не стираются
     *    молча.
     * 4. PUT несёт `If-Match` с версией из шага 1 (или без заголовка,
     *    если GET ответил 404). Ответ 412 значит, что за время между
     *    GET и PUT профиль сохранили с другого устройства: серверная
     *    версия побеждает, клиент перечитывает её и показывает
     *    предупреждение. Ответ 428 — ошибка конфигурации клиента,
     *    повторять PUT бессмысленно.
     *
     * При отсутствии сети или ошибке сервера PENDING остаётся,
     * и попытка повторится в следующей синхронизации.
     */
    override suspend fun pushToServer(accountId: String): ProfilePushResult =
        withContext(AppDispatchers.io) {

            if (!owns(accountId)) return@withContext ProfilePushResult.NothingToPush

            val meta = readSyncMeta(accountId)

            if (!meta.exists) return@withContext ProfilePushResult.NothingToPush

            val remote = when (
                val outcome = remoteOutcome { profileApi.getProfile(serverAccountId(accountId)) }
            ) {
                is RemoteOutcome.Ok -> outcome.value

                /*
                 * 404 — профиля на сервере ещё нет: конфликта нет,
                 * отправляем локальную версию.
                 */
                is RemoteOutcome.HttpError -> {
                    if (outcome.code != 404) {
                        logPushFailure(outcome)
                        return@withContext ProfilePushResult.Offline
                    }
                    null
                }

                RemoteOutcome.Network -> return@withContext ProfilePushResult.Offline

                is RemoteOutcome.Unexpected -> {
                    logPushFailure(outcome)
                    return@withContext ProfilePushResult.Offline
                }
            }

            val decision = if (remote == null) {
                ProfileConflictDecision.PUSH_LOCAL
            } else {
                ProfileConflict.resolve(
                    localUpdatedAt = meta.updatedAt,
                    serverUpdatedAt = remote.updatedAt,
                    lastKnownServerUpdatedAt = meta.serverUpdatedAt ?: 0L
                )
            }

            if (decision == ProfileConflictDecision.PULL_SERVER && remote != null) {

                /*
                 * Серверная версия новее или равна локальной.
                 * applyRemote снимает PENDING и сохраняет серверное
                 * время, а плашка на Главной объясняет, почему
                 * локальные правки исчезли.
                 */
                applyRemote(accountId, remote)
                alerts.raise(AccountAlert.PROFILE_UPDATED_ELSEWHERE)

                return@withContext ProfilePushResult.ServerWon
            }

            val profile = load(accountId)

            val dto = ProfileDto(
                accountId = serverAccountId(accountId),
                firstName = profile.firstName,
                secondName = profile.secondName,
                age = profile.age,
                placeOfInhabit = profile.placeOfInhabit,
                chronicDiseases = profile.chronicDiseases,
                allergies = profile.allergies,
                medications = profile.medications.map {
                    MedicationDto(
                        name = it.name,
                        dosage = it.dosage,
                        frequency = it.frequency
                    )
                },
                healthNotes = profile.healthNotes,
                /*
                 * Сервер различает «поле не пришло» и «очистить»: null —
                 * не менять, пустая строка — очистить (ProfileDto javadoc).
                 * Поэтому отсутствие локального файла отправляем как "",
                 * иначе удалённый аватар возвращался бы с сервера при pull.
                 * Если файл есть, но прочитать его не удалось, отправляем
                 * null — не стираем серверную копию из-за локального сбоя.
                 */
                photoBase64 = encodePhoto(profile.photoPath)
                    ?: if (profile.photoPath == null) "" else null,
                updatedAt = meta.updatedAt
            )

            val savedOutcome = remoteOutcome {
                /*
                 * Версия для If-Match — это updatedAt, который только что
                 * вернул GET: правка основана именно на этой ревизии.
                 * remote == null (GET 404) — профиля на сервере ещё нет,
                 * заголовок не отправляется (Retrofit опускает null).
                 */
                profileApi.putProfile(
                    serverAccountId(accountId),
                    dto,
                    remote?.updatedAt?.toString()
                )
            }

            val saved = when (savedOutcome) {

                is RemoteOutcome.Ok -> savedOutcome.value

                is RemoteOutcome.HttpError -> when (savedOutcome.code) {

                    /*
                     * 412: между нашим GET и PUT профиль успели сохранить
                     * с другого устройства. Сервер данные не перезаписал —
                     * побеждает его версия; локальные правки заменяются
                     * с предупреждением, как и в ветке PULL_SERVER выше.
                     */
                    412 -> return@withContext pullServerVersion(accountId)

                    /*
                     * 428: профиль на сервере есть, а версии в запросе нет.
                     * Это ошибка конфигурации клиента (старая версия
                     * приложения), а не конфликт данных: повторять PUT
                     * нет смысла — профиль остаётся PENDING до следующей
                     * синхронизации, после обновления приложения всё
                     * отправится. Цикла повторов здесь нет.
                     */
                    428 -> {
                        Log.e(
                            TAG,
                            "PUT api/profile: 428 Precondition Required — сервер требует If-Match, " +
                                    "версия не отправлена; профиль остаётся PENDING"
                        )
                        return@withContext ProfilePushResult.Offline
                    }

                    else -> {
                        logPushFailure(savedOutcome)
                        return@withContext ProfilePushResult.Offline
                    }
                }

                RemoteOutcome.Network -> return@withContext ProfilePushResult.Offline

                is RemoteOutcome.Unexpected -> {
                    logPushFailure(savedOutcome)
                    return@withContext ProfilePushResult.Offline
                }
            }

            /*
             * В server_updated_at пишем время из ОТВЕТА сервера,
             * а не локальное: иначе следующая проверка конфликта
             * сравнивала бы серверные часы с часами устройства.
             */
            markSynced(accountId, saved.updatedAt)

            // Конфликт исчерпан: предупреждение больше не актуально.
            alerts.dismiss(AccountAlert.PROFILE_UPDATED_ELSEWHERE)

            ProfilePushResult.Sent
        }

    /**
     * Восстановление профиля при входе.
     *
     * Если на устройстве есть неотправленные правки, сначала
     * выполняется та же конфликт-aware отправка, что и при обычной
     * синхронизации: победил сервер — его версия применена
     * (`Restored`), победили локальные — они ушли на сервер
     * (`LocalWasNewer`). Без правок скачанные данные просто заменяют
     * локальные, а `404` означает «на сервере профиля ещё нет».
     */
    suspend fun restoreFromServer(accountId: String): ProfileRestoreResult =
        withContext(AppDispatchers.io) {

            if (!owns(accountId)) return@withContext ProfileRestoreResult.Offline

            if (hasPendingChanges(accountId)) {
                return@withContext when (pushToServer(accountId)) {
                    ProfilePushResult.Sent -> ProfileRestoreResult.LocalWasNewer
                    ProfilePushResult.ServerWon -> ProfileRestoreResult.Restored
                    // Сеть/ошибка или локальная запись исчезла:
                    // профиль остаётся на устройстве нетронутым.
                    ProfilePushResult.Offline,
                    ProfilePushResult.NothingToPush -> ProfileRestoreResult.Offline
                }
            }

            val remote = when (
                val outcome = remoteOutcome { profileApi.getProfile(serverAccountId(accountId)) }
            ) {
                is RemoteOutcome.Ok -> outcome.value

                is RemoteOutcome.HttpError -> {
                    if (outcome.code == 404) {
                        return@withContext ProfileRestoreResult.NoServerData
                    }
                    return@withContext ProfileRestoreResult.Offline
                }

                RemoteOutcome.Network -> return@withContext ProfileRestoreResult.Offline

                is RemoteOutcome.Unexpected -> {
                    Log.w(TAG, "Восстановление профиля: чтение не удалось", outcome.error)
                    return@withContext ProfileRestoreResult.Offline
                }
            }

            applyRemote(accountId, remote)

            ProfileRestoreResult.Restored
        }

    // ── Внутреннее: сервер ──────────────────────────────────────────

    /**
     * Сервер отверг PUT как устаревший (`412 Precondition Failed`).
     *
     * Значит, между GET и PUT профиль сохранили с другого устройства:
     * серверная версия побеждает. Перечитываем профиль, применяем его
     * локально (`applyRemote` снимает PENDING и записывает новую
     * версию в `server_updated_at`) и поднимаем предупреждение — так
     * локальные правки не стираются молча. Если повторный GET не
     * удался, PENDING остаётся, и попытка повторится в следующей
     * синхронизации.
     */
    private suspend fun pullServerVersion(accountId: String): ProfilePushResult {

        val remote = when (
            val outcome = remoteOutcome { profileApi.getProfile(serverAccountId(accountId)) }
        ) {
            is RemoteOutcome.Ok -> outcome.value

            is RemoteOutcome.HttpError -> {
                Log.w(
                    TAG,
                    "412 при PUT, повторный GET ответил ${outcome.code}",
                    outcome.error
                )
                return ProfilePushResult.Offline
            }

            RemoteOutcome.Network -> {
                Log.w(TAG, "412 при PUT, повторный GET: сеть недоступна")
                return ProfilePushResult.Offline
            }

            is RemoteOutcome.Unexpected -> {
                Log.w(TAG, "412 при PUT, повторный GET не удался", outcome.error)
                return ProfilePushResult.Offline
            }
        }

        applyRemote(accountId, remote)
        alerts.raise(AccountAlert.PROFILE_UPDATED_ELSEWHERE)

        return ProfilePushResult.ServerWon
    }

    /**
     * Записывает неудачную попытку синхронизации профиля.
     *
     * Раньше ветки «любая другая ошибка» молча возвращали `Offline`:
     * пациент видел «нет связи» там, где на самом деле ломался разбор
     * ответа, и в журнале не оставалось ничего.
     */
    private fun logPushFailure(outcome: RemoteOutcome<*>) {

        when (outcome) {
            is RemoteOutcome.HttpError -> Log.w(
                TAG,
                "Синхронизация профиля: сервер ответил ${outcome.code}",
                outcome.error
            )

            is RemoteOutcome.Unexpected -> Log.w(
                TAG,
                "Синхронизация профиля: неожиданная ошибка",
                outcome.error
            )

            RemoteOutcome.Network -> Unit

            is RemoteOutcome.Ok -> Unit
        }
    }

    private fun applyRemote(accountId: String, remote: ProfileDto) {

        val db = database.writableDatabase

        val photoPath = if (!remote.photoBase64.isNullOrBlank()) {
            savePhotoFromBase64(accountId, remote.photoBase64)
                ?: currentPhotoPath(accountId)
        } else {
            currentPhotoPath(accountId)
        }

        db.beginTransaction()

        try {
            db.insertWithOnConflict(
                AppDatabase.TABLE_PROFILE,
                null,
                profileValues(
                    accountId = accountId,
                    profile = remote.toProfile(photoPath),
                    photoPath = photoPath,
                    syncState = AppDatabase.SYNC_SYNCED,
                    serverUpdatedAt = remote.updatedAt
                ),
                SQLiteDatabase.CONFLICT_REPLACE
            )

            replaceDiseases(db, accountId, remote.chronicDiseases)

            replaceMedications(
                db,
                accountId,
                remote.medications.map {
                    ProfileMedication(
                        name = it.name,
                        dosage = it.dosage,
                        frequency = it.frequency
                    )
                }
            )

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        // Данные пришли с сервера — сообщаем экранам, что пора
        // перечитать профиль (актуально после переустановки).
        notifyChanged()
    }

    private fun serverAccountId(accountId: String): String =
        preferences.serverAccountId ?: accountId

    private fun encodePhoto(path: String?): String? {

        if (path.isNullOrBlank()) return null

        val file = File(path)

        if (!file.exists() || file.length() == 0L) return null

        val raw = runCatching { file.readBytes() }.getOrNull() ?: return null

        // На диске фото зашифровано ключом аккаунта; наружу
        // (на сервер) уходит обычный JPEG. Файл от старой версии
        // (общий ключ или вовсе без шифрования) тоже читается.
        val plain = crypto.decryptBytesFor(accountIdFromPath(path), raw)
            ?: crypto.decryptBytes(raw)
            ?: raw

        return Base64.encodeToString(plain, Base64.NO_WRAP)
    }

    private fun accountIdFromPath(path: String): String =
        File(path).name.substringBeforeLast('.')

    private fun savePhotoFromBase64(
        accountId: String,
        base64: String
    ): String? {

        val bytes = runCatching {
            Base64.decode(base64, Base64.NO_WRAP)
        }.getOrNull() ?: return null

        val target = File(mediaStorage.avatarsDirectory(), "$accountId.jpg")

        val written = runCatching {
            // Скачанный аватар сразу шифруем ключом этого аккаунта.
            target.writeBytes(crypto.encryptBytesFor(accountId, bytes))
            true
        }.getOrDefault(false)

        return if (written) target.absolutePath else null
    }

    // ── Внутреннее: БД ──────────────────────────────────────────────

    private data class SyncMeta(
        val exists: Boolean,
        val syncState: String?,
        val updatedAt: Long,
        val serverUpdatedAt: Long?,
        val photoPath: String?
    )

    private fun readSyncMeta(accountId: String): SyncMeta =
        database.readableDatabase.rawQuery(
            "SELECT sync_state, updated_at, server_updated_at, photo_path " +
                    "FROM ${AppDatabase.TABLE_PROFILE} WHERE account_id = ? LIMIT 1",
            arrayOf(accountId)
        ).use { cursor ->
            if (!cursor.moveToFirst()) {
                SyncMeta(
                    exists = false,
                    syncState = null,
                    updatedAt = 0L,
                    serverUpdatedAt = null,
                    photoPath = null
                )
            } else {
                SyncMeta(
                    exists = true,
                    syncState = cursor.getString(0),
                    updatedAt = cursor.getLong(1),
                    serverUpdatedAt = if (cursor.isNull(2)) null else cursor.getLong(2),
                    photoPath = cursor.getString(3)
                )
            }
        }

    /**
     * Профиль совпадает с серверным.
     *
     * `serverUpdatedAt` — время изменения, которое вернул сервер
     * в ответ на PUT. Записывать сюда локальное время нельзя:
     * `ProfileConflict` сравнивает с ним серверную ревизию,
     * и часы устройства не должны попадать в это сравнение.
     */
    private fun markSynced(accountId: String, serverUpdatedAt: Long) {
        database.writableDatabase.execSQL(
            "UPDATE ${AppDatabase.TABLE_PROFILE} " +
                    "SET sync_state = ?, server_updated_at = ? WHERE account_id = ?",
            arrayOf<Any?>(AppDatabase.SYNC_SYNCED, serverUpdatedAt, accountId)
        )
    }

    private fun currentPhotoPath(accountId: String): String? =
        database.readableDatabase.rawQuery(
            "SELECT photo_path FROM ${AppDatabase.TABLE_PROFILE} " +
                    "WHERE account_id = ? LIMIT 1",
            arrayOf(accountId)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    /**
     * Путь к фото меняется при смене/удалении аватара — это тоже
     * изменение профиля, которое должно уехать на сервер.
     */
    private fun updatePhotoPath(accountId: String, path: String?) {

        val db = database.writableDatabase

        db.execSQL(
            "INSERT OR IGNORE INTO ${AppDatabase.TABLE_PROFILE} " +
                    "(account_id, updated_at, sync_state) VALUES (?, ?, ?)",
            arrayOf<Any?>(accountId, System.currentTimeMillis(), AppDatabase.SYNC_PENDING)
        )

        db.execSQL(
            "UPDATE ${AppDatabase.TABLE_PROFILE} " +
                    "SET photo_path = ?, updated_at = ?, sync_state = ? " +
                    "WHERE account_id = ?",
            arrayOf<Any?>(
                path,
                System.currentTimeMillis(),
                AppDatabase.SYNC_PENDING,
                accountId
            )
        )

        notifyChanged()
    }

    private fun profileValues(
        accountId: String,
        profile: UserProfile,
        photoPath: String?,
        syncState: String,
        serverUpdatedAt: Long?
    ) = ContentValues().apply {
        put("account_id", accountId)
        put("first_name_encrypted", crypto.encryptFor(accountId, profile.firstName.trim()))
        put("second_name_encrypted", crypto.encryptFor(accountId, profile.secondName.trim()))
        put("age_encrypted", crypto.encryptFor(accountId, profile.age.trim()))
        put("place_encrypted", crypto.encryptFor(accountId, profile.placeOfInhabit.trim()))
        put("allergies_encrypted", crypto.encryptFor(accountId, profile.allergies.trim()))
        put("notes_encrypted", crypto.encryptFor(accountId, profile.healthNotes.trim()))
        put("photo_path", photoPath)
        put("updated_at", System.currentTimeMillis())
        put("sync_state", syncState)
        put("server_updated_at", serverUpdatedAt)
    }

    private fun replaceDiseases(
        db: SQLiteDatabase,
        accountId: String,
        diseases: List<String>
    ) {
        db.delete(
            AppDatabase.TABLE_DISEASES,
            "account_id = ?",
            arrayOf(accountId)
        )

        diseases
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .forEach { disease ->
                db.insertOrThrow(
                    AppDatabase.TABLE_DISEASES,
                    null,
                    ContentValues().apply {
                        put("account_id", accountId)
                        put("disease_encrypted", crypto.encryptFor(accountId, disease))
                    }
                )
            }
    }

    private fun replaceMedications(
        db: SQLiteDatabase,
        accountId: String,
        medications: List<ProfileMedication>
    ) {
        db.delete(
            AppDatabase.TABLE_MEDICATIONS,
            "account_id = ?",
            arrayOf(accountId)
        )

        medications
            .filter { it.name.isNotBlank() }
            .forEach { medication ->
                db.insertOrThrow(
                    AppDatabase.TABLE_MEDICATIONS,
                    null,
                    ContentValues().apply {
                        put("account_id", accountId)
                        put(
                            "name_encrypted",
                            crypto.encryptFor(accountId, medication.name.trim())
                        )
                        put(
                            "dosage_encrypted",
                            crypto.encryptNullableFor(accountId, medication.dosage.trim())
                        )
                        put(
                            "frequency_encrypted",
                            crypto.encryptNullableFor(accountId, medication.frequency.trim())
                        )
                    }
                )
            }
    }

    private fun loadDiseases(
        db: SQLiteDatabase,
        accountId: String
    ): List<String> =
        db.rawQuery(
            "SELECT disease_encrypted FROM ${AppDatabase.TABLE_DISEASES} " +
                    "WHERE account_id = ? ORDER BY id",
            arrayOf(accountId)
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val disease = crypto.decryptFor(accountId, cursor.getString(0))

                    if (!disease.isNullOrBlank()) {
                        add(disease)
                    }
                }
            }
        }

    private fun loadMedications(
        db: SQLiteDatabase,
        accountId: String
    ): List<ProfileMedication> =
        db.rawQuery(
            "SELECT name_encrypted, dosage_encrypted, frequency_encrypted " +
                    "FROM ${AppDatabase.TABLE_MEDICATIONS} " +
                    "WHERE account_id = ? ORDER BY id",
            arrayOf(accountId)
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val name = crypto.decryptFor(accountId, cursor.getString(0)).orEmpty()

                    if (name.isBlank()) continue

                    add(
                        ProfileMedication(
                            name = name,
                            dosage = crypto.decryptFor(accountId, cursor.getString(1)).orEmpty(),
                            frequency = crypto.decryptFor(accountId, cursor.getString(2)).orEmpty()
                        )
                    )
                }
            }
        }
}

private fun ProfileDto.toProfile(photoPath: String?) = UserProfile(
    firstName = firstName,
    secondName = secondName,
    age = age,
    placeOfInhabit = placeOfInhabit,
    chronicDiseases = chronicDiseases,
    allergies = allergies,
    medications = medications.map {
        ProfileMedication(
            name = it.name,
            dosage = it.dosage,
            frequency = it.frequency
        )
    },
    healthNotes = healthNotes,
    photoPath = photoPath
)
