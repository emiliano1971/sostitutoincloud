package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.dao.BookingDAO;
import it.gavia.sostitutoincloud.dao.CodiceTributoDAO;
import it.gavia.sostitutoincloud.dao.ComuneItalianoDAO;
import it.gavia.sostitutoincloud.dao.CuRecordDAO;
import it.gavia.sostitutoincloud.dao.F24RecordDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentRigaNdcDAO;
import it.gavia.sostitutoincloud.dao.OwnerProfileDAO;
import it.gavia.sostitutoincloud.dao.PropertyDAO;
import it.gavia.sostitutoincloud.dao.StatoDocumentoDAO;
import it.gavia.sostitutoincloud.dao.TenantDAO;
import it.gavia.sostitutoincloud.dao.TenantSettingsDAO;
import it.gavia.sostitutoincloud.dao.TipoDocumentoDAO;
import it.gavia.sostitutoincloud.dao.WithholdingLedgerDAO;
import it.gavia.sostitutoincloud.dto.settlement.SettlementBookingDTO;
import it.gavia.sostitutoincloud.dto.settlement.SettlementDetailDTO;
import it.gavia.sostitutoincloud.model.Booking;
import it.gavia.sostitutoincloud.model.CodiceTributo;
import it.gavia.sostitutoincloud.model.CuRecord;
import it.gavia.sostitutoincloud.model.F24Record;
import it.gavia.sostitutoincloud.model.FiscalDocument;
import it.gavia.sostitutoincloud.model.FiscalDocumentRigaNdc;
import it.gavia.sostitutoincloud.model.OwnerProfile;
import it.gavia.sostitutoincloud.model.Property;
import it.gavia.sostitutoincloud.model.Tenant;
import it.gavia.sostitutoincloud.model.TenantSettings;
import it.gavia.sostitutoincloud.model.TipoDocumento;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

/**
 * Nomi con caratteri fuori da WinAnsi nei PDF: fattura, nota di credito, ricevuta e liquidazione
 * (OpenHTMLToPDF con Liberation Sans + DejaVu Sans), F24 e CU (AcroForm con Liberation Sans).
 * I caratteri senza glifo diventano □. DAO simulati; template dal classpath, la CU (assente dal
 * classpath) da una copia in una cartella temporanea.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PdfUnicodeTest {

    private static final int TENANT = 1;
    private static final int BOOKING = 20;
    private static final int FATTURA = 10;
    private static final int NDC = 11;
    private static final int RICEVUTA = 12;

    /** Nomi attesi tali e quali nel testo estratto. */
    private static final List<String> NOMI = List.of("Rūta Mačiežienė", "Tomáš Gianluca Müller", "Łukasz",
            "Őri", "Иван Петров", "Γιώργος");
    private static final String CINESE = "王小明";
    private static final String TUTTI = String.join(", ", NOMI) + " " + CINESE;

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
    @Mock SettlementService settlementService;
    @Mock F24RecordDAO f24RecordDAO;
    @Mock CodiceTributoDAO codiceTributoDAO;
    @Mock CuRecordDAO cuRecordDAO;
    @Mock WithholdingLedgerDAO withholdingLedgerDAO;
    @Mock ComuneItalianoDAO comuneItalianoDAO;

    @InjectMocks DocumentPdfService documentPdfService;
    @InjectMocks SettlementPdfService settlementPdfService;
    @InjectMocks F24PdfService f24PdfService;
    @InjectMocks CuPdfService cuPdfService;

    @BeforeEach
    void setUp() {
        when(tipoDocumentoDAO.findById(1)).thenReturn(Optional.of(TipoDocumento.builder().id(1).codice("fattura").build()));
        when(tipoDocumentoDAO.findById(2)).thenReturn(Optional.of(TipoDocumento.builder().id(2).codice("ricevuta").build()));
        when(tipoDocumentoDAO.findById(3)).thenReturn(Optional.of(TipoDocumento.builder().id(3).codice("nota_credito").build()));
        tenant("Gestioni Srl");
        when(tenantSettingsDAO.findByTenantId(TENANT)).thenReturn(Optional.of(TenantSettings.builder()
                .regimeFiscalePm("RF01").naturaIvaEsente("N2.1")
                .dataNascita(LocalDate.of(1980, 1, 1)).sesso("M").comuneNascita("Roma").provinciaNascita("RM").build()));
        when(bookingDAO.findById(BOOKING)).thenReturn(Optional.of(Booking.builder()
                .id(BOOKING).fkTenantId(TENANT).fkPropertyId(5).externalBookingId("BK-1").guestName(TUTTI)
                .checkinDate(LocalDate.of(2026, 12, 1)).checkoutDate(LocalDate.of(2026, 12, 3)).nights(2).build()));
        when(propertyDAO.findById(anyInt())).thenReturn(Optional.of(Property.builder().id(5).displayName("Casa").city("Roma").build()));
        owner("Mario", "Bianchi");
        when(vociFatturaPmService.vociDaSplit(BOOKING)).thenReturn(List.of(
                new VociFatturaPmService.VoceFatturaPm("Riaddebito pulizie", new BigDecimal("50.00"), false)));
        when(rigaNdcDAO.findByFiscalDocumentId(NDC)).thenReturn(List.of(FiscalDocumentRigaNdc.builder()
                .descrizione("Riaddebito pulizie").importoStornato(new BigDecimal("50.00"))
                .imponibileStornato(new BigDecimal("40.98")).build()));
        for (int[] d : new int[][]{{FATTURA, 1}, {NDC, 3}, {RICEVUTA, 2}}) {
            when(fiscalDocumentDAO.findById(d[0])).thenReturn(Optional.of(FiscalDocument.builder()
                    .id(d[0]).fkTenantId(TENANT).fkBookingId(BOOKING).fkTipoDocumentoId(d[1]).fkOwnerId(7)
                    .fkDocumentoCollegatoId(d[0] == NDC ? FATTURA : null)
                    .documentNumber("DOC-" + d[0]).issueDate(LocalDate.of(2026, 12, 3))
                    .recipientName(TUTTI).recipientTaxCode("RSSMRA80A01H501U")
                    .imponibile(new BigDecimal("40.98")).vatAmount(new BigDecimal("9.02")).totalAmount(new BigDecimal("50.00"))
                    .aliquotaIva(new BigDecimal("22.00")).canoneLocazione(new BigDecimal("200.00"))
                    .build()));
        }
    }

    private void tenant(String legalName) {
        when(tenantDAO.findById(TENANT)).thenReturn(Optional.of(Tenant.builder()
                .id(TENANT).legalName(legalName).vatNumber("12345678901").taxCode("12345678901")
                .legalAddress("Via Roma 1").comune("Roma").provincia("RM").cap("00100").build()));
    }

    private void owner(String nome, String cognome) {
        when(ownerProfileDAO.findById(anyInt())).thenReturn(Optional.of(OwnerProfile.builder().id(7)
                .firstName(nome).lastName(cognome).taxCode("BNCMRA70A01H501X").build()));
    }

    private static String testo(byte[] pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(d).replaceAll("\\s+", " ");
        }
    }

    /**
     * Il font Liberation dei campi è incorporato (sottoinsieme, nome "ABCDEF+LiberationSans") e ha
     * la ToUnicode: senza, poppler e i lettori PDF mostrano ed estraggono testo illeggibile.
     */
    private static void liberationIncorporato(byte[] pdf) throws Exception {
        List<PDFont> trovati = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf)) {
            for (PDPage pagina : d.getPages()) {
                raccogliFont(pagina.getResources(), trovati, new HashSet<>());
            }
            List<PDFont> liberation = trovati.stream().filter(f -> f.getName().contains("LiberationSans")).toList();
            assertFalse(liberation.isEmpty(), "Liberation Sans usato nelle pagine");
            for (PDFont f : liberation) {
                assertTrue(f.isEmbedded(), f.getName() + " incorporato");
                assertTrue(f.getName().matches("[A-Z]{6}\\+LiberationSans"), f.getName());
                assertTrue(f.getCOSObject().containsKey(COSName.TO_UNICODE), f.getName() + " con ToUnicode");
            }
        }
    }

    private static void raccogliFont(PDResources r, List<PDFont> out, Set<COSBase> visti) throws Exception {
        if (r == null || !visti.add(r.getCOSObject())) return;
        for (COSName n : r.getFontNames()) out.add(r.getFont(n));
        for (COSName n : r.getXObjectNames()) {
            if (r.getXObject(n) instanceof PDFormXObject form) raccogliFont(form.getResources(), out, visti);
        }
    }

    /** Nomi tali e quali, cinese come □□□, nessun "#" al posto di una lettera (glifo mancante di Helvetica). */
    private static void nomiPresenti(String t) {
        for (String n : NOMI) {
            assertTrue(t.contains(n), n + " in: " + t);
        }
        assertTrue(t.contains("□□□"), "cinese come segnaposto: " + t);
        assertFalse(t.contains(CINESE.substring(0, 1)), t);
        // "#" attaccato a una lettera (R#ta): il "#" isolato è l'intestazione di colonna del rendiconto
        assertFalse(t.matches("(?s).*(\\p{L}#|#\\p{L}).*"), t);
    }

    @ParameterizedTest(name = "documento {0}")
    @ValueSource(ints = {FATTURA, NDC, RICEVUTA})
    @DisplayName("Fattura, nota di credito, ricevuta: nomi con i caratteri veri, cinese □□□")
    void documenti(int id) throws Exception {
        if (id == RICEVUTA) {
            owner("Γιώργος", "Mačiežienė");
        }
        String t = testo(documentPdfService.generaPdf(TENANT, id));
        nomiPresenti(t);
        if (id == RICEVUTA) {
            assertTrue(t.contains("Mačiežienė"), "proprietario: " + t);
        }
    }

    @Test
    @DisplayName("Liquidazione: proprietario e immobile con i caratteri veri, cinese □□□")
    void liquidazione() throws Exception {
        when(settlementService.findById(TENANT, 30)).thenReturn(Optional.of(SettlementDetailDTO.builder()
                .id(30).fkTenantId(TENANT).fkOwnerId(7).ownerName(TUTTI).period("2026-11").stato("pending")
                .totalAmount(new BigDecimal("100.00")).withholdingAmount(new BigDecimal("21.00"))
                .netAmount(new BigDecimal("79.00"))
                .bookings(List.of(SettlementBookingDTO.builder().bookingId(BOOKING).externalBookingId("BK-1")
                        .propertyName("Дом Γιώργος Łukasz").checkinDate(LocalDate.of(2026, 11, 1))
                        .checkoutDate(LocalDate.of(2026, 11, 3)).grossAmount(new BigDecimal("150.00"))
                        .ownerNetAmount(new BigDecimal("100.00")).withholdingAmount(new BigDecimal("21.00")).build()))
                .build()));
        String t = testo(settlementPdfService.generaPdf(TENANT, 30));
        nomiPresenti(t);
        assertTrue(t.contains("Дом Γιώργος Łukasz"), t);
    }

    private void f24Record() {
        when(f24RecordDAO.findById(35)).thenReturn(Optional.of(F24Record.builder().id(35).fkTenantId(TENANT)
                .fkCodiceTributoId(1).totalAmount(new BigDecimal("104.00")).periodoMese(11).periodoAnno(2026).build()));
        when(codiceTributoDAO.findById(1)).thenReturn(Optional.of(CodiceTributo.builder().id(1).codice("1919").build()));
    }

    @ParameterizedTest(name = "F24 contribuente {0}")
    @ValueSource(strings = {"Mačiežienė Rūta Srl", "Петров Иван"})
    @DisplayName("F24: denominazione lituana e cirillica senza eccezioni, testo estratto corretto, dimensione come Helvetica")
    void f24(String denominazione) throws Exception {
        tenant(denominazione);
        f24Record();
        byte[] pdf = f24PdfService.generaPdf(TENANT, 35);
        liberationIncorporato(pdf);
        String t = testo(pdf).replace(" ", "");
        assertTrue(t.contains(denominazione.replace(" ", "")), t);
        assertTrue(t.contains("1919"), t);
        // Dimensione automatica del campo ("0 Tf"): con Helvetica 9,7 pt; mai fuori dal riquadro
        float dimensione = dimensioneMassima(pdf, denominazione.substring(0, 4));
        assertTrue(dimensione > 8 && dimensione < 11, "dimensione " + dimensione);
    }

    @Test
    @DisplayName("F24 con soli caratteri WinAnsi: campi con il font del modello, Liberation non incorporato")
    void f24SoloWinAnsi() throws Exception {
        tenant("Casa Vacanze Müller Srl");
        f24Record();
        try (PDDocument d = Loader.loadPDF(f24PdfService.generaPdf(TENANT, 35))) {
            List<PDFont> trovati = new ArrayList<>();
            for (PDPage pagina : d.getPages()) {
                raccogliFont(pagina.getResources(), trovati, new HashSet<>());
            }
            assertTrue(trovati.stream().noneMatch(f -> f.getName().contains("LiberationSans")),
                    trovati.stream().map(PDFont::getName).toList().toString());
        }
    }

    /** Dimensione massima (pt) dei caratteri delle righe di testo che contengono la parola. */
    private static float dimensioneMassima(byte[] pdf, String parola) throws Exception {
        float[] max = {0};
        PDFTextStripper stripper = new PDFTextStripper() {
            @Override
            protected void writeString(String text, List<TextPosition> posizioni) throws java.io.IOException {
                if (text.contains(parola)) {
                    for (TextPosition p : posizioni) {
                        max[0] = Math.max(max[0], p.getFontSizeInPt());
                    }
                }
                super.writeString(text, posizioni);
            }
        };
        try (PDDocument d = Loader.loadPDF(pdf)) {
            stripper.getText(d);
        }
        assertTrue(max[0] > 0, "parola non trovata: " + parola);
        return max[0];
    }

    @ParameterizedTest(name = "CU percipiente {0}")
    @ValueSource(strings = {"Mačiežienė", "Петров"})
    @DisplayName("CU: cognome lituano e cirillico senza eccezioni, testo estratto corretto")
    void cu(String cognome, @TempDir Path dir) throws Exception {
        // Modello CU fuori dal classpath: copia in sola lettura in una cartella temporanea
        Path modello = Path.of("/opt/sostitutoincloud/storage/templates/CU_modelloORDINARIO_2026.pdf");
        assumeTrue(Files.isRegularFile(modello), "modello CU non disponibile in questo ambiente");
        Files.copy(modello, dir.resolve(modello.getFileName()));
        ReflectionTestUtils.setField(cuPdfService, "templatesPath", dir.toString());

        owner("Ūla Иван", cognome);
        when(cuRecordDAO.findById(15)).thenReturn(Optional.of(CuRecord.builder().id(15).fkTenantId(TENANT)
                .fkOwnerId(7).taxYear(2026).stato("generated").totalCompensi(new BigDecimal("1000.00"))
                .totalImponibile(new BigDecimal("1000.00")).totalRitenute(new BigDecimal("210.00")).build()));
        byte[] pdf = cuPdfService.generaPdf(TENANT, 15);
        liberationIncorporato(pdf);
        String t = testo(pdf).replace(" ", "");
        assertTrue(t.contains(cognome), t);
        assertTrue(t.contains("ŪlaИван"), t);
        float dimensione = dimensioneMassima(pdf, cognome.substring(0, 4));
        assertTrue(dimensione > 5 && dimensione < 13, "dimensione " + dimensione);
    }
}
