package org.backend.controller;

import org.backend.dto.HelperAdviceDto;
import org.backend.dto.HelperRequestDto;
import org.backend.dto.MessageDto;
import org.backend.exception.ApiException;
import org.backend.service.ChatService;
import org.backend.service.ClinicianAccess;
import org.backend.service.MessageService;
import org.backend.service.PatientResolver;
import org.backend.service.SurveyAccessGuard;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * {@code userId} в {@code GET /api/helper/history} не обязателен.
 *
 * Пациент выводится из токена ({@code accountId} в атрибуте запроса),
 * поэтому запрос без параметра обязан отвечать 200, а не 400 со
 * стандартным телом Spring, как было раньше. Переданный параметр
 * по-прежнему сверяется: чужой аккаунт — 403.
 */
class MessageControllerTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID FOREIGN = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @Test
    void historyWithoutUserIdUsesAccountFromToken() {
        StubMessageService messages = new StubMessageService();
        MessageController controller = controller(messages, new StubChatService());

        List<MessageDto> history = controller.loadHistory(null, ACCOUNT);

        assertEquals(List.of(), history);
        assertEquals(PATIENT, messages.askedFor);
    }

    @Test
    void historyWithOwnUserIdStillWorks() {
        StubMessageService messages = new StubMessageService();
        MessageController controller = controller(messages, new StubChatService());

        controller.loadHistory(ACCOUNT, ACCOUNT);

        assertEquals(PATIENT, messages.askedFor);
    }

    @Test
    void historyWithForeignUserIdIsForbidden() {
        StubMessageService messages = new StubMessageService();
        MessageController controller = controller(messages, new StubChatService());

        ApiException e = assertThrows(
                ApiException.class,
                () -> controller.loadHistory(FOREIGN, ACCOUNT)
        );

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals("Чужой аккаунт", e.message());
        assertNull(messages.askedFor);
    }

    @Test
    void adviceWithBlankMessageIsBadRequest() {
        MessageController controller = controller(new StubMessageService(), new StubChatService());

        HelperRequestDto request = new HelperRequestDto();
        request.setUserMessage("   ");

        ApiException e = assertThrows(
                ApiException.class,
                () -> controller.getAdvice(request, ACCOUNT, null)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Пустой вопрос", e.message());
    }

    // ── Формат ответа Советчика (аддитивное расширение) ─────────────

    /**
     * Без {@code Accept: application/json} ответ остаётся прежним:
     * {@code text/plain} и один текст. Мобильный клиент читает тело как
     * сырой текст, поэтому JSON ему отдавать нельзя.
     */
    @Test
    void adviceWithoutAcceptReturnsPlainText() {
        MessageController controller = controller(new StubMessageService(), new AnsweringChatService());

        ResponseEntity<?> response = advice(controller, null);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("text/plain", response.getHeaders().getContentType().getType() + "/"
                + response.getHeaders().getContentType().getSubtype());
        assertEquals("Два плюс два — четыре.", response.getBody());
    }

    /** Тот же {@code Accept: *}{@literal /}{*}{@code *} от браузера — тоже текст. */
    @Test
    void adviceWithWildcardAcceptReturnsPlainText() {
        MessageController controller = controller(new StubMessageService(), new AnsweringChatService());

        ResponseEntity<?> response = advice(controller, "*/*");

        assertEquals("Два плюс два — четыре.", response.getBody());
    }

    /** Явный запрос JSON отдаёт тему и тег отдельными полями. */
    @Test
    void adviceWithJsonAcceptReturnsTopicAndTag() {
        MessageController controller = controller(new StubMessageService(), new AnsweringChatService());

        ResponseEntity<?> response = advice(controller, "application/json");

        assertEquals("application/json", response.getHeaders().getContentType().getType() + "/"
                + response.getHeaders().getContentType().getSubtype());

        HelperAdviceDto answer = (HelperAdviceDto) response.getBody();

        assertEquals("Два плюс два — четыре.", answer.answer(), "поле answer — прежний текст ответа");
        assertEquals(HelperAdviceDto.TOPIC_NON_HEALTH, answer.topic());
        assertEquals("Вопрос не про здоровье", answer.tag());
    }

    @Test
    void adviceWithAcceptedJsonListReturnsJson() {
        MessageController controller = controller(new StubMessageService(), new AnsweringChatService());

        ResponseEntity<?> response = advice(controller, "application/json, text/plain;q=0.5");

        assertTrue(response.getBody() instanceof HelperAdviceDto);
    }

    private static ResponseEntity<?> advice(MessageController controller, String accept) {
        HelperRequestDto request = new HelperRequestDto();
        request.setUserMessage("Сколько будет 2+2?");

        return controller.getAdvice(request, ACCOUNT, accept);
    }

    private static MessageController controller(MessageService messages, ChatService chat) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);

        return new MessageController(
                messages,
                chat,
                new StubPatientResolver(PATIENT),
                new SurveyAccessGuard(jdbc, new ClinicianAccess(jdbc))
        );
    }

    /** Подменяет чтение истории: важно, по какому пациенту её спросили. */
    private static final class StubMessageService extends MessageService {

        private UUID askedFor;

        private StubMessageService() {
            super(null, null, null, null);
        }

        @Override
        public List<MessageDto> loadNearHistory(UUID userId) {
            askedFor = userId;
            return List.of();
        }
    }

    /** Ответ Советчика в этих тестах не нужен: проверяется только история. */
    private static final class StubChatService extends ChatService {

        private StubChatService() {
            super(null, null);
        }
    }

    /** Немедицинский ответ Советчика: короткий текст плюс тема. */
    private static final class AnsweringChatService extends ChatService {

        private AnsweringChatService() {
            super(null, null);
        }

        @Override
        public HelperAdviceDto answer(UUID userId, String userMessage, String chatHistory) {
            return HelperAdviceDto.nonHealth("Два плюс два — четыре.");
        }
    }

    /** accountId → patientId без БД. */
    private static final class StubPatientResolver extends PatientResolver {

        private final UUID patientId;

        private StubPatientResolver(UUID patientId) {
            super(null);
            this.patientId = patientId;
        }

        @Override
        public UUID resolvePatientId(UUID accountId) {
            return patientId;
        }
    }
}
