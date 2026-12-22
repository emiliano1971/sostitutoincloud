package it.gavia.sostitutoincloud.service;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Regola unica "prenotazione senza ricevuta / senza fattura", usata dalla tabella di confronto
 * del grafico ricavi (DashboardRicaviService) e dal filtro documenti= della lista prenotazioni
 * (BookingService): i due numeri devono coincidere.
 *
 * <p>Contano solo le prenotazioni che i documenti li dovrebbero avere: stornate e cancellate
 * escluse (come i ricavi della dashboard). Documento attivo = non annullato.
 */
public final class RegolaSenzaDocumento {

    public static final String SENZA_RICEVUTA = "senza_ricevuta";
    public static final String SENZA_FATTURA = "senza_fattura";
    public static final Set<String> STATI_ESCLUSI = Set.of("stornata", "cancelled");

    private RegolaSenzaDocumento() { }

    /** Valori validi del filtro (separati da virgola, maiuscole e spazi ignorati); gli altri sono scartati. */
    public static Set<String> valori(String filtro) {
        if (filtro == null || filtro.isBlank()) return Set.of();
        return Arrays.stream(filtro.split(","))
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .filter(s -> SENZA_RICEVUTA.equals(s) || SENZA_FATTURA.equals(s))
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * True se la prenotazione manca di almeno uno dei documenti richiesti dal filtro
     * (più valori = basta che ne manchi uno).
     */
    public static boolean corrisponde(Set<String> filtri, String codiceStatoPrenotazione,
                                      boolean haRicevuta, boolean haFattura) {
        if (filtri.isEmpty() || STATI_ESCLUSI.contains(codiceStatoPrenotazione)) return false;
        return (filtri.contains(SENZA_RICEVUTA) && !haRicevuta)
                || (filtri.contains(SENZA_FATTURA) && !haFattura);
    }
}
