package it.gavia.sostitutoincloud.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Nessun segreto nei log, con il livello DEBUG attivo come nel profilo local: login, chiamata
 * autenticata con il JWT, cambio password e conferma di reset con un token. Cattura tutti gli
 * eventi Log4j2 (messaggio ed eventuale stack trace) e verifica che non contengano password,
 * JWT, header Authorization o token di reset. L'utente di prova è creato nella transazione del
 * test e annullato alla fine; le password sono generate qui e non esistono altrove.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class LogSenzaSegretiTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired ObjectMapper json;

    private final List<String> righe = new CopyOnWriteArrayList<>();
    private AbstractAppender appender;
    private Level livelloRoot;

    @BeforeEach
    void catturaLog() {
        LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
        Configuration cfg = ctx.getConfiguration();
        appender = new AbstractAppender("cattura-test", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent e) {
                StringBuilder s = new StringBuilder(e.getLoggerName()).append(" - ")
                        .append(e.getMessage().getFormattedMessage());
                if (e.getThrown() != null) {
                    StringWriter w = new StringWriter();
                    e.getThrown().printStackTrace(new PrintWriter(w));
                    s.append('\n').append(w);
                }
                righe.add(s.toString());
            }
        };
        appender.start();
        LoggerConfig root = cfg.getRootLogger();
        // DEBUG sulla radice come nel profilo local, anche se la build gira con un altro profilo;
        // i logger con un livello proprio in log4j2.xml restano al loro livello.
        livelloRoot = root.getLevel();
        root.setLevel(Level.DEBUG);
        root.addAppender(appender, Level.ALL, null);
        cfg.getLoggers().values().stream().filter(l -> l != root && !l.isAdditive())
                .forEach(l -> l.addAppender(appender, Level.ALL, null));
        ctx.updateLoggers();
    }

    @AfterEach
    void rimuoviCattura() {
        LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
        Configuration cfg = ctx.getConfiguration();
        cfg.getLoggers().values().forEach(l -> l.removeAppender("cattura-test"));
        cfg.getRootLogger().removeAppender("cattura-test");
        cfg.getRootLogger().setLevel(livelloRoot);
        ctx.updateLoggers();
        appender.stop();
    }

    @Test
    @DisplayName("Login, chiamata con JWT, cambio password e reset: niente password, JWT o token nei log a DEBUG")
    void nessunSegretoNeiLog() throws Exception {
        String email = "log-test-" + System.nanoTime() + "@test.it";
        String password = "PwdLog-" + System.nanoTime();
        String nuovaPassword = "NuovaLog-" + System.nanoTime();
        String tokenReset = "ab".repeat(32);
        jdbc.update("INSERT INTO utente (fk_tenant_id, email, first_name, last_name, password_hash, ruolo, attivo, "
                        + "must_change_password) VALUES (1, ?, 'Log', 'Test', ?, 'tenant_admin'::user_role, true, false)",
                email, passwordEncoder.encode(password));

        String risposta = mvc.perform(post("/api/public/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String jwt = json.readTree(risposta).get("token").asText();
        assertTrue(jwt.length() > 60, "il login restituisce un JWT");

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/change-password").header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("currentPassword", password, "newPassword", nuovaPassword))))
                .andExpect(status().isOk());
        // Token inesistente: la richiesta è rifiutata, ma il body (token e password) passa comunque dal log
        mvc.perform(post("/api/public/password-reset/confirm").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("token", tokenReset, "newPassword", nuovaPassword))));

        String log = String.join("\n", righe);
        assertTrue(log.contains("Securing POST /api/public/login"), "la cattura dei log DEBUG funziona");
        Map<String, String> segreti = new TreeMap<>(Map.of(
                "password del login", password,
                "nuova password", nuovaPassword,
                "token di reset", tokenReset,
                "JWT (anche troncato)", jwt.substring(0, 40),
                "coda del JWT", jwt.substring(jwt.length() - 40),
                "header Authorization", "Bearer "));
        List<String> trovati = segreti.entrySet().stream()
                .filter(s -> log.contains(s.getValue())).map(Map.Entry::getKey).toList();
        assertTrue(trovati.isEmpty(), "nei log compaiono: " + trovati);
    }
}
