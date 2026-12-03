package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService.CustomUserDetails;
import it.gavia.sostitutoincloud.dao.BookingDAO;
import it.gavia.sostitutoincloud.dao.CanaleOtaDAO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportConfirmDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportPreviewDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportPreviewRowDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportResultDTO;
import it.gavia.sostitutoincloud.dto.importing.ForzaturaNazione;
import it.gavia.sostitutoincloud.dto.importing.ImportColumnMappingDTO;
import it.gavia.sostitutoincloud.dto.importing.ImportUploadResponseDTO;
import it.gavia.sostitutoincloud.model.Booking;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Conferma dell'import con le forzature dell'anteprima: Italiano, Estero con paese riconosciuto,
 * Estero senza paese; più una riga non forzata per i campi nuovi (paese, nascita, città).
 *
 * <p>@Transactional: tutto ciò che la conferma scrive (booking, split, audit) viene annullato
 * alla fine del test. La conferma legge l'utente collegato (split economico), quindi il test
 * imposta un utente del tenant 1 nel SecurityContext.
 */
@SpringBootTest
@ActiveProfiles("local")
@Transactional
class BookingImportConfermaTest {

    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final Integer TENANT_ID = 1;
    /** Utente admin@casavacanze.it del tenant 1 (solo locale). */
    private static final Integer UTENTE_ID = 1;
    private static final String P = "TESTCONF-" + System.currentTimeMillis() + "-";

    private static final String[] BOOKING_HEADERS = {
            "Id", "Stato", "Struttura", "Importo totale", "Adulti", "Arrivo", "Partenza", "Origine", "Cliente"
    };
    private static final String[] GUEST_HEADERS = {
            "Id", "Nome", "Cognome", "Data di nascita", "Sesso", "Comune di nascita",
            "Nazione", "Nazionalità", "Città"
    };

    @Autowired BookingImportService bookingImportService;
    @Autowired BookingDAO bookingDAO;
    @Autowired CanaleOtaDAO canaleOtaDAO;
    @Autowired CodiceFiscaleService codiceFiscaleService;

    @BeforeEach
    void utenteCollegato() {
        CustomUserDetails utente = new CustomUserDetails("admin@casavacanze.it", "",
                List.of(new SimpleGrantedAuthority("ROLE_tenant_admin")), TENANT_ID, UTENTE_ID, null, true, false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(utente, null, utente.getAuthorities()));
    }

    @AfterEach
    void esci() {
        SecurityContextHolder.clearContext();
    }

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

    private static String[] prenotazione(String id, String arrivo, String partenza, String cliente) {
        return new String[]{P + id, "CONFIRMADA", "Ca' Serenella", "300.00", "2", arrivo, partenza,
                "Booking.com", cliente};
    }

    private Booking salvata(String id) {
        Integer canale = canaleOtaDAO.findByCodice("booking").orElseThrow().getId();
        return bookingDAO.findByExternalBookingId(P + id, TENANT_ID, canale).orElseThrow();
    }

    @Test
    @DisplayName("Conferma con forzature Italiano / Estero con paese / Estero senza paese, poi rollback")
    void confermaConForzature() throws Exception {
        byte[] prenotazioni = xlsx(BOOKING_HEADERS, List.of(
                prenotazione("IT", "2027-02-01", "2027-02-03", "Luca Rossi"),
                prenotazione("ESTP", "2027-02-04", "2027-02-06", "Hans Müller"),
                prenotazione("ESTN", "2027-02-07", "2027-02-09", "Anna Verdi"),
                prenotazione("NOF", "2027-02-10", "2027-02-12", "Tomas Novak")));
        byte[] ospiti = xlsx(GUEST_HEADERS, List.of(
                // Cittadinanza francese nel file, forzato Italiano: anagrafica completa → CF calcolato
                new String[]{P + "IT", "Luca", "Rossi", "15/06/1980", "Uomo", "Milano", "100000215", "100000215", "Lyon"},
                // Tedesco, forzato Estero: il paese DE riconosciuto resta
                new String[]{P + "ESTP", "Hans", "Müller", "01/01/1970", "Uomo", "", "100000216", "100000216", "Köln"},
                // Italiano nel file, forzato Estero: straniero generico senza paese
                new String[]{P + "ESTN", "Anna", "Verdi", "02/02/1990", "Donna", "Roma", "100000100", "100000100", ""},
                // Nessuna forzatura: cittadinanza CZ, nato in Francia, città con spazi
                new String[]{P + "NOF", "Tomas", "Novak", "03/03/1985", "Uomo", "", "100000215", "100000257", " Praha "}));

        ImportUploadResponseDTO upload = bookingImportService.uploadFiles(TENANT_ID,
                new MockMultipartFile("bookingFile", "prenotazioni.xlsx", XLSX_MIME, prenotazioni),
                new MockMultipartFile("guestFile", "ospiti.xlsx", XLSX_MIME, ospiti), 0);
        ImportColumnMappingDTO mapping = new ImportColumnMappingDTO();
        mapping.setBookingMapping(upload.getSuggestedBookingMapping());
        mapping.setGuestMapping(upload.getSuggestedGuestMapping());
        BookingImportPreviewDTO preview = bookingImportService.previewWithMapping(
                TENANT_ID, upload.getBookingSessionId(), upload.getGuestSessionId(), mapping);
        assertEquals(4, preview.getNewCount(), () -> preview.getRows().toString());
        Map<String, Integer> riga = preview.getRows().stream().collect(Collectors.toMap(
                r -> r.getExternalBookingId().substring(P.length()), BookingImportPreviewRowDTO::getRowNumber));
        Map<String, BookingImportPreviewRowDTO> anteprima = preview.getRows().stream().collect(Collectors.toMap(
                r -> r.getExternalBookingId().substring(P.length()), Function.identity()));
        assertEquals("FR", anteprima.get("IT").getGuestPaeseIso(), "prima della forzatura: francese");
        assertEquals("IT", anteprima.get("ESTN").getGuestPaeseIso(), "prima della forzatura: italiana");

        BookingImportConfirmDTO conferma = new BookingImportConfirmDTO();
        conferma.setImportSessionId(preview.getImportSessionId());
        conferma.setSelectedRowNumbers(List.copyOf(riga.values()));
        conferma.setForzature(List.of(
                new ForzaturaNazione(riga.get("IT"), "IT"),
                new ForzaturaNazione(riga.get("ESTP"), "EST"),
                new ForzaturaNazione(riga.get("ESTN"), "EST")));
        BookingImportResultDTO esito = bookingImportService.confirm(TENANT_ID, conferma);
        assertEquals(4, esito.getImported(), () -> String.valueOf(esito.getErrorMessages()));
        assertEquals(0, esito.getErrors(), () -> String.valueOf(esito.getErrorMessages()));

        // Forzato Italiano: nazione e paese italiani, CF calcolato (non EST); il paese di
        // nascita del file resta, solo informativo
        Booking it = salvata("IT");
        assertEquals("100000100", it.getGuestCountry());
        assertEquals("IT", it.getGuestPaeseIso());
        assertEquals(codiceFiscaleService.calcola("Rossi", "Luca", LocalDate.of(1980, 6, 15), "M", "Milano"),
                it.getGuestTaxCode());
        assertEquals("FR", it.getGuestPaeseNascitaIso());

        // Forzato Estero con paese riconosciuto: DE resta, CF fittizio EST
        Booking estP = salvata("ESTP");
        assertEquals("100000216", estP.getGuestCountry());
        assertEquals("DE", estP.getGuestPaeseIso());
        assertTrue(estP.getGuestTaxCode().startsWith("EST"), estP.getGuestTaxCode());
        assertEquals("Köln", estP.getGuestCitta());

        // Forzato Estero su un italiano: straniero generico senza paese (invio SDI bloccato)
        Booking estN = salvata("ESTN");
        assertEquals("999999999", estN.getGuestCountry());
        assertNull(estN.getGuestPaeseIso());
        assertTrue(estN.getGuestTaxCode().startsWith("EST"), estN.getGuestTaxCode());
        assertEquals("IT", estN.getGuestPaeseNascitaIso(), "nascita invariata, non incide sul paese");
        assertNull(estN.getGuestCitta());

        // Senza forzatura: campi nuovi persistiti come in anteprima
        Booking nof = salvata("NOF");
        assertEquals("100000257", nof.getGuestCountry());
        assertEquals("CZ", nof.getGuestPaeseIso());
        assertEquals("FR", nof.getGuestPaeseNascitaIso());
        assertEquals("Praha", nof.getGuestCitta());
        assertFalse(nof.getGuestTaxCode() == null || nof.getGuestTaxCode().isBlank());
    }
}
