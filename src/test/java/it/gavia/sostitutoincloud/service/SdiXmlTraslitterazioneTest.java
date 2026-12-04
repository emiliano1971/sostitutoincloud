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
import it.gavia.sostitutoincloud.dto.sdi.SdiFileDTO;
import it.gavia.sostitutoincloud.model.Booking;
import it.gavia.sostitutoincloud.model.FiscalDocument;
import it.gavia.sostitutoincloud.model.FiscalDocumentRigaNdc;
import it.gavia.sostitutoincloud.model.Property;
import it.gavia.sostitutoincloud.model.StatoDocumento;
import it.gavia.sostitutoincloud.model.Tenant;
import it.gavia.sostitutoincloud.model.TenantSettings;
import it.gavia.sostitutoincloud.model.TipoDocumento;
import it.gavia.sostitutoincloud.util.DocumentoFiscaleUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Testi dell'XML SDI conformi al tracciato (errore 00200): traslitterazione di ospite, cedente e
 * descrizioni su fattura e nota di credito, lunghezze massime, avvisi, validazione prima del
 * progressivo. DAO simulati: nessun accesso al DB; l'unico invio scrive in una cartella temporanea.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SdiXmlTraslitterazioneTest {

    private static final int TENANT = 1;
    private static final int FATTURA = 10;
    private static final int NDC = 11;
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

    @TempDir Path tmp;

    private Tenant.TenantBuilder tenant;

    @BeforeEach
    void setUp() {
        when(tipoDocumentoDAO.findById(1)).thenReturn(Optional.of(TipoDocumento.builder().id(1).codice("fattura").build()));
        when(tipoDocumentoDAO.findById(3)).thenReturn(Optional.of(TipoDocumento.builder().id(3).codice("nota_credito").build()));
        when(tipoDocumentoDAO.findByCodice("nota_credito")).thenReturn(Optional.of(TipoDocumento.builder().id(3).codice("nota_credito").build()));
        when(statoDocumentoDAO.findById(2)).thenReturn(Optional.of(StatoDocumento.builder().id(2).codice("ready").build()));
        tenant = Tenant.builder().id(TENANT).legalName("Gostišče Novak Srl").vatNumber("12345678901")
                .legalAddress("Via Čopova 1").cap("39100").comune("Bolzano").provincia("BZ");
        conTenant(tenant.build());
        when(tenantSettingsDAO.findByTenantId(TENANT)).thenReturn(Optional.of(TenantSettings.builder()
                .sdiAbilitato(true).regimeFiscalePm("RF01").build()));
        when(propertyDAO.findById(anyInt())).thenReturn(Optional.of(Property.builder().id(5).city("Roma").build()));
        when(comuneItalianoDAO.findByNomeEsatto(anyString())).thenReturn(Optional.empty());
        when(nazioneDAO.risolvi(any())).thenReturn(Optional.empty());
        when(vociFatturaPmService.vociDaSplit(BOOKING)).thenReturn(List.of(
                new VociFatturaPmService.VoceFatturaPm("Pulizia finale e cambio biancheria (žitnica)", new BigDecimal("50.00"), false),
                new VociFatturaPmService.VoceFatturaPm("Provvigione PM", new BigDecimal("72.00"), false)));
        fattura("FT-2026-0027");
        ReflectionTestUtils.setField(service, "sdiOutgoingPath", tmp.resolve("outgoing").toString());
        ReflectionTestUtils.setField(service, "sdiElaboratiPath", tmp.resolve("elaborati").toString());
    }

    private void conTenant(Tenant t) {
        when(tenantDAO.findById(TENANT)).thenReturn(Optional.of(t));
    }

    private void fattura(String numero) {
        when(fiscalDocumentDAO.findById(FATTURA)).thenReturn(Optional.of(FiscalDocument.builder()
                .id(FATTURA).fkTenantId(TENANT).fkBookingId(BOOKING).fkTipoDocumentoId(1).fkStatoDocumentoId(2)
                .documentNumber(numero).issueDate(LocalDate.of(2026, 12, 4))
                .imponibile(new BigDecimal("100.00")).vatAmount(new BigDecimal("22.00"))
                .totalAmount(new BigDecimal("122.00")).aliquotaIva(new BigDecimal("22.00")).build()));
    }

    private void notaCredito() {
        when(fiscalDocumentDAO.findById(NDC)).thenReturn(Optional.of(FiscalDocument.builder()
                .id(NDC).fkTenantId(TENANT).fkBookingId(BOOKING).fkTipoDocumentoId(3).fkStatoDocumentoId(2)
                .fkDocumentoCollegatoId(FATTURA).documentNumber("NC-2026-0001").issueDate(LocalDate.of(2026, 12, 5))
                .aliquotaIva(new BigDecimal("22.00")).totalAmount(new BigDecimal("-122.00")).build()));
        when(rigaNdcDAO.findByFiscalDocumentId(NDC)).thenReturn(List.of(FiscalDocumentRigaNdc.builder()
                .descrizione("Storno pulizia (žitnica)").importoStornato(new BigDecimal("122.00"))
                .imponibileStornato(new BigDecimal("100.00")).build()));
    }

    /** Ospite straniero con paese ISO (nessun blocco) o italiano con CF. */
    private void ospite(String nome, boolean straniero) {
        Booking.BookingBuilder b = Booking.builder().id(BOOKING).fkTenantId(TENANT).fkPropertyId(5)
                .externalBookingId("BK-1").guestName(nome);
        if (straniero) {
            b.guestCountry("999999999").guestPaeseIso("SI").guestTaxCode("EST2026000000001")
                    .guestAddress("Prešernova cesta 1").guestCitta("Ljubljana");
        } else {
            b.guestCountry("100000100").guestPaeseIso("IT").guestTaxCode("RSSMRA80A01H501U");
        }
        when(bookingDAO.findById(BOOKING)).thenReturn(Optional.of(b.build()));
    }

    private SdiFileDTO file(int docId) {
        return service.generaXmlRuntime(TENANT, docId);
    }

    private static String xml(SdiFileDTO f) {
        return new String(f.getContenuto(), StandardCharsets.UTF_8);
    }

    private static String tag(String xml, String nome) {
        Matcher m = Pattern.compile("<" + nome + ">([^<]*)</" + nome + ">").matcher(xml);
        return m.find() ? m.group(1) : null;
    }

    private static List<String> tutti(String xml, String nome) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("<" + nome + ">([^<]*)</" + nome + ">").matcher(xml);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    private static String cessionario(String xml) {
        int i = xml.indexOf("<CessionarioCommittente>");
        return xml.substring(i, xml.indexOf("</CessionarioCommittente>", i));
    }

    private static void conforme(String xml) {
        assertNull(DocumentoFiscaleUtils.carattereNonAmmessoSdi(xml), "ogni carattere nell'insieme ammesso");
    }

    @Test
    @DisplayName("Ospiti della tabella: Nome/Cognome traslitterati, XML tutto nell'insieme ammesso, avvisi")
    void ospiti() {
        String[][] casi = {
                // nome completo, Nome atteso, Cognome atteso, avviso atteso (null = nessun avviso dall'ospite)
                {"Ana Mihelič", "Ana", "Mihelic", "Cognome ospite 'Mihelič' → 'Mihelic'"},
                {"Łukasz Nowak", "Lukasz", "Nowak", "Nome ospite 'Łukasz' → 'Lukasz'"},
                {"Antonín Dvořák", "Antonín", "Dvorák", "Cognome ospite 'Dvořák' → 'Dvorák'"},
                {"Őri Kovács", "Ori", "Kovács", "Nome ospite 'Őri' → 'Ori'"},
                {"Marko Đorđević", "Marko", "Dordevic", "Cognome ospite 'Đorđević' → 'Dordevic'"},
                {"Rūta Mačiežienė", "Ruta", "Macieziene", "Cognome ospite 'Mačiežienė' → 'Macieziene'"},
                {"Иван Петров", "Ivan", "Petrov", "Nome ospite 'Иван' → 'Ivan'"},
                {"Hans Müller", "Hans", "Müller", null},
        };
        for (String[] c : casi) {
            for (boolean straniero : new boolean[]{true, false}) {
                ospite(c[0], straniero);
                SdiFileDTO f = file(FATTURA);
                String xml = xml(f);
                conforme(xml);
                String ces = cessionario(xml);
                assertEquals(c[1], tag(ces, "Nome"), c[0]);
                assertEquals(c[2], tag(ces, "Cognome"), c[0]);
                String avviso = f.getAvvisoTesto();
                assertTrue(avviso.startsWith("Dati adattati ai caratteri ammessi dallo SDI: "), avviso);
                if (c[3] != null) {
                    assertTrue(avviso.contains(c[3]), avviso);
                } else {
                    assertTrue(!avviso.contains("Nome ospite") && !avviso.contains("Cognome ospite"),
                            "Müller: nessun avviso sul nome — " + avviso);
                }
            }
        }
    }

    @Test
    @DisplayName("Cedente con č e descrizione con ž: traslitterati, avvisi elencati; dati originali non toccati")
    void cedenteEDescrizione() {
        ospite("Hans Müller", true);
        SdiFileDTO f = file(FATTURA);
        String xml = xml(f);
        conforme(xml);
        assertEquals("Gostisce Novak Srl", tag(xml, "Denominazione"));
        assertEquals("Via Copova 1", tag(xml, "Indirizzo"));
        assertEquals("Pulizia finale e cambio biancheria (zitnica)", tutti(xml, "Descrizione").get(0));
        assertEquals("Prešernova cesta 1".replace("š", "s"), tag(cessionario(xml), "Indirizzo"));
        String avviso = f.getAvvisoTesto();
        assertTrue(avviso.contains("Denominazione cedente 'Gostišče Novak Srl' → 'Gostisce Novak Srl'"), avviso);
        assertTrue(avviso.contains("Indirizzo cedente 'Via Čopova 1' → 'Via Copova 1'"), avviso);
        assertTrue(avviso.contains("Descrizione riga 1"), avviso);
        assertTrue(avviso.contains("Indirizzo ospite"), avviso);
        assertTrue(!avviso.contains("Descrizione riga 2"), "riga 2 ASCII: nessun avviso");
        // Header del download: blocco (nessuno) + testi adattati
        assertEquals(avviso, f.getAvviso());

        // Cedente senza ragione sociale: Nome/Cognome dal nome visualizzato
        conTenant(tenant.legalName(null).displayName("Žan Kovač").build());
        String x2 = xml(file(FATTURA));
        conforme(x2);
        int i = x2.indexOf("<CedentePrestatore>");
        String ced = x2.substring(i, x2.indexOf("</CedentePrestatore>"));
        assertEquals("Zan", tag(ced, "Nome"));
        assertEquals("Kovac", tag(ced, "Cognome"));
    }

    @Test
    @DisplayName("Nota di credito TD04: stessi adattamenti (ospite, cedente, descrizione)")
    void notaDiCredito() {
        notaCredito();
        ospite("Ana Mihelič", true);
        SdiFileDTO f = file(NDC);
        String xml = xml(f);
        assertEquals("TD04", tag(xml, "TipoDocumento"));
        conforme(xml);
        assertEquals("Mihelic", tag(cessionario(xml), "Cognome"));
        assertEquals("Storno pulizia (zitnica)", tag(xml, "Descrizione"));
        assertTrue(f.getAvvisoTesto().contains("Cognome ospite 'Mihelič' → 'Mihelic'"));
    }

    @Test
    @DisplayName("Alfabeto non latino (cinese): 'N.D.' e avviso di inserire la forma latina")
    void cinese() {
        ospite("王小明", true);
        SdiFileDTO f = file(FATTURA);
        String xml = xml(f);
        conforme(xml);
        assertEquals("N.D.", tag(cessionario(xml), "Denominazione"));
        assertTrue(f.getAvvisoTesto().contains(
                "Nome ospite '王小明' → 'N.D.' (Nome in alfabeto non latino: inserire a mano la forma in caratteri latini)"),
                f.getAvvisoTesto());
        // Greco: traslitterato
        ospite("Γιώργος Παπαδόπουλος", true);
        String g = xml(file(FATTURA));
        assertEquals("Giorgos", tag(cessionario(g), "Nome"));
        assertEquals("Papadopoulos", tag(cessionario(g), "Cognome"));
    }

    @Test
    @DisplayName("Tutto ASCII/Latin-1: nessun avviso sui testi")
    void nessunAvviso() {
        conTenant(tenant.legalName("Casa Vacanze Srl").legalAddress("Via Roma 1").build());
        when(vociFatturaPmService.vociDaSplit(BOOKING)).thenReturn(List.of(
                new VociFatturaPmService.VoceFatturaPm("Provvigione PM", new BigDecimal("122.00"), false)));
        ospite("Jürgen Müller", false);
        SdiFileDTO f = file(FATTURA);
        assertNull(f.getAvvisoTesto());
        assertNull(f.getAvviso());
        assertNull(service.avvisoTestoXml(TENANT, FATTURA));
        assertEquals("Jürgen", tag(cessionario(xml(f)), "Nome"));
    }

    @Test
    @DisplayName("Lunghezze massime dopo la traslitterazione: Nome/Cognome 60, Denominazione 80, Indirizzo 60, Descrizione 1000")
    void lunghezze() {
        conTenant(tenant.legalName("Č".repeat(100)).legalAddress("Ž".repeat(90)).comune("Bolzano").build());
        when(vociFatturaPmService.vociDaSplit(BOOKING)).thenReturn(List.of(
                new VociFatturaPmService.VoceFatturaPm("š".repeat(1200), new BigDecimal("122.00"), false)));
        Booking b = Booking.builder().id(BOOKING).fkTenantId(TENANT).fkPropertyId(5).externalBookingId("BK-1")
                .guestName("Ana " + "č".repeat(70)).guestCountry("999999999").guestPaeseIso("SI")
                .guestTaxCode("EST2026000000001").guestAddress("ž".repeat(80)).guestCitta("Ljubljana").build();
        when(bookingDAO.findById(BOOKING)).thenReturn(Optional.of(b));
        SdiFileDTO f = file(FATTURA);
        String xml = xml(f);
        conforme(xml);
        assertEquals("C".repeat(80), tag(xml, "Denominazione"));
        assertEquals("Z".repeat(60), tag(xml, "Indirizzo"));
        assertEquals("c".repeat(60), tag(cessionario(xml), "Cognome"));
        assertEquals("z".repeat(60), tag(cessionario(xml), "Indirizzo"));
        assertEquals(1000, tag(xml, "Descrizione").length());
    }

    @Test
    @DisplayName("Validazione: XML non conforme (numero con č) → 422 prima del progressivo, documento non in errore")
    void validazionePrimaDelProgressivo() {
        ospite("Ana Rossi", false);
        fattura("FT-2026-č01");                   // campo di sistema: non traslitterato, lo intercetta la validazione
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> service.generaEInvia(TENANT, FATTURA));
        assertTrue(e.getMessage().contains("U+010D") && e.getMessage().contains("prima del progressivo"), e.getMessage());
        verify(sdiProgressivoDAO, never()).getNextProgressivo();
        verify(fiscalDocumentDAO, never()).updateSdiError(any(), any());
        verify(fiscalDocumentDAO, never()).updateSdiInfo(any(), any(), any());
        assertThrows(IllegalStateException.class, () -> SdiXmlService.verificaCaratteriSdi("<a>č</a>"));
        assertThrows(IllegalStateException.class, () -> SdiXmlService.verificaCaratteriSdi("<a>\u0085</a>"));
        // Download: non bloccato, la validazione diventa un avviso
        assertTrue(file(FATTURA).getAvviso().contains("XML non conforme al tracciato SDI"));
    }

    @Test
    @DisplayName("Invio con traslitterazioni: non bloccato, progressivo consumato, audit con gli adattamenti")
    void invioConAdattamenti() throws Exception {
        ospite("Ana Mihelič", false);
        when(sdiProgressivoDAO.getNextProgressivo()).thenReturn("00042");
        String percorso = service.generaEInvia(TENANT, FATTURA);
        String xml = java.nio.file.Files.readString(Path.of(percorso), StandardCharsets.UTF_8);
        conforme(xml);
        assertEquals("00042", tag(xml, "ProgressivoInvio"));
        assertEquals("Mihelic", tag(cessionario(xml), "Cognome"));
        verify(fiscalDocumentDAO).updateSdiInfo(eq(FATTURA), eq("00042"), anyString());
        verify(fiscalDocumentDAO, never()).updateSdiError(any(), any());
        verify(auditService).log(eq("sdi.genera"), eq("FiscalDocument"), eq(FATTURA),
                argThat((String d) -> d.contains("Cognome ospite 'Mihelič' → 'Mihelic'")));
    }
}
