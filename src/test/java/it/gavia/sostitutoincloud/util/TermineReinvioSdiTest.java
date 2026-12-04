package it.gavia.sostitutoincloud.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Termine di reinvio dopo uno scarto SDI con la configurazione attuale: 5 giorni lavorativi
 * (weekend e festività nazionali esclusi), evidenza da 2 giorni rimanenti.
 */
class TermineReinvioSdiTest {

    private static LocalDate d(String iso) {
        return LocalDate.parse(iso);
    }

    @Test
    @DisplayName("Configurazione: 5 giorni lavorativi, soglia 2, unità 'giorni lav.'")
    void configurazione() {
        assertEquals(TermineReinvioSdi.Conteggio.LAVORATIVI, TermineReinvioSdi.CONTEGGIO);
        assertEquals(5, TermineReinvioSdi.GIORNI_TERMINE);
        assertEquals(2, TermineReinvioSdi.SOGLIA_URGENZA);
        assertEquals("giorni lav.", TermineReinvioSdi.unita());
    }

    @Test
    @DisplayName("Scarto di venerdì: salta weekend e Immacolata (8/12)")
    void weekendEFestivitaFissa() {
        LocalDate scarto = d("2026-12-04");   // venerdì
        assertEquals(d("2026-12-14"), TermineReinvioSdi.scadenza(scarto));
        assertEquals(0, TermineReinvioSdi.giorniTrascorsi(scarto, scarto));
        assertEquals(0, TermineReinvioSdi.giorniTrascorsi(scarto, d("2026-12-06")), "sabato e domenica non contano");
        assertEquals(1, TermineReinvioSdi.giorniTrascorsi(scarto, d("2026-12-08")), "l'8 dicembre non conta");
        assertEquals(3, TermineReinvioSdi.giorniRimanenti(scarto, d("2026-12-09")));
        assertFalse(TermineReinvioSdi.urgente(scarto, d("2026-12-09")));
        assertEquals(2, TermineReinvioSdi.giorniRimanenti(scarto, d("2026-12-10")));
        assertTrue(TermineReinvioSdi.urgente(scarto, d("2026-12-10")), "soglia: 2 giorni rimanenti");
        assertEquals(0, TermineReinvioSdi.giorniRimanenti(scarto, d("2026-12-14")), "scade oggi");
        assertEquals(-1, TermineReinvioSdi.giorniRimanenti(scarto, d("2026-12-15")), "termine superato");
        assertTrue(TermineReinvioSdi.urgente(scarto, d("2026-12-15")));
    }

    @Test
    @DisplayName("Scarto in un giorno non lavorativo (sabato): si conta dal lunedì")
    void scartoDiSabato() {
        assertEquals(d("2026-12-14"), TermineReinvioSdi.scadenza(d("2026-12-05")));
    }

    @Test
    @DisplayName("Pasquetta calcolata: Pasqua 2024/2025/2026/2027 e lunedì dell'Angelo escluso")
    void pasquetta() {
        assertEquals(d("2024-03-31"), TermineReinvioSdi.pasqua(2024));
        assertEquals(d("2025-04-20"), TermineReinvioSdi.pasqua(2025));
        assertEquals(d("2026-04-05"), TermineReinvioSdi.pasqua(2026));
        assertEquals(d("2027-03-28"), TermineReinvioSdi.pasqua(2027));
        assertFalse(TermineReinvioSdi.lavorativo(d("2026-04-06")));
        // Giovedì 2/4/2026: ven 3 (1), lun 6 Pasquetta, mar 7..ven 10 (2..5)
        assertEquals(d("2026-04-10"), TermineReinvioSdi.scadenza(d("2026-04-02")));
    }

    @Test
    @DisplayName("Festività fisse nazionali non lavorative")
    void festivitaFisse() {
        for (String f : new String[]{"2027-01-01", "2027-01-06", "2027-04-26", "2027-05-03", "2027-06-02",
                "2027-08-16", "2027-11-01", "2027-12-08", "2027-12-27"}) {
            // Festività che cadono in settimana, più alcuni lunedì feriali di controllo
            LocalDate g = d(f);
            boolean festa = switch (f) {
                case "2027-01-01", "2027-01-06", "2027-06-02", "2027-11-01", "2027-12-08" -> true;
                default -> false;
            };
            assertEquals(!festa, TermineReinvioSdi.lavorativo(g), f);
        }
        assertFalse(TermineReinvioSdi.lavorativo(d("2026-04-25")), "sabato e Liberazione");
        assertFalse(TermineReinvioSdi.lavorativo(d("2028-04-25")), "25 aprile");
        assertFalse(TermineReinvioSdi.lavorativo(d("2029-05-01")), "1 maggio");
        assertFalse(TermineReinvioSdi.lavorativo(d("2029-08-15")), "Ferragosto");
        assertFalse(TermineReinvioSdi.lavorativo(d("2028-12-25")), "Natale");
        assertFalse(TermineReinvioSdi.lavorativo(d("2028-12-26")), "Santo Stefano");
    }
}
