package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService.CustomUserDetails;
import it.gavia.sostitutoincloud.dto.sdi.SdiEsitoDocumentoDTO;
import it.gavia.sostitutoincloud.dto.sdi.SdiNotificaDTO;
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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static it.gavia.sostitutoincloud.service.SdiNotificheFixture.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Esito SDI per singolo documento: ricerca (sola lettura), applicazione e caricamento di una
 * notifica (SdiRispostaService.cercaNotifiche / applica / carica).
 *
 * <p>Storage in una cartella temporanea (mai /opt/...); DB annullato da @Transactional. Il
 * documento è la fattura 124 del tenant 1 con progressivi di prova; il progressivo storico è un
 * audit sdi.genera inserito dal test. Richiede sdi_abilitato = true per il tenant 1 (non viene
 * modificato dal test).
 */
@SpringBootTest
@ActiveProfiles("local")
@Transactional
class SdiEsitoDocumentoTest {

    private static final Path BASE = creaStorage("sdi-esito-test");

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry r) {
        r.add("app.storage.sdi-incoming-path", () -> BASE.resolve("incoming").toString());
        r.add("app.storage.sdi-outgoing-path", () -> BASE.resolve("outgoing").toString());
        r.add("app.storage.sdi-elaborati-path", () -> BASE.resolve("elaborati").toString());
    }

    private static final int TENANT = 1;
    private static final int DOC = 124;
    private static final String ATTUALE = "ZTDOC2";
    private static final String STORICO = "ZTDOC1";
    private static final String XML_MIME = "application/xml";

    @Autowired SdiRispostaService service;
    @Autowired JdbcTemplate jdbc;

    private Path incoming, outgoing, elaborati, nonAbbinati, archivio;

    @BeforeEach
    void prepara() {
        svuota(BASE);
        incoming = BASE.resolve("incoming");
        outgoing = BASE.resolve("outgoing");
        elaborati = BASE.resolve("elaborati");
        nonAbbinati = elaborati.resolve("non_abbinati");
        CustomUserDetails utente = new CustomUserDetails("admin@casavacanze.it", "",
                List.of(new SimpleGrantedAuthority("ROLE_tenant_admin")), TENANT, 1, null, true, false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(utente, null, utente.getAuthorities()));
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                "SELECT sdi_abilitato FROM tenant_settings WHERE fk_tenant_id = ?", Boolean.class, TENANT),
                "precondizione: SDI abilitato per il tenant 1");
        // Documento inviato con ATTUALE dopo un primo invio STORICO (Riprova)
        jdbc.update("UPDATE fiscal_document SET sdi_progressivo = ?, sdi_identifier = NULL, sdi_error_msg = NULL, "
                + "sdi_file_path = NULL, fk_stato_documento_id = (SELECT id FROM stato_documento WHERE codice = 'sent_sdi') "
                + "WHERE id = ?", ATTUALE, DOC);
        jdbc.update("INSERT INTO audit_log (fk_tenant_id, user_email, action, entity_type, entity_id, details, ip_address) "
                + "VALUES (?, 'test', 'sdi.genera', 'FiscalDocument', ?, ?, 'test')", TENANT, DOC,
                "Generato XML SDI: " + nomeFattura(STORICO));
        jdbc.update("INSERT INTO audit_log (fk_tenant_id, user_email, action, entity_type, entity_id, details, ip_address) "
                + "VALUES (?, 'test', 'sdi.genera', 'FiscalDocument', ?, ?, 'test')", TENANT, DOC,
                "Generato XML SDI: " + nomeFattura(ATTUALE));
        String anno = String.valueOf(jdbc.queryForObject("SELECT extract(year FROM issue_date)::int FROM fiscal_document "
                + "WHERE id = ?", Integer.class, DOC));
        archivio = elaborati.resolve(PIVA).resolve(anno);
    }

    @AfterEach
    void esci() {
        SecurityContextHolder.clearContext();
    }

    private String stato() {
        return jdbc.queryForObject("SELECT s.codice FROM fiscal_document f JOIN stato_documento s "
                + "ON s.id = f.fk_stato_documento_id WHERE f.id = ?", String.class, DOC);
    }

    private Object campo(String colonna) {
        return jdbc.queryForMap("SELECT " + colonna + " AS v FROM fiscal_document WHERE id = ?", DOC).get("v");
    }

    private int audit(String azione) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = ? AND entity_id = ? "
                + "AND entity_type = 'FiscalDocument' AND details LIKE '%ZTDOC%'", Integer.class, azione, DOC);
    }

    private List<String> elenco(Path dir) throws Exception {
        if (!Files.isDirectory(dir)) return List.of();
        try (var s = Files.walk(dir)) {
            return s.filter(Files::isRegularFile).map(p -> dir.relativize(p).toString()).sorted().toList();
        }
    }

    private static MockMultipartFile upload(String nome, String contenuto) {
        return new MockMultipartFile("file", nome, XML_MIME, contenuto.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("Ricerca: progressivo attuale e storico in tutte le cartelle, errori NS, nessuna scrittura")
    void ricercaSolaLettura() throws Exception {
        scrivi(incoming, nomeNotifica(ATTUALE, "RC"), rc(ATTUALE, "2001"));
        scrivi(nonAbbinati, nomeNotifica(STORICO, "RC"), rc(STORICO, "2000"));
        scrivi(archivio.resolve(STORICO), nomeNotifica(STORICO, "NS"), ns(STORICO, "1999"));
        scrivi(archivio.resolve(STORICO), nomeFattura(STORICO), "<fattura/>");     // la fattura non è una notifica
        scrivi(incoming, "IT99999999999_" + ATTUALE + "_RC_001.xml", rc(ATTUALE, "9")); // altro tenant
        List<String> prima = elenco(BASE);

        SdiEsitoDocumentoDTO r = service.cercaNotifiche(TENANT, DOC);

        assertEquals(ATTUALE, r.getProgressivoAttuale());
        // Gli invii reali del documento (audit sdi.genera locale) precedono quelli del test
        List<String> storici = r.getProgressiviStorici();
        assertEquals(STORICO, storici.get(storici.size() - 1), storici::toString);
        assertFalse(storici.contains(ATTUALE), "l'attuale non è uno storico");
        assertEquals("sent_sdi", r.getStatoDocumento());
        Map<String, SdiNotificaDTO> n = r.getNotifiche().stream()
                .collect(Collectors.toMap(SdiNotificaDTO::getNomeFile, Function.identity()));
        assertEquals(3, n.size(), n.keySet()::toString);

        SdiNotificaDTO rcAttuale = n.get(nomeNotifica(ATTUALE, "RC"));
        assertEquals("incoming", rcAttuale.getCartella());
        assertEquals("RC", rcAttuale.getTipo());
        assertTrue(rcAttuale.isProgressivoAttuale());
        assertEquals("2001", rcAttuale.getIdentificativoSdi());
        assertEquals("2026-12-01T10:00:00.000+01:00", rcAttuale.getDataRicezione());
        assertEquals("2026-12-01T10:05:00.000+01:00", rcAttuale.getDataConsegna());
        assertTrue(rcAttuale.isApplicabile(), rcAttuale::getMotivo);

        SdiNotificaDTO rcStorico = n.get(nomeNotifica(STORICO, "RC"));
        assertEquals("non_abbinati", rcStorico.getCartella());
        assertFalse(rcStorico.isProgressivoAttuale());
        assertFalse(rcStorico.isApplicabile());
        assertTrue(rcStorico.getMotivo().contains("progressivo precedente " + STORICO), rcStorico.getMotivo());
        assertTrue(rcStorico.getAvviso().contains("doppio invio"), rcStorico.getAvviso());

        SdiNotificaDTO nsStorico = n.get(nomeNotifica(STORICO, "NS"));
        assertEquals("elaborati", nsStorico.getCartella());
        assertEquals(List.of(new SdiNotificaDTO.Errore("00313", "Paese non valido"),
                new SdiNotificaDTO.Errore("00417", "Codice fiscale assente")), nsStorico.getErrori());
        assertFalse(nsStorico.isApplicabile());
        assertNull(nsStorico.getAvviso(), "uno scarto storico non è un doppio invio");

        assertEquals(prima, elenco(BASE), "la ricerca non sposta né scrive file");
        assertEquals("sent_sdi", stato());
    }

    @Test
    @DisplayName("Applica RC da incoming: accepted, identificativo, archivio, outgoing chiuso, audit")
    void applicaAccepted() throws Exception {
        scrivi(outgoing, nomeFattura(ATTUALE), "<fattura/>");
        scrivi(archivio.resolve(ATTUALE), nomeFattura(ATTUALE), "<fattura/>");
        scrivi(incoming, nomeNotifica(ATTUALE, "RC"), rc(ATTUALE, "2001"));

        String msg = service.applica(TENANT, DOC, nomeNotifica(ATTUALE, "RC"));

        assertTrue(msg.contains("accettato"), msg);
        assertEquals("accepted", stato());
        assertEquals("2001", campo("sdi_identifier"));
        assertEquals(1, audit("sdi.risposta.rc"));
        assertTrue(Files.exists(archivio.resolve(ATTUALE).resolve(nomeNotifica(ATTUALE, "RC"))));
        assertFalse(Files.exists(incoming.resolve(nomeNotifica(ATTUALE, "RC"))));
        assertFalse(Files.exists(outgoing.resolve(nomeFattura(ATTUALE))));
        // Ora è archiviata: compare nella ricerca come già elaborata
        SdiNotificaDTO dopo = service.cercaNotifiche(TENANT, DOC).getNotifiche().get(0);
        assertEquals("elaborati", dopo.getCartella());
        assertFalse(dopo.isApplicabile());
    }

    @Test
    @DisplayName("Con SDI disabilitato Carica e Applica funzionano: sdi_abilitato governa solo gli invii")
    void caricaEApplicaConSdiDisabilitato() throws Exception {
        // Solo dentro la transazione del test: annullato dal rollback
        jdbc.update("UPDATE tenant_settings SET sdi_abilitato = FALSE WHERE fk_tenant_id = ?", TENANT);

        SdiNotificaDTO caricata = service.carica(TENANT, DOC, upload(nomeNotifica(ATTUALE, "RC"), rc(ATTUALE, "2009")));
        assertTrue(caricata.isApplicabile(), String.valueOf(caricata.getMotivo()));
        assertTrue(Files.exists(incoming.resolve(nomeNotifica(ATTUALE, "RC"))));

        String msg = service.applica(TENANT, DOC, nomeNotifica(ATTUALE, "RC"));

        assertTrue(msg.contains("accettato"), msg);
        assertEquals("accepted", stato());
        assertEquals("2009", campo("sdi_identifier"));
    }

    @Test
    @DisplayName("Applica NS da non_abbinati: rejected con gli errori, notifica archiviata")
    void applicaRejected() throws Exception {
        scrivi(nonAbbinati, nomeNotifica(ATTUALE, "NS"), ns(ATTUALE, "2002"));

        service.applica(TENANT, DOC, nomeNotifica(ATTUALE, "NS"));

        assertEquals("rejected", stato());
        assertEquals("[00313] Paese non valido; [00417] Codice fiscale assente;", campo("sdi_error_msg"));
        assertEquals("2002", campo("sdi_identifier"));
        assertEquals(1, audit("sdi.risposta.ns"));
        assertTrue(Files.exists(archivio.resolve(ATTUALE).resolve(nomeNotifica(ATTUALE, "NS"))));
        assertFalse(Files.exists(nonAbbinati.resolve(nomeNotifica(ATTUALE, "NS"))));
    }

    @Test
    @DisplayName("Applica su documento non sent_sdi: rifiutato, nulla cambia")
    void documentoNonSentSdi() throws Exception {
        jdbc.update("UPDATE fiscal_document SET fk_stato_documento_id = "
                + "(SELECT id FROM stato_documento WHERE codice = 'rejected') WHERE id = ?", DOC);
        scrivi(incoming, nomeNotifica(ATTUALE, "RC"), rc(ATTUALE, "2001"));
        List<String> prima = elenco(BASE);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> service.applica(TENANT, DOC, nomeNotifica(ATTUALE, "RC")));

        assertTrue(e.getMessage().contains("stato rejected"), e.getMessage());
        assertEquals("rejected", stato());
        assertNull(campo("sdi_identifier"));
        assertEquals(0, audit("sdi.risposta.rc"));
        assertEquals(prima, elenco(BASE));
    }

    @Test
    @DisplayName("Applica con progressivo che non corrisponde: storico (avviso doppio invio) o estraneo")
    void progressivoNonCorrisponde() throws Exception {
        scrivi(incoming, nomeNotifica(STORICO, "RC"), rc(STORICO, "2000"));
        // Nome del progressivo attuale ma NomeFile interno di un'altra fattura
        scrivi(incoming, nomeNotifica(ATTUALE, "MC"), mc("ZTALTRO", "2003"));
        List<String> prima = elenco(BASE);

        IllegalStateException storico = assertThrows(IllegalStateException.class,
                () -> service.applica(TENANT, DOC, nomeNotifica(STORICO, "RC")));
        assertTrue(storico.getMessage().contains("progressivo precedente"), storico.getMessage());
        assertTrue(storico.getMessage().contains("doppio invio"), storico.getMessage());

        IllegalStateException estraneo = assertThrows(IllegalStateException.class,
                () -> service.applica(TENANT, DOC, nomeNotifica(ATTUALE, "MC")));
        assertTrue(estraneo.getMessage().contains("non corrisponde"), estraneo.getMessage());

        assertThrows(IllegalArgumentException.class, () -> service.applica(TENANT, DOC, "../" + nomeNotifica(ATTUALE, "RC")));
        assertThrows(IllegalStateException.class, () -> service.applica(TENANT, DOC, nomeNotifica(ATTUALE, "NS")),
                "notifica inesistente");

        assertEquals("sent_sdi", stato());
        assertNull(campo("sdi_identifier"));
        assertEquals(prima, elenco(BASE));
    }

    @Test
    @DisplayName("Documento di un altro tenant: non trovato")
    void altroTenant() {
        assertThrows(java.util.NoSuchElementException.class, () -> service.cercaNotifiche(9, DOC));
        assertThrows(java.util.NoSuchElementException.class, () -> service.cercaNotifiche(TENANT, -1));
    }

    @Test
    @DisplayName("Carica: valida in incoming e applicabile; duplicato, progressivo, dimensione, XXE, radice rifiutati")
    void carica() throws Exception {
        SdiNotificaDTO ok = service.carica(TENANT, DOC, upload(nomeNotifica(ATTUALE, "NS"), ns(ATTUALE, "2002")));
        assertEquals("incoming", ok.getCartella());
        assertTrue(ok.isApplicabile(), ok::getMotivo);
        assertEquals(2, ok.getErrori().size());
        assertTrue(Files.exists(incoming.resolve(nomeNotifica(ATTUALE, "NS"))));
        assertEquals("sent_sdi", stato(), "il caricamento non applica");
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'sdi.risposta.caricata' "
                + "AND entity_id = ? AND details LIKE '%ZTDOC2%'", Integer.class, DOC));

        assertThrows(SdiRispostaService.NotificaGiaPresenteException.class,
                () -> service.carica(TENANT, DOC, upload(nomeNotifica(ATTUALE, "NS"), ns(ATTUALE, "2002"))));
        IllegalArgumentException storico = assertThrows(IllegalArgumentException.class,
                () -> service.carica(TENANT, DOC, upload(nomeNotifica(STORICO, "RC"), rc(STORICO, "1"))));
        assertTrue(storico.getMessage().contains("progressivo precedente"), storico.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> service.carica(TENANT, DOC, upload(nomeNotifica("ZTALTRO", "RC"), rc("ZTALTRO", "1"))));
        assertThrows(IllegalArgumentException.class,
                () -> service.carica(TENANT, DOC, upload("IT99999999999_" + ATTUALE + "_RC_001.xml", rc(ATTUALE, "1"))));
        assertThrows(IllegalArgumentException.class,
                () -> service.carica(TENANT, DOC, upload("ricevuta.xml", rc(ATTUALE, "1"))));
        assertThrows(IllegalArgumentException.class, () -> service.carica(TENANT, DOC,
                upload(nomeNotifica(ATTUALE, "RC"), rc(ATTUALE, "1") + "<!--" + "x".repeat(SdiRispostaService.MAX_NOTIFICA_BYTES) + "-->")));
        IllegalArgumentException xxe = assertThrows(IllegalArgumentException.class,
                () -> service.carica(TENANT, DOC, upload(nomeNotifica(ATTUALE, "RC"), xxe(ATTUALE))));
        assertTrue(xxe.getMessage().contains("XML della notifica non valido"), xxe.getMessage());
        IllegalArgumentException radice = assertThrows(IllegalArgumentException.class,
                () -> service.carica(TENANT, DOC, upload(nomeNotifica(ATTUALE, "RC"), ns(ATTUALE, "1"))));
        assertTrue(radice.getMessage().contains("non è una notifica RC"), radice.getMessage());
        IllegalArgumentException nomeFile = assertThrows(IllegalArgumentException.class,
                () -> service.carica(TENANT, DOC, upload(nomeNotifica(ATTUALE, "MC"), mc("ZTALTRO", "1"))));
        assertTrue(nomeFile.getMessage().contains("non riguarda la fattura"), nomeFile.getMessage());

        try (var s = Files.list(incoming)) {
            assertEquals(List.of(nomeNotifica(ATTUALE, "NS")), s.map(p -> p.getFileName().toString()).toList(),
                    "solo la notifica valida è stata salvata");
        }

        // Poi si applica con il percorso normale
        service.applica(TENANT, DOC, nomeNotifica(ATTUALE, "NS"));
        assertEquals("rejected", stato());
    }
}
