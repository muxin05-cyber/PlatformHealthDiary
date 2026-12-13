package org.backend.dto;

import lombok.Data;

import java.util.UUID;

@Data
public class ChangePasswordRequestDto {
    private UUID accountId;
    private String currentPassword;
    private String newPassword;
}
