package org.backend.controller;

import org.backend.dto.HelperAdviceDto;
import org.backend.dto.HelperRequestDto;
import org.backend.dto.MessageDto;
import org.backend.exception.ApiErrors;
import org.backend.service.ChatService;
import org.backend.service.MessageService;
import org.backend.service.PatientResolver;
import org.backend.service.SurveyAccessGuard;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("api/helper")
public class MessageController {

    /** JSON-ответ с темой вопроса: UTF-8 явно, как требует {@code JsonUtf8Config}. */
    private static final MediaType JSON_UTF8 =
            new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8);

    /** Прежний ответ: один текст без обёртки. */
    private static final MediaType TEXT_UTF8 =
            new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8);

    private final MessageService messageService;
    private final ChatService chatService;
    private final PatientResolver patientResolver;
    private final SurveyAccessGuard accessGuard;

    public MessageController(
            MessageService messageService,
            ChatService chatService,
            PatientResolver patientResolver,
            SurveyAccessGuard accessGuard
    ) {
        this.messageService = messageService;
        this.chatService = chatService;
        this.patientResolver = patientResolver;
        this.accessGuard = accessGuard;
    }

    /**
     * История диалога: по одному элементу на сообщение (helper.messages).
     *
     * Пациент определяется токеном, поэтому {@code userId} не обязателен:
     * без него история строится по аккаунту из токена. Параметр оставлен
     * ради совместимости — если он передан, он обязан совпадать с токеном
     * (иначе {@code 403}), и подставить чужую историю невозможно.
     */
    @GetMapping("/history")
    public List<MessageDto> loadHistory(
            @RequestParam(required = false) UUID userId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        // Чужой аккаунт запрещён, отсутствие параметра — норма: пациент уже
        // известен по токену, userId нужен только для сверки.
        accessGuard.requireSameAccount(accountId, userId);
        return messageService.loadNearHistory(patientResolver.resolvePatientId(accountId));
    }

    /**
     * Единственный вход к Советчику: POST с телом
     * {userMessage, chatHistory}. Медицинский текст не попадает в URL.
     *
     * Легаси {@code GET /api/helper/advice?userMessage=...} удалён (аудит
     * SEC-26): медицинский текст в query-строке оседал в логах прокси,
     * истории браузера и Referer, а ни один клиент его не вызывал —
     * мобильный и конструктор работают только через POST.
     *
     * <h2>Формат ответа (аддитивное расширение)</h2>
     *
     * Мобильное приложение читает тело как сырой текст
     * ({@code HelperApi.getAdvice(): ResponseBody}) и печатает его в чате,
     * поэтому по умолчанию ответ — прежний {@code text/plain}: ровно текст
     * ответа. JSON с темой вопроса ({@link HelperAdviceDto}: {@code answer},
     * {@code topic}, {@code tag}) отдаётся только при явном
     * {@code Accept: application/json}. Так старый клиент не видит разницы, а
     * новый получает метку «Вопрос не про здоровье».
     *
     * @param accept заголовок {@code Accept}; {@code null} или любой другой
     *               тип — прежний текст
     */
    @PostMapping("/advice")
    public ResponseEntity<?> getAdvice(
            @RequestBody(required = false) HelperRequestDto request,
            @RequestAttribute("accountId") UUID accountId,
            @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept
    ) {
        /*
         * Пустой вопрос — ошибка клиента (400), а не повод идти в LLM:
         * раньше null доезжал до сохранения пары сообщений и валил
         * not-null в БД, пользователь видел «сервис недоступен» вместо
         * понятного «задайте вопрос». Пустое тело тоже 400: без
         * required=false разыменование null упало бы с NPE до проверки.
         */
        String userMessage = request == null ? null : request.getUserMessage();

        if (userMessage == null || userMessage.isBlank()) {
            throw ApiErrors.badRequest("Пустой вопрос");
        }

        HelperAdviceDto answer = chatService.answer(
                patientResolver.resolvePatientId(accountId),
                userMessage,
                request.getChatHistory()
        );

        if (wantsJson(accept)) {
            return ResponseEntity.ok().contentType(JSON_UTF8).body(answer);
        }

        return ResponseEntity.ok().contentType(TEXT_UTF8).body(answer.answer());
    }

    /**
     * Клиент явно попросил JSON. Любой другой {@code Accept} (и его
     * отсутствие) — не «попросил»: мобильный клиент отправляет запрос без
     * {@code Accept} и ждёт текст.
     */
    private static boolean wantsJson(String accept) {

        return accept != null
                && accept.toLowerCase(Locale.ROOT).contains(MediaType.APPLICATION_JSON_VALUE);
    }
}
