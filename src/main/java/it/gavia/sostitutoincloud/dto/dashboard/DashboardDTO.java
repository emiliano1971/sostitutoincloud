package it.gavia.sostitutoincloud.dto.dashboard;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DashboardDTO {

    private Integer bookingsDaCompletare;
    private Integer bookingsInPenale;
    /** Prenotazioni 'ready' con check-out passato e senza fattura PM. */
    private Integer prenotazioniDaFatturare;
    /** Fatture PM e NDC in draft/ready trasmissibili allo SDI (escluse stornate e NDC su fatture non inviate). */
    private Integer fattureDaInviareSDI;
    /** tenant_settings.sdi_abilitato: false = fattureDaInviareSDI a 0 e card "SDI disabilitato". */
    private Boolean sdiAbilitato;
    private Integer f24DaGenerare;
    private Integer liquidazioniPending;
    private BigDecimal ricaviMeseCorrente;
    private BigDecimal ricaviMesePrecedente;
    private List<MensileDTO> ricaviUltimi12Mesi;
    /** Card "Fatturazione elettronica": solo per TENANT_ADMIN, altrimenti null (assente nel JSON). */
    private SdiRiepilogoDTO sdi;
}
