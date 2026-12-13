package org.backend;

import org.backend.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Веб-регистрация специалиста при <b>включённом</b> флаге стенда
 * ({@code app.auth.role-registration-enabled=true}).
 *
 * Отдельный Spring-контекст, потому что флаг читается через
 * {@code @Value} при создании бинов: менять его на лету нельзя, а
 * {@link AuthProfileIT} проверяет противоположный режим (по умолчанию).
 * База — та же тестовая {@code healthdiary_test} (профиль {@code test}).
 *
 * Проверяется главное: аккаунт с ролью специалиста создаётся, роль
 * действительно лежит в {@code users.account_roles}, пациентская роль
 * сохранена, вход работает, а мусорных строк после теста не остаётся —
 * аккаунты удаляются через штатный {@code DELETE /api/auth/account/{id}}.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.auth.role-registration-enabled=true"
)
@ActiveProfiles("test")
class AuthRoleRegistrationIT {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    /** Страховка от случайного запуска на рабочей базе (как в AuthProfileIT). */
    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @BeforeEach
    void configureHttpClient() {
        assertThat(datasourceUrl)
                .as("Интеграционные тесты пишут в базу, поэтому идут только в тестовую "
                        + "(healthdiary_test). Рабочая база DB не должна появляться в "
                        + "spring.datasource.url — см. backend-platform/src/test/resources/"
                        + "application-test.properties и db/README.md")
                .doesNotEndWith("/DB");
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    private String base() {
        return "http://localhost:" + port;
    }

    /** Роли аккаунта из users.account_roles — источник истины для кабинета. */
    private List<String> rolesOf(UUID accountId) {
        return jdbc.queryForList(
                "SELECT role_code FROM users.account_roles WHERE account_id = ?",
                String.class,
                accountId
        );
    }

    @Test
    void clinicianRegistrationGrantsRoleAndKeepsPatient() {
        registerGrantsRole("clinician");
    }

    @Test
    void surveyArchitectRegistrationGrantsRoleAndKeepsPatient() {
        registerGrantsRole("survey_architect");
    }

    /**
     * Регистрация с ролью специалиста: нейтральный ответ без токена,
     * обе роли в {@code users.account_roles}, вход работает.
     */
    private void registerGrantsRole(String role) {
        String id = UUID.randomUUID().toString();
        String email = "it_roleon_" + id.substring(0, 8) + "@test.ru";
        String password = "Test12345";

        ResponseEntity<Map> register = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of("id", id, "email", email, "password", password,
                        "displayName", "Специалист " + role, "role", role),
                Map.class
        );

        assertThat(register.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(register.getBody().get("message")).isEqualTo(AuthService.REGISTER_COMPLETED);
        assertThat(register.getBody()).doesNotContainKey("token");

        UUID accountId = UUID.fromString(id);
        assertThat(rolesOf(accountId))
                .as("роль %s выдана вместе с patient", role)
                .containsExactlyInAnyOrder("patient", role);

        // Вход отдельным запросом — регистрация токена не выдаёт.
        ResponseEntity<Map> login = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", password),
                Map.class
        );
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(login.getBody().get("token")).isNotNull();

        // Уборка: аккаунт удаляется штатным эндпоинтом, роли — каскадом.
        deleteAccount(id, (String) login.getBody().get("token"), password);
        assertThat(rolesOf(accountId)).isEmpty();
    }

    /** При включённом флаге публичный эндпоинт говорит enabled=true. */
    @Test
    void registrationOptionsReportEnabled() {
        ResponseEntity<Map> options = rest.getForEntity(
                base() + "/api/auth/registration-options",
                Map.class
        );

        assertThat(options.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(options.getBody().get("enabled")).isEqualTo(true);
        assertThat(options.getBody().get("roles")).isEqualTo(List.of(
                Map.of("code", "clinician", "label", "Врач"),
                Map.of("code", "survey_architect", "label", "Архитектор опросов")
        ));
    }

    /** Удаление аккаунта по токену и паролю — общий шаг тестов. */
    private void deleteAccount(String accountId, String token, String password) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        ResponseEntity<Void> delete = rest.exchange(
                base() + "/api/auth/account/" + accountId,
                HttpMethod.DELETE,
                new HttpEntity<>(Map.of("password", password), headers),
                Void.class
        );
        assertThat(delete.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }
}
