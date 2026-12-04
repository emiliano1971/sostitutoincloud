package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService.CustomUserDetails;
import it.gavia.sostitutoincloud.dao.BookingDAO;
import it.gavia.sostitutoincloud.dao.CanaleOtaDAO;
import it.gavia.sostitutoincloud.dao.ImportFileDAO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportConfirmDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportPreviewDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportPreviewRowDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportResultDTO;
import it.gavia.sostitutoincloud.dto.importing.ImportColumnMappingDTO;
import it.gavia.sostitutoincloud.dto.importing.ImportUploadResponseDTO;
import it.gavia.sostitutoincloud.model.ImportFile;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Archivio dei file originali dell'import (ImportFileService, migration 043): flag per tenant,
 * salvataggio alla conferma, nessun file se annullato o senza prenotazioni importate, blocco se
 * il salvataggio fallisce, retention, isolamento per tenant.
 *
 * <p>Archivio in una cartella temporanea (mai /opt/...); DB annullato da @Transactional, flag
 * del tenant compreso. Il flag è false di default: i test che archiviano lo accendono.
 */
@SpringBootTest
@ActiveProfiles("local")
@Transactional
class ImportFileArchivioTest {

    private static final Path BASE;
    static {
        try {
            BASE = Files.createTempDirectory("import-archivio-test");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry r) {
        r.add("app.storage.import-path", BASE::toString);
        // Soglia altissima: il warning sullo spazio scatta sempre e l'import deve riuscire comunque
        r.add("app.storage.min-free-mb", () -> "999999999");
    }

    private static final String XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final int TENANT = 1;
    private static final String[] BOOKING_HEADERS = {
            "Id", "Stato", "Struttura", "Importo totale", "Adulti", "Arrivo", "Partenza", "Origine", "Cliente"};
    private static final String[] GUEST_HEADERS = {"Id", "Nome", "Cognome", "Nazionalità"};

    @Autowired BookingImportService bookingImportService;
    @Autowired ImportFileService importFileService;
    @Autowired ImportFileDAO importFileDAO;
    @Autowired BookingDAO bookingDAO;
    @Autowired CanaleOtaDAO canaleOtaDAO;
    @Autowired JdbcTemplate jdbc;

    private int contatore = 0;

    @BeforeEach
    void prepara() throws IOException {
        svuota();
        CustomUserDetails utente = new CustomUserDetails("admin@casavacanze.it", "",
                List.of(new SimpleGrantedAuthority("ROLE_tenant_admin")), TENANT, 1, null, true, false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(utente, null, utente.getAuthorities()));
        assertFalse(flag(TENANT), "precondizione: archivio import spento di default");
    }

    @AfterEach
    void esci() throws IOException {
        Files.setPosixFilePermissions(BASE, PosixFilePermissions.fromString("rwx------"));
        SecurityContextHolder.clearContext();
    }

    // ── supporto ──────────────────────────────────────────────────────────

    private void svuota() throws IOException {
        Files.setPosixFilePermissions(BASE, PosixFilePermissions.fromString("rwx------"));
        try (Stream<Path> s = Files.walk(BASE)) {
            s.sorted(Comparator.reverseOrder()).filter(p -> !p.equals(BASE)).forEach(p -> p.toFile().delete());
        }
    }

    private boolean flag(int tenantId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT import_archivio_abilitato FROM tenant WHERE id = ?", Boolean.class, tenantId));
    }

    private void accendi(int tenantId, boolean valore) {
        jdbc.update("UPDATE tenant SET import_archivio_abilitato = ? WHERE id = ?", valore, tenantId);
    }

    private List<Path> fileArchivio() throws IOException {
        try (Stream<Path> s = Files.walk(BASE)) {
            return s.filter(Files::isRegularFile).sorted().toList();
        }
    }

    /**
     * Totale righe import_file: usato solo come differenza prima/dopo un'operazione, perché il DB
     * locale può contenere import reali (es. quelli archiviati dall'interfaccia) che il test non tocca.
     */
    private int righe() {
        return jdbc.queryForObject("SELECT count(*) FROM import_file", Integer.class);
    }

    /** Righe import_file dell'import di un'anteprima del test. */
    private int righe(Anteprima a) {
        return importFileDAO.findByImportId(importId(a)).size();
    }

    private static UUID importId(Anteprima a) {
        return UUID.fromString(a.preview().getImportSessionId());
    }

    /** Audit di un'azione sui file di un solo import: i dettagli riportano l'import_id. */
    private int audit(String azione, UUID importId) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = ? AND entity_type = 'ImportFile' "
                + "AND details LIKE ?", Integer.class, azione, "%" + importId + "%");
    }

    /** Righe import_file presenti prima del test (import reali): id → riga, per verificare che restino intatte. */
    private List<ImportFile> righeEsistenti() {
        return jdbc.query("SELECT id, path_relativo, sha256, delete_after FROM import_file ORDER BY id",
                (rs, n) -> ImportFile.builder().id(rs.getInt("id")).pathRelativo(rs.getString("path_relativo"))
                        .sha256(rs.getString("sha256")).deleteAfter(rs.getTimestamp("delete_after").toLocalDateTime())
                        .build());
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

    /** Upload + anteprima di una prenotazione nuova (con file ospiti se richiesto). */
    private record Anteprima(BookingImportPreviewDTO preview, String externalId, byte[] prenotazioni, byte[] ospiti) {}

    private Anteprima anteprima(boolean conOspiti) throws Exception {
        String id = "TESTARCH-" + System.currentTimeMillis() + "-" + (++contatore);
        String giorno = String.format("%02d", 1 + contatore);
        byte[] prenotazioni = xlsx(BOOKING_HEADERS, List.<String[]>of(new String[]{id, "CONFIRMADA", "Ca' Serenella",
                "300.00", "2", "2027-05-" + giorno, "2027-05-" + String.format("%02d", 2 + contatore), "Booking.com", "Luca Rossi"}));
        byte[] ospiti = conOspiti ? xlsx(GUEST_HEADERS, List.<String[]>of(new String[]{id, "Luca", "Rossi", "100000216"})) : null;
        ImportUploadResponseDTO upload = bookingImportService.uploadFiles(TENANT,
                new MockMultipartFile("bookingFile", "Prenotazioni novembre.xlsx", XLSX_MIME, prenotazioni),
                conOspiti ? new MockMultipartFile("guestFile", "../ospiti\u0007.xlsx", XLSX_MIME, ospiti) : null, 0);
        ImportColumnMappingDTO mapping = new ImportColumnMappingDTO();
        mapping.setBookingMapping(upload.getSuggestedBookingMapping());
        mapping.setGuestMapping(upload.getSuggestedGuestMapping());
        BookingImportPreviewDTO preview = bookingImportService.previewWithMapping(
                TENANT, upload.getBookingSessionId(), upload.getGuestSessionId(), mapping);
        assertEquals(1, preview.getNewCount(), () -> preview.getRows().toString());
        return new Anteprima(preview, id, prenotazioni, ospiti);
    }

    private BookingImportResultDTO conferma(Anteprima a, List<Integer> righe) {
        BookingImportConfirmDTO dto = new BookingImportConfirmDTO();
        dto.setImportSessionId(a.preview().getImportSessionId());
        dto.setSelectedRowNumbers(righe != null ? righe
                : a.preview().getRows().stream().map(BookingImportPreviewRowDTO::getRowNumber).toList());
        return bookingImportService.confirm(TENANT, dto);
    }

    private boolean importata(Anteprima a) {
        Integer canale = canaleOtaDAO.findByCodice("booking").orElseThrow().getId();
        return bookingDAO.findByExternalBookingId(a.externalId(), TENANT, canale).isPresent();
    }

    // ── test ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Flag spento: nessun file, nessuna riga, nessun errore anche con la cartella non scrivibile")
    void flagSpento() throws Exception {
        Anteprima a = anteprima(true);
        Files.setPosixFilePermissions(BASE, PosixFilePermissions.fromString("r-x------"));
        int prima = righe();

        BookingImportResultDTO r = conferma(a, null);

        assertEquals(1, r.getImported(), () -> String.valueOf(r.getErrorMessages()));
        assertTrue(importata(a));
        assertEquals(List.of(), fileArchivio());
        assertEquals(prima, righe(), "nessuna riga aggiunta");
        assertEquals(0, righe(a));
        assertEquals(0, audit("import.file.archiviato", importId(a)));
        assertEquals(0, audit("import.file.errore", importId(a)));
    }

    @Test
    @DisplayName("Flag acceso: file prenotazioni e ospiti in {tenant}/{anno}/, righe con hash e dimensione, audit")
    void flagAcceso() throws Exception {
        accendi(TENANT, true);
        accendi(9, false);
        Anteprima a = anteprima(true);
        int prima = righe();

        BookingImportResultDTO r = conferma(a, null);

        assertEquals(1, r.getImported(), () -> String.valueOf(r.getErrorMessages()));
        assertEquals(prima + 2, righe(), "due righe aggiunte: prenotazioni e ospiti");
        assertFalse(r.toString().contains(BASE.toString()), "nessun path nella risposta");
        List<Path> file = fileArchivio();
        assertEquals(2, file.size(), file::toString);
        String anno = String.valueOf(LocalDate.now().getYear());
        UUID importId = UUID.fromString(a.preview().getImportSessionId());
        for (Path p : file) {
            assertEquals(BASE.resolve("1").resolve(anno), p.getParent(), "isolamento per tenant e anno");
            assertTrue(p.getFileName().toString().matches("\\d{8}T\\d{6}_" + importId + "_(prenotazioni|ospiti)\\.xlsx"),
                    p.getFileName().toString());
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(p)));
        }
        List<ImportFile> righe = importFileDAO.findByImportId(importId);
        assertEquals(2, righe.size());
        ImportFile pren = righe.stream().filter(f -> f.getTipo().equals("prenotazioni")).findFirst().orElseThrow();
        ImportFile osp = righe.stream().filter(f -> f.getTipo().equals("ospiti")).findFirst().orElseThrow();
        assertEquals("Prenotazioni novembre.xlsx", pren.getNomeOriginale());
        assertEquals("ospiti.xlsx", osp.getNomeOriginale(), "senza percorso né caratteri di controllo");
        assertEquals(ImportFileService.sha256(a.prenotazioni()), pren.getSha256());
        assertEquals(a.prenotazioni().length, pren.getDimensioneBytes());
        assertEquals(ImportFileService.sha256(a.ospiti()), osp.getSha256());
        assertEquals(TENANT, pren.getFkTenantId());
        assertEquals(1, pren.getFkUtenteId());
        assertEquals(pren.getCreatedAt().plusMonths(12), pren.getDeleteAfter());
        assertTrue(pren.getPathRelativo().startsWith("1/" + anno + "/"), pren.getPathRelativo());
        assertTrue(Files.readAllBytes(BASE.resolve(pren.getPathRelativo())).length == a.prenotazioni().length);
        assertEquals(2, audit("import.file.archiviato", importId));
        String dettaglio = jdbc.queryForObject("SELECT details FROM audit_log WHERE action = 'import.file.archiviato' "
                + "AND entity_id = ?", String.class, pren.getId());
        assertTrue(dettaglio.contains(pren.getSha256()) && dettaglio.contains("Prenotazioni novembre.xlsx"), dettaglio);
        assertFalse(dettaglio.contains(BASE.toString()), "nessun path assoluto nell'audit");
    }

    @Test
    @DisplayName("Solo anteprima o zero prenotazioni importate: nessun file e nessun .part")
    void annullatoOZeroImportate() throws Exception {
        accendi(TENANT, true);
        int prima = righe();
        Anteprima maiConfermata = anteprima(true);
        assertEquals(List.of(), fileArchivio());

        Anteprima a = anteprima(true);
        BookingImportResultDTO r = conferma(a, List.of(999_999));   // nessuna riga selezionata
        assertEquals(0, r.getImported());
        assertEquals(List.of(), fileArchivio(), "né file definitivi né .part");
        assertEquals(prima, righe(), "nessuna riga aggiunta");
        assertEquals(0, righe(maiConfermata));
        assertEquals(0, righe(a));
        assertEquals(0, audit("import.file.archiviato", importId(a)));
    }

    @Test
    @DisplayName("Flag acceso e cartella non scrivibile: import bloccato, nessuna prenotazione")
    void salvataggioImpossibile() throws Exception {
        accendi(TENANT, true);
        Anteprima a = anteprima(false);
        Files.setPosixFilePermissions(BASE, PosixFilePermissions.fromString("r-x------"));
        int prima = righe();

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> conferma(a, null));

        assertTrue(e.getMessage().contains("import bloccato"), e.getMessage());
        assertFalse(importata(a), "nessuna prenotazione inserita");
        assertEquals(prima, righe(), "nessuna riga aggiunta");
        assertEquals(0, righe(a));
        assertEquals(0, audit("import.file.archiviato", importId(a)));
    }

    @Test
    @DisplayName("Cambio del flag tra due conferme: archivia solo la conferma con il flag acceso")
    void cambioFlag() throws Exception {
        Anteprima spento = anteprima(false);
        Anteprima acceso = anteprima(false);

        int prima = righe();

        conferma(spento, null);
        assertEquals(prima, righe(), "flag spento: nessuna riga aggiunta");
        accendi(TENANT, true);
        conferma(acceso, null);
        accendi(TENANT, false);

        assertEquals(prima + 1, righe(), "flag acceso: una riga (solo prenotazioni)");
        assertEquals(1, righe(acceso));
        assertEquals(0, righe(spento));
        assertEquals(1, audit("import.file.archiviato", importId(acceso)));
        assertEquals(0, audit("import.file.archiviato", importId(spento)));
        assertEquals(1, fileArchivio().size());
    }

    @Test
    @DisplayName("Retention: scaduti cancellati (anche con flag spento), file mancante, non scaduto intatto, .part orfani")
    void retention() throws Exception {
        // Righe reali già presenti (es. import archiviati dall'interfaccia): quelle non scadute devono
        // restare intatte. Eventuali righe reali già scadute verrebbero cercate sotto la cartella
        // temporanea (mai in /opt) e contate come mancanti; la cancellazione è annullata dal rollback.
        List<ImportFile> esistenti = righeEsistenti();
        List<ImportFile> esistentiValide = esistenti.stream()
                .filter(f -> f.getDeleteAfter().isAfter(LocalDateTime.now().plusMinutes(1))).toList();
        int esistentiScadute = esistenti.size() - esistentiValide.size();
        int prima = righe();

        LocalDateTime passato = LocalDateTime.now().minusMonths(13);
        Path presente = Files.createDirectories(BASE.resolve("1/2025")).resolve("a_prenotazioni.csv");
        Files.writeString(presente, "x", StandardCharsets.UTF_8);
        Path futuro = BASE.resolve("1/2025").resolve("c_prenotazioni.csv");
        Files.writeString(futuro, "z", StandardCharsets.UTF_8);
        Path altroTenant = Files.createDirectories(BASE.resolve("9/2025")).resolve("d_ospiti.csv");
        Files.writeString(altroTenant, "w", StandardCharsets.UTF_8);
        Integer idPresente = inserisci(1, "1/2025/a_prenotazioni.csv", passato, passato.plusMonths(12));
        Integer idMancante = inserisci(1, "1/2025/b_ospiti.csv", passato, passato.plusMonths(12));
        Integer idFuturo = inserisci(1, "1/2025/c_prenotazioni.csv", LocalDateTime.now(), LocalDateTime.now().plusMonths(12));
        Integer idAltro = inserisci(9, "9/2025/d_ospiti.csv", passato, passato.plusMonths(12));
        Path orfano = BASE.resolve("1/2025/vecchio.xlsx.part");
        Files.writeString(orfano, "p", StandardCharsets.UTF_8);
        Files.setLastModifiedTime(orfano, FileTime.from(Instant.now().minus(2, ChronoUnit.DAYS)));
        Path recente = BASE.resolve("1/2025/recente.xlsx.part");
        Files.writeString(recente, "p", StandardCharsets.UTF_8);

        ImportFileService.EsitoRetention esito = importFileService.eliminaScaduti();

        assertEquals(2, esito.eliminati(), esito::toString);
        assertEquals(1 + esistentiScadute, esito.mancanti(), esito::toString);
        assertEquals(0, esito.errori(), esito::toString);
        assertEquals(1, esito.parzialiRimossi(), esito::toString);
        assertFalse(Files.exists(presente));
        assertFalse(Files.exists(altroTenant), "tenant 9 ha il flag spento: la retention cancella comunque");
        assertTrue(Files.exists(futuro));
        assertFalse(Files.exists(orfano));
        assertTrue(Files.exists(recente), "un .part recente può essere una conferma in corso");
        // 4 righe del test inserite, 3 cancellate; righe reali scadute cancellate solo nella transazione
        assertEquals(prima + 1 - esistentiScadute, righe());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM import_file WHERE id = ?", Integer.class, idFuturo));
        for (Integer id : List.of(idPresente, idMancante, idAltro)) {
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM import_file WHERE id = ?", Integer.class, id));
        }
        List<ImportFile> dopo = righeEsistenti();
        for (ImportFile f : esistentiValide) {
            assertTrue(dopo.contains(f), "riga reale non scaduta intatta: id=" + f.getId());
        }
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'import.file.eliminato' "
                + "AND entity_id = ? AND fk_tenant_id = 1 AND user_email = 'system'", Integer.class, idPresente));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'import.file.eliminato' "
                + "AND entity_id = ? AND fk_tenant_id = 9", Integer.class, idAltro));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'import.file.mancante' "
                + "AND entity_id = ?", Integer.class, idMancante));
    }

    private Integer inserisci(int tenant, String pathRelativo, LocalDateTime creato, LocalDateTime deleteAfter) {
        return importFileDAO.insert(ImportFile.builder()
                .fkTenantId(tenant).fkUtenteId(null).importId(UUID.randomUUID())
                .tipo(pathRelativo.contains("ospiti") ? "ospiti" : "prenotazioni")
                .nomeOriginale("originale.csv").pathRelativo(pathRelativo)
                .dimensioneBytes(1L).sha256("0".repeat(64))
                .createdAt(creato).deleteAfter(deleteAfter).build());
    }
}
