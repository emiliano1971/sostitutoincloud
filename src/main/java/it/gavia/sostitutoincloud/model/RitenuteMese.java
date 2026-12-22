package it.gavia.sostitutoincloud.model;

import java.math.BigDecimal;
import java.time.YearMonth;

/**
 * Ritenute del registro per periodo di competenza (grafico ricavi della dashboard).
 *
 * @param ritenute                  somma delle righe del mese: stornate escluse, crediti d'imposta da
 *                                  NDC (negativi, compensati o no) nel mese della NDC
 * @param ritenuteRicevuteAnnullate parte di {@code ritenute} che viene da ricevute annullate
 * @param ricevuteAnnullate         numero di quelle righe
 */
public record RitenuteMese(YearMonth mese, BigDecimal ritenute, BigDecimal ritenuteRicevuteAnnullate,
                           int ricevuteAnnullate) {
}
