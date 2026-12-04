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
import it.gavia.sostitutoincloud.model.BookingSplitEconomico;
import it.gavia.sostitutoincloud.model.FiscalDocument;
import it.gavia.sostitutoincloud.model.FiscalDocumentRigaNdc;
import it.gavia.sostitutoincloud.model.Property;
import it.gavia.sostitutoincloud.model.Tenant;
import it.gavia.sostitutoincloud.model.TenantSettings;
import it.gavia.sostitutoincloud.model.TipoDocumento;
import it.gavia.sostitutoincloud.util.DocumentoFiscaleUtils;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Nature, EsigibilitaIVA e dicitura dell'XML SDI per regime: RF19 forfettario (N2.2, nessuna
 * esigibilità, Causale e RiferimentoNormativo) e RF01 invariato, su fattura (TD01) e nota di
 * credito (TD04). Unitario con i DAO simulati: nessun accesso al DB, nessun file, nessun invio.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SdiXmlRegimeTest {

    private static final int TENANT = 9;
    private static final int FATTURA = 10;
    private static final int NDC = 11;
    private static final int BOOKING = 20;
    private static final int SPLIT_BOLLO = 99;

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
        when(tipoDocumentoDAO.findById(1)).thenReturn(Optional.of(TipoDocumento.builder().id(1).codice("fattura").build()));
        when(tipoDocumentoDAO.findById(3)).thenReturn(Optional.of(TipoDocumento.builder().id(3).codice("nota_credito").build()));
        when(tenantDAO.findById(TENANT)).thenReturn(Optional.of(Tenant.builder()
                .id(TENANT).legalName("Forfettario Srl").vatNumber("12345678901")
                .legalAddress("Via Roma 1").cap("00100").comune("Roma").provincia("RM").build()));
        when(propertyDAO.findById(anyInt())).thenReturn(Optional.of(Property.builder().id(5).city("Roma").build()));
        when(comuneItalianoDAO.findByNomeEsatto(anyString())).thenReturn(Optional.empty());
        when(nazioneDAO.risolvi(any())).thenReturn(Optional.empty());
        // Ospite polacco senza identificativo (come FT-2026-0001 del tenant 9)
        when(bookingDAO.findById(BOOKING)).thenReturn(Optional.of(Booking.builder()
                .id(BOOKING).fkTenantId(TENANT).fkPropertyId(5).externalBookingId("BK-1")
                .guestName("Arianna Graf").guestCountry("100000233").guestPaeseIso("PL")
                .guestTaxCode("EST2026000000001").build()));
        when(splitEconomicoDAO.findById(SPLIT_BOLLO)).thenReturn(Optional.of(
                BookingSplitEconomico.builder().id(SPLIT_BOLLO).fuoriCampo(true).build()));
    }

    /** Impostazioni del tenant: la natura N2.1 resta configurata anche in RF19 (deve essere ignorata). */
    private void regime(String regime) {
        when(tenantSettingsDAO.findByTenantId(TENANT)).thenReturn(Optional.of(TenantSettings.builder()
                .sdiAbilitato(true).regimeFiscalePm(regime).naturaIvaEsente("N2.1").build()));
    }

    /** Fattura con tre servizi e la voce bollo fuori campo art. 15. */
    private void fattura(BigDecimal aliquota, BigDecimal imponibile, BigDecimal iva, BigDecimal totale) {
        when(fiscalDocumentDAO.findById(FATTURA)).thenReturn(Optional.of(FiscalDocument.builder()
                .id(FATTURA).fkTenantId(TENANT).fkBookingId(BOOKING).fkTipoDocumentoId(1)
                .documentNumber("FT-2026-0001").issueDate(LocalDate.of(2026, 12, 3))
                .imponibile(imponibile).vatAmount(iva).totalAmount(totale).aliquotaIva(aliquota)
                .bolloAmount(BigDecimal.ZERO).build()));
        when(vociFatturaPmService.vociDaSplit(BOOKING)).thenReturn(List.of(
                new VociFatturaPmService.VoceFatturaPm("Riaddebito commissione Booking.com", new BigDecimal("65.13"), false),
                new VociFatturaPmService.VoceFatturaPm("Riaddebito pulizie", new BigDecimal("50.00"), false),
                new VociFatturaPmService.VoceFatturaPm("Provvigione PM", new BigDecimal("46.18"), false),
                new VociFatturaPmService.VoceFatturaPm("Rimborso marca da bollo", new BigDecimal("2.00"), true)));
    }

    /** Nota di credito totale della fattura: righe positive, bollo con split fuori campo. */
    private void notaCredito(BigDecimal aliquota, List<FiscalDocumentRigaNdc> righe) {
        when(fiscalDocumentDAO.findById(NDC)).thenReturn(Optional.of(FiscalDocument.builder()
                .id(NDC).fkTenantId(TENANT).fkBookingId(BOOKING).fkTipoDocumentoId(3)
                .fkDocumentoCollegatoId(FATTURA)
                .documentNumber("NC-2026-0001").issueDate(LocalDate.of(2026, 12, 4))
                .aliquotaIva(aliquota).totalAmount(new BigDecimal("-163.31"))
                .bolloAmount(BigDecimal.ZERO).build()));
        when(rigaNdcDAO.findByFiscalDocumentId(NDC)).thenReturn(righe);
    }

    private static FiscalDocumentRigaNdc riga(String descr, String lordo, String imponibile, Integer splitId) {
        return FiscalDocumentRigaNdc.builder().descrizione(descr).fkSplitEconomicoId(splitId)
                .importoStornato(new BigDecimal(lordo)).imponibileStornato(new BigDecimal(imponibile)).build();
    }

    private String xml(int docId) {
        return new String(service.generaXmlRuntime(TENANT, docId).getContenuto(), StandardCharsets.UTF_8);
    }

    private static List<String> blocchi(String xml, String nome) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("<" + nome + ">(.*?)</" + nome + ">", Pattern.DOTALL).matcher(xml);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    private static String tag(String xml, String nome) {
        Matcher m = Pattern.compile("<" + nome + ">([^<]*)</" + nome + ">").matcher(xml);
        return m.find() ? m.group(1) : null;
    }

    private static String dicituraXml() {
        return DocumentoFiscaleUtils.DICITURA_FORFETTARIO.replace("'", "&apos;");
    }

    /** Controlli comuni RF19 (TD01 e TD04): N2.2 ovunque tranne la voce bollo N1, dicitura, niente esigibilità. */
    private static void verificaForfettario(String xml) {
        assertEquals("RF19", tag(xml, "RegimeFiscale"));
        assertFalse(xml.contains("N2.1"), "RF19: l'impostazione N2.1 del tenant è ignorata");
        assertFalse(xml.contains("<EsigibilitaIVA>"), "RF19: nessuna EsigibilitaIVA per le Nature N*");
        assertFalse(xml.contains("<DatiBollo>"), "bollo invariato: nessun DatiBollo");

        for (String linea : blocchi(xml, "DettaglioLinee")) {
            assertEquals("0.00", tag(linea, "AliquotaIVA"));
            String atteso = linea.contains("bollo") ? "N1" : "N2.2";
            assertEquals(atteso, tag(linea, "Natura"), linea);
        }
        List<String> riepiloghi = blocchi(xml, "DatiRiepilogo");
        assertEquals(2, riepiloghi.size());
        assertEquals("N2.2", tag(riepiloghi.get(0), "Natura"));
        assertEquals("161.31", tag(riepiloghi.get(0), "ImponibileImporto"));
        assertEquals("0.00", tag(riepiloghi.get(0), "Imposta"));
        assertEquals(dicituraXml(), tag(riepiloghi.get(0), "RiferimentoNormativo"));
        assertEquals("N1", tag(riepiloghi.get(1), "Natura"));
        assertEquals("2.00", tag(riepiloghi.get(1), "ImponibileImporto"));
        assertFalse(riepiloghi.get(1).contains("<RiferimentoNormativo>"), "riepilogo N1 invariato");

        String dgd = blocchi(xml, "DatiGeneraliDocumento").get(0);
        assertEquals(dicituraXml(), tag(dgd, "Causale"));
        assertTrue(dgd.indexOf("<ImportoTotaleDocumento>") < dgd.indexOf("<Causale>"),
                "Causale dopo ImportoTotaleDocumento (ordine del tracciato)");
        // Limiti del tracciato, sul testo (le entità contano un carattere)
        assertTrue(DocumentoFiscaleUtils.DICITURA_FORFETTARIO.length() <= 100);
    }

    /** Controlli comuni RF01 (TD01 e TD04): 22%, esigibilità I, nessuna dicitura, N1 invariato. */
    private static void verificaOrdinario(String xml) {
        assertEquals("RF01", tag(xml, "RegimeFiscale"));
        assertFalse(xml.contains("<Causale>"));
        assertFalse(xml.contains("<RiferimentoNormativo>"));
        assertFalse(xml.contains("N2."));
        for (String linea : blocchi(xml, "DettaglioLinee")) {
            if (linea.contains("bollo")) {
                assertEquals("N1", tag(linea, "Natura"));
            } else {
                assertEquals("22.00", tag(linea, "AliquotaIVA"));
                assertFalse(linea.contains("<Natura>"), linea);
            }
        }
        List<String> riepiloghi = blocchi(xml, "DatiRiepilogo");
        assertEquals(2, riepiloghi.size());
        assertEquals("22.00", tag(riepiloghi.get(0), "AliquotaIVA"));
        assertFalse(riepiloghi.get(0).contains("<Natura>"));
        assertEquals("I", tag(riepiloghi.get(0), "EsigibilitaIVA"));
        assertEquals("N1", tag(riepiloghi.get(1), "Natura"));
        assertFalse(riepiloghi.get(1).contains("<EsigibilitaIVA>"));
    }

    @Test
    @DisplayName("RF19 fattura: N2.2 (non N2.1), niente EsigibilitaIVA, Causale e RiferimentoNormativo, N1 bollo invariato")
    void forfettarioFattura() {
        regime("RF19");
        fattura(BigDecimal.ZERO, new BigDecimal("161.31"), BigDecimal.ZERO, new BigDecimal("163.31"));
        String xml = xml(FATTURA);
        assertEquals("TD01", tag(xml, "TipoDocumento"));
        verificaForfettario(xml);
        assertEquals("163.31", tag(xml, "ImportoTotaleDocumento"));
    }

    @Test
    @DisplayName("RF19 nota di credito TD04: stesse Nature e dicitura della fattura")
    void forfettarioNotaCredito() {
        regime("RF19");
        fattura(BigDecimal.ZERO, new BigDecimal("161.31"), BigDecimal.ZERO, new BigDecimal("163.31"));
        notaCredito(BigDecimal.ZERO, List.of(
                riga("Riaddebito commissione Booking.com", "65.13", "65.13", 1),
                riga("Riaddebito pulizie", "50.00", "50.00", 2),
                riga("Provvigione PM", "46.18", "46.18", 3),
                riga("Rimborso marca da bollo", "2.00", "2.00", SPLIT_BOLLO)));
        String xml = xml(NDC);
        assertEquals("TD04", tag(xml, "TipoDocumento"));
        assertEquals("FT-2026-0001", tag(blocchi(xml, "DatiFattureCollegate").get(0), "IdDocumento"));
        verificaForfettario(xml);
    }

    @Test
    @DisplayName("RF01 fattura: invariata (22%, EsigibilitaIVA I, nessuna dicitura, N1 bollo)")
    void ordinarioFattura() {
        regime("RF01");
        fattura(new BigDecimal("22.00"), new BigDecimal("132.22"), new BigDecimal("29.09"), new BigDecimal("163.31"));
        String xml = xml(FATTURA);
        assertEquals("TD01", tag(xml, "TipoDocumento"));
        verificaOrdinario(xml);
    }

    @Test
    @DisplayName("RF01 nota di credito TD04: invariata")
    void ordinarioNotaCredito() {
        regime("RF01");
        fattura(new BigDecimal("22.00"), new BigDecimal("132.22"), new BigDecimal("29.09"), new BigDecimal("163.31"));
        notaCredito(new BigDecimal("22.00"), List.of(
                riga("Riaddebito commissione Booking.com", "65.13", "53.39", 1),
                riga("Provvigione PM", "96.18", "78.83", 3),
                riga("Rimborso marca da bollo", "2.00", "2.00", SPLIT_BOLLO)));
        String xml = xml(NDC);
        assertEquals("TD04", tag(xml, "TipoDocumento"));
        verificaOrdinario(xml);
    }
}
