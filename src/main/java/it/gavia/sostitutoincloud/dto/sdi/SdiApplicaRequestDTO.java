package it.gavia.sostitutoincloud.dto.sdi;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Body di POST /api/documents/{id}/sdi-esito/applica: la notifica scelta dall'elenco. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SdiApplicaRequestDTO {
    /** Nome del file di notifica, es. IT12345678901_EAAAL_RC_001.xml */
    private String file;
}
