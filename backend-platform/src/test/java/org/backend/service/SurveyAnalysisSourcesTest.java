package org.backend.service;

import org.backend.dto.SurveyDataSourceDto;
import org.backend.repository.SurveyAnalyticsRepository.KbDocumentTitleRow;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Источники ИИ-разбора пациента ({@code SurveyAnalysisSources}).
 *
 * <p>Главное правило: источники не выдумываются. Без базы знаний остаётся одна
 * честная запись «внешние источники не цитировались»; с базой знаний —
 * названия документов и оговорка, что содержимое в разбор не передавалось.
 * Ни URL, ни DOI, ни авторов в контракте нет.
 */
class SurveyAnalysisSourcesTest {

    private static final UUID TEMPLATE_A = UUID.fromString("aaaaaaaa-0000-0000-0000-00000000000a");
    private static final UUID TEMPLATE_B = UUID.fromString("aaaaaaaa-0000-0000-0000-00000000000b");

    @Test
    void withoutKnowledgeBaseOnlyGeneralNoteIsReturned() {

        List<SurveyDataSourceDto> sources =
                SurveyAnalysisSources.of("GigaChat", List.of());

        assertEquals(1, sources.size());
        assertEquals(SurveyDataSourceDto.GENERAL_TITLE, sources.get(0).title());
        assertTrue(sources.get(0).note().contains("внешние источники не цитировались")
                        || sources.get(0).note().contains("литература не цитировалась"),
                "честно сказано, что внешних источников нет: " + sources.get(0).note());
        assertFalse(hasLinks(sources), "ссылок и DOI быть не может");
    }

    /** Для GigaChat оговорка называет модель: у неё нет поиска и цитат. */
    @Test
    void gigachatNoteMentionsModelAndNoCitations() {

        List<SurveyDataSourceDto> sources =
                SurveyAnalysisSources.of("GigaChat", List.of());

        assertTrue(sources.get(0).note().contains("GigaChat"));
        assertTrue(sources.get(0).note().contains("не цитировалась"));
        assertFalse(hasLinks(sources));
    }

    /** Незнакомая модель — общая оговорка, без выдуманного названия. */
    @Test
    void unknownModelGetsGeneralNote() {

        List<SurveyDataSourceDto> sources =
                SurveyAnalysisSources.of("stub-model", List.of());

        assertEquals(SurveyAnalysisSources.GENERAL_NOTE, sources.get(0).note());
        assertFalse(hasLinks(sources));
    }

    /**
     * Документы базы знаний: только названия, с названием опроса и прямой
     * оговоркой, что содержимое в разбор не передавалось.
     */
    @Test
    void knowledgeBaseDocumentsAreListedByTitleOnly() {

        List<SurveyDataSourceDto> sources = SurveyAnalysisSources.of(
                "GigaChat",
                List.of(
                        new KbDocumentTitleRow(
                                TEMPLATE_A, "Дневник боли",
                                "Клинические рекомендации по мигрени", "migraine.pdf"),
                        new KbDocumentTitleRow(
                                TEMPLATE_B, "Сон и усталость",
                                "Гайдлайн по бессоннице", "insomnia.docx")
                ));

        assertEquals(3, sources.size(), "общая запись + два документа");
        assertEquals("Клинические рекомендации по мигрени", sources.get(1).title());
        assertTrue(sources.get(1).note().contains("Дневник боли"));
        assertTrue(sources.get(1).note().contains("содержимое в этот разбор не передавалось"));
        assertEquals("Гайдлайн по бессоннице", sources.get(2).title());

        for (SurveyDataSourceDto source : sources) {
            assertFalse(hasLinks(List.of(source)), "источник — название, а не ссылка");
        }
    }

    /** Пустое название документа заменяется именем файла. */
    @Test
    void blankTitleFallsBackToFileName() {

        List<SurveyDataSourceDto> sources = SurveyAnalysisSources.of(
                null,
                List.of(new KbDocumentTitleRow(
                        TEMPLATE_A, "Дневник боли", "  ", "guideline.pdf")));

        assertEquals("guideline.pdf", sources.get(1).title());
    }

    /** Дубли и пустые документы не попадают, список ограничен пятью. */
    @Test
    void duplicatesAreDroppedAndListIsCapped() {

        List<KbDocumentTitleRow> documents = new ArrayList<>();

        for (int index = 1; index <= 8; index++) {
            documents.add(new KbDocumentTitleRow(
                    TEMPLATE_A, "Дневник боли", "Документ " + index, "doc" + index + ".pdf"));
        }

        documents.add(new KbDocumentTitleRow(
                TEMPLATE_A, "Дневник боли", "Документ 1", "doc1.pdf"));
        documents.add(new KbDocumentTitleRow(
                TEMPLATE_A, "Дневник боли", null, null));

        List<SurveyDataSourceDto> sources = SurveyAnalysisSources.of("GigaChat", documents);

        assertEquals(1 + SurveyAnalysisSources.MAX_DOCUMENTS, sources.size());
        assertEquals("Документ 1", sources.get(1).title());
        assertEquals(sources.size() - 1,
                sources.stream().skip(1).map(SurveyDataSourceDto::title).distinct().count(),
                "дублей нет");
    }

    /** Нет ответов — разбор не выполнялся: так и написано в источнике. */
    @Test
    void noDataSaysModelWasNotCalled() {

        List<SurveyDataSourceDto> sources = SurveyAnalysisSources.noData();

        assertEquals(1, sources.size());
        assertEquals(SurveyDataSourceDto.NO_DATA_TITLE, sources.get(0).title());
        assertTrue(sources.get(0).note().contains("Модель не вызывалась"));
        assertFalse(hasLinks(sources));
    }

    /** Ни URL, ни DOI, ни номеров PubMed: в источнике нет полей для ссылок. */
    private static boolean hasLinks(List<SurveyDataSourceDto> sources) {

        String all = String.join(" ", sources.stream()
                .map(source -> source.title() + " " + source.note())
                .toList());

        String lower = all.toLowerCase(java.util.Locale.ROOT);

        return lower.contains("http") || lower.contains("doi") || lower.contains("pmid")
                || lower.contains("www.");
    }
}
