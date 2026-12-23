package it.gavia.sostitutoincloud.controller;

import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService;
import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService.CustomUserDetails;
import it.gavia.sostitutoincloud.config.JwtUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * /api/canali-ota attraverso la SecurityChain reale. canale_ota è un'anagrafica globale
 * (nessun fk_tenant_id): la leggono tutti gli utenti autenticati, la scrive solo il super_admin.
 * Un tenant non deve poter cambiare un canale usato dagli altri tenant (isolamento).
 * Token JWT generati nel test per utenti locali esistenti (nessuna password); le scritture del
 * super_admin sono annullate con la transazione del test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class CanaleOtaPermessiTest {

    private static final String URL = "/api/canali-ota";
    private static final String SUPER_ADMIN = "superadmin@sostitutoincloud.it";
    private static final List<String> NON_SUPER_ADMIN =
            List.of("admin@casavacanze.it", "pm@casavacanze.it", "proprietario@email.it");

    @Autowired MockMvc mvc;
    @Autowired JwtUtils jwtUtils;
    @Autowired DatabaseUserDetailsService userDetailsService;
    @Autowired JdbcTemplate jdbc;

    private int canaleId;
    private Map<String, Object> canalePrima;

    @BeforeEach
    void canaleDiProva() {
        canaleId = jdbc.queryForObject("INSERT INTO canale_ota (codice, nome, commissione_default_pct, commissione_ivata, attivo) "
                + "VALUES (?, 'Canale permessi', 15.00, true, true) RETURNING id", Integer.class, "perm-" + System.nanoTime());
        canalePrima = statoCanale();
    }

    private Map<String, Object> statoCanale() {
        return jdbc.queryForMap("SELECT nome, commissione_default_pct, commissione_ivata, attivo FROM canale_ota WHERE id = ?", canaleId);
    }

    private String token(String email) {
        return "Bearer " + jwtUtils.generateToken((CustomUserDetails) userDetailsService.loadUserByUsername(email));
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder r, String email, String body) {
        return r.header("Authorization", token(email)).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    @DisplayName("Lettura: lista e dettaglio per ogni ruolo autenticato; senza token rifiutata")
    void lettura() throws Exception {
        for (String email : List.of(SUPER_ADMIN, "admin@casavacanze.it", "pm@casavacanze.it", "proprietario@email.it")) {
            mvc.perform(get(URL).header("Authorization", token(email))).andExpect(status().isOk());
            mvc.perform(get(URL + "/" + canaleId).header("Authorization", token(email)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nome").value("Canale permessi"));
        }
        mvc.perform(get(URL)).andExpect(status().is4xxClientError());
    }

    @Test
    @DisplayName("Scrittura da tenant_admin, pm_user e proprietario: 403 e canale invariato (isolamento tra tenant)")
    void scritturaNegata() throws Exception {
        int canaliPrima = jdbc.queryForObject("SELECT COUNT(*) FROM canale_ota", Integer.class);
        for (String email : NON_SUPER_ADMIN) {
            mvc.perform(json(post(URL), email, "{\"codice\":\"perm-nuovo\",\"nome\":\"Nuovo\",\"commissioneDefaultPct\":10}"))
                    .andExpect(status().isForbidden());
            mvc.perform(json(put(URL + "/" + canaleId), email, "{\"nome\":\"Cambiato\",\"commissioneIvata\":false}"))
                    .andExpect(status().isForbidden());
            mvc.perform(json(patch(URL + "/" + canaleId + "/status"), email, "{\"attivo\":false}"))
                    .andExpect(status().isForbidden());
        }
        assertEquals(canalePrima, statoCanale(), "il canale non deve cambiare");
        assertEquals(canaliPrima, jdbc.queryForObject("SELECT COUNT(*) FROM canale_ota", Integer.class), "nessun canale creato");
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{\"codice\":\"x\",\"nome\":\"x\"}"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    @DisplayName("Scrittura da super_admin: crea, modifica e cambia stato")
    void scritturaSuperAdmin() throws Exception {
        mvc.perform(json(post(URL), SUPER_ADMIN,
                        "{\"codice\":\"perm-sa-" + System.nanoTime() + "\",\"nome\":\"Creato da super admin\",\"commissioneDefaultPct\":10}"))
                .andExpect(status().is2xxSuccessful())
                .andExpect(jsonPath("$.nome").value("Creato da super admin"));
        mvc.perform(json(put(URL + "/" + canaleId), SUPER_ADMIN, "{\"nome\":\"Cambiato\",\"commissioneIvata\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nome").value("Cambiato"));
        mvc.perform(json(patch(URL + "/" + canaleId + "/status"), SUPER_ADMIN, "{\"attivo\":false}"))
                .andExpect(status().isOk());
        Map<String, Object> dopo = statoCanale();
        assertEquals("Cambiato", dopo.get("nome"));
        assertEquals(false, dopo.get("commissione_ivata"));
        assertEquals(false, dopo.get("attivo"));
    }
}
