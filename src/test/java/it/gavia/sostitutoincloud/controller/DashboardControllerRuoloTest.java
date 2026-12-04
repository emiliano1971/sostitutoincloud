package it.gavia.sostitutoincloud.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService.CustomUserDetails;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GET /api/dashboard: il blocco "sdi" (card di fatturazione elettronica) compare nel JSON solo
 * per il tenant_admin; per pm_user e super_admin il campo è assente. Stesso ObjectMapper
 * dell'applicazione (null omessi), dati reali del tenant 1 in sola lettura. Cartelle SDI
 * temporanee: la lettura dei non abbinati non tocca /opt.
 */
@SpringBootTest
@ActiveProfiles("local")
@Transactional
class DashboardControllerRuoloTest {

    private static final Path BASE;

    static {
        try {
            BASE = Files.createTempDirectory("dashboard-ruolo-test");
            Files.createDirectories(BASE.resolve("elaborati").resolve("non_abbinati"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry r) {
        r.add("app.storage.sdi-incoming-path", () -> BASE.resolve("incoming").toString());
        r.add("app.storage.sdi-outgoing-path", () -> BASE.resolve("outgoing").toString());
        r.add("app.storage.sdi-elaborati-path", () -> BASE.resolve("elaborati").toString());
    }

    @Autowired DashboardController controller;
    @Autowired ObjectMapper objectMapper;

    @AfterEach
    void esci() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest(name = "{0} → sdi presente: {1}")
    @CsvSource({"ROLE_TENANT_ADMIN, true", "ROLE_PM_USER, false", "ROLE_SUPER_ADMIN, false"})
    @DisplayName("Blocco sdi solo per il tenant_admin")
    void bloccoSdiPerRuolo(String ruolo, boolean atteso) throws Exception {
        CustomUserDetails utente = new CustomUserDetails("test@casavacanze.it", "",
                List.of(new SimpleGrantedAuthority(ruolo)), 1, 1, null, true, false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(utente, null, utente.getAuthorities()));

        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(controller.getDashboard().getBody()));

        assertTrue(json.has("fattureDaInviareSDI"), "il resto della dashboard resta per tutti");
        assertEquals(atteso, json.has("sdi"), json.toString());
        if (atteso) {
            JsonNode sdi = json.get("sdi");
            for (String campo : new String[]{"inAttesa", "accettatiAnno", "mancataConsegnaAnno", "ko", "koUrgenti",
                    "koElenco", "giorniTermine", "unitaGiorni", "nonAbbinati"}) {
                assertTrue(sdi.has(campo), campo + " in " + sdi);
            }
        }
    }
}
