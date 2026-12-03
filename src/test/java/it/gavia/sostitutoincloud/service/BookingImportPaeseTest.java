package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.dto.importing.BookingImportPreviewDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportPreviewRowDTO;
import it.gavia.sostitutoincloud.dto.importing.ImportColumnMappingDTO;
import it.gavia.sostitutoincloud.dto.importing.ImportUploadResponseDTO;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Import, fase 2: paese della fattura dalla cittadinanza ("Nazionalità"), paese di nascita
 * ("Nazione") solo informativo, fallback dal "Paese viaggiatore", stati storici ignorati,
 * scelta dell'ospite destinatario e città. SOLO ANTEPRIMA: nessuna conferma, nulla a DB.
 */
@SpringBootTest
@ActiveProfiles("local")
@Transactional
class BookingImportPaeseTest {

    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final Integer TENANT_ID = 1;
    private static final String P = "TESTPAESE-" + System.currentTimeMillis() + "-";

    private static final String[] BOOKING_HEADERS = {
            "Id", "Stato", "Struttura", "Importo totale", "Adulti", "Arrivo", "Partenza", "Origine",
            "Cliente", "Paese viaggiatore", "Città"
    };
    private static final String[] GUEST_HEADERS = {
            "Id", "Tipo di ospite", "Nome", "Cognome", "Data di nascita", "Sesso", "Nazione", "Nazionalità", "Città"
    };

    @Autowired
    BookingImportService bookingImportService;

    private ImportUploadResponseDTO upload;
    private Map<String, BookingImportPreviewRowDTO> righe;

    private static byte[] xlsx(String[] headers, List<String[]> valori) throws IOException {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Foglio1");
            Row h = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) h.createCell(i).setCellValue(headers[i]);
            for (int r = 0; r < valori.size(); r++) {
                Row row = sheet.createRow(r + 1);
                for (int i = 0; i < valori.get(r).length; i++) row.createCell(i).setCellValue(valori.get(r)[i]);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static String[] prenotazione(String id, String cliente, String paese, String citta) {
        return new String[]{P + id, "CONFIRMADA", "Ca' Serenella", "300.00", "2",
                "2026-10-01", "2026-10-04", "Booking.com", cliente, paese, citta};
    }

    private static String[] ospite(String id, String tipo, String nome, String cognome,
                                   String nascita, String cittadinanza, String citta) {
        return new String[]{P + id, tipo, nome, cognome, "01/01/1980", "Uomo", nascita, cittadinanza, citta};
    }

    @BeforeEach
    void anteprima() throws Exception {
        byte[] prenotazioni = xlsx(BOOKING_HEADERS, List.of(
                prenotazione("A", "Tomáš Novák", "", ""),
                prenotazione("B", "Mario Rossi", "", ""),
                prenotazione("C", "Mario Rossi", "", "."),
                prenotazione("D", "Klaus Weber", "Germania", "Berlin"),
                prenotazione("E", "Arben Krasniqi", "", ""),
                prenotazione("F", "Marco Bianchi", "", "")));
        byte[] ospiti = xlsx(GUEST_HEADERS, List.of(
                // A: capo famiglia tedesco, ma il cliente è Novák (cittadinanza CZ, nato in Francia)
                ospite("A", "Capo famiglia", "Hans", "Müller", "100000216", "100000216", ""),
                ospite("A", "Familiare", "Tomas", "Novak", "100000215", "100000257", "Praha"),
                // B: nessun nome uguale → capo famiglia bulgaro
                ospite("B", "Familiare", "Anna", "Petrova", "100000100", "100000100", ""),
                ospite("B", "Capo famiglia", "Ivan", "Petrov", "100000209", "100000209", ""),
                // C: né nome né capo → ripiego sul primo; cittadinanza storica (URSS), città "."
                ospite("C", "Familiare", "Pavel", "Ivanov", ".", "100000802", "."),
                ospite("C", "Familiare", "Olga", "Ivanova", "", "100000802", ""),
                // D: nessun ospite nel file → fallback dal Paese viaggiatore
                // E: unico ospite, Kosovo (attivo senza ISO)
                ospite("E", "Ospite singolo", "Arben", "Krasniqi", "100000272", "100000272", "Prishtina"),
                // F: italiano
                ospite("F", "Ospite singolo", "Marco", "Bianchi", "100000100", "100000100", "")));

        upload = bookingImportService.uploadFiles(TENANT_ID,
                new MockMultipartFile("bookingFile", "prenotazioni.xlsx", XLSX_MIME, prenotazioni),
                new MockMultipartFile("guestFile", "ospiti.xlsx", XLSX_MIME, ospiti), 0);
        ImportColumnMappingDTO mapping = new ImportColumnMappingDTO();
        mapping.setBookingMapping(upload.getSuggestedBookingMapping());
        mapping.setGuestMapping(upload.getSuggestedGuestMapping());
        BookingImportPreviewDTO preview = bookingImportService.previewWithMapping(
                TENANT_ID, upload.getBookingSessionId(), upload.getGuestSessionId(), mapping);
        assertEquals(0, preview.getErrorCount(), () -> preview.getRows().stream()
                .map(BookingImportPreviewRowDTO::getErrorMessage).toList().toString());
        righe = preview.getRows().stream().collect(Collectors.toMap(
                r -> r.getExternalBookingId().substring(P.length()), Function.identity()));
    }

    @Test
    @DisplayName("Mapping suggerito: Nazione → paese di nascita, Nazionalità → cittadinanza, tipo e città")
    void mappingSuggerito() {
        Map<String, String> g = upload.getSuggestedGuestMapping();
        assertEquals("Nazione", g.get("NAZIONE_NASCITA"));
        assertEquals("Nazionalità", g.get("NAZIONE"));
        assertEquals("Tipo di ospite", g.get("TIPO_ALLOGGIATO"));
        assertEquals("Città", g.get("CITTA"));
        Map<String, String> b = upload.getSuggestedBookingMapping();
        assertEquals("Paese viaggiatore", b.get("PAESE"));
        assertEquals("Città", b.get("CITTA"));
    }

    @Test
    @DisplayName("A: destinatario per nome uguale al cliente; paese CZ dalla cittadinanza, nato in Francia")
    void destinatarioCliente() {
        BookingImportPreviewRowDTO r = righe.get("A");
        assertEquals("Tomas Novak", r.getOspiteDestinatario());
        assertEquals(BookingImportService.CRITERIO_CLIENTE, r.getCriterioDestinatario());
        assertEquals(2, r.getNumeroOspitiFile());
        assertEquals("Tomas Novak", r.getGuestName());
        assertEquals("CZ", r.getGuestPaeseIso());
        assertEquals("100000257", r.getGuestCountry());
        assertEquals("FR", r.getGuestPaeseNascitaIso());
        assertEquals("Francia", r.getGuestPaeseNascitaNome());
        assertEquals("Praha", r.getGuestCitta());
        assertEquals("CZ", r.getRawData().getGuestPaeseIso());
        assertEquals("FR", r.getRawData().getGuestPaeseNascitaIso());
        assertFalse(r.getSplitWarnings().stream().anyMatch(w -> w.contains("ripiego")));
    }

    @Test
    @DisplayName("B: capo famiglia; il paese di nascita non cambia il paese della fattura")
    void destinatarioCapoFamiglia() {
        BookingImportPreviewRowDTO r = righe.get("B");
        assertEquals("Ivan Petrov", r.getOspiteDestinatario());
        assertEquals(BookingImportService.CRITERIO_CAPO_FAMIGLIA, r.getCriterioDestinatario());
        assertEquals("BG", r.getGuestPaeseIso());
        assertEquals("100000209", r.getGuestCountry());
    }

    @Test
    @DisplayName("C: ripiego con avviso; cittadinanza storica → paese NULL con avviso; città '.' → NULL")
    void ripiegoEStatoStorico() {
        BookingImportPreviewRowDTO r = righe.get("C");
        assertEquals("Pavel Ivanov", r.getOspiteDestinatario());
        assertEquals(BookingImportService.CRITERIO_PRIMO, r.getCriterioDestinatario());
        assertTrue(r.getSplitWarnings().stream().anyMatch(w -> w.contains("ripiego")), r.getSplitWarnings()::toString);
        assertNull(r.getGuestPaeseIso());
        assertEquals("100000802", r.getGuestCountry(), "valore del file: straniero, invio SDI bloccato");
        assertTrue(r.getSplitWarnings().stream().anyMatch(w -> w.contains("stato storico")), r.getSplitWarnings()::toString);
        assertNull(r.getGuestPaeseNascitaIso(), "'.' non è un paese");
        assertNull(r.getGuestPaeseNascitaNome());
        assertFalse(r.getSplitWarnings().stream().anyMatch(w -> w.startsWith("Paese di nascita")),
                "'.' conta come mancante, senza avviso: " + r.getSplitWarnings());
        assertNull(r.getGuestCitta());
    }

    @Test
    @DisplayName("D: nessun ospite nel file → paese e città dal file prenotazioni")
    void fallbackPaeseViaggiatore() {
        BookingImportPreviewRowDTO r = righe.get("D");
        assertNull(r.getOspiteDestinatario());
        assertEquals("DE", r.getGuestPaeseIso());
        assertEquals("100000216", r.getGuestCountry());
        assertNull(r.getGuestPaeseNascitaIso());
        assertEquals("Berlin", r.getGuestCitta());
    }

    @Test
    @DisplayName("E: Kosovo (senza ISO) → paese NULL con avviso; unico ospite senza ripiego")
    void kosovoSenzaIso() {
        BookingImportPreviewRowDTO r = righe.get("E");
        assertEquals(BookingImportService.CRITERIO_UNICO, r.getCriterioDestinatario());
        assertNull(r.getGuestPaeseIso());
        assertEquals("Kosovo", r.getGuestPaeseNome());
        assertTrue(r.getSplitWarnings().stream().anyMatch(w -> w.contains("senza codice ISO")), r.getSplitWarnings()::toString);
        assertFalse(r.getSplitWarnings().stream().anyMatch(w -> w.contains("ripiego")));
        assertEquals("Prishtina", r.getGuestCitta());
    }

    @Test
    @DisplayName("F: italiano → IT, nato in Italia")
    void italiano() {
        BookingImportPreviewRowDTO r = righe.get("F");
        assertEquals("IT", r.getGuestPaeseIso());
        assertEquals("100000100", r.getGuestCountry());
        assertEquals("IT", r.getGuestPaeseNascitaIso());
    }
}
