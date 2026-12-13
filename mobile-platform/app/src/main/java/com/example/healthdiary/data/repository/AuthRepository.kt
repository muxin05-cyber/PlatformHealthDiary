package com.example.healthdiary.data.repository

import android.database.sqlite.SQLiteConstraintException
import android.util.Log
import com.example.healthdiary.core.security.CryptoManager
import com.example.healthdiary.core.security.Hashing
import com.example.healthdiary.core.security.PasswordHasher
import com.example.healthdiary.core.storage.AppDatabase
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.core.validation.AuthValidator
import com.example.healthdiary.data.remote.RemoteOutcome
import com.example.healthdiary.data.remote.api.AuthApi
import com.example.healthdiary.data.remote.dto.AuthResponseDto
import com.example.healthdiary.data.remote.dto.ConfirmPasswordRequestDto
import com.example.healthdiary.data.remote.dto.LoginRequestDto
import com.example.healthdiary.data.remote.dto.RegisterRequestDto
import com.example.healthdiary.data.remote.dto.RegisterResponseForm
import com.example.healthdiary.data.remote.dto.toForm
import com.example.healthdiary.data.remote.serverErrorText
import com.example.healthdiary.data.remote.remoteOutcome
import com.example.healthdiary.feature.auth.domain.AccountRoles
import com.example.healthdiary.feature.auth.domain.RegistrationDecision
import com.example.healthdiary.feature.auth.domain.RegistrationPolicy
import kotlinx.coroutines.CoroutineScope
import com.example.healthdiary.core.util.AppDispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.IOException
import java.util.UUID

/**
 * Аккаунт пользователя. Пароль в этой модели не хранится:
 * в БД лежит только PBKDF2-хеш.
 */
data class Account(
    val id: String,
    val email: String,
    val displayName: String,
    val createdAt: Long
)

sealed interface PasswordChangeResult {
    data object Success : PasswordChangeResult
    data object WrongCurrentPassword : PasswordChangeResult
    data class InvalidNewPassword(val message: String) : PasswordChangeResult
}

/**
 * Итог «выйти на всех устройствах».
 *
 * Отличается от обычного выхода тем, что операция **не** best-effort:
 * серверная сессия остальных устройств живёт до TTL, и молча
 * сообщить «готово», когда запрос не ушёл, нельзя. Поэтому у каждого
 * исхода своё сообщение, а локальный выход выполняется только там,
 * где серверная часть действительно завершена.
 *
 * Действие подтверждается паролем аккаунта: токен доказывает лишь,
 * что кто-то вошёл на этом устройстве, а пароль — что это владелец.
 */
sealed interface LogoutAllResult {

    /** Все серверные сессии аккаунта отозваны. */
    data object Success : LogoutAllResult

    /**
     * Нет сети: отозвать сессии нельзя — они остались бы живыми,
     * а пользователь считал бы, что вышел везде.
     */
    data object Offline : LogoutAllResult

    /**
     * Серверной сессии на этом устройстве нет (аккаунт создан офлайн
     * и ещё не уехал на сервер, либо токен уже стёрт выходом).
     * Отзывать нечего: локальный выход безопасен.
     */
    data object NoServerSession : LogoutAllResult

    /**
     * `401` без текста «Неверный пароль»: предъявленный токен сервер
     * уже не знает (истёк TTL или сессию отозвали с другого
     * устройства). Другие сессии могли остаться, но отозвать их этим
     * токеном нельзя — нужен новый вход.
     */
    data object SessionExpired : LogoutAllResult

    /**
     * Сервер не принял пароль (`401` «Неверный пароль» или `400`
     * «Введите пароль»). Ничего не отозвано, пользователь остаётся
     * в аккаунте и может ввести пароль снова — текст сервера
     * показывается прямо в диалоге.
     */
    data class PasswordRejected(val message: String) : LogoutAllResult

    /** Прочие ответы сервера (5xx, 403): остаёмся в аккаунте. */
    data class Failed(val message: String) : LogoutAllResult
}

sealed interface AuthResult {

    /**
     * @param fromServer true, если сервер подтвердил вход: тогда
     *        приложение попробует восстановить профиль из БД.
     * @param roles роли аккаунта с сервера (пустые, если сервер их не
     *        прислал). На вход не влияют: специалист входит тем же
     *        логином и получает пациентский интерфейс — см.
     *        [com.example.healthdiary.feature.auth.domain.SignInPolicy].
     */
    data class Success(
        val account: Account,
        val fromServer: Boolean = false,
        val roles: AccountRoles = AccountRoles()
    ) : AuthResult

    data object EmailAlreadyUsed : AuthResult

    data class InvalidInput(val message: String) : AuthResult

    data class Failure(val message: String) : AuthResult
}

/**
 * Итог регистрации.
 *
 * Отдельный тип, а не [AuthResult]: у регистрации есть собственный
 * отказ — «нет связи с сервером» ([RequiresNetwork]), которого у входа
 * быть не может (вход в уже сохранённый аккаунт работает и офлайн).
 * Пока тип был общим, офлайн-регистрация создавала локальный аккаунт
 * вслепую, не зная, что на сервере этот логин уже занят.
 */
sealed interface RegisterResult {

    /**
     * Сервер принял регистрацию и просит войти: вернул `{"message":…}`
     * (новый адрес или уже занятый — различие сервер намеренно не
     * раскрывает). Аккаунт на устройстве НЕ создаётся, автовхода нет:
     * пользователь вводит учётные данные на экране входа, и только там
     * появляется сессия.
     */
    data class AwaitLogin(val message: String) : RegisterResult

    /**
     * Почта уже есть на этом устройстве — локальная проверка
     * `findByEmail`, а не ответ сервера (`409` больше не отдаётся).
     * Второй аккаунт на тот же адрес внутри приложения бессмыслен.
     */
    data object EmailAlreadyUsed : RegisterResult

    data class InvalidInput(val message: String) : RegisterResult

    /**
     * Регистрация без живой связи с сервером запрещена: аккаунт
     * не создан ни на сервере, ни на устройстве, пароль и его хеш
     * никуда не записаны. Пользователь может повторить попытку,
     * когда появится сеть.
     */
    data object RequiresNetwork : RegisterResult
}

/**
 * Аккаунты: локальные + серверные.
 *
 * Модель двухуровневая:
 *  • локальный аккаунт — чтобы приложение работало без сети;
 *  • серверный аккаунт — чтобы данные можно было восстановить
 *    после переустановки приложения или на другом телефоне.
 *
 * Регистрация отправляет на сервер уже готовый UUID, поэтому
 * локальный и серверный идентификаторы совпадают. Если сервер
 * всё же вернул свой идентификатор, он запоминается отдельно.
 *
 * Сетевые вызовы — best effort везде, кроме регистрации: вход в уже
 * сохранённый аккаунт работает без сети, а создание нового аккаунта
 * без сервера запрещено (см. [register] и [RegistrationPolicy]).
 */
class AuthRepository(
    private val database: AppDatabase,
    private val crypto: CryptoManager,
    private val preferences: PreferencesStore,
    private val authApi: AuthApi,
    /** Персистентная очередь смены пароля (см. AccountQueueProcessor). */
    private val accountQueue: AccountQueueProcessor,
    /**
     * Область уровня приложения: фоновые отправки (смена пароля)
     * не заставляют пользователя ждать таймаута сети.
     */
    private val serverScope: CoroutineScope,
    private val isOnline: () -> Boolean = { true },
    /**
     * Колбэк «создан новый локальный аккаунт»: защита устройства
     * сбрасывается через репозиторий настроек, чтобы её закэшированное
     * состояние обновилось сразу, а не после перезапуска.
     */
    private val onAccountCreated: () -> Unit = {}
) {

    // ── Регистрация ─────────────────────────────────────────────────

    /**
     * Создание нового аккаунта.
     *
     * Запрос уходит на сервер с готовым клиентским UUID. Успешный ответ
     * (`{"message":…}`) НЕ создаёт локальную сессию и НЕ пишет аккаунт
     * на устройство: сервер просит войти, поэтому возвращается
     * [RegisterResult.AwaitLogin] с текстом сервера, а экран регистрации
     * переводит пользователя на вход. Локальный аккаунт и серверная
     * сессия появляются уже в [signIn].
     *
     * Аккаунт создаётся **только** вместе с сервером: без сети и при
     * недоступном сервере возвращается [RegisterResult.RequiresNetwork],
     * и на устройстве не остаётся ни аккаунта, ни пароля.
     */
    suspend fun register(
        email: String,
        password: String,
        displayName: String
    ): RegisterResult = withContext(AppDispatchers.io) {

        val normalizedEmail = AuthValidator.normalizeEmail(email)

        AuthValidator.emailError(normalizedEmail)?.let {
            return@withContext RegisterResult.InvalidInput(it)
        }

        AuthValidator.nameError(displayName)?.let {
            return@withContext RegisterResult.InvalidInput(it)
        }

        AuthValidator.passwordError(password)?.let {
            return@withContext RegisterResult.InvalidInput(it)
        }

        /*
         * Офлайн-регистрации больше нет: без сети отказ сразу, до любых
         * записей в БД. Поля формы при этом не теряются — повтор после
         * появления сети работает как первая попытка.
         */
        if (RegistrationPolicy.decide(isOnline = isOnline()) ==
            RegistrationDecision.RequiresNetwork) {

            return@withContext RegisterResult.RequiresNetwork
        }

        /*
         * Почта уже есть на этом устройстве — на сервер идти незачем:
         * второй аккаунт на тот же адрес внутри приложения бессмыслен.
         * Это честная локальная проверка, а не перебор по серверу
         * (сервер `409` больше не отдаёт и занятость не раскрывает).
         */
        if (findByEmail(normalizedEmail) != null) {
            return@withContext RegisterResult.EmailAlreadyUsed
        }

        val normalizedName = displayName.trim()
        val clientAccountId = UUID.randomUUID().toString()

        when (
            val outcome = tryRegisterOnServer(
                accountId = clientAccountId,
                email = normalizedEmail,
                password = password,
                displayName = normalizedName
            )
        ) {

            is RegisterOutcome.AwaitLogin ->
                RegisterResult.AwaitLogin(outcome.message)

            /*
             * Resume-ответ на свежий UUID недостижим: сервер возвращает
             * полный ответ с токеном только для уже известного ему id.
             * Но даже если бы вернул — автовхода после регистрации нет.
             */
            is RegisterOutcome.Resume ->
                RegisterResult.AwaitLogin(REGISTER_AWAIT_LOGIN_MESSAGE)

            /*
             * Сервер не ответил (нет сети, обрыв, 5xx). Аккаунт не создан
             * ни на сервере, ни на устройстве: отказ, повторяемый после
             * появления связи.
             */
            RegisterOutcome.Failed -> RegisterResult.RequiresNetwork
        }
    }

    // ── Вход ────────────────────────────────────────────────────────

    /**
     * Вход по почте и паролю — тем же, что и на сайте.
     *
     * Роли аккаунта вход не ограничивают: специалист (`clinician`,
     * `survey_architect`) приходит сюда со своими рабочими учётными данными,
     * сервер выдаёт обычную сессию, а приложение показывает ему пациентский
     * интерфейс — проходить опросы он может как пациент сам у себя. Роли из
     * ответа сервера попадают в [AuthResult.Success.roles] только для
     * сведения (см. `SignInPolicy`). Отказов «этот аккаунт для специалиста»
     * здесь нет и быть не должно.
     */
    suspend fun signIn(
        email: String,
        password: String
    ): AuthResult = withContext(AppDispatchers.io) {

        val normalizedEmail = AuthValidator.normalizeEmail(email)

        if (normalizedEmail.isEmpty() || password.isEmpty()) {
            return@withContext AuthResult.InvalidInput("Введите почту и пароль")
        }

        val localAccount = findByEmail(normalizedEmail)

        // Локальный аккаунт есть — пароль обязан совпасть с ним.
        if (localAccount != null) {

            val localHash = readPasswordHash(localAccount.id)

            val localMatches = localHash != null && verifyHash(password, localHash)

            if (!localMatches) {
                return@withContext AuthResult.InvalidInput("Неверная почта или пароль")
            }
        }

        // Пытаемся подтвердить вход на сервере и получить токен.
        // Без сети не тратим время на таймаут — входим локально.
        val server = if (!isOnline()) {
            ServerOutcome.Offline
        } else {
            loginOnServer(normalizedEmail, password)
        }

        when (server) {

            is ServerOutcome.Ok -> {
                rememberServerSession(server.response)
                val account = resolveAccountAfterServerLogin(
                    response = server.response,
                    password = password,
                    localAccount = localAccount
                ) ?: return@withContext AuthResult.Failure(
                    "Не удалось подготовить аккаунт"
                )

                touchLastLogin(account.id)

                return@withContext AuthResult.Success(
                    account = account,
                    fromServer = true,
                    roles = AccountRoles.parse(server.response.roles)
                )
            }

            is ServerOutcome.Rejected -> {

                /*
                 * Сервер не подтвердил вход. Причин ровно две:
                 *  • такого аккаунта у него нет (401 на неизвестную
                 *    почту, 404 на старом сервере) — типично для
                 *    регистрации, выполненной офлайн;
                 *  • аккаунт есть, но пароль другой.
                 *
                 * Различить их, не обратившись к серверу, нельзя,
                 * поэтому при локальном аккаунте пробуем зарегистрировать
                 * его заново с тем же id: полный ответ с токеном (resume)
                 * — аккаунт восстановлен; `{"message":…}` — почта занята
                 * другим id, и молча пускать по локальному паролю нельзя.
                 */
                val localRegistrationConfirmed = localAccount != null &&
                        localAccount.id == preferences.knownServerAccountId

                if (localAccount != null && !localRegistrationConfirmed) {

                    when (
                        val outcome = tryRegisterOnServer(
                            accountId = localAccount.id,
                            email = normalizedEmail,
                            password = password,
                            displayName = localAccount.displayName
                        )
                    ) {
                        is RegisterOutcome.Resume -> {

                            rememberServerSession(outcome.response)

                            val account = resolveAccountAfterServerLogin(
                                response = outcome.response,
                                password = password,
                                localAccount = localAccount
                            ) ?: return@withContext AuthResult.Failure(
                                "Не удалось подготовить аккаунт"
                            )

                            touchLastLogin(account.id)

                            return@withContext AuthResult.Success(
                                account = account,
                                fromServer = true,
                                roles = AccountRoles.parse(outcome.response.roles)
                            )
                        }

                        is RegisterOutcome.AwaitLogin -> return@withContext AuthResult.InvalidInput(
                            "Этот адрес уже зарегистрирован на сервере " +
                                    "с другим паролем. Войдите с паролем, " +
                                    "который действует на сервере, или " +
                                    "обратитесь в поддержку"
                        )

                        RegisterOutcome.Failed -> {
                            /*
                             * Сервер не ответил (5xx, обрыв). Это не
                             * повод запирать пользователя: локальный
                             * пароль уже проверен, данные на устройстве
                             * на месте, а отправка повторится позже.
                             */
                            touchLastLogin(localAccount.id)

                            return@withContext AuthResult.Success(
                                account = localAccount
                            )
                        }
                    }
                }

                if (server.code == 404) {

                    /*
                     * Запасной путь для старого сервера, который отвечал
                     * 404 на неизвестную почту: регистрируем аккаунт
                     * заново с тем же UUID (см. выше — та же логика,
                     * но без локального аккаунта).
                     */
                    val accountId = localAccount?.id ?: UUID.randomUUID().toString()

                    val registered = tryRegisterOnServer(
                        accountId = accountId,
                        email = normalizedEmail,
                        password = password,
                        displayName = localAccount?.displayName
                            ?: normalizedEmail.substringBefore('@')
                    )

                    if (registered is RegisterOutcome.Resume) {

                        rememberServerSession(registered.response)

                        val account = resolveAccountAfterServerLogin(
                            response = registered.response,
                            password = password,
                            localAccount = localAccount
                        )

                        if (account != null) {
                            touchLastLogin(account.id)

                            return@withContext AuthResult.Success(
                                account = account,
                                fromServer = true,
                                roles = AccountRoles.parse(registered.response.roles)
                            )
                        }
                    }
                }

                /*
                 * 401 — сервер явно отверг пароль (например, его
                 * сменили на другом устройстве). Молча пускать
                 * по локальному паролю нельзя: это скрывает
                 * расхождение и позволяет обойти смену пароля.
                 */
                if (server.code == 401) {
                    return@withContext AuthResult.InvalidInput(
                        "Неверная почта или пароль. Если пароль " +
                                "меняли на другом устройстве, войдите с новым"
                    )
                }

                if (localAccount == null) {
                    return@withContext AuthResult.InvalidInput(
                        "Неверная почта или пароль"
                    )
                }

                // Локальный аккаунт есть, но сервер не подтвердил
                // и не дал создать аккаунт: пускаем локально.
                // Данные не потеряются, отправка повторится позже.
                touchLastLogin(localAccount.id)

                return@withContext AuthResult.Success(account = localAccount)
            }

            ServerOutcome.Offline -> {
                if (localAccount == null) {
                    return@withContext AuthResult.Failure(
                        "Нет интернета. Первый вход на этом устройстве " +
                                "нужен с сетью, чтобы восстановить данные"
                    )
                }
            }
        }

        // Офлайн-путь: локальная проверка уже пройдена выше.
        val account = localAccount
            ?: return@withContext AuthResult.InvalidInput("Неверная почта или пароль")

        touchLastLogin(account.id)

        AuthResult.Success(account = account)
    }

    // ── Чтение ──────────────────────────────────────────────────────

    fun readAccount(accountId: String): Account? {
        database.readableDatabase.rawQuery(
            "SELECT id, email_encrypted, display_name_encrypted, created_at " +
                    "FROM ${AppDatabase.TABLE_ACCOUNTS} WHERE id = ? LIMIT 1",
            arrayOf(accountId)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null

            return Account(
                id = cursor.getString(0),
                email = crypto.decrypt(cursor.getString(1)).orEmpty(),
                displayName = crypto.decrypt(cursor.getString(2)).orEmpty(),
                createdAt = cursor.getLong(3)
            )
        }
    }

    suspend fun readAccountAsync(accountId: String): Account? =
        withContext(AppDispatchers.io) { readAccount(accountId) }

    /**
     * Проверка пароля текущего аккаунта — нужна для блокировки
     * приложения и для смены защищённых настроек.
     */
    suspend fun verifyPassword(
        accountId: String,
        password: String
    ): Boolean = withContext(AppDispatchers.io) {

        val passwordHash = readPasswordHash(accountId) ?: return@withContext false

        verifyHash(password, passwordHash)
    }

    /**
     * PBKDF2 на 120 000 итераций — работа процессора, а не ввода-вывода.
     *
     * Раньше она выполнялась прямо в блоке [AppDispatchers.io]: вход и
     * смена пароля занимали поток пула ввода-вывода на сотни
     * миллисекунд, пока считался хеш. На [AppDispatchers.default]
     * потоков столько же, сколько ядер, и они для этого и предназначены.
     */
    private suspend fun verifyHash(password: String, stored: String): Boolean =
        withContext(AppDispatchers.default) {
            PasswordHasher.verify(password.toCharArray(), stored)
        }

    /** Хеширование нового пароля — тоже на процессорных диспетчерах. */
    private suspend fun hashPassword(password: String): String =
        withContext(AppDispatchers.default) {
            PasswordHasher.hash(password.toCharArray())
        }

    /**
     * Смена пароля.
     *
     * Текущий пароль обязателен: иначе смену можно было бы сделать
     * по оставленному без присмотра разблокированному телефону.
     * Локальный хеш обновляется сразу, серверу запрос уходит
     * дополнительно и не блокирует смену при отсутствии сети —
     * при следующем входе пароль всё равно потребуется.
     */
    suspend fun changePassword(
        accountId: String,
        currentPassword: String,
        newPassword: String
    ): PasswordChangeResult = withContext(AppDispatchers.io) {

        AuthValidator.passwordError(newPassword)?.let {
            return@withContext PasswordChangeResult.InvalidNewPassword(it)
        }

        if (!verifyPassword(accountId, currentPassword)) {
            return@withContext PasswordChangeResult.WrongCurrentPassword
        }

        if (currentPassword == newPassword) {
            return@withContext PasswordChangeResult.InvalidNewPassword(
                "Новый пароль совпадает с текущим"
            )
        }

        val newPasswordHash = hashPassword(newPassword)

        val values = android.content.ContentValues().apply {
            put("password_hash", newPasswordHash)
        }

        database.writableDatabase.update(
            AppDatabase.TABLE_ACCOUNTS,
            values,
            "id = ?",
            arrayOf(accountId)
        )

        // Серверная часть — персистентная очередь: пароль уже обновлён
        // локально, запись {accountId, текущий, новый} лежит в prefs
        // зашифрованной. Попытка отправки — сразу и в фоне; если сети нет
        // или сервер ответил 5xx, запись останется и уйдёт при старте
        // приложения, появлении сети или в периодической синхронизации.
        accountQueue.enqueuePasswordChange(accountId, currentPassword, newPassword)

        serverScope.launch {
            accountQueue.processPasswordChange()
        }

        PasswordChangeResult.Success
    }

    fun hasAccounts(): Boolean =
        database.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM ${AppDatabase.TABLE_ACCOUNTS}",
            null
        ).use { cursor ->
            cursor.moveToFirst() && cursor.getInt(0) > 0
        }

    // ── Выход на всех устройствах ───────────────────────────────────

    /**
     * Отзыв всех серверных сессий аккаунта.
     *
     * В отличие от [SessionManager.signOut] запрос не уходит «в фон
     * и без результата»: пользователь нажал «Выйти на всех устройствах»
     * именно потому, что не уверен в одном из них (потерянный телефон,
     * чужой вход), и ему нужно знать, отозваны ли сессии. В очереди
     * операция не хранится: отложенный на сутки отзыв бессмысленен —
     * к этому времени токен могли использовать.
     *
     * Пароль аккаунта обязателен: без него сервер отвечает `400`,
     * с неверным — `401`, и тогда не отозвано ничего. Пароль живёт
     * только внутри этого вызова: в настройки, очередь и логи он
     * не попадает.
     *
     * Локальную сессию метод не трогает: это делает вызывающий
     * (см. `SettingsViewModel`), и только при успехе.
     *
     * @param password пароль аккаунта, введённый в диалоге
     * @param token серверный Bearer-токен; по умолчанию — текущий из
     *        настроек (к моменту вызова локальная сессия ещё цела)
     */
    suspend fun logoutAll(
        password: String,
        token: String? = preferences.serverToken?.takeIf { it.isNotBlank() }
    ): LogoutAllResult = withContext(AppDispatchers.io) {

        if (token == null) {
            return@withContext LogoutAllResult.NoServerSession
        }

        // Без сети запрос всё равно не уйдёт: не тратим таймаут
        // и сразу говорим правду — сессии остались.
        if (!isOnline()) {
            return@withContext LogoutAllResult.Offline
        }

        try {
            authApi.logoutAll(
                authorization = "Bearer $token",
                request = ConfirmPasswordRequestDto(password = password)
            )
            LogoutAllResult.Success
        } catch (error: HttpException) {

            /*
             * Один код — две причины. `400` и `401` с текстом «Неверный
             * пароль» означают, что пароль не принят: сессии целы,
             * пользователь может исправить ввод. `401` без такого
             * текста — сервер не знает сам токен (сессия истекла).
             */
            val serverText = error.serverErrorText()

            when {
                error.code() == 400 -> LogoutAllResult.PasswordRejected(
                    serverText ?: WRONG_PASSWORD_TEXT
                )

                error.code() == 401 && serverText == WRONG_PASSWORD_TEXT ->
                    LogoutAllResult.PasswordRejected(WRONG_PASSWORD_TEXT)

                error.code() == 401 -> LogoutAllResult.SessionExpired

                else -> LogoutAllResult.Failed(
                    "Сервер не отозвал сессии (HTTP ${error.code()}). " +
                            "Проверьте связь и повторите"
                )
            }
        } catch (_: IOException) {
            LogoutAllResult.Offline
        } catch (_: Exception) {
            LogoutAllResult.Failed(
                "Не удалось связаться с сервером. Проверьте связь и повторите"
            )
        }
    }

    // ── Внутреннее: локальная БД ────────────────────────────────────

    private fun insertLocalAccount(
        accountId: String,
        email: String,
        password: String,
        displayName: String
    ): Boolean {

        val now = System.currentTimeMillis()

        val values = android.content.ContentValues().apply {
            put("id", accountId)
            put("email_hash", crypto.keyedEmailHash(email))
            put("email_encrypted", crypto.encrypt(email))
            put("display_name_encrypted", crypto.encrypt(displayName))
            put("password_hash", PasswordHasher.hash(password.toCharArray()))
            put("created_at", now)
            put("last_login_at", now)
        }

        return try {
            database.writableDatabase.insertOrThrow(
                AppDatabase.TABLE_ACCOUNTS,
                null,
                values
            )
            true
        } catch (_: SQLiteConstraintException) {
            false
        }
    }

    private fun readPasswordHash(accountId: String): String? =
        database.readableDatabase.rawQuery(
            "SELECT password_hash FROM ${AppDatabase.TABLE_ACCOUNTS} " +
                    "WHERE id = ? LIMIT 1",
            arrayOf(accountId)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    private fun touchLastLogin(accountId: String) {
        database.writableDatabase.execSQL(
            "UPDATE ${AppDatabase.TABLE_ACCOUNTS} SET last_login_at = ? WHERE id = ?",
            arrayOf<Any>(System.currentTimeMillis(), accountId)
        )
    }

    /**
     * Поиск по нормализованному email.
     *
     * Хеш ключевой (HMAC с ключом Keystore). У старых аккаунтов
     * в базе лежит бессылочный SHA-256 — его находим как запасной
     * вариант и при успешном поиске сразу переводим на ключевой хеш.
     */
    private fun findByEmail(normalizedEmail: String): Account? {

        val keyed = crypto.keyedEmailHash(normalizedEmail)

        lookupAccount(keyed)?.let { return it }

        val legacy = Hashing.sha256Hex(normalizedEmail)

        val legacyAccount = lookupAccount(legacy) ?: return null

        database.writableDatabase.execSQL(
            "UPDATE ${AppDatabase.TABLE_ACCOUNTS} SET email_hash = ? WHERE id = ?",
            arrayOf<Any>(keyed, legacyAccount.id)
        )

        return legacyAccount
    }

    private fun lookupAccount(emailHash: String): Account? {
        database.readableDatabase.rawQuery(
            "SELECT id, email_encrypted, display_name_encrypted, created_at " +
                    "FROM ${AppDatabase.TABLE_ACCOUNTS} WHERE email_hash = ? LIMIT 1",
            arrayOf(emailHash)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null

            return Account(
                id = cursor.getString(0),
                email = crypto.decrypt(cursor.getString(1)).orEmpty(),
                displayName = crypto.decrypt(cursor.getString(2)).orEmpty(),
                createdAt = cursor.getLong(3)
            )
        }
    }

    // ── Внутреннее: сервер ──────────────────────────────────────────

    private suspend fun loginOnServer(
        email: String,
        password: String
    ): ServerOutcome = when (
        val outcome = remoteOutcome {
            authApi.login(LoginRequestDto(email = email, password = password))
        }
    ) {
        is RemoteOutcome.Ok -> ServerOutcome.Ok(outcome.value)

        is RemoteOutcome.HttpError -> {
            if (outcome.code == 401 || outcome.code == 404) {
                ServerOutcome.Rejected(outcome.code)
            } else {
                Log.w(TAG, "Вход: сервер ответил ${outcome.code}", outcome.error)
                ServerOutcome.Offline
            }
        }

        RemoteOutcome.Network -> ServerOutcome.Offline

        is RemoteOutcome.Unexpected -> {
            Log.w(TAG, "Вход: неожиданная ошибка", outcome.error)
            ServerOutcome.Offline
        }
    }

    /**
     * Регистрация на сервере с уже готовым клиентским id.
     *
     * Ответ разбирается в одну из двух форм (см. [RegisterResponseDto]):
     *  - `{"message":…}` — новый или занятый адрес: токена нет;
     *  - полный `AuthResponseDto` — resume того же id с совпавшими
     *    почтой и паролем (единственный случай с токеном).
     *
     * Любая ошибка сети или 5xx — [RegisterOutcome.Failed]: повторять
     * можно. `409` больше не существует, поэтому отдельного исхода
     * «почта занята на сервере» нет.
     */
    private suspend fun tryRegisterOnServer(
        accountId: String,
        email: String,
        password: String,
        displayName: String
    ): RegisterOutcome = when (
        val outcome = remoteOutcome {
            authApi.register(
                RegisterRequestDto(
                    id = accountId,
                    email = email,
                    password = password,
                    displayName = displayName
                )
            )
        }
    ) {
        is RemoteOutcome.Ok -> {
            when (val form = outcome.value.toForm(REGISTER_AWAIT_LOGIN_MESSAGE)) {
                is RegisterResponseForm.WithToken -> RegisterOutcome.Resume(form.response)
                is RegisterResponseForm.Message -> RegisterOutcome.AwaitLogin(form.message)
            }
        }

        is RemoteOutcome.HttpError -> {
            Log.w(TAG, "Регистрация: сервер ответил ${outcome.code}", outcome.error)
            RegisterOutcome.Failed
        }

        RemoteOutcome.Network -> RegisterOutcome.Failed

        is RemoteOutcome.Unexpected -> {
            Log.w(TAG, "Регистрация: неожиданная ошибка", outcome.error)
            RegisterOutcome.Failed
        }
    }

    private fun rememberServerSession(response: AuthResponseDto) {
        preferences.serverToken = response.token.takeIf { it.isNotBlank() }
        preferences.serverAccountId = response.accountId.takeIf { it.isNotBlank() }

        /*
         * Запоминаем аккаунт, который сервер уже знает. Ключ не
         * стирается при выходе: иначе вход не смог бы отличить
         * «регистрация ещё не уехала» от «пароль неверный».
         */
        response.accountId
            .takeIf { it.isNotBlank() }
            ?.let { preferences.knownServerAccountId = it }
    }

    /**
     * После успешного входа на сервере локальный аккаунт может
     * отсутствовать (переустановка, новое устройство) — создаём
     * его из ответа сервера, чтобы профиль можно было записать.
     */
    private fun resolveAccountAfterServerLogin(
        response: AuthResponseDto,
        password: String,
        localAccount: Account?
    ): Account? {

        if (localAccount != null) {
            return localAccount
        }

        val accountId = response.accountId.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()

        val email = response.email.takeIf { it.isNotBlank() }
            ?: return null

        val displayName = response.displayName.ifBlank { email.substringBefore('@') }

        val created = insertLocalAccount(
            accountId = accountId,
            email = AuthValidator.normalizeEmail(email),
            password = password,
            displayName = displayName
        )

        if (!created) {
            return null
        }

        /*
         * Новый локальный аккаунт: защита устройства начинается с
         * чистого листа. Раньше это делалось при регистрации; теперь
         * аккаунт создаётся при входе, поэтому сброс здесь.
         */
        onAccountCreated()

        return readAccount(accountId)
    }

    private sealed interface ServerOutcome {
        data class Ok(val response: AuthResponseDto) : ServerOutcome
        data class Rejected(val code: Int) : ServerOutcome
        data object Offline : ServerOutcome
    }

    /**
     * Итог попытки создать аккаунт на сервере.
     *
     * [Resume] — сервер вернул полный ответ с токеном: id ему уже
     * знаком (resume того же клиентского id). [AwaitLogin] — сервер
     * вернул только `{"message":…}`: аккаунт создан или почта занята,
     * в обоих случаях пользователю остаётся войти. [Failed] — сеть/5xx.
     */
    private sealed interface RegisterOutcome {
        data class Resume(val response: AuthResponseDto) : RegisterOutcome
        data class AwaitLogin(val message: String) : RegisterOutcome
        data object Failed : RegisterOutcome
    }

    private companion object {

        /** Тег журнала: неудачные запросы входа и регистрации. */
        const val TAG = "AuthRepository"

        /**
         * Текст 401, которым сервер сообщает «пароль не подошёл»
         * (`AuthService.WRONG_PASSWORD`). Нужен, чтобы отличить
         * неверный пароль от протухшего токена: код ответа у них
         * одинаковый — 401.
         */
        const val WRONG_PASSWORD_TEXT = "Неверный пароль"

        /**
         * Текст регистрации на случай, если сервер вернул `200` без
         * `message` (или с пустым). Совпадает с текстом сервера.
         */
        const val REGISTER_AWAIT_LOGIN_MESSAGE =
            "Готово. Войдите под созданной учётной записью."
    }
}
