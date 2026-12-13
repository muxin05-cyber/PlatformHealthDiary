package org.backend.repository;

import org.backend.model.enums.AccessLevel;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Удаление аккаунта и всего, что с ним связано (волна 2c, §2.5 плана).
 *
 * <h2>Зачем отдельный класс</h2>
 *
 * До этого ~30 ручных {@code DELETE}/{@code UPDATE} жили прямо в
 * {@code AuthService} двумя методами на 600 строк. Порядок операторов
 * продиктован {@code ON DELETE RESTRICT} в схеме: ошибка в нём — 500 на
 * удалении аккаунта, и увидеть её можно только на живой БД. Здесь этот
 * порядок зафиксирован в одном месте и покрыт характеризационным
 * {@code AccountDeletionIT}: «удалить аккаунт с опросом, прохождением,
 * ответом, заметкой и документом KB → 204, строк не осталось».
 *
 * <h2>Порядок вызовов (менять нельзя)</h2>
 *
 * <ol>
 *   <li>{@link #archiveSharedTemplates} — шаблоны аккаунта, по которым есть
 *       чужие прохождения/назначения, архивируются и теряют владельца;</li>
 *   <li>{@link #deleteInstances} — данные пациента: ответы, баллы, вопросы
 *       и сами прохождения, расписания и назначения;</li>
 *   <li>{@link #deletePatientRecords} — сообщения, профиль, болезни,
 *       препараты, связи и строка {@code users.users};</li>
 *   <li>{@link #deleteTemplateInstances} — прохождения/назначения/коды/граф
 *       и история изменений шаблонов, созданных аккаунтом;</li>
 *   <li>{@link #deleteScoring} — балльные проекции этих шаблонов;</li>
 *   <li>{@link #deleteSurveys} — варианты, вопросы, разделы, узлы, версии,
 *       сами шаблоны и строки медиа (файлы удаляет вызывающий после коммита);</li>
 *   <li>{@link #deleteAuth} — строка {@code users.accounts}.</li>
 * </ol>
 *
 * Каскады БД не меняются и не дублируются в коде: {@code users.credentials},
 * {@code sessions}, {@code account_roles}, {@code account_patient_links},
 * {@code doctor_profiles}, {@code clinician_favorites},
 * {@code clinician_survey_grants}, {@code clinician_patient_notes/visits},
 * {@code survey_schedule_times}, {@code kb_documents} (от шаблона) уходят
 * каскадом, как и раньше.
 *
 * Методы не открывают транзакцию сами: их вызывает
 * {@code AuthService.deleteAccount} внутри своей {@code @Transactional},
 * поэтому частичное удаление невозможно — откатывается всё.
 */
@Repository
public class AccountDeletionRepository {

    /**
     * Шаблоны аккаунта, по которым есть чужие данные: прохождения или
     * назначения пациентов, кроме самого удаляемого. Их нельзя удалять
     * вместе с аккаунтом — это медицинские данные других людей.
     */
    private static final String SHARED_TEMPLATES =
            "SELECT t.id FROM surveys.survey_templates t "
                    + "WHERE t.created_by_account_id = ? "
                    + "  AND (EXISTS (SELECT 1 FROM surveys.survey_instances i "
                    + "               WHERE i.template_id = t.id AND i.user_id <> ?) "
                    + "    OR EXISTS (SELECT 1 FROM surveys.survey_assignments a "
                    + "               WHERE a.survey_template_id = t.id AND a.patient_id <> ?))";

    /** Шаблоны, созданные аккаунтом: база всех подзапросов удаления. */
    private static final String OWNED_TEMPLATES =
            "SELECT id FROM surveys.survey_templates WHERE created_by_account_id = ?";

    private static final String OWNED_VERSIONS =
            "SELECT id FROM surveys.survey_template_versions "
                    + "WHERE survey_template_id IN (" + OWNED_TEMPLATES + ")";

    private static final String OWNED_QUESTIONS =
            "SELECT id FROM surveys.survey_template_questions "
                    + "WHERE template_version_id IN (" + OWNED_VERSIONS + ")";

    private static final String OWNED_INSTANCES =
            "SELECT id FROM surveys.survey_instances "
                    + "WHERE template_id IN (" + OWNED_TEMPLATES + ")";

    private static final String OWNED_ASSIGNMENTS =
            "SELECT id FROM surveys.survey_assignments "
                    + "WHERE survey_template_id IN (" + OWNED_TEMPLATES + ")";

    private static final String OWNED_SCORING_PROFILES =
            "SELECT id FROM surveys.survey_scoring_profiles "
                    + "WHERE template_version_id IN (" + OWNED_VERSIONS + ")";

    private final JdbcTemplate jdbc;

    public AccountDeletionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── Архивация шаблонов с чужими данными ─────────────────────────

    /**
     * Архивация шаблонов, по которым есть чужие прохождения/назначения.
     *
     * Версии, вопросы, картинки, коды доступа и назначения остаются:
     * прохождения других пациентов ссылаются на вопросы шаблона, а FK
     * в схеме — RESTRICT, поэтому «мягкое» удаление здесь ещё и
     * единственный способ не сломать историю пациента.
     *
     * {@code access_level = 'closed'} в дополнение к архиву: поиск
     * и так фильтрует архив, но закрытый уровень гарантирует, что
     * шаблон не выдадут ни по коду доступа, ни назначением. Владелец
     * обнуляется: подзапросы удаления ниже строятся по
     * {@code created_by_account_id}, и архивный шаблон для них невидим.
     *
     * @return id архивированных шаблонов (для отчёта в логе)
     */
    public List<UUID> archiveSharedTemplates(UUID accountId, UUID patientId) {

        List<UUID> shared = jdbc.query(
                SHARED_TEMPLATES,
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                accountId, patientId, patientId
        );

        for (UUID templateId : shared) {
            jdbc.update(
                    "UPDATE surveys.survey_templates "
                            + "SET is_archived = true, "
                            + "    access_level = ?, "
                            + "    created_by_account_id = NULL, "
                            + "    updated_at = now() "
                            + "WHERE id = ?",
                    AccessLevel.CLOSED.code(),
                    templateId
            );
        }

        return shared;
    }

    // ── Данные пациента ─────────────────────────────────────────────

    /**
     * Прохождения пациента со всем содержимым: ответы → баллы → вопросы
     * прохождения → прохождения → расписания → назначения.
     *
     * Чужие прохождения не затрагиваются: выборка только по
     * {@code user_id = ?}.
     */
    public void deleteInstances(UUID patientId) {

        jdbc.update("DELETE FROM surveys.answers a USING surveys.survey_instance_questions q " +
                        "WHERE a.instance_question_id = q.id AND q.instance_id IN " +
                        "(SELECT id FROM surveys.survey_instances WHERE user_id = ?)",
                patientId);

        jdbc.update("DELETE FROM surveys.survey_instance_score_values v USING surveys.survey_instance_score_runs r " +
                        "WHERE v.score_run_id = r.id AND r.instance_id IN " +
                        "(SELECT id FROM surveys.survey_instances WHERE user_id = ?)",
                patientId);

        jdbc.update("DELETE FROM surveys.survey_instance_score_runs WHERE instance_id IN " +
                "(SELECT id FROM surveys.survey_instances WHERE user_id = ?)", patientId);

        jdbc.update("DELETE FROM surveys.survey_instance_questions WHERE instance_id IN " +
                "(SELECT id FROM surveys.survey_instances WHERE user_id = ?)", patientId);

        jdbc.update("DELETE FROM surveys.survey_instances WHERE user_id = ?", patientId);

        jdbc.update("DELETE FROM surveys.survey_assignment_schedules WHERE assignment_id IN " +
                "(SELECT id FROM surveys.survey_assignments WHERE patient_id = ?)", patientId);

        jdbc.update("DELETE FROM surveys.survey_assignments WHERE patient_id = ?", patientId);
    }

    /**
     * Остальные данные пациента: история советчика, профиль, болезни,
     * препараты, связи с аккаунтами и сама строка {@code users.users}.
     *
     * Заметки и визиты врача по этому пациенту удаляются каскадом
     * {@code ON DELETE CASCADE} вместе со строкой {@code users.users}.
     */
    public void deletePatientRecords(UUID patientId) {

        jdbc.update("DELETE FROM helper.messages WHERE user_id = ?", patientId);
        jdbc.update("DELETE FROM helper.conversations WHERE patient_id = ?", patientId);

        jdbc.update("DELETE FROM users.patient_diseases WHERE patient_id = ?", patientId);
        jdbc.update("DELETE FROM users.patient_medications WHERE patient_id = ?", patientId);
        jdbc.update("DELETE FROM users.patient_profiles WHERE patient_id = ?", patientId);
        jdbc.update("DELETE FROM users.account_patient_links WHERE patient_id = ?", patientId);
        jdbc.update("DELETE FROM users.users WHERE id = ?", patientId);
    }

    // ── Шаблоны, созданные аккаунтом ────────────────────────────────

    /**
     * Прохождения, ответы, баллы, назначения и служебные строки шаблонов,
     * созданных аккаунтом.
     *
     * Вызывается **после** {@link #archiveSharedTemplates}: шаблоны с
     * чужими прохождениями уже потеряли владельца и архивированы, поэтому
     * сюда попадают только те, что можно удалять целиком. Чужих данных
     * у них нет по определению, так что ни одно прохождение пациента
     * здесь не теряется.
     *
     * Порядок продиктован RESTRICT: сначала листья (выборы вариантов,
     * ответы, баллы, вопросы прохождений), затем прохождения, расписания,
     * назначения, коды, история и граф.
     */
    public void deleteTemplateInstances(UUID accountId) {

        // Выборы вариантов ответа: уходят и каскадом вместе с ответами,
        // но снимаем явно — на них тоже RESTRICT к вариантам вопроса.
        jdbc.update("DELETE FROM surveys.survey_answer_option_selections s "
                + "USING surveys.answers a "
                + "WHERE s.answer_id = a.id AND a.template_question_id IN (" + OWNED_QUESTIONS + ")", accountId);

        // 1. Ответы по всем прохождениям этих шаблонов.
        jdbc.update("DELETE FROM surveys.answers a USING surveys.survey_instance_questions q "
                + "WHERE a.instance_question_id = q.id AND q.instance_id IN (" + OWNED_INSTANCES + ")", accountId);

        // 2. Баллы: значения → прогоны → вопросы прохождения → прохождения.
        jdbc.update("DELETE FROM surveys.survey_instance_score_values v "
                + "USING surveys.survey_instance_score_runs r "
                + "WHERE v.score_run_id = r.id AND r.instance_id IN (" + OWNED_INSTANCES + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_instance_score_runs WHERE instance_id IN ("
                + OWNED_INSTANCES + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_instance_questions WHERE instance_id IN ("
                + OWNED_INSTANCES + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_instances WHERE template_id IN ("
                + OWNED_TEMPLATES + ")", accountId);

        // 3. Назначения этими шаблонами.
        jdbc.update("DELETE FROM surveys.survey_assignment_schedules WHERE assignment_id IN ("
                + OWNED_ASSIGNMENTS + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_assignments WHERE survey_template_id IN ("
                + OWNED_TEMPLATES + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_access_codes WHERE survey_template_id IN ("
                + OWNED_TEMPLATES + ")", accountId);

        // 4. История изменений и граф: история → переходы и видимость →
        //    разделы и вопросы (у них FK на узлы потока) → узлы.
        jdbc.update("DELETE FROM surveys.definition_changes WHERE survey_template_version_id IN ("
                + OWNED_VERSIONS + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_transitions WHERE template_version_id IN ("
                + OWNED_VERSIONS + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_visibility_rules WHERE template_version_id IN ("
                + OWNED_VERSIONS + ")", accountId);
    }

    /**
     * Балльные проекции шаблонов аккаунта: баллы вариантов, элементы шкал,
     * границы, шкалы (сначала разрыв иерархии) и профили подсчёта.
     *
     * API их пока не пишет (баллы живут в {@code definition}), но если
     * строки есть — снять до вопросов, вариантов и версий, иначе RESTRICT
     * не даст удалить.
     */
    public void deleteScoring(UUID accountId) {

        jdbc.update("DELETE FROM surveys.survey_option_scores WHERE template_question_id IN ("
                + OWNED_QUESTIONS + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_score_scale_items WHERE template_question_id IN ("
                + OWNED_QUESTIONS + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_score_cutoffs WHERE (score_scale_id, scoring_profile_id) IN ("
                + "SELECT id, scoring_profile_id FROM surveys.survey_score_scales "
                + "WHERE scoring_profile_id IN (" + OWNED_SCORING_PROFILES + "))", accountId);

        // Шкалы ссылаются друг на друга (parent_scale_id) с RESTRICT,
        // поэтому сначала разрываем иерархию, потом удаляем набор.
        jdbc.update("UPDATE surveys.survey_score_scales SET parent_scale_id = NULL "
                + "WHERE scoring_profile_id IN (" + OWNED_SCORING_PROFILES + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_score_scales WHERE scoring_profile_id IN ("
                + OWNED_SCORING_PROFILES + ")", accountId);

        // survey_question_scoring уходит каскадом вместе с профилем.
        jdbc.update("DELETE FROM surveys.survey_scoring_profiles WHERE template_version_id IN ("
                + OWNED_VERSIONS + ")", accountId);
    }

    /**
     * Сами шаблоны аккаунта со всем деревом: варианты → вопросы → разделы
     * → узлы → версии → шаблон → строки медиа.
     *
     * Порядок: медиа-строки собираются первым делом (подзапросы читают ещё
     * существующие строки шаблонов и вопросов), шаблон удаляется до медиа
     * (иначе его же строка защитила бы картинку), а файлы стирает
     * вызывающий после коммита.
     *
     * @return файлы медиа для удаления после коммита, число удалённых
     *         шаблонов и число просмотренных строк медиа
     */
    public DeletedSurveys deleteSurveys(UUID accountId) {

        // Медиа собираем первым делом: подзапросы ниже читают ещё
        // существующие строки шаблонов и вопросов, после удаления
        // они вернули бы пустой набор.
        List<UUID> mediaIds = jdbc.query(
                "SELECT id FROM surveys.media_assets "
                        + "WHERE (owner_kind = 'question' AND owner_id IN (" + OWNED_QUESTIONS + ")) "
                        + "   OR (owner_kind = 'template' AND owner_id IN (" + OWNED_TEMPLATES + ")) "
                        + "   OR uploaded_by = ?",
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                accountId, accountId, accountId
        );

        // Версии нужны ещё раз в конце: триггер аудита пишет строку
        // и на само удаление версии, поэтому журнал чистится повторно.
        List<UUID> versionIds = jdbc.query(
                "SELECT id FROM surveys.survey_template_versions WHERE survey_template_id IN ("
                        + OWNED_TEMPLATES + ")",
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                accountId
        );

        // Варианты → вопросы → разделы → узлы → версии → шаблон.
        // survey_question_scoring и formula_refs — каскадом от вопросов.
        jdbc.update("DELETE FROM surveys.survey_question_options WHERE template_question_id IN ("
                + OWNED_QUESTIONS + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_template_questions WHERE template_version_id IN ("
                + OWNED_VERSIONS + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_sections WHERE template_version_id IN ("
                + OWNED_VERSIONS + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_flow_nodes WHERE template_version_id IN ("
                + OWNED_VERSIONS + ")", accountId);

        jdbc.update("DELETE FROM surveys.survey_template_versions WHERE survey_template_id IN ("
                + OWNED_TEMPLATES + ")", accountId);

        /*
         * Триггер аудита (trg_audit_versions) пишет строку журнала и на
         * удаление версии — с названием, категорией и служебными полями.
         * Без второго прохода эта строка осталась бы единственным
         * следом удалённого опроса в БД. Версия уже удалена, поэтому
         * идём по заранее сохранённым id.
         */
        for (UUID versionId : versionIds) {
            jdbc.update("DELETE FROM surveys.definition_changes WHERE survey_template_version_id = ?", versionId);
        }

        /*
         * Сам шаблон — до медиа: строки media_assets удаляются только при
         * отсутствии ссылок, а ссылка «шаблон → его картинка» живёт в
         * owner_kind/owner_id самого шаблона.
         */
        int deletedTemplates = jdbc.update(
                "DELETE FROM surveys.survey_templates WHERE created_by_account_id = ?",
                accountId
        );

        /*
         * Медиа. Строки удаляем только те, на которые больше никто
         * не ссылается: одинаковая картинка (UNIQUE sha256) могла
         * попасть в вопрос другого автора, и стирать её у него нельзя.
         * Отдельная проверка на шаблон: картинка архивного шаблона
         * (owner_kind = 'template') должна остаться — по ней пациентам
         * показывается опрос, прохождения которого мы сохраняем.
         */
        List<String> storageKeys = new ArrayList<>();

        for (UUID mediaId : mediaIds) {
            List<String> keys = jdbc.queryForList(
                    "DELETE FROM surveys.media_assets m "
                            + "WHERE m.id = ? "
                            + "  AND NOT EXISTS (SELECT 1 FROM surveys.survey_template_questions q "
                            + "                   WHERE q.image_media_id = m.id) "
                            + "  AND NOT EXISTS (SELECT 1 FROM surveys.survey_templates t "
                            + "                   WHERE m.owner_kind = 'template' "
                            + "                     AND t.id = m.owner_id) "
                            + "RETURNING m.storage_key",
                    String.class,
                    mediaId
            );

            storageKeys.addAll(keys);
        }

        return new DeletedSurveys(storageKeys, deletedTemplates, mediaIds.size());
    }

    // ── Учётная запись ──────────────────────────────────────────────

    /**
     * Строка {@code users.accounts}.
     *
     * Прочие учётные строки удалять здесь не нужно и нельзя: они висят на
     * {@code accounts.id} с {@code ON DELETE CASCADE} и уходят той же
     * командой — ровно как раньше при {@code accountRepository.deleteById}.
     * Отдельные {@code DELETE} по каскадным таблицам разошлись бы со
     * схемой и упали бы на первом же новом FK.
     */
    public void deleteAuth(UUID accountId) {
        jdbc.update("DELETE FROM users.accounts WHERE id = ?", accountId);
    }

    /**
     * Что осталось после удаления шаблонов: файлы медиа, которые надо
     * стереть с диска после коммита, число удалённых шаблонов и число
     * просмотренных строк медиа (для строки лога).
     */
    public record DeletedSurveys(List<String> storageKeys, int templates, int mediaRows) {
    }
}
