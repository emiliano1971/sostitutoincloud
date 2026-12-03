package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.dao.BookingDAO;
import it.gavia.sostitutoincloud.dao.BookingSplitEconomicoDAO;
import it.gavia.sostitutoincloud.dao.ComuneItalianoDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentRigaNdcDAO;
import it.gavia.sostitutoincloud.dao.NazioneDAO;
import it.gavia.sostitutoincloud.dao.PropertyDAO;
import it.gavia.sostitutoincloud.dao.SdiProgressivoDAO;
import it.gavia.sostitutoincloud.dao.StatoDocumentoDAO;
import it.gavia.sostitutoincloud.dao.TenantDAO;
import it.gavia.sostitutoincloud.dao.TenantSettingsDAO;
import it.gavia.sostitutoincloud.dao.TipoDocumentoDAO;
import it.gavia.sostitutoincloud.model.Booking;
import it.gavia.sostitutoincloud.model.FiscalDocument;
import it.gavia.sostitutoincloud.model.Nazione;
import it.gavia.sostitutoincloud.model.Property;
import it.gavia.sostitutoincloud.model.StatoDocumento;
import it.gavia.sostitutoincloud.model.Tenant;
import it.gavia.sostitutoincloud.model.TenantSettings;
import it.gavia.sostitutoincloud.model.TipoDocumento;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CessionarioCommittente dell'XML SDI e blocco dell'invio per i dati che lo SDI scarterebbe.
 * Unitario con i DAO simulati: nessun accesso al DB, nessun file scritto, nessun invio.
 *
 * <p>Regole SDI verificate su ogni XML generato:
 * <ul>
 *   <li>00313: con CodiceDestinatario XXXXXXX il cessionario ha IdFiscaleIVA con IdPaese ISO
 *       (2 lettere, diverso da IT e XX) e non c'è PECDestinatario;</li>
 *   <li>00417: il cessionario ha IdFiscaleIVA oppure CodiceFiscale.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SdiXmlServiceTest {

    private static final int TENANT = 1;
    private static final int DOC = 10;
    private static final int BOOKING = 20;

    @Mock FiscalDocumentDAO fiscalDocumentDAO;
    @Mock BookingDAO bookingDAO;
    @Mock TenantDAO tenantDAO;
    @Mock TenantSettingsDAO tenantSettingsDAO;
    @Mock PropertyDAO propertyDAO;
    @Mock SdiProgressivoDAO sdiProgressivoDAO;
    @Mock TipoDocumentoDAO tipoDocumentoDAO;
    @Mock StatoDocumentoDAO statoDocumentoDAO;
    @Mock ComuneItalianoDAO comuneItalianoDAO;
    @Mock AuditService auditService;
    @Mock VociFatturaPmService vociFatturaPmService;
    @Mock FiscalDocumentRigaNdcDAO rigaNdcDAO;
    @Mock BookingSplitEconomicoDAO splitEconomicoDAO;
    @Mock NazioneDAO nazioneDAO;

    @InjectMocks SdiXmlService service;

    @BeforeEach
    void setUp() {
        FiscalDocument doc = FiscalDocument.builder()
                .id(DOC).fkTenantId(TENANT).fkBookingId(BOOKING)
                .fkTipoDocumentoId(1).fkStatoDocumentoId(2)
                .documentNumber("FT-2026-0027").issueDate(LocalDate.of(2026, 11, 30))
                .imponibile(new BigDecimal("100.00")).vatAmount(new BigDecimal("22.00"))
                .totalAmount(new BigDecimal("122.00")).aliquotaIva(new BigDecimal("22"))
                .build();
        when(fiscalDocumentDAO.findById(DOC)).thenReturn(Optional.of(doc));
        when(fiscalDocumentDAO.findByBookingId(BOOKING)).thenReturn(List.of(doc));
        when(tipoDocumentoDAO.findById(1)).thenReturn(Optional.of(TipoDocumento.builder().id(1).codice("fattura").build()));
        when(tipoDocumentoDAO.findByCodice("nota_credito")).thenReturn(Optional.of(TipoDocumento.builder().id(3).codice("nota_credito").build()));
        when(statoDocumentoDAO.findById(2)).thenReturn(Optional.of(StatoDocumento.builder().id(2).codice("ready").build()));
        when(tenantDAO.findById(TENANT)).thenReturn(Optional.of(Tenant.builder()
                .id(TENANT).legalName("Casa Vacanze Srl").vatNumber("12345678901")
                .legalAddress("Via Roma 1").cap("00100").comune("Roma").provincia("RM")
                .pec("casavacanze@pec.it").build()));
        when(tenantSettingsDAO.findByTenantId(TENANT)).thenReturn(Optional.of(TenantSettings.builder().sdiAbilitato(true).build()));
        when(propertyDAO.findById(anyInt())).thenReturn(Optional.of(Property.builder().id(5).city("Roma").build()));
        when(vociFatturaPmService.vociDaSplit(anyInt())).thenReturn(List.of());
        when(comuneItalianoDAO.findByNomeEsatto(anyString())).thenReturn(Optional.empty());
        when(nazioneDAO.risolvi(any())).thenReturn(Optional.empty());
    }

    private Booking.BookingBuilder ospite() {
        return Booking.builder().id(BOOKING).fkTenantId(TENANT).fkPropertyId(5)
                .externalBookingId("BK-1").guestName("Mario Rossi");
    }

    private void conBooking(Booking b) {
        when(bookingDAO.findById(BOOKING)).thenReturn(Optional.of(b));
    }

    private String xml() {
        return new String(service.generaXmlRuntime(TENANT, DOC).getContenuto(), StandardCharsets.UTF_8);
    }

    private static String cessionario(String xml) {
        int i = xml.indexOf("<CessionarioCommittente>");
        return xml.substring(i, xml.indexOf("</CessionarioCommittente>", i));
    }

    private static String tag(String xml, String nome) {
        Matcher m = Pattern.compile("<" + nome + ">([^<]*)</" + nome + ">").matcher(xml);
        return m.find() ? m.group(1) : null;
    }

    /** Regole 00313 e 00417 sul CessionarioCommittente. */
    private static void verificaRegoleSdi(String xml) {
        String ces = cessionario(xml);
        boolean idFiscale = ces.contains("<IdFiscaleIVA>");
        boolean cf = ces.contains("<CodiceFiscale>");
        assertTrue(idFiscale || cf, "00417: IdFiscaleIVA o CodiceFiscale obbligatori");
        if ("XXXXXXX".equals(tag(xml, "CodiceDestinatario"))) {
            assertTrue(idFiscale, "00313: con XXXXXXX serve IdFiscaleIVA");
            String idPaese = tag(ces, "IdPaese");
            assertNotNull(idPaese);
            assertTrue(idPaese.matches("[A-Z]{2}") && !"IT".equals(idPaese) && !"XX".equals(idPaese),
                    "00313: IdPaese ISO estero, trovato " + idPaese);
            assertFalse(xml.contains("<PECDestinatario>"), "con XXXXXXX niente PECDestinatario");
        }
    }

    @Test
    @DisplayName("Italiano con CF (100000100): 0000000, CodiceFiscale, Nazione IT")
    void italianoConCf() {
        conBooking(ospite().guestCountry("100000100").guestPaeseIso("IT").guestTaxCode("RSSMRA80A01H501U").build());
        String xml = xml();
        assertEquals("0000000", tag(xml, "CodiceDestinatario"));
        String ces = cessionario(xml);
        assertEquals("RSSMRA80A01H501U", tag(ces, "CodiceFiscale"));
        assertFalse(ces.contains("<IdFiscaleIVA>"));
        assertEquals("IT", tag(ces, "Nazione"));
        assertEquals("Roma", tag(ces, "Comune"), "italiano: Comune dell'immobile, invariato");
        assertFalse(xml.contains("<PECDestinatario>"), "consumatore italiano: nessuna PEC (era quella del tenant)");
        verificaRegoleSdi(xml);
        assertNull(service.generaXmlRuntime(TENANT, DOC).getAvviso());
    }

    @Test
    @DisplayName("Italiano senza paese ISO ma con 100000100 (dati esistenti): resta italiano")
    void italianoCodiceNoveCifreSenzaIso() {
        conBooking(ospite().guestCountry("100000100").guestTaxCode("RSSMRA80A01H501U").build());
        String xml = xml();
        assertEquals("0000000", tag(xml, "CodiceDestinatario"));
        assertEquals("IT", tag(cessionario(xml), "Nazione"));
        verificaRegoleSdi(xml);
    }

    @Test
    @DisplayName("Estero con identificativo: XXXXXXX, IdFiscaleIVA FR + identificativo, niente PEC")
    void esteroConIdentificativo() {
        conBooking(ospite().guestCountry("999999999").guestPaeseIso("FR").guestTaxCode("FR12345678901")
                .guestAddress("12 Rue de Rivoli, Paris").build());
        String xml = xml();
        assertEquals("XXXXXXX", tag(xml, "CodiceDestinatario"));
        String ces = cessionario(xml);
        assertEquals("FR", tag(ces, "IdPaese"));
        assertEquals("FR12345678901", tag(ces, "IdCodice"));
        assertFalse(ces.contains("<CodiceFiscale>"));
        assertEquals("FR", tag(ces, "Nazione"));
        assertEquals("12 Rue de Rivoli, Paris", tag(ces, "Indirizzo"));
        assertFalse(ces.contains("<Provincia>"));
        assertEquals("N.D.", tag(ces, "Comune"), "straniero senza città: N.D., non il comune dell'immobile");
        verificaRegoleSdi(xml);
    }

    @Test
    @DisplayName("Estero con città: Sede/Comune = città dell'ospite")
    void esteroConCitta() {
        conBooking(ospite().guestCountry("100000215").guestPaeseIso("FR").guestTaxCode("EST2026000000002")
                .guestCitta("  Paris ").build());
        String ces = cessionario(xml());
        assertEquals("Paris", tag(ces, "Comune"));
        assertFalse(ces.contains("<Provincia>"));
        assertEquals("FR", tag(ces, "Nazione"));
    }

    @Test
    @DisplayName("Estero con città '.' o senza lettere: Sede/Comune = N.D.")
    void esteroCittaSenzaLettere() {
        for (String citta : new String[]{".", " - ", "0"}) {
            conBooking(ospite().guestCountry("100000216").guestPaeseIso("DE").guestTaxCode("EST2026000000003")
                    .guestCitta(citta).build());
            assertEquals("N.D.", tag(cessionario(xml()), "Comune"), "città '" + citta + "'");
        }
    }

    @Test
    @DisplayName("Estero senza identificativo (CF EST): IdFiscaleIVA DE + 0000000")
    void esteroSenzaIdentificativo() {
        conBooking(ospite().guestCountry("999999999").guestPaeseIso("DE").guestTaxCode("EST2026000000001").build());
        String xml = xml();
        assertEquals("XXXXXXX", tag(xml, "CodiceDestinatario"));
        String ces = cessionario(xml);
        assertEquals("DE", tag(ces, "IdPaese"));
        assertEquals("0000000", tag(ces, "IdCodice"));
        assertFalse(ces.contains("EST2026000000001"));
        assertEquals("DE", tag(ces, "Nazione"));
        verificaRegoleSdi(xml);
    }

    @Test
    @DisplayName("Estero senza ISO: 422 prima del progressivo, documento non in errore; download con avviso")
    void esteroSenzaIso() {
        conBooking(ospite().guestCountry("999999999").guestTaxCode("EST2026000000004").build());
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> service.generaEInvia(TENANT, DOC));
        assertTrue(e.getMessage().startsWith("Paese dell'ospite mancante"), e.getMessage());
        verificaNessunaScrittura();
        assertTrue(service.generaXmlRuntime(TENANT, DOC).getAvviso().startsWith("Paese dell'ospite mancante"));
    }

    @Test
    @DisplayName("Estero con paese senza codice ISO (Kosovo): 422 'paese senza codice ISO'")
    void esteroPaeseSenzaIso() {
        conBooking(ospite().guestCountry("Kosovo").guestTaxCode("EST2026000000005").build());
        when(nazioneDAO.risolvi("Kosovo")).thenReturn(Optional.of(Nazione.builder()
                .codiceIstat("272").nomeIt("Kosovo").attivo(true).build()));
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> service.generaEInvia(TENANT, DOC));
        assertTrue(e.getMessage().contains("senza codice ISO (Kosovo)"), e.getMessage());
        verificaNessunaScrittura();
    }

    @Test
    @DisplayName("Italiano senza CF: 422 prima del progressivo")
    void italianoSenzaCf() {
        conBooking(ospite().guestCountry("100000100").guestPaeseIso("IT").guestTaxCode(null).build());
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> service.generaEInvia(TENANT, DOC));
        assertTrue(e.getMessage().startsWith("Codice fiscale dell'ospite italiano mancante"), e.getMessage());
        verificaNessunaScrittura();
    }

    @Test
    @DisplayName("Italiano con CF EST: 422 prima del progressivo")
    void italianoConCfEst() {
        conBooking(ospite().guestCountry("100000100").guestPaeseIso("IT").guestTaxCode("EST2026000000007").build());
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> service.generaEInvia(TENANT, DOC));
        assertTrue(e.getMessage().contains("codice fiscale fittizio per stranieri"), e.getMessage());
        verificaNessunaScrittura();
    }

    @Test
    @DisplayName("Inviata manualmente con blocco: 422, nessuna marcatura né audit")
    void marcaturaManualeBloccata() {
        conBooking(ospite().guestCountry("999999999").guestTaxCode("EST2026000000004").build());
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> service.segnaInviataManualmente(TENANT, DOC));
        assertTrue(e.getMessage().startsWith("Non marcabile come inviata manualmente: Paese dell'ospite mancante"),
                e.getMessage());
        verify(fiscalDocumentDAO, never()).updateSdiManuale(any());
        verify(auditService, never()).log(any(), any(), any(), any());
    }

    @Test
    @DisplayName("ZIP con marcatura e blocco: file incluso, non marcato, motivo nello scarto (non negli avvisi)")
    void zipConMarcaturaBloccata() {
        conBooking(ospite().guestCountry("999999999").guestTaxCode("EST2026000000004").build());
        SdiXmlService.ZipXmlBatch batch = service.generaZipXml(TENANT, List.of(DOC), true);
        assertEquals(1, batch.inclusi());
        assertEquals(0, batch.marcati());
        assertEquals(1, batch.scarti().getScartati());
        assertTrue(batch.scarti().getDettagliScartati().get(0).contains("incluso nello ZIP ma non marcato"),
                batch.scarti().getDettagliScartati().get(0));
        assertTrue(batch.scarti().getDettagliScartati().get(0).contains("Paese dell'ospite mancante"));
        assertTrue(batch.scarti().getAvvisi().isEmpty());
        verify(fiscalDocumentDAO, never()).updateSdiManuale(any());
    }

    @Test
    @DisplayName("ZIP senza marcatura e blocco: file incluso, motivo negli avvisi")
    void zipSenzaMarcaturaAvviso() {
        conBooking(ospite().guestCountry("999999999").guestTaxCode("EST2026000000004").build());
        SdiXmlService.ZipXmlBatch batch = service.generaZipXml(TENANT, List.of(DOC), false);
        assertEquals(1, batch.inclusi());
        assertEquals(0, batch.scarti().getScartati());
        assertEquals(1, batch.scarti().getAvvisi().size());
    }

    /** Nessun progressivo consumato, nessun cambio di stato, nessun audit. */
    private void verificaNessunaScrittura() {
        verify(sdiProgressivoDAO, never()).getNextProgressivo();
        verify(fiscalDocumentDAO, never()).updateSdiInfo(any(), any(), any());
        verify(fiscalDocumentDAO, never()).updateSdiError(any(), any());
        verify(auditService, never()).log(any(), any(), any(), any());
    }
}
