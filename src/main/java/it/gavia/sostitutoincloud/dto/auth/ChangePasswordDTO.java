package it.gavia.sostitutoincloud.dto.auth;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * Cambio password per utente già autenticato.
 * Validazione (password corrente corretta, nuova min 8 caratteri) nel PasswordResetService.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChangePasswordDTO {

    /** Obbligatorio. */
    @ToString.Exclude
    private String currentPassword;

    /** Obbligatorio — minimo 8 caratteri. */
    @ToString.Exclude
    private String newPassword;
}
