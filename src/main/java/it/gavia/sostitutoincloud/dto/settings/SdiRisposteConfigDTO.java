package it.gavia.sostitutoincloud.dto.settings;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Verifica automatica delle risposte SDI di un tenant (migration 046), per la card del
 * super_admin (GET/PUT /api/admin/tenants/{id}/sdi-risposte). In PUT {@code ultima} è ignorato.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SdiRisposteConfigDTO {

    private Boolean auto;
    /** Minuti tra due verifiche, minimo 5. */
    private Integer intervalloMin;
    /** Ultima esecuzione (job o pulsante); assente se mai eseguita. Solo in lettura. */
    private SdiRisposteEsecuzioneDTO ultima;
}
