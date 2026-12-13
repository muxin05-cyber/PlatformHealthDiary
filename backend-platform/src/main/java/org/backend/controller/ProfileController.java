package org.backend.controller;

import org.backend.dto.ProfileDto;
import org.backend.service.ProfileService;
import org.backend.service.ProfileVersion;
import org.backend.service.SurveyAccessGuard;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Профиль пациента.
 *
 * Версия профиля ездит в {@code ETag} (GET/PUT) и {@code If-Match} (PUT):
 * значение — {@code users.patient_profiles.updated_at} в epoch millis,
 * то же, что {@code ProfileDto.updatedAt}. PUT без версии при уже
 * существующем профиле — {@code 428}, устаревшая версия — {@code 412},
 * см. {@link ProfileService#putProfile}.
 */
@RestController
@RequestMapping("api/profile")
public class ProfileController {

    private final ProfileService profileService;
    private final SurveyAccessGuard accessGuard;

    public ProfileController(ProfileService profileService, SurveyAccessGuard accessGuard) {
        this.profileService = profileService;
        this.accessGuard = accessGuard;
    }

    @GetMapping("{accountId}")
    public ResponseEntity<ProfileDto> getProfile(
            @PathVariable UUID accountId,
            @RequestAttribute("accountId") UUID tokenAccountId
    ) {
        accessGuard.requireSameAccount(tokenAccountId, accountId);

        ProfileDto dto = profileService.getProfile(accountId);

        return withVersion(dto);
    }

    @PutMapping("{accountId}")
    public ResponseEntity<ProfileDto> putProfile(
            @PathVariable UUID accountId,
            @RequestBody ProfileDto dto,
            /*
             * В отсутствие строки профиля (первый PUT) заголовок не нужен,
             * поэтому required = false: 428 для существующего профиля
             * поднимает сервис, чтобы ответ шёл в общем формате
             * {"error": "..."} и с понятным текстом.
             */
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestAttribute("accountId") UUID tokenAccountId
    ) {
        accessGuard.requireSameAccount(tokenAccountId, accountId);

        ProfileDto saved = profileService.putProfile(accountId, dto, ifMatch);

        return withVersion(saved);
    }

    /**
     * Ответ с версией в {@code ETag}: клиент запоминает её и присылает
     * обратно в {@code If-Match} при следующем PUT.
     */
    private ResponseEntity<ProfileDto> withVersion(ProfileDto dto) {
        return ResponseEntity
                .ok()
                .header("ETag", ProfileVersion.of(dto.getUpdatedAt()).toETag())
                .body(dto);
    }
}
