package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.service.BookingImportService.GuestData;
import it.gavia.sostitutoincloud.service.BookingImportService.SceltaDestinatario;
import it.gavia.sostitutoincloud.util.CittaUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Scelta dell'ospite destinatario tra quelli del file ospiti (BookingImportService.scegliDestinatario)
 * e normalizzazione della città (CittaUtils). Test puri, senza Spring né DB.
 */
class BookingImportDestinatarioTest {

    private static GuestData ospite(String nome, String cognome, String tipo) {
        return GuestData.builder().firstName(nome).lastName(cognome).tipoAlloggiato(tipo).build();
    }

    @Test
    @DisplayName("Nome uguale al cliente: vince anche su capo famiglia, in qualsiasi ordine e senza accenti")
    void nomeUgualeAlCliente() {
        GuestData capo = ospite("Hans", "Müller", "Capo famiglia");
        GuestData cliente = ospite("Tomáš", "Novák", "Familiare");
        SceltaDestinatario s = BookingImportService.scegliDestinatario(List.of(capo, cliente), "NOVAK, Tomas");
        assertSame(cliente, s.ospite());
        assertEquals(BookingImportService.CRITERIO_CLIENTE, s.criterio());
        assertFalse(s.ripiego());
        assertEquals(2, s.numeroOspiti());
    }

    @Test
    @DisplayName("Nessun nome uguale: capo famiglia, anche come codice Alloggiati 17")
    void capoFamiglia() {
        GuestData primo = ospite("Anna", "Bianchi", "Familiare");
        GuestData capo = ospite("Luca", "Bianchi", "Capo Famiglia");
        SceltaDestinatario s = BookingImportService.scegliDestinatario(List.of(primo, capo), "Mario Rossi");
        assertSame(capo, s.ospite());
        assertEquals(BookingImportService.CRITERIO_CAPO_FAMIGLIA, s.criterio());
        assertFalse(s.ripiego());

        GuestData codice17 = ospite("Luca", "Verdi", "17");
        assertSame(codice17, BookingImportService.scegliDestinatario(List.of(primo, codice17), null).ospite());
    }

    @Test
    @DisplayName("Capo gruppo (testo o codice 18)")
    void capoGruppo() {
        GuestData membro = ospite("Pia", "Neri", "Membro gruppo");
        GuestData capo = ospite("Ugo", "Neri", "capogruppo");
        SceltaDestinatario s = BookingImportService.scegliDestinatario(List.of(membro, capo), "");
        assertSame(capo, s.ospite());
        assertEquals(BookingImportService.CRITERIO_CAPO_GRUPPO, s.criterio());
        assertEquals(BookingImportService.CRITERIO_CAPO_GRUPPO, BookingImportService.tipoCapo("18"));
        assertNull(BookingImportService.tipoCapo("Ospite individuale"));
        assertNull(BookingImportService.tipoCapo("16"));
    }

    @Test
    @DisplayName("Ripiego: primo ospite del file, segnalato")
    void ripiego() {
        GuestData primo = ospite("Anna", "Bianchi", "Familiare");
        GuestData secondo = ospite("Luca", "Bianchi", null);
        SceltaDestinatario s = BookingImportService.scegliDestinatario(List.of(primo, secondo), "Mario Rossi");
        assertSame(primo, s.ospite());
        assertEquals(BookingImportService.CRITERIO_PRIMO, s.criterio());
        assertTrue(s.ripiego());
    }

    @Test
    @DisplayName("Un solo ospite: è lui, senza ripiego; nessun ospite: null")
    void unicoONessuno() {
        GuestData unico = ospite("Anna", "Bianchi", null);
        SceltaDestinatario s = BookingImportService.scegliDestinatario(List.of(unico), "Mario Rossi");
        assertSame(unico, s.ospite());
        assertEquals(BookingImportService.CRITERIO_UNICO, s.criterio());
        assertFalse(s.ripiego());
        assertNull(BookingImportService.scegliDestinatario(List.of(), "Mario Rossi"));
        assertNull(BookingImportService.scegliDestinatario(null, "Mario Rossi"));
    }

    @Test
    @DisplayName("Città: '.' e valori senza lettere contano come mancanti")
    void cittaNormalizzata() {
        assertNull(CittaUtils.normalizza(null));
        assertNull(CittaUtils.normalizza(""));
        assertNull(CittaUtils.normalizza("."));
        assertNull(CittaUtils.normalizza(" - "));
        assertNull(CittaUtils.normalizza("00100"));
        assertEquals("Paris", CittaUtils.normalizza("  Paris "));
        assertEquals("Saint Gallen", CittaUtils.normalizza("Saint   Gallen"));
        assertEquals(CittaUtils.MAX_CITTA, CittaUtils.normalizza("a".repeat(150)).length());
    }
}
