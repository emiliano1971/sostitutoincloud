package it.gavia.sostitutoincloud.util;

/**
 * Città dell'ospite (booking.guest_citta, migration 041): Comune della Sede del cessionario
 * straniero nell'XML SDI. I file OTA usano segnaposto come "." o "-" per il dato assente.
 */
public final class CittaUtils {

    /** Lunghezza della colonna booking.guest_citta. */
    public static final int MAX_CITTA = 100;

    private CittaUtils() {}

    /**
     * Città normalizzata: spazi esterni tolti e troncata a {@link #MAX_CITTA}. null se il valore
     * è null, vuoto o privo di lettere ("." , "-", "0"): conta come città mancante.
     */
    public static String normalizza(String valore) {
        if (valore == null) return null;
        String v = valore.trim().replaceAll("\\s+", " ");
        if (v.codePoints().noneMatch(Character::isLetter)) return null;
        return v.length() > MAX_CITTA ? v.substring(0, MAX_CITTA).trim() : v;
    }
}
