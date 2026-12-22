package it.gavia.sostitutoincloud.dto;

import it.gavia.sostitutoincloud.dto.auth.ChangePasswordDTO;
import it.gavia.sostitutoincloud.dto.auth.ForceChangePasswordDTO;
import it.gavia.sostitutoincloud.dto.auth.LoginRequestDTO;
import it.gavia.sostitutoincloud.dto.auth.LoginResponseDTO;
import it.gavia.sostitutoincloud.dto.auth.PasswordResetConfirmDTO;
import it.gavia.sostitutoincloud.dto.user.UtenteCreateDTO;
import it.gavia.sostitutoincloud.model.Utente;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Il toString() generato da Lombok non deve contenere password, hash, JWT o token di reset:
 * qualunque log che stampi l'oggetto (anche di librerie) li esporrebbe. I campi non segreti
 * restano, così il toString resta utile.
 */
class ToStringSenzaSegretiTest {

    private static final String SEGRETO = "Segreto-Noto-123";
    private static final String ALTRO = "Altro-Segreto-456";

    private static void senzaSegreti(Object o, String visibile) {
        String s = o.toString();
        assertFalse(s.contains(SEGRETO), o.getClass().getSimpleName() + ".toString() contiene un segreto");
        assertFalse(s.contains(ALTRO), o.getClass().getSimpleName() + ".toString() contiene un segreto");
        if (visibile != null) {
            assertTrue(s.contains(visibile), o.getClass().getSimpleName() + ".toString() perde i campi non segreti");
        }
    }

    @Test
    @DisplayName("DTO di autenticazione: password, JWT e token di reset esclusi dal toString")
    void dtoAutenticazione() {
        senzaSegreti(new LoginRequestDTO("a@test.it", SEGRETO), "a@test.it");
        senzaSegreti(LoginResponseDTO.builder().token(SEGRETO).mustChangePassword(true).build(), "mustChangePassword=true");
        senzaSegreti(PasswordResetConfirmDTO.builder().token(SEGRETO).newPassword(ALTRO).build(), null);
        senzaSegreti(ChangePasswordDTO.builder().currentPassword(SEGRETO).newPassword(ALTRO).build(), null);
        senzaSegreti(new ForceChangePasswordDTO(SEGRETO), null);
    }

    @Test
    @DisplayName("Creazione utente e modello Utente: password, hash e token di reset esclusi dal toString")
    void utente() {
        senzaSegreti(new UtenteCreateDTO("a@test.it", "Mario", "Rossi", SEGRETO, "pm_user", null), "a@test.it");
        senzaSegreti(Utente.builder().id(7).email("a@test.it").passwordHash(SEGRETO).resetToken(ALTRO).build(), "a@test.it");
    }
}
