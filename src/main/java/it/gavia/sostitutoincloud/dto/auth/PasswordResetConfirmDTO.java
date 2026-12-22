package it.gavia.sostitutoincloud.dto.auth;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * Conferma del reset con il token ricevuto per email.
 * Validazione (token presente, password min 8 caratteri) nel PasswordResetService.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PasswordResetConfirmDTO {

    /** Obbligatorio — 64 caratteri esadecimali. */
    @ToString.Exclude
    private String token;

    /** Obbligatorio — minimo 8 caratteri. */
    @ToString.Exclude
    private String newPassword;
}
