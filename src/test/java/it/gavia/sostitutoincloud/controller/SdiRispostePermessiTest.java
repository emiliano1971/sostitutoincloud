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
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Permessi della verifica automatica delle risposte SDI (migration 046), attraverso la
 * SecurityChain reale: la modifica spetta solo al super_admin (/api/admin/**); il tenant_admin
 * la vede in sola lettura in /api/settings e non la può cambiare con il PUT delle impostazioni.
 * Token JWT generati nel test per utenti locali esistenti (nessuna password); DB annullato da
 * @Transactional.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class SdiRispostePermessiTest {

    private static final String URL = "/api/admin/tenants/1/sdi-risposte";

    @Autowired MockMvc mvc;
    @Autowired JwtUtils jwtUtils;
    @Autowired DatabaseUserDetailsService userDetailsService;
    @Autowired JdbcTemplate jdbc;

    private String tenantAdmin, superAdmin;

    @BeforeEach
    void token() {
        tenantAdmin = "Bearer " + jwtUtils.generateToken(
                (CustomUserDetails) userDetailsService.loadUserByUsername("admin@casavacanze.it"));
        superAdmin = "Bearer " + jwtUtils.generateToken(
                (CustomUserDetails) userDetailsService.loadUserByUsername("superadmin@sostitutoincloud.it"));
        jdbc.update("UPDATE tenant_settings SET sdi_risposte_auto = FALSE, sdi_risposte_intervallo_min = 15 "
                + "WHERE fk_tenant_id = 1");
    }

    private Map<String, Object> db() {
        return jdbc.queryForMap("SELECT sdi_risposte_auto, sdi_risposte_intervallo_min FROM tenant_settings "
                + "WHERE fk_tenant_id = 1");
    }

    @Test
    @DisplayName("tenant_admin: 403 su lettura e modifica della configurazione admin")
    void tenantAdminRespinto() throws Exception {
        mvc.perform(get(URL).header("Authorization", tenantAdmin)).andExpect(status().isForbidden());
        mvc.perform(put(URL).header("Authorization", tenantAdmin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"auto\":true,\"intervalloMin\":10}")).andExpect(status().isForbidden());
        assertEquals(Boolean.FALSE, db().get("sdi_risposte_auto"));
    }

    @Test
    @DisplayName("super_admin: legge e modifica; intervallo sotto 5 → 400; tenant inesistente → 404")
    void superAdminModifica() throws Exception {
        mvc.perform(get(URL).header("Authorization", superAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.auto").value(false))
                .andExpect(jsonPath("$.intervalloMin").value(15));

        mvc.perform(put(URL).header("Authorization", superAdmin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"auto\":true,\"intervalloMin\":10}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.auto").value(true))
                .andExpect(jsonPath("$.intervalloMin").value(10));
        assertEquals(Boolean.TRUE, db().get("sdi_risposte_auto"));
        assertEquals(10, db().get("sdi_risposte_intervallo_min"));

        mvc.perform(put(URL).header("Authorization", superAdmin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"intervalloMin\":4}"))
                .andExpect(status().isBadRequest());
        assertEquals(10, db().get("sdi_risposte_intervallo_min"));

        mvc.perform(get("/api/admin/tenants/999999/sdi-risposte").header("Authorization", superAdmin))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("tenant_admin: vede i campi in /api/settings ma il PUT delle impostazioni non li cambia")
    void tenantAdminSolaLettura() throws Exception {
        jdbc.update("UPDATE tenant_settings SET sdi_risposte_auto = TRUE, sdi_risposte_intervallo_min = 20 "
                + "WHERE fk_tenant_id = 1");

        mvc.perform(get("/api/settings").header("Authorization", tenantAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sdiRisposteAuto").value(true))
                .andExpect(jsonPath("$.sdiRisposteIntervalloMin").value(20));

        mvc.perform(put("/api/settings").header("Authorization", tenantAdmin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sdiRisposteAuto\":false,\"sdiRisposteIntervalloMin\":7,\"numerazioneAutomatica\":true}"))
                .andExpect(status().isOk());
        assertEquals(Boolean.TRUE, db().get("sdi_risposte_auto"), "il PUT del tenant non tocca la verifica automatica");
        assertEquals(20, db().get("sdi_risposte_intervallo_min"));
    }
}
