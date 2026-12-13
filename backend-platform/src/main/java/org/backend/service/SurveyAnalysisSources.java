package org.backend.service;

import org.backend.dto.SurveyDataSourceDto;
import org.backend.repository.SurveyAnalyticsRepository.KbDocumentTitleRow;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Блок «использованная литература» ИИ-разбора пациента
 * ({@code POST /api/analytics/patients/{patientId}/ai-analysis}).
 *
 * <h2>Источники собирает сервер, а не модель</h2>
 *
 * <p>В JSON-контракте модели поля {@code sources} нет: попросить модель
 * «перечисли литературу» — значит получить правдоподобные, но выдуманные
 * названия статей. Поэтому источники формируются здесь и только из двух
 * проверяемых вещей:
 *
 * <ol>
 *   <li><b>общие медицинские знания модели</b> — постоянная запись с честной
 *       оговоркой «внешние источники не цитировались». Для GigaChat это
 *       сказано отдельно: у модели в этом разборе нет поиска и цитат;</li>
 *   <li><b>документы базы знаний</b>, приложенные к опросам пациента
 *       ({@code helper.kb_documents}, статус {@code permitted} или
 *       {@code public_domain}, не архив). В ответ попадают <b>только
 *       названия</b>: {@link KbDocumentTitleRow} не содержит текста, и
 *       {@code note} прямо говорит, что содержимое в разбор не передавалось.
 *       Это «что приложено к опросу», а не «что модель прочитала» — выдавать
 *       название файла за процитированный источник без такой оговорки
 *       нельзя.</li>
 * </ol>
 *
 * <p>Ссылок, DOI и авторов нет: у модели их не спрашивают, а у базы знаний
 * их в этом ответе нет. Поэтому «не выдумывать источники» проверяется тестом:
 * в {@link SurveyDataSourceDto} нет полей для URL, и в ответе не появляется
 * ничего, чего не было в БД или в константе.
 *
 * <p>Класс без Spring и без состояния — покрыт unit-тестами
 * ({@code SurveyAnalysisSourcesTest}).
 */
public final class SurveyAnalysisSources {

    /** Сколько документов базы знаний перечислять: длинный список не читают. */
    public static final int MAX_DOCUMENTS = 5;

    /** Оговорка к общей записи: что и как использовано. */
    static final String GENERAL_NOTE =
            "Разбор построен по числам из ответов пациента и общим медицинским знаниям "
                    + "модели; внешние источники не цитировались.";

    /** Та же оговорка для GigaChat — модель отвечает без поиска и цитат. */
    static final String GIGACHAT_NOTE =
            "Модель GigaChat отвечает без поиска по внешним источникам; литература "
                    + "не цитировалась, разбор опирается на числа из ответов пациента "
                    + "и общие медицинские знания модели.";

    /** Пояснение к документу базы знаний: название — да, содержимое — нет. */
    static final String DOCUMENT_NOTE_TEMPLATE =
            "Документ базы знаний опроса «%s»; содержимое в этот разбор не передавалось — "
                    + "указан как приложенный к опросу источник.";

    /** Оговорка, когда разбор не выполнялся вовсе (нет ответов). */
    static final String NO_DATA_NOTE =
            "Модель не вызывалась: у пациента нет ответов. Внешние источники "
                    + "не использовались.";

    private SurveyAnalysisSources() {
    }

    /**
     * Источники выполненного разбора.
     *
     * @param model     имя модели из {@code LLMService.modelName()}; {@code null} —
     *                  модель неизвестна (общая оговорка);
     * @param documents документы базы знаний опросов пациента; {@code null} — нет
     * @return общая запись + до {@value #MAX_DOCUMENTS} названий документов
     */
    public static List<SurveyDataSourceDto> of(
            String model,
            List<KbDocumentTitleRow> documents
    ) {

        List<SurveyDataSourceDto> result = new ArrayList<>();

        result.add(new SurveyDataSourceDto(
                SurveyDataSourceDto.GENERAL_TITLE,
                isGigaChat(model) ? GIGACHAT_NOTE : GENERAL_NOTE
        ));

        for (SurveyDataSourceDto document : documents(documents)) {
            result.add(document);
        }

        return List.copyOf(result);
    }

    /**
     * Источники разбора, который не выполнялся: у пациента нет ответов.
     * Одна запись без общей оговорки о знаниях модели — модель не отвечала.
     */
    public static List<SurveyDataSourceDto> noData() {
        return List.of(new SurveyDataSourceDto(
                SurveyDataSourceDto.NO_DATA_TITLE,
                NO_DATA_NOTE
        ));
    }

    /** Модель — GigaChat (имя приходит из конфигурации, регистр не важен). */
    static boolean isGigaChat(String model) {
        return model != null && model.toLowerCase(Locale.ROOT).contains("gigachat");
    }

    /**
     * Названия документов без дублей и без пустых строк; больше
     * {@value #MAX_DOCUMENTS} не печатается.
     */
    private static List<SurveyDataSourceDto> documents(List<KbDocumentTitleRow> documents) {

        if (documents == null || documents.isEmpty()) {
            return List.of();
        }

        List<SurveyDataSourceDto> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (KbDocumentTitleRow document : documents) {

            if (result.size() >= MAX_DOCUMENTS) {
                break;
            }

            if (document == null) {
                continue;
            }

            String title = title(document);

            if (title == null) {
                continue;
            }

            String survey = document.surveyTitle() == null || document.surveyTitle().isBlank()
                    ? "опрос без названия"
                    : document.surveyTitle().strip();

            String key = survey + "\u0000" + title;

            if (!seen.add(key)) {
                continue;
            }

            result.add(new SurveyDataSourceDto(
                    title,
                    DOCUMENT_NOTE_TEMPLATE.formatted(survey)
            ));
        }

        return List.copyOf(result);
    }

    /** Название документа: {@code title}, иначе имя файла, иначе {@code null}. */
    private static String title(KbDocumentTitleRow document) {

        if (document.title() != null && !document.title().isBlank()) {
            return document.title().strip();
        }

        if (document.fileName() != null && !document.fileName().isBlank()) {
            return document.fileName().strip();
        }

        return null;
    }
}
