package org.backend.controller;

import org.backend.dto.StatisticsHistoryItemDto;
import org.backend.service.PatientResolver;
import org.backend.service.StatisticsService;
import org.backend.service.SurveyAccessGuard;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /api/statistics/history}: формат ответа и параметр {@code limit}.
 *
 * <p>Пациент берётся из токена ({@code @RequestAttribute("accountId")},
 * который кладёт {@code ApiAuthFilter}) и превращается в {@code patientId}
 * через {@link PatientResolver}. Отдельной роли эндпоинт не требует — это
 * свои данные пациента, поэтому {@link SurveyAccessGuard} здесь не
 * вызывается вовсе; отсутствие токена отсекает фильтр (см.
 * {@code ApiAuthFilterTest}).
 *
 * <p>Мутация и сортировка проверяются в {@code StatisticsHistoryServiceTest}
 * и {@code StatisticsHistoryIT}; здесь — HTTP-слой: пути, JSON-поля и
 * передача {@code limit} в сервис.
 */
class StatisticsControllerTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final StatisticsService statistics = mock(StatisticsService.class);
    private final PatientResolver patientResolver = mock(PatientResolver.class);
    private final SurveyAccessGuard accessGuard = mock(SurveyAccessGuard.class);

    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new StatisticsController(statistics, patientResolver, accessGuard))
            .build();

    /** История отдаётся массивом с полями контракта, включая {@code removed}/{@code expired}. */
    @Test
    void historyReturnsItems() throws Exception {

        when(patientResolver.resolvePatientId(ACCOUNT)).thenReturn(PATIENT);
        when(statistics.getHistory(PATIENT, null)).thenReturn(List.of(
                new StatisticsHistoryItemDto(
                        UUID.fromString("33333333-3333-3333-3333-333333333333"),
                        "Опрос неврологии",
                        "Неврология",
                        "2026-10-24T10:10+03:00",
                        4,
                        5,
                        "completed",
                        true,
                        false,
                        "full",
                        100
                )
        ));

        mvc.perform(get("/api/statistics/history").requestAttr("accountId", ACCOUNT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].templateId")
                        .value("33333333-3333-3333-3333-333333333333"))
                .andExpect(jsonPath("$[0].title").value("Опрос неврологии"))
                .andExpect(jsonPath("$[0].category").value("Неврология"))
                .andExpect(jsonPath("$[0].completedAt").value("2026-10-24T10:10+03:00"))
                .andExpect(jsonPath("$[0].answers").value(4))
                .andExpect(jsonPath("$[0].total").value(5))
                .andExpect(jsonPath("$[0].status").value("completed"))
                .andExpect(jsonPath("$[0].removed").value(true))
                .andExpect(jsonPath("$[0].expired").value(false))
                // Завершённый опрос — 100% даже когда отвечено меньше вопросов
                // (ветвление): клиент не считает долю сам.
                .andExpect(jsonPath("$[0].completionPercent").value(100));

        verify(statistics).getHistory(PATIENT, null);
    }

    /** {@code limit} передаётся в сервис как есть (умолчание и потолок — его дело). */
    @Test
    void historyPassesLimit() throws Exception {

        when(patientResolver.resolvePatientId(ACCOUNT)).thenReturn(PATIENT);
        when(statistics.getHistory(any(), any())).thenReturn(List.of());

        mvc.perform(get("/api/statistics/history")
                        .param("limit", "7")
                        .requestAttr("accountId", ACCOUNT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        verify(statistics).getHistory(PATIENT, 7);
    }

    /** Пациентский аккаунт (без ролей кабинета) — норма: guard не вызывается. */
    @Test
    void historyDoesNotRequireCabinetRole() throws Exception {

        when(patientResolver.resolvePatientId(ACCOUNT)).thenReturn(PATIENT);
        when(statistics.getHistory(PATIENT, null)).thenReturn(List.of());

        mvc.perform(get("/api/statistics/history").requestAttr("accountId", ACCOUNT))
                .andExpect(status().isOk());

        verifyNoInteractions(accessGuard);
    }
}
