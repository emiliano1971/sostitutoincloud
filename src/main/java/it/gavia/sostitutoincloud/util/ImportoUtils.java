package it.gavia.sostitutoincloud.util;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * Importi in euro per i testi destinati all'utente (avvisi, audit): virgola decimale, punto per
 * le migliaia, sempre due decimali.
 */
public final class ImportoUtils {

    private ImportoUtils() {
    }

    /** "€ 52,39", "€ 1.234,50"; null → "€ 0,00". Arrotondamento HALF_UP a 2 decimali. */
    public static String euro(BigDecimal v) {
        return "€ " + String.format(Locale.ITALY, "%,.2f", v != null ? v : BigDecimal.ZERO);
    }

    /**
     * Coda degli avvisi "F24 ricalcolato/aggiornato" sui crediti compensati, con la stessa regola di
     * F24Service.riallineaSaldo: credito > nuovo totale → rilasciati; credito = nuovo totale → saldo
     * zero e crediti compensati; credito < nuovo totale → saldo residuo. Nessun credito → "".
     */
    public static String testoCreditoSaldo(BigDecimal credito, BigDecimal nuovoTotale) {
        BigDecimal c = credito != null ? credito : BigDecimal.ZERO;
        BigDecimal t = nuovoTotale != null ? nuovoTotale : BigDecimal.ZERO;
        if (c.signum() <= 0) return "";
        int cmp = c.compareTo(t);
        if (cmp > 0) return "; i crediti compensati (" + euro(c) + ") verranno rilasciati";
        if (cmp == 0) return "; saldo da versare " + euro(BigDecimal.ZERO) + " (i crediti restano compensati)";
        return "; saldo da versare " + euro(t.subtract(c));
    }
}
