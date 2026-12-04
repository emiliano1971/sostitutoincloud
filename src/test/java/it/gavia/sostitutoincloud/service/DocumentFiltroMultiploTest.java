package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService.CustomUserDetails;
import it.gavia.sostitutoincloud.dto.document.DocumentFilterDTO;
import it.gavia.sostitutoincloud.dto.document.DocumentListDTO;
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
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Filtri stato e tipo della lista documenti con più codici separati da virgola: "rejected,error"
 * (card Esito KO) e "fattura,nota_credito" (card Da inviare). DB del tenant 1, modifiche
 * annullate da @Transactional.
 */
@SpringBootTest
@ActiveProfiles("local")
@Transactional
class DocumentFiltroMultiploTest {

    @Autowired FiscalDocumentService fiscalDocumentService;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void utente() {
        CustomUserDetails utente = new CustomUserDetails("admin@casavacanze.it", "",
                List.of(new SimpleGrantedAuthority("ROLE_TENANT_ADMIN")), 1, 1, null, true, false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(utente, null, utente.getAuthorities()));
    }

    @AfterEach
    void esci() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Parsing: spazi, maiuscole, vuoti")
    void parsing() {
        assertEquals(Set.of(), FiscalDocumentService.valoriFiltro(null));
        assertEquals(Set.of(), FiscalDocumentService.valoriFiltro(" "));
        assertEquals(Set.of("rejected"), FiscalDocumentService.valoriFiltro("rejected"));
        assertEquals(Set.of("rejected", "error"), FiscalDocumentService.valoriFiltro(" Rejected , error ,"));
    }

    private List<DocumentListDTO> elenco(String stato, String tipo) {
        return fiscalDocumentService.findPage(1, DocumentFilterDTO.builder().stato(stato).tipo(tipo).build(), 0, 1000)
                .getContent();
    }

    @Test
    @DisplayName("stato=rejected,error: rifiutati ed errori insieme, nient'altro")
    void statoMultiplo() {
        // Un documento in errore in più, oltre al rifiutato già presente
        Integer id = jdbc.queryForObject("SELECT id FROM fiscal_document WHERE fk_tenant_id = 1 AND fk_stato_documento_id = "
                + "(SELECT id FROM stato_documento WHERE codice = 'sent_sdi') ORDER BY id LIMIT 1", Integer.class);
        jdbc.update("UPDATE fiscal_document SET fk_stato_documento_id = (SELECT id FROM stato_documento WHERE codice = 'error') "
                + "WHERE id = ?", id);

        List<DocumentListDTO> ko = elenco("rejected,error", null);
        int rifiutati = elenco("rejected", null).size();
        int errori = elenco("error", null).size();
        assertTrue(errori >= 1);
        assertEquals(rifiutati + errori, ko.size());
        assertTrue(ko.stream().allMatch(d -> Set.of("rejected", "error").contains(d.getStatoDocumento())), ko::toString);
    }

    @Test
    @DisplayName("tipo=fattura,nota_credito: fatture e NDC, mai ricevute")
    void tipoMultiplo() {
        List<DocumentListDTO> l = elenco(null, "fattura,nota_credito");
        assertEquals(elenco(null, "fattura").size() + elenco(null, "nota_credito").size(), l.size());
        assertTrue(l.stream().noneMatch(d -> "ricevuta".equals(d.getDocumentType())), l::toString);
    }
}
