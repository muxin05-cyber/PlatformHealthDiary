package org.backend.service;

import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Пациентский профиль аккаунта на входе ({@link PatientIdentityProvisioner}).
 *
 * Правила, которые держит тест:
 * <ul>
 *   <li>связь «аккаунт → пациент» уже есть — ничего не пишем и возвращаем
 *       существующего пациента (иначе прохождения «переехали» бы на новую
 *       строку);</li>
 *   <li>связи нет, но строка {@code users.users} с id аккаунта есть (старые
 *       данные) — добавляем только связь;</li>
 *   <li>нет ни связи, ни строки — создаём пациента по правилам регистрации
 *       (имя и фамилия шифруются, surname_hash пустой, фамилия пустая) и
 *       связь {@code 'self'};</li>
 *   <li>имя берётся из профиля врача, если профиль заполнен;</li>
 *   <li>{@code null} на входе — no-op.</li>
 * </ul>
 *
 * Без БД: {@link JdbcTemplate} — мок, шифрование и blind index — моки
 * (проверяется только то, что уходит в SQL).
 */
class PatientIdentityProvisionerTest {

    private static final UUID ACCOUNT = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID OTHER_PATIENT = UUID.fromString("66666666-6666-6666-6666-666666666666");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CryptoService crypto = mock(CryptoService.class);

    private final PatientIdentityProvisioner provisioner =
            new PatientIdentityProvisioner(jdbc, crypto, new NameHasher(crypto));

    /** Шифротекст в тесте читаемый: проверяется состав параметров, а не крипто. */
    @BeforeEach
    void stubCrypto() {
        when(crypto.encrypt(any())).thenAnswer(invocation -> "enc:" + invocation.getArgument(0));
        when(crypto.emailHash(any())).thenReturn("name-hash");
    }

    /** Связь есть: второго пациента не создаём и ничего не пишем. */
    @Test
    void existingLinkIsReusedWithoutWrites() {
        stubLinkedPatient(OTHER_PATIENT);

        UUID patientId = provisioner.ensureSelfPatientProfile(ACCOUNT);

        assertEquals(OTHER_PATIENT, patientId);
        verify(jdbc, never()).update(any(String.class), ArgumentMatchers.<Object>any());
        verify(jdbc, never()).queryForObject(any(String.class), eq(Boolean.class), any());
    }

    /**
     * Старые данные: строка пациента с id аккаунта уже есть, связи нет.
     * Новую строку не создаём — только связываем, чтобы не потерять
     * прохождения, которые и так видны по patientId == accountId.
     */
    @Test
    void legacyOwnUserRowGetsLinkOnly() {
        stubNoLink();
        stubOwnUserRow(true);

        UUID patientId = provisioner.ensureSelfPatientProfile(ACCOUNT);

        assertEquals(ACCOUNT, patientId);
        verify(jdbc, never()).update(
                contains("INSERT INTO users.users"),
                any(), any(), any(), any()
        );
        verifyLinkInserted(ACCOUNT);
    }

    /**
     * Аккаунт без пациентского профиля (роль выдана SQL-ом): создаётся
     * строка пациента ровно как при регистрации пациента — пустые имя и
     * фамилия в шифротексте, surname_hash пустой, затем связь {@code 'self'}.
     */
    @Test
    void missingProfileCreatesPatientRowAndLink() {
        stubNoLink();
        stubOwnUserRow(false);
        stubDoctorProfile(null);

        UUID patientId = provisioner.ensureSelfPatientProfile(ACCOUNT);

        assertEquals(ACCOUNT, patientId);
        verify(jdbc).update(
                contains("INSERT INTO users.users"),
                eq(ACCOUNT),
                eq("enc:"),
                eq("enc:"),
                isNull()
        );
        verifyLinkInserted(ACCOUNT);
    }

    /** Профиль врача заполнен — имя пациента берётся оттуда, а не пустое. */
    @Test
    void clinicianNameFillsNewPatientRow() {
        stubNoLink();
        stubOwnUserRow(false);
        stubDoctorProfile("Ирина Волкова");

        provisioner.ensureSelfPatientProfile(ACCOUNT);

        verify(jdbc).update(
                contains("INSERT INTO users.users"),
                eq(ACCOUNT),
                eq("enc:Ирина Волкова"),
                eq("enc:"),
                eq("name-hash")
        );
    }

    /** {@code null} — не аккаунт: ни запросов, ни записи. */
    @Test
    void nullAccountIsNoop() {
        assertNull(provisioner.ensureSelfPatientProfile(null));

        verifyNoInteractions(jdbc);
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private void stubLinkedPatient(UUID patientId) {
        when(jdbc.query(
                contains("account_patient_links"),
                ArgumentMatchers.<RowMapper<UUID>>any(),
                any()
        )).thenReturn(List.of(patientId));
    }

    @SuppressWarnings("unchecked")
    private void stubNoLink() {
        when(jdbc.query(
                contains("account_patient_links"),
                ArgumentMatchers.<RowMapper<UUID>>any(),
                any()
        )).thenReturn(List.of());
    }

    private void stubOwnUserRow(boolean exists) {
        when(jdbc.queryForObject(contains("FROM users.users"), eq(Boolean.class), any()))
                .thenReturn(exists);
    }

    /** Имени в профиле врача нет («нет профиля» и «профиль пуст» — одно и то же). */
    @SuppressWarnings("unchecked")
    private void stubDoctorProfile(String name) {
        when(jdbc.query(
                contains("doctor_profiles"),
                ArgumentMatchers.<RowMapper<String>>any(),
                any()
        )).thenReturn(name == null ? List.of() : List.of(name));
    }

    private void verifyLinkInserted(UUID patientId) {
        verify(jdbc).update(
                contains("INSERT INTO users.account_patient_links"),
                eq(ACCOUNT),
                eq(patientId)
        );
    }
}
