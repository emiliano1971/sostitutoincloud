package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService.CustomUserDetails;
import it.gavia.sostitutoincloud.dto.sdi.SdiElaborazioneResultDTO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static it.gavia.sostitutoincloud.service.SdiNotificheFixture.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regressione dell'elaborazione globale delle risposte SDI (SdiRispostaService.elaboraRisposte):
 * esiti RC, NS, MC, MT e tutti i casi non abbinati, con contatori, stati, audit e file.
 *
 * <p>Storage in una cartella temporanea (mai /opt/...); DB annullato da @Transactional. I
 * documenti sono fatture del tenant 1 a cui il test assegna progressivi di prova.
 */
@SpringBootTest
@ActiveProfiles("local")
@Transactional
class SdiElaboraRisposteTest {

    private static final Path BASE = creaStorage("sdi-elabora-test");

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry r) {
        r.add("app.storage.sdi-incoming-path", () -> BASE.resolve("incoming").toString());
        r.add("app.storage.sdi-outgoing-path", () -> BASE.resolve("outgoing").toString());
        r.add("app.storage.sdi-elaborati-path", () -> BASE.resolve("elaborati").toString());
    }

    /** Fatture sent_sdi del tenant 1 (solo locale) e progressivi di prova. */
    private static final int DOC_RC = 124, DOC_NS = 205, DOC_MC = 254, DOC_TARDIVO = 260;
    private static final String P_RC = "ZTRC1", P_NS = "ZTNS1", P_MC = "ZTMC1", P_TARDIVO = "ZTOLD";

    @Autowired SdiRispostaService sdiRispostaService;
    @Autowired it.gavia.sostitutoincloud.dao.FiscalDocumentDAO fiscalDocumentDAO;
    @Autowired JdbcTemplate jdbc;

    private Path incoming, outgoing, elaborati;

    @BeforeEach
    void prepara() {
        svuota(BASE);
        incoming = BASE.resolve("incoming");
        outgoing = BASE.resolve("outgoing");
        elaborati = BASE.resolve("elaborati");
        CustomUserDetails utente = new CustomUserDetails("admin@casavacanze.it", "",
                List.of(new SimpleGrantedAuthority("ROLE_tenant_admin")), 1, 1, null, true, false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(utente, null, utente.getAuthorities()));
        for (Object[] d : new Object[][]{{DOC_RC, P_RC}, {DOC_NS, P_NS}, {DOC_MC, P_MC}, {DOC_TARDIVO, P_TARDIVO}}) {
            // sdi_file_path NULL: quello reale punta all'archivio in /opt, che esiste e farebbe
            // considerare archiviata qualunque fattura (archivia() lo usa come alternativa)
            jdbc.update("UPDATE fiscal_document SET sdi_progressivo = ?, sdi_identifier = NULL, sdi_error_msg = NULL, "
                    + "sdi_file_path = NULL, sdi_esito_at = NULL, fk_sdi_esito_id = NULL, "
                    + "fk_stato_documento_id = (SELECT id FROM stato_documento WHERE codice = 'sent_sdi') WHERE id = ?",
                    d[1], d[0]);
        }
        jdbc.update("UPDATE fiscal_document SET fk_stato_documento_id = "
                + "(SELECT id FROM stato_documento WHERE codice = 'accepted') WHERE id = ?", DOC_TARDIVO);
    }

    @AfterEach
    void esci() {
        SecurityContextHolder.clearContext();
    }

    private String stato(int id) {
        return jdbc.queryForObject("SELECT s.codice FROM fiscal_document f JOIN stato_documento s "
                + "ON s.id = f.fk_stato_documento_id WHERE f.id = ?", String.class, id);
    }

    /** Codice sdi_esito del documento (migration 045), null se assente. */
    private String esito(int id) {
        return jdbc.queryForObject("SELECT e.codice FROM fiscal_document f LEFT JOIN sdi_esito e "
                + "ON e.id = f.fk_sdi_esito_id WHERE f.id = ?", String.class, id);
    }

    private Object esitoAt(int id) {
        return jdbc.queryForObject("SELECT sdi_esito_at FROM fiscal_document WHERE id = ?", Object.class, id);
    }

    private Map<String, Object> doc(int id) {
        return jdbc.queryForMap("SELECT sdi_identifier, sdi_error_msg, issue_date FROM fiscal_document WHERE id = ?", id);
    }

    private int audit(String azione, int id) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = ? AND entity_id = ? "
                + "AND entity_type = 'FiscalDocument' AND details LIKE '%ZT%'", Integer.class, azione, id);
    }

    private Path archivio(int id, String prog) {
        String anno = String.valueOf(((java.sql.Date) doc(id).get("issue_date")).toLocalDate().getYear());
        return elaborati.resolve(PIVA).resolve(anno).resolve(prog);
    }

    @Test
    @DisplayName("Elaborazione globale: RC/NS/MC/MT abbinati e tutti i casi non abbinati")
    void elaborazioneGlobale() throws Exception {
        // Fattura RC: in outgoing e già archiviata (come dopo generaEInvia) → esce da outgoing
        scrivi(outgoing, nomeFattura(P_RC), "<fattura/>");
        scrivi(archivio(DOC_RC, P_RC), nomeFattura(P_RC), "<fattura/>");
        // Fattura NS: in outgoing ma senza archivio → in outgoing resta
        scrivi(outgoing, nomeFattura(P_NS), "<fattura/>");

        scrivi(incoming, nomeNotifica(P_RC, "RC"), rc(P_RC, "1001"));
        scrivi(incoming, nomeNotifica(P_RC, "MT"), mt(P_RC, "1001"));
        scrivi(incoming, nomeNotifica(P_NS, "NS"), ns(P_NS, "1002"));
        scrivi(incoming, nomeNotifica(P_MC, "MC"), mc(P_MC, "1003"));
        // Non abbinati
        scrivi(incoming, "IT" + PIVA + "_ZTBAD.xml", rc(P_RC, "9"));                    // nome non conforme
        scrivi(incoming, nomeNotifica("ZTNONE", "RC"), rc("ZTNONE", "9"));             // progressivo ignoto
        scrivi(incoming, nomeNotifica(P_TARDIVO, "NS"), ns(P_TARDIVO, "9"));           // documento non sent_sdi
        scrivi(incoming, nomeNotifica("ZTXXE", "RC"), xxe("ZTXXE"));                   // DOCTYPE rifiutato
        scrivi(incoming, "IT" + PIVA + "_ZTNOF_RC_001.xml", "<RicevutaConsegna><IdentificativoSdI>9</IdentificativoSdI></RicevutaConsegna>");
        // Altro tenant: ignorato e lasciato in incoming
        scrivi(incoming, "IT99999999999_ZTALT_RC_001.xml", rc("ZTALT", "9"));

        SdiElaborazioneResultDTO r = sdiRispostaService.elaboraRisposte(PIVA);

        assertEquals(4, r.getElaborati(), r::toString);
        assertEquals(2, r.getAccettati(), r::toString);
        assertEquals(1, r.getScartati(), r::toString);
        assertEquals(1, r.getMetadati(), r::toString);
        assertEquals(5, r.getErrori(), r::toString);
        assertEquals(5, r.getNonAbbinati(), "migration 046: i non abbinati sono contati a parte");
        assertNull(r.getErrore());
        assertTrue(r.getDettagli().stream().anyMatch(d -> d.contains("scartata: [00313] Paese non valido; [00417] Codice fiscale assente;")),
                r.getDettagli()::toString);
        assertTrue(r.getDettagli().stream().anyMatch(d -> d.contains("esito ignorato") && d.contains("accepted")),
                r.getDettagli()::toString);

        // Stati e identificativo
        assertEquals("accepted", stato(DOC_RC));
        assertEquals("1001", doc(DOC_RC).get("sdi_identifier"));
        assertEquals("rejected", stato(DOC_NS));
        assertEquals("[00313] Paese non valido; [00417] Codice fiscale assente;", doc(DOC_NS).get("sdi_error_msg"));
        assertEquals("1002", doc(DOC_NS).get("sdi_identifier"));
        assertEquals("accepted", stato(DOC_MC));
        assertEquals("accepted", stato(DOC_TARDIVO), "esito tardivo: stato invariato");
        assertNull(doc(DOC_TARDIVO).get("sdi_identifier"));

        // Migration 045: codice e momento dell'esito (RC e MC si distinguono)
        assertEquals("RC", esito(DOC_RC));
        assertEquals("NS", esito(DOC_NS));
        assertEquals("MC", esito(DOC_MC));
        assertNotNull(esitoAt(DOC_RC));
        assertNotNull(esitoAt(DOC_NS));
        assertNotNull(esitoAt(DOC_MC));
        assertNull(esito(DOC_TARDIVO), "esito tardivo: nessun codice registrato");

        // Audit
        assertEquals(1, audit("sdi.risposta.rc", DOC_RC));
        assertEquals(1, audit("sdi.risposta.mt", DOC_RC));
        assertEquals(1, audit("sdi.risposta.ns", DOC_NS));
        assertEquals(1, audit("sdi.risposta.mc", DOC_MC));
        assertEquals(0, audit("sdi.risposta.ns", DOC_TARDIVO));

        // File: notifiche archiviate, fattura RC fuori da outgoing, NS senza archivio resta
        assertTrue(Files.exists(archivio(DOC_RC, P_RC).resolve(nomeNotifica(P_RC, "RC"))));
        assertTrue(Files.exists(archivio(DOC_RC, P_RC).resolve(nomeNotifica(P_RC, "MT"))));
        assertTrue(Files.exists(archivio(DOC_NS, P_NS).resolve(nomeNotifica(P_NS, "NS"))));
        assertTrue(Files.exists(archivio(DOC_MC, P_MC).resolve(nomeNotifica(P_MC, "MC"))));
        assertFalse(Files.exists(outgoing.resolve(nomeFattura(P_RC))));
        assertTrue(Files.exists(outgoing.resolve(nomeFattura(P_NS))));
        Path nonAbbinati = elaborati.resolve("non_abbinati");
        for (String n : List.of("IT" + PIVA + "_ZTBAD.xml", nomeNotifica("ZTNONE", "RC"),
                nomeNotifica(P_TARDIVO, "NS"), nomeNotifica("ZTXXE", "RC"), "IT" + PIVA + "_ZTNOF_RC_001.xml")) {
            assertTrue(Files.exists(nonAbbinati.resolve(n)), n);
        }
        try (var s = Files.list(incoming)) {
            assertEquals(List.of("IT99999999999_ZTALT_RC_001.xml"),
                    s.map(p -> p.getFileName().toString()).toList(), "in incoming resta solo l'altro tenant");
        }

        // Avviso dashboard: i 5 non abbinati hanno tutti il prefisso IT{piva}_ del tenant 1;
        // un file di un altro tenant e uno senza prefisso non contano
        scrivi(nonAbbinati, "IT99999999999_ZTALT_NS_001.xml", "<x/>");
        scrivi(nonAbbinati, "notifica-senza-prefisso.xml", "<x/>");
        SdiRispostaService.NonAbbinati na = sdiRispostaService.nonAbbinatiDelTenant(1);
        assertEquals(5, na.numero());
        assertNotNull(na.ultimo());
    }

    @Test
    @DisplayName("Migration 045: nuovo invio azzera esito e data; errore di invio registra la data senza codice")
    void esitoAzzeratoEErrore() throws Exception {
        scrivi(incoming, nomeNotifica(P_NS, "NS"), ns(P_NS, "1002"));
        sdiRispostaService.elaboraRisposte(PIVA);
        assertEquals("NS", esito(DOC_NS));
        assertNotNull(esitoAt(DOC_NS));

        // "Riprova": nuovo progressivo, documento di nuovo in attesa
        fiscalDocumentDAO.updateSdiInfo(DOC_NS, "ZTNS2", null);
        assertEquals("sent_sdi", stato(DOC_NS));
        assertNull(esito(DOC_NS));
        assertNull(esitoAt(DOC_NS));

        // Fallimento della generazione: stato error, data registrata, nessun codice esito
        fiscalDocumentDAO.updateSdiError(DOC_NS, "Errore generazione XML SDI: prova");
        assertEquals("error", stato(DOC_NS));
        assertNull(esito(DOC_NS));
        assertNotNull(esitoAt(DOC_NS));

        // Invio manuale: di nuovo in attesa, data azzerata
        fiscalDocumentDAO.updateSdiManuale(DOC_NS);
        assertNull(esitoAt(DOC_NS));
        assertEquals(0, sdiRispostaService.nonAbbinatiDelTenant(1).numero(), "cartella non_abbinati vuota");
    }
}
