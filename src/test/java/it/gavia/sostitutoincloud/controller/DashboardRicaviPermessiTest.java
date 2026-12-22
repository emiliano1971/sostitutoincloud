package it.gavia.sostitutoincloud.controller;

import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService;
import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService.CustomUserDetails;
import it.gavia.sostitutoincloud.config.JwtUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /api/dashboard/ricavi attraverso la SecurityChain reale: stessa visibilità di
 * GET /api/dashboard (tenant_admin e pm_user sì, proprietario no). Token JWT generati nel test
 * per utenti locali esistenti (nessuna password); sola lettura.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class DashboardRicaviPermessiTest {

    private static final String URL = "/api/dashboard/ricavi";

    @Autowired MockMvc mvc;
    @Autowired JwtUtils jwtUtils;
    @Autowired DatabaseUserDetailsService userDetailsService;

    private String token(String email) {
        return "Bearer " + jwtUtils.generateToken((CustomUserDetails) userDetailsService.loadUserByUsername(email));
    }

    @Test
    @DisplayName("tenant_admin e pm_user: 200 con le due viste; anno selezionabile")
    void ruoliDellaDashboard() throws Exception {
        for (String email : new String[]{"admin@casavacanze.it", "pm@casavacanze.it"}) {
            mvc.perform(get(URL).header("Authorization", token(email)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.periodo").value("12m"))
                    .andExpect(jsonPath("$.mesi.length()").value(12))
                    .andExpect(jsonPath("$.mesi[0].documenti.ricaviOw").exists())
                    .andExpect(jsonPath("$.mesi[0].prenotazioni.ricaviOw").exists())
                    .andExpect(jsonPath("$.mesi[0].differenza.provvigionePmIva").exists());
        }
        mvc.perform(get(URL).param("periodo", "2026").header("Authorization", token("admin@casavacanze.it")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.da").value("2026-01"))
                .andExpect(jsonPath("$.a").value("2026-12"));
    }

    @Test
    @DisplayName("Proprietario: 403 (il portale proprietari non cambia); periodo non valido: 400")
    void respinti() throws Exception {
        mvc.perform(get(URL).header("Authorization", token("proprietario@email.it")))
                .andExpect(status().isForbidden());
        mvc.perform(get(URL).param("periodo", "abc").header("Authorization", token("admin@casavacanze.it")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
    }
}
