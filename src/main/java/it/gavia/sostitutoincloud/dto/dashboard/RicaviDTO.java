package it.gavia.sostitutoincloud.dto.dashboard;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Grafico ricavi della dashboard (GET /api/dashboard/ricavi): entrambe le viste, mese per mese. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RicaviDTO {

    /** "12m" (ultimi 12 mesi, default) oppure l'anno, es. "2026". */
    private String periodo;
    /** Primo e ultimo mese mostrati, "yyyy-MM" inclusi. */
    private String da;
    private String a;
    /** Anni selezionabili: quelli con documenti emessi, dal più recente. */
    private List<Integer> anniDisponibili;
    /** True se il tenant è in regime forfettario (RF19): IVA della provvigione sempre 0. */
    private boolean forfettario;
    private List<RicaviMeseDTO> mesi;
}
