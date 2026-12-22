package it.gavia.sostitutoincloud.dto.dashboard;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Le serie del grafico ricavi in un mese, per una vista ("Documenti emessi" o "Prenotazioni")
 * o come differenza tra le due. Tutti gli importi dei servizi PM sono imponibili (IVA esclusa);
 * l'IVA della provvigione è a parte.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SerieRicaviDTO {

    /** Canone del proprietario (ricevute; nella vista prenotazioni booking.owner_net_amount). */
    private BigDecimal ricaviOw;
    /** Ritenute d'acconto (registro ritenute; nella vista prenotazioni booking.withholding_amount). */
    private BigDecimal ritenute;
    /** Voce commissione_pm, imponibile. */
    private BigDecimal provvigionePmImponibile;
    /** IVA della voce commissione_pm (0 per il forfettario). */
    private BigDecimal provvigionePmIva;
    /** Voce commissione_ota, imponibile. */
    private BigDecimal commissioniOta;
    /** Voci pulizie e cambio_biancheria, imponibile. */
    private BigDecimal pulizie;
    /** Altre voci in fattura PM (extra, bollo fuori campo, ...), imponibile. */
    private BigDecimal altriRiaddebiti;

    public static SerieRicaviDTO zero() {
        return SerieRicaviDTO.builder()
                .ricaviOw(BigDecimal.ZERO).ritenute(BigDecimal.ZERO)
                .provvigionePmImponibile(BigDecimal.ZERO).provvigionePmIva(BigDecimal.ZERO)
                .commissioniOta(BigDecimal.ZERO).pulizie(BigDecimal.ZERO).altriRiaddebiti(BigDecimal.ZERO)
                .build();
    }

    /** Differenza campo per campo: this − altra. */
    public SerieRicaviDTO meno(SerieRicaviDTO altra) {
        return SerieRicaviDTO.builder()
                .ricaviOw(ricaviOw.subtract(altra.ricaviOw))
                .ritenute(ritenute.subtract(altra.ritenute))
                .provvigionePmImponibile(provvigionePmImponibile.subtract(altra.provvigionePmImponibile))
                .provvigionePmIva(provvigionePmIva.subtract(altra.provvigionePmIva))
                .commissioniOta(commissioniOta.subtract(altra.commissioniOta))
                .pulizie(pulizie.subtract(altra.pulizie))
                .altriRiaddebiti(altriRiaddebiti.subtract(altra.altriRiaddebiti))
                .build();
    }
}
