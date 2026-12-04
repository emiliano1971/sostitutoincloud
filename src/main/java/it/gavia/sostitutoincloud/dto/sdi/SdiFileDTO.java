package it.gavia.sostitutoincloud.dto.sdi;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** File XML SDI restituito per il download: nome e contenuto. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SdiFileDTO {

    private String nomeFile;
    private byte[] contenuto;
    /**
     * Avvisi per il download (header X-Sdi-Avviso): motivo per cui lo SDI scarterebbe il file
     * (dati ospite) e testi adattati al tracciato. Solo avviso, il file è generato.
     */
    private String avviso;
    /** Solo la parte sui testi adattati / caratteri non ammessi (compresa in avviso), per lo ZIP. */
    private String avvisoTesto;
}
