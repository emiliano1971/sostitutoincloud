package it.gavia.sostitutoincloud.dto.lookup;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Nazione attiva per i select "Paese" dell'ospite. iso2 null = paese senza codice ISO. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NazioneDTO {
    private String codiceIstat;
    private String iso2;
    private String nomeIt;
    private String nomeEn;
}
