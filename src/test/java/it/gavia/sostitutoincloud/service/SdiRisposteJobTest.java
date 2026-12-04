package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService.CustomUserDetails;
import it.gavia.sostitutoincloud.controller.DocumentController;
import it.gavia.sostitutoincloud.controller.SdiController;
import it.gavia.sostitutoincloud.dto.sdi.SdiApplicaRequestDTO;
import it.gavia.sostitutoincloud.service.SdiRisposteLock.OperazioneInCorsoException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static it.gavia.sostitutoincloud.service.SdiNotificheFixture.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

/**
 * Job della verifica automatica delle risposte SDI (migration 046): il tick è chiamato a mano
 * (SdiRisposteEsecuzioneService.eseguiTick), lo scheduler è spento nei test
 * (src/test/resources/config/application.yml). Cartelle temporanee, mai /opt; DB annullato da
 * @Transactional. Tenant 1 (P.IVA 12345678901) e tenant 9 (12345678902) del DB locale.
 */
@SpringBootTest
@ActiveProfiles("local")
@Transactional
class SdiRisposteJobTest {

    private static final Path BASE = creaStorage("sdi-job-test");
    private static final String PIVA_9 = "12345678902";
    private static final int DOC_RC = 124;
    private static final String P_RC = "ZJRC1";

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry r) {
        r.add("app.storage.sdi-incoming-path", () -> BASE.resolve("incoming").toString());
        r.add("app.storage.sdi-outgoing-path", () -> BASE.resolve("outgoing").toString());
        r.add("app.storage.sdi-elaborati-path", () -> BASE.resolve("elaborati").toString());
    }

    @Autowired SdiRisposteEsecuzioneService esecuzione;
    @Autowired SdiRisposteLock lock;
    @Autowired SdiController sdiController;
    @Autowired DocumentController documentController;
    @Autowired ApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean SdiRispostaService sdiRispostaService;

    private Path incoming, nonAbbinati;

    @BeforeEach
    void prepara() {
        svuota(BASE);
        incoming = BASE.resolve("incoming");
        nonAbbinati = BASE.resolve("elaborati").resolve("non_abbinati");
        SecurityContextHolder.clearContext();   // il job gira senza contesto di sicurezza
        jdbc.update("UPDATE tenant_settings SET sdi_risposte_auto = FALSE, sdi_risposte_intervallo_min = 15");
        jdbc.update("DELETE FROM sdi_risposte_esecuzione");
        jdbc.update("UPDATE fiscal_document SET sdi_progressivo = ?, sdi_identifier = NULL, sdi_error_msg = NULL, "
                + "sdi_file_path = NULL, sdi_esito_at = NULL, fk_sdi_esito_id = NULL, "
                + "fk_stato_documento_id = (SELECT id FROM stato_documento WHERE codice = 'sent_sdi') WHERE id = ?",
                P_RC, DOC_RC);
    }

    @AfterEach
    void esci() {
        SecurityContextHolder.clearContext();
    }

    // ───────────────────────────── utilità ─────────────────────────────

    private void auto(int tenantId, int intervallo) {
        jdbc.update("UPDATE tenant_settings SET sdi_risposte_auto = TRUE, sdi_risposte_intervallo_min = ? "
                + "WHERE fk_tenant_id = ?", intervallo, tenantId);
    }

    private static String notificaIgnota(String piva, String prog) {
        return "IT" + piva + "_" + prog + "_RC_001.xml";
    }

    private Map<String, Object> esecuzione(int tenantId) {
        List<Map<String, Object>> r = jdbc.queryForList(
                "SELECT * FROM sdi_risposte_esecuzione WHERE fk_tenant_id = ?", tenantId);
        return r.isEmpty() ? null : r.get(0);
    }

    private List<String> inIncoming() throws Exception {
        try (var s = Files.list(incoming)) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private static void tenantAdmin() {
        CustomUserDetails u = new CustomUserDetails("admin@casavacanze.it", "",
                List.of(new SimpleGrantedAuthority("ROLE_TENANT_ADMIN")), 1, 1, null, true, false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(u, null, u.getAuthorities()));
    }

    /** Tiene un lock in un altro thread (il ReentrantLock è rientrante per lo stesso thread). */
    private static final class Occupante implements AutoCloseable {
        private final CountDownLatch preso = new CountDownLatch(1);
        private final CountDownLatch rilascia = new CountDownLatch(1);
        private final Thread thread;

        Occupante(java.util.function.Consumer<Runnable> conLock) throws InterruptedException {
            thread = new Thread(() -> conLock.accept(() -> {
                preso.countDown();
                try {
                    rilascia.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            thread.start();
            assertTrue(preso.await(5, TimeUnit.SECONDS), "lock non acquisito dall'altro thread");
        }

        @Override
        public void close() throws InterruptedException {
            rilascia.countDown();
            thread.join(5000);
        }
    }

    // ───────────────────────────── test ─────────────────────────────

    @Test
    @DisplayName("Scheduler spento nei test: nessun bean SdiRisposteJob")
    void schedulerSpentoNeiTest() {
        assertTrue(context.getBeansOfType(SdiRisposteJob.class).isEmpty());
    }

    @Test
    @DisplayName("Tenant con verifica automatica spenta: ignorato, file lasciati in incoming")
    void jobSpentoIgnorato() throws Exception {
        scrivi(incoming, notificaIgnota(PIVA, "ZJNO1"), rc("ZJNO1", "1"));

        assertEquals(0, esecuzione.eseguiTick(LocalDateTime.now()));

        assertEquals(List.of(notificaIgnota(PIVA, "ZJNO1")), inIncoming());
        assertNull(esecuzione(1));
    }

    @Test
    @DisplayName("Intervallo: a 10 minuti dall'ultima esecuzione no, a 20 sì (intervallo 15)")
    void intervalloRispettato() throws Exception {
        auto(1, 15);
        scrivi(incoming, notificaIgnota(PIVA, "ZJINT"), rc("ZJINT", "1"));
        LocalDateTime adesso = LocalDateTime.now();
        jdbc.update("INSERT INTO sdi_risposte_esecuzione (fk_tenant_id, origine, avviata_at) VALUES (1, 'job', ?)",
                adesso.minusMinutes(10));

        assertEquals(0, esecuzione.eseguiTick(adesso));
        assertEquals(1, inIncoming().size(), "non ancora scaduto");

        jdbc.update("UPDATE sdi_risposte_esecuzione SET avviata_at = ? WHERE fk_tenant_id = 1", adesso.minusMinutes(20));
        assertEquals(1, esecuzione.eseguiTick(adesso));

        assertTrue(inIncoming().isEmpty());
        assertTrue(Files.exists(nonAbbinati.resolve(notificaIgnota(PIVA, "ZJINT"))));
        Map<String, Object> e = esecuzione(1);
        assertEquals("job", e.get("origine"));
        assertEquals(1, e.get("non_abbinati"));
        assertEquals(1, e.get("errori"));
        assertNull(e.get("errore"));
        assertNotNull(e.get("ultima_ok_at"));

        // Appena eseguito: al tick successivo il tenant non è di nuovo scaduto
        assertEquals(0, esecuzione.eseguiTick(LocalDateTime.now()));
    }

    @Test
    @DisplayName("Due tenant con file diversi: ognuno i propri, l'altro prefisso resta; audit firmato system")
    void dueTenant() throws Exception {
        auto(1, 15);
        auto(9, 15);
        scrivi(incoming, nomeNotifica(P_RC, "RC"), rc(P_RC, "7001"));                   // tenant 1, abbinata
        scrivi(incoming, notificaIgnota(PIVA_9, "ZJ9A"), rc("ZJ9A", "1"));             // tenant 9, non abbinate
        scrivi(incoming, notificaIgnota(PIVA_9, "ZJ9B"), rc("ZJ9B", "1"));
        scrivi(incoming, "IT99999999999_ZJALT_RC_001.xml", rc("ZJALT", "1"));         // nessun tenant

        assertEquals(2, esecuzione.eseguiTick(LocalDateTime.now()));

        Map<String, Object> t1 = esecuzione(1);
        assertEquals(1, t1.get("elaborati"));
        assertEquals(1, t1.get("accettati"));
        assertEquals(0, t1.get("non_abbinati"));
        Map<String, Object> t9 = esecuzione(9);
        assertEquals(0, t9.get("elaborati"));
        assertEquals(2, t9.get("non_abbinati"));
        assertEquals(List.of("IT99999999999_ZJALT_RC_001.xml"), inIncoming(), "il prefisso sconosciuto resta");

        assertEquals("accepted", jdbc.queryForObject("SELECT s.codice FROM fiscal_document f JOIN stato_documento s "
                + "ON s.id = f.fk_stato_documento_id WHERE f.id = ?", String.class, DOC_RC));
        // Audit senza SecurityContext: email system, tenant del documento, nessun utente
        Map<String, Object> audit = jdbc.queryForMap("SELECT user_email, fk_tenant_id, fk_utente_id FROM audit_log "
                + "WHERE action = 'sdi.risposta.rc' AND entity_id = ? AND details LIKE ? ORDER BY id DESC LIMIT 1",
                DOC_RC, "%" + P_RC + "%");
        assertEquals("system", audit.get("user_email"));
        assertEquals(1, audit.get("fk_tenant_id"));
        assertNull(audit.get("fk_utente_id"));
    }

    @Test
    @DisplayName("Errore su un tenant: registrato sul suo, l'altro viene elaborato lo stesso")
    void erroreSuUnTenantNonFermaGliAltri() throws Exception {
        auto(1, 15);
        auto(9, 15);
        doThrow(new RuntimeException("disco pieno")).when(sdiRispostaService).elaboraRisposte(eq(PIVA_9), any());
        scrivi(incoming, notificaIgnota(PIVA, "ZJERR"), rc("ZJERR", "1"));
        scrivi(incoming, notificaIgnota(PIVA_9, "ZJERR"), rc("ZJERR", "1"));

        esecuzione.eseguiTick(LocalDateTime.now());

        assertNull(esecuzione(1).get("errore"));
        assertEquals(1, esecuzione(1).get("non_abbinati"));
        assertEquals("Errore imprevisto: disco pieno", esecuzione(9).get("errore"));
        assertNull(esecuzione(9).get("ultima_ok_at"));
        assertEquals(List.of(notificaIgnota(PIVA_9, "ZJERR")), inIncoming(), "il file del tenant in errore resta");
    }

    @Test
    @DisplayName("Lock: con il pulsante in corso il job salta il tenant; pulsante, Applica e Carica rispondono 409")
    void lockConPulsanteInCorso() throws Exception {
        auto(1, 15);
        scrivi(incoming, notificaIgnota(PIVA, "ZJLCK"), rc("ZJLCK", "1"));

        try (Occupante pulsante = new Occupante(r -> lock.conTenant(1, SdiRisposteEsecuzioneService.DESCR_MANUALE,
                () -> { r.run(); return null; }))) {
            assertEquals(0, esecuzione.eseguiTick(LocalDateTime.now()), "tenant occupato: saltato");
            assertEquals(1, inIncoming().size());
            assertNull(esecuzione(1), "nessuna esecuzione registrata");

            OperazioneInCorsoException ex = assertThrows(OperazioneInCorsoException.class,
                    () -> esecuzione.eseguiManuale(1));
            assertTrue(ex.getMessage().startsWith("Operazione già in corso, riprova tra qualche istante"), ex.getMessage());

            tenantAdmin();
            ResponseEntity<?> r = sdiController.elaboraRisposte();
            assertEquals(409, r.getStatusCode().value());
            assertEquals(409, documentController.sdiEsitoApplica(DOC_RC, new SdiApplicaRequestDTO(nomeNotifica(P_RC, "RC")))
                    .getStatusCode().value());
            assertEquals(409, documentController.sdiEsitoCarica(DOC_RC, null).getStatusCode().value());
            SecurityContextHolder.clearContext();
        }

        // Lock rilasciato: il tick successivo elabora
        assertEquals(1, esecuzione.eseguiTick(LocalDateTime.now()));
        assertTrue(inIncoming().isEmpty());
    }

    @Test
    @DisplayName("Lock globale: con la verifica del super_admin in corso il job salta tutti i tenant")
    void lockGlobale() throws Exception {
        auto(1, 15);
        scrivi(incoming, notificaIgnota(PIVA, "ZJGLB"), rc("ZJGLB", "1"));
        try (Occupante superAdmin = new Occupante(r -> lock.conTutti(SdiRisposteEsecuzioneService.DESCR_GLOBALE,
                () -> { r.run(); return null; }))) {
            assertEquals(0, esecuzione.eseguiTick(LocalDateTime.now()));
            assertEquals(1, inIncoming().size());
        }
    }

    @Test
    @DisplayName("Pulsante: funziona con SDI disabilitato, registra 'manuale' e azzera l'intervallo del job")
    void pulsanteManuale() throws Exception {
        auto(1, 15);
        jdbc.update("UPDATE tenant_settings SET sdi_abilitato = FALSE WHERE fk_tenant_id = 1");   // annullato dal rollback
        scrivi(incoming, notificaIgnota(PIVA, "ZJMAN"), rc("ZJMAN", "1"));
        tenantAdmin();

        ResponseEntity<?> r = sdiController.elaboraRisposte();

        assertEquals(200, r.getStatusCode().value(), String.valueOf(r.getBody()));
        assertTrue(inIncoming().isEmpty());
        Map<String, Object> e = esecuzione(1);
        assertEquals("manuale", e.get("origine"));
        assertEquals(1, e.get("non_abbinati"));

        SecurityContextHolder.clearContext();
        assertEquals(0, esecuzione.eseguiTick(LocalDateTime.now()), "appena eseguito a mano: il job aspetta l'intervallo");
    }
}
