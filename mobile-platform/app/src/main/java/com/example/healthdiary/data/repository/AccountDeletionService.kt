package com.example.healthdiary.data.repository

import com.example.healthdiary.core.session.AccountAlerts
import com.example.healthdiary.core.session.SessionManager
import com.example.healthdiary.core.storage.AppDatabase
import com.example.healthdiary.core.storage.MediaStorage
import com.example.healthdiary.core.storage.PreferencesStore
import kotlinx.coroutines.CoroutineScope
import com.example.healthdiary.core.util.AppDispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Итог попытки удалить аккаунт.
 *
 * [Deleted] — локальные данные и сессия стёрты, серверный запрос стоит
 * в персистентной очереди (уйдёт при появлении сети).
 * [NoServerSession] — серверного токена нет: удалять локально нельзя,
 * иначе аккаунт на сервере остался бы навсегда, а следов не было бы.
 */
sealed interface AccountDeletionOutcome {

    data object Deleted : AccountDeletionOutcome

    data object NoServerSession : AccountDeletionOutcome
}

/**
 * Удаление аккаунта и всех связанных данных.
 *
 * Требование 152-ФЗ: пользователь должен иметь возможность
 * удалить свои данные. Удаляем и на устройстве (включая фото,
 * очередь отправки и историю Советчика), и на сервере.
 *
 * Серверная часть теперь гарантированная, а не best-effort:
 * запрос `{accountId, token, password}` (токен и пароль зашифрованы)
 * кладётся в персистентную очередь ДО того, как стирается сессия,
 * и повторяется при старте приложения, появлении сети и
 * в периодической синхронизации. Успех (204) или 404 («уже удалён»)
 * снимают запись; сеть и 5xx оставляют её на следующий раз;
 * 401/400 (сервер не принял пароль или токен) помечают запись
 * «требует внимания», очищают её от пароля и поднимают
 * предупреждение «удаление на сервере не подтверждено» — молча
 * данные на сервере не остаются.
 *
 * Основные таблицы профиля и опросов связаны с аккаунтом
 * через `ON DELETE CASCADE`, поэтому отдельного прохода по ним
 * не требуется — но таблицы без внешнего ключа чистим вручную.
 *
 * Без серверного токена удаление не выполняется вовсе: иначе локальные
 * данные были бы стёрты, а аккаунт на сервере остался навсегда
 * (см. [AccountDeletionOutcome.NoServerSession]).
 */
class AccountDeletionService(
    private val database: AppDatabase,
    private val mediaStorage: MediaStorage,
    private val preferences: PreferencesStore,
    private val sessionManager: SessionManager,
    /** Очередь серверных операций: удаление переживает перезапуск. */
    private val accountQueue: AccountQueueProcessor,
    private val alerts: AccountAlerts,
    /** Фоновая область: серверное удаление не должно держать диалог. */
    private val serverScope: CoroutineScope,
    private val isOnline: () -> Boolean = { true }
) {

    /**
     * @param password пароль аккаунта, подтверждённый пользователем
     *        в диалоге. Уходит на сервер вместе с запросом на удаление
     *        (с v173 сервер без него отвечает `400`), но хранится
     *        только в зашифрованной записи очереди и удаляется вместе
     *        с ней сразу после подтверждения.
     */
    suspend fun deleteAccount(
        accountId: String,
        password: String
    ): AccountDeletionOutcome =
        withContext(AppDispatchers.io) {

            /*
             * Токен забираем заранее: сейчас же стираем локальные
             * данные и сессию, а серверному запросу нужен авторизованный
             * заголовок — он сохраняется внутри зашифрованной записи
             * очереди.
             */
            val token = preferences.serverToken?.takeIf { it.isNotBlank() }

            /*
             * Без серверного токена удаление отправить нечем (MOB-02).
             * Раньше локальные данные в этом случае молча стирались,
             * а аккаунт на сервере оставался навсегда и без следа
             * в очереди. Теперь ничего не трогаем: пользователь должен
             * войти заново, чтобы удаление ушло на сервер.
             */
            if (token == null) {
                return@withContext AccountDeletionOutcome.NoServerSession
            }

            /*
             * Предупреждения о прежних операциях этого аккаунта больше
             * не актуальны: аккаунт удаляется. Очередь смены пароля тоже
             * снимаем — отправлять её уже некуда и незачем.
             */
            preferences.pendingPasswordChange = null
            alerts.clearAll()

            /*
             * Кэш статистики (v175) — медицинские данные: после удаления
             * аккаунта он не должен оставаться на устройстве даже в
             * зашифрованном виде. Строки локальной БД уходят каскадом
             * ниже, а снимок в prefs стирается здесь.
             */
            preferences.setStatisticsCacheJson(accountId, null)

            accountQueue.enqueueAccountDeletion(accountId, token, password)

            // 1. Локальные данные без FK-связей.
            val db = database.writableDatabase

            db.beginTransaction()

            try {
                db.delete(
                    AppDatabase.TABLE_OUTBOX,
                    "account_id = ?",
                    arrayOf(accountId)
                )
                db.delete(
                    AppDatabase.TABLE_ANSWER_DRAFTS,
                    "account_id = ?",
                    arrayOf(accountId)
                )
                db.delete(
                    AppDatabase.TABLE_CHAT,
                    "account_id = ?",
                    arrayOf(accountId)
                )

                /*
                 * v270: очередь «прохождение завершено». Внешнего ключа
                 * на аккаунт у таблицы нет (строка должна пережить
                 * чистку кэша опросов), поэтому удаляем явно: иначе
                 * после удаления аккаунта на устройстве остались бы
                 * строки с его идентификатором.
                 */
                db.delete(
                    AppDatabase.TABLE_SURVEY_COMPLETIONS,
                    "account_id = ?",
                    arrayOf(accountId)
                )

                // 2. Сам аккаунт — каскадом уходят профиль, болезни,
                //    препараты и кэш опросов.
                db.delete(
                    AppDatabase.TABLE_ACCOUNTS,
                    "id = ?",
                    arrayOf(accountId)
                )

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }

            // 3. Файл фото.
            mediaStorage.deleteAvatar(
                mediaStorage.avatarsDirectory()
                    .resolve("$accountId.jpg")
                    .absolutePath
            )

            // 4. Сессия и напоминания — экран возвращается к входу сразу.
            //    Серверную сессию здесь НЕ отзываем отдельным logout:
            //    её удалит сам запрос на удаление аккаунта, а «наперегонки»
            //    отправленный logout сделал бы его неавторизованным (401).
            sessionManager.signOut(revokeServerSession = false)

            // 5. Сервер — в фоне через персистентную очередь. Без сети
            //    запись останется и уйдёт позже: данные на сервере не
            //    останутся «навсегда» из-за одного пропавшего запроса.
            serverScope.launch {
                accountQueue.processAccountDeletion()
            }

            AccountDeletionOutcome.Deleted
        }
}
