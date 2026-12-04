package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.dao.BookingDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentRigaNdcDAO;
import it.gavia.sostitutoincloud.dao.OwnerProfileDAO;
import it.gavia.sostitutoincloud.dao.PropertyDAO;
import it.gavia.sostitutoincloud.dao.StatoDocumentoDAO;
import it.gavia.sostitutoincloud.dao.TenantDAO;
import it.gavia.sostitutoincloud.dao.TenantSettingsDAO;
import it.gavia.sostitutoincloud.dao.TipoDocumentoDAO;
import it.gavia.sostitutoincloud.model.Booking;
import it.gavia.sostitutoincloud.model.FiscalDocument;
import it.gavia.sostitutoincloud.model.FiscalDocumentRigaNdc;
import it.gavia.sostitutoincloud.model.OwnerProfile;
import it.gavia.sostitutoincloud.model.Property;
import it.gavia.sostitutoincloud.model.Tenant;
import it.gavia.sostitutoincloud.model.TenantSettings;
import it.gavia.sostitutoincloud.model.TipoDocumento;
import it.gavia.sostitutoincloud.util.DocumentoFiscaleUtils;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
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
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

/**
 * PDF di fattura, nota di credito e ricevuta: etichetta IVA e dicitura per regime (RF19/RF01) e
 * CF fittizio EST… mai stampato. Template dal classpath (templates-path non impostato), DAO
 * simulati: nessun accesso al DB né allo storage.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DocumentPdfRegimeTest {

    private static final int TENANT = 9;
    private static final int FATTURA = 10;
    private static final int NDC = 11;
    private static final int RICEVUTA = 12;
    private static final int BOOKING = 20;
    private static final String CF_EST = "EST2026000000001";
    private static final String CF_REALE = "RSSMRA80A01H501U";

    @Mock FiscalDocumentDAO fiscalDocumentDAO;
    @Mock BookingDAO bookingDAO;
    @Mock OwnerProfileDAO ownerProfileDAO;
    @Mock PropertyDAO propertyDAO;
    @Mock TenantDAO tenantDAO;
    @Mock TipoDocumentoDAO tipoDocumentoDAO;
    @Mock VociFatturaPmService vociFatturaPmService;
    @Mock FiscalDocumentRigaNdcDAO rigaNdcDAO;
    @Mock StatoDocumentoDAO statoDocumentoDAO;
    @Mock TenantSettingsDAO tenantSettingsDAO;

    @InjectMocks DocumentPdfService service;

    @BeforeEach
    void setUp() {
        when(tipoDocumentoDAO.findById(1)).thenReturn(Optional.of(TipoDocumento.builder().id(1).codice("fattura").build()));
        when(tipoDocumentoDAO.findById(2)).thenReturn(Optional.of(TipoDocumento.builder().id(2).codice("ricevuta").build()));
        when(tipoDocumentoDAO.findById(3)).thenReturn(Optional.of(TipoDocumento.builder().id(3).codice("nota_credito").build()));
        when(tenantDAO.findById(TENANT)).thenReturn(Optional.of(Tenant.builder()
                .id(TENANT).legalName("Forfettario Srl").vatNumber("12345678901").taxCode("12345678901").build()));
        when(bookingDAO.findById(BOOKING)).thenReturn(Optional.of(Booking.builder()
                .id(BOOKING).fkTenantId(TENANT).fkPropertyId(5).externalBookingId("BK-1")
                .guestName("Arianna Graf").guestTaxCode(CF_EST)
                .checkinDate(LocalDate.of(2026, 12, 1)).checkoutDate(LocalDate.of(2026, 12, 3)).nights(2).build()));
        when(propertyDAO.findById(anyInt())).thenReturn(Optional.of(Property.builder().id(5).displayName("Casa").city("Roma").build()));
        when(ownerProfileDAO.findById(anyInt())).thenReturn(Optional.of(OwnerProfile.builder().id(7)
                .firstName("Mario").lastName("Bianchi").taxCode("BNCMRA70A01H501X").build()));
        when(vociFatturaPmService.vociDaSplit(BOOKING)).thenReturn(List.of(
                new VociFatturaPmService.VoceFatturaPm("Riaddebito pulizie", new BigDecimal("50.00"), false),
                new VociFatturaPmService.VoceFatturaPm("Rimborso marca da bollo", new BigDecimal("2.00"), true)));
        when(rigaNdcDAO.findByFiscalDocumentId(NDC)).thenReturn(List.of(FiscalDocumentRigaNdc.builder()
                .descrizione("Riaddebito pulizie").importoStornato(new BigDecimal("50.00"))
                .imponibileStornato(new BigDecimal("50.00")).build()));
    }

    private void regime(String regime) {
        when(tenantSettingsDAO.findByTenantId(TENANT)).thenReturn(Optional.of(TenantSettings.builder()
                .regimeFiscalePm(regime).naturaIvaEsente("N2.1").build()));
    }

    private void documento(int id, int tipo, String cf, BigDecimal aliquota, Integer collegato) {
        when(fiscalDocumentDAO.findById(id)).thenReturn(Optional.of(FiscalDocument.builder()
                .id(id).fkTenantId(TENANT).fkBookingId(BOOKING).fkTipoDocumentoId(tipo).fkOwnerId(7)
                .fkDocumentoCollegatoId(collegato)
                .documentNumber("DOC-" + id).issueDate(LocalDate.of(2026, 12, 3))
                .recipientName("Arianna Graf").recipientTaxCode(cf)
                .imponibile(new BigDecimal("50.00")).vatAmount(BigDecimal.ZERO).totalAmount(new BigDecimal("52.00"))
                .aliquotaIva(aliquota).canoneLocazione(new BigDecimal("200.00")).bolloAmount(new BigDecimal("2.00"))
                .build()));
    }

    private String testo(int id) throws Exception {
        byte[] pdf = service.generaPdf(TENANT, id);
        try (PDDocument d = Loader.loadPDF(pdf)) {
            // Spazi normalizzati: il renderer può spezzare la dicitura su più righe
            return new PDFTextStripper().getText(d).replaceAll("\\s+", " ");
        }
    }

    @Test
    @DisplayName("RF19 fattura: 'Non soggetta IVA' al posto di 'IVA 0%', dicitura, CF EST non stampato")
    void forfettarioFattura() throws Exception {
        regime("RF19");
        documento(FATTURA, 1, CF_EST, BigDecimal.ZERO, null);
        String t = testo(FATTURA);
        assertTrue(t.contains("Non soggetta IVA"), t);
        assertFalse(t.contains("IVA 0%"), t);
        assertTrue(t.contains(DocumentoFiscaleUtils.DICITURA_FORFETTARIO), t);
        assertFalse(t.contains("EST2026"), t);
        assertFalse(t.contains("C.F.: —"), "riga C.F. omessa, non vuota");
        assertTrue(t.contains("Escl. art. 15"), "voce bollo fuori campo invariata");
    }

    @Test
    @DisplayName("RF19 nota di credito: stessa etichetta e dicitura, CF EST non stampato")
    void forfettarioNotaCredito() throws Exception {
        regime("RF19");
        documento(FATTURA, 1, CF_EST, BigDecimal.ZERO, null);
        documento(NDC, 3, CF_EST, BigDecimal.ZERO, FATTURA);
        String t = testo(NDC);
        assertTrue(t.contains("NOTA DI CREDITO"), t);
        assertTrue(t.contains("Non soggetta IVA"), t);
        assertTrue(t.contains(DocumentoFiscaleUtils.DICITURA_FORFETTARIO), t);
        assertFalse(t.contains("EST2026"), t);
    }

    @Test
    @DisplayName("RF01 fattura: 'IVA 22%', nessuna dicitura; CF EST non stampato anche in RF01")
    void ordinarioFattura() throws Exception {
        regime("RF01");
        documento(FATTURA, 1, CF_EST, new BigDecimal("22.00"), null);
        String t = testo(FATTURA);
        assertTrue(t.contains("IVA 22%"), t);
        assertFalse(t.contains("Non soggetta IVA"), t);
        assertFalse(t.contains("L. 190/2014"), t);
        assertFalse(t.contains("EST2026"), t);
    }

    @Test
    @DisplayName("RF01 nota di credito: 'IVA 22%', nessuna dicitura")
    void ordinarioNotaCredito() throws Exception {
        regime("RF01");
        documento(FATTURA, 1, CF_REALE, new BigDecimal("22.00"), null);
        documento(NDC, 3, CF_REALE, new BigDecimal("22.00"), FATTURA);
        String t = testo(NDC);
        assertTrue(t.contains("IVA 22%"), t);
        assertFalse(t.contains("L. 190/2014"), t);
        assertTrue(t.contains("C.F.: " + CF_REALE), "CF reale stampato");
    }

    @Test
    @DisplayName("Ricevuta: CF EST non stampato, CF reale stampato")
    void ricevutaCf() throws Exception {
        regime("RF19");
        documento(RICEVUTA, 2, CF_EST, BigDecimal.ZERO, null);
        String t = testo(RICEVUTA);
        assertFalse(t.contains("EST2026"), t);
        assertTrue(t.contains("BNCMRA70A01H501X"), "CF del proprietario stampato");

        documento(RICEVUTA, 2, CF_REALE, BigDecimal.ZERO, null);
        assertTrue(testo(RICEVUTA).contains("C.F.: " + CF_REALE));
    }
}
