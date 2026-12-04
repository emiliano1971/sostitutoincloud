package it.gavia.sostitutoincloud.util;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.Set;

/**
 * Termine per correggere e ritrasmettere allo SDI una fattura scartata (notifica NS).
 *
 * <p>UNICO PUNTO da cambiare: tipo di conteggio, durata del termine e soglia di evidenza.
 * La circolare AdE 13/E/2018 parla di «cinque giorni» dalla notifica di scarto senza dire se
 * di calendario o lavorativi: i giorni lavorativi sono una scelta prudente da verificare con
 * il commercialista. Cambiando {@link #CONTEGGIO} cambia anche l'unità mostrata in dashboard
 * ({@link #unita()}).
 *
 * <p>Convenzioni: il giorno dello scarto è il giorno 0; i giorni trascorsi sono quelli contati
 * in (scarto, oggi]; il termine scade il {@link #GIORNI_TERMINE}-esimo giorno contato dopo lo
 * scarto. Rimanenti 0 = scade oggi; negativi = termine superato.
 */
public final class TermineReinvioSdi {

    public enum Conteggio { LAVORATIVI, CALENDARIO }

    /** Tipo di conteggio dei giorni. */
    public static final Conteggio CONTEGGIO = Conteggio.LAVORATIVI;
    /** Durata del termine di reinvio. */
    public static final int GIORNI_TERMINE = 5;
    /** Evidenza forte (pulsazione) quando i giorni rimanenti sono pari o inferiori a questa soglia. */
    public static final int SOGLIA_URGENZA = 2;

    /** Festività nazionali a data fissa (la Pasquetta è calcolata). */
    private static final Set<MonthDay> FESTIVITA_FISSE = Set.of(
            MonthDay.of(1, 1), MonthDay.of(1, 6), MonthDay.of(4, 25), MonthDay.of(5, 1),
            MonthDay.of(6, 2), MonthDay.of(8, 15), MonthDay.of(11, 1), MonthDay.of(12, 8),
            MonthDay.of(12, 25), MonthDay.of(12, 26));

    private TermineReinvioSdi() { }

    /** Unità per i testi ("scade tra N giorni lav."). */
    public static String unita() {
        return CONTEGGIO == Conteggio.LAVORATIVI ? "giorni lav." : "giorni";
    }

    /** Giorni contati in (scarto, oggi]; 0 se oggi non è dopo lo scarto. */
    public static int giorniTrascorsi(LocalDate scarto, LocalDate oggi) {
        int n = 0;
        for (LocalDate d = scarto.plusDays(1); !d.isAfter(oggi); d = d.plusDays(1)) {
            if (conta(d)) n++;
        }
        return n;
    }

    /** Giorni rimanenti al termine: 0 = scade oggi, negativo = superato. */
    public static int giorniRimanenti(LocalDate scarto, LocalDate oggi) {
        return GIORNI_TERMINE - giorniTrascorsi(scarto, oggi);
    }

    /** Ultimo giorno utile per il reinvio. */
    public static LocalDate scadenza(LocalDate scarto) {
        LocalDate d = scarto;
        int contati = 0;
        while (contati < GIORNI_TERMINE) {
            d = d.plusDays(1);
            if (conta(d)) contati++;
        }
        return d;
    }

    /** Termine vicino (rimanenti ≤ soglia) o superato. */
    public static boolean urgente(LocalDate scarto, LocalDate oggi) {
        return giorniRimanenti(scarto, oggi) <= SOGLIA_URGENZA;
    }

    private static boolean conta(LocalDate d) {
        return CONTEGGIO == Conteggio.CALENDARIO || lavorativo(d);
    }

    /** Lunedì-venerdì, escluse le festività nazionali (Pasquetta compresa; patrono escluso). */
    static boolean lavorativo(LocalDate d) {
        DayOfWeek g = d.getDayOfWeek();
        if (g == DayOfWeek.SATURDAY || g == DayOfWeek.SUNDAY) return false;
        if (FESTIVITA_FISSE.contains(MonthDay.from(d))) return false;
        return !d.equals(pasqua(d.getYear()).plusDays(1));
    }

    /** Domenica di Pasqua (calendario gregoriano, algoritmo di Meeus/Jones/Butcher). */
    static LocalDate pasqua(int anno) {
        int a = anno % 19, b = anno / 100, c = anno % 100, d = b / 4, e = b % 4;
        int f = (b + 8) / 25, g = (b - f + 1) / 3, h = (19 * a + b - d - g + 15) % 30;
        int i = c / 4, k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451;
        int mese = (h + l - 7 * m + 114) / 31, giorno = (h + l - 7 * m + 114) % 31 + 1;
        return LocalDate.of(anno, mese, giorno);
    }
}
