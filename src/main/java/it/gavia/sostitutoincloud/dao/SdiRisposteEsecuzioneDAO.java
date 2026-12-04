package it.gavia.sostitutoincloud.dao;

import it.gavia.sostitutoincloud.model.SdiRisposteEsecuzione;
import lombok.extern.log4j.Log4j2;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** Tabella sdi_risposte_esecuzione (migration 046): ultima verifica delle risposte SDI per tenant. */
@Log4j2
@Repository
public class SdiRisposteEsecuzioneDAO {

    private static final String SELECT_ALL =
            "SELECT id, fk_tenant_id, origine, avviata_at, durata_ms, elaborati, accettati, scartati, "
                    + "non_abbinati, errori, errore, ultima_ok_at FROM sdi_risposte_esecuzione";

    private static final RowMapper<SdiRisposteEsecuzione> MAPPER = (rs, n) -> SdiRisposteEsecuzione.builder()
            .id(rs.getInt("id"))
            .fkTenantId(rs.getInt("fk_tenant_id"))
            .origine(rs.getString("origine"))
            .avviataAt(rs.getObject("avviata_at", LocalDateTime.class))
            .durataMs(rs.getInt("durata_ms"))
            .elaborati(rs.getInt("elaborati"))
            .accettati(rs.getInt("accettati"))
            .scartati(rs.getInt("scartati"))
            .nonAbbinati(rs.getInt("non_abbinati"))
            .errori(rs.getInt("errori"))
            .errore(rs.getString("errore"))
            .ultimaOkAt(rs.getObject("ultima_ok_at", LocalDateTime.class))
            .build();

    private final JdbcTemplate jdbcTemplate;
    private final String sqlTenantDaElaborare;

    public SdiRisposteEsecuzioneDAO(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.sqlTenantDaElaborare = loadSql("sql/sdi_risposte_esecuzione/tenant_da_elaborare.sql");
    }

    public Optional<SdiRisposteEsecuzione> findByTenantId(Integer tenantId) {
        return jdbcTemplate.query(SELECT_ALL + " WHERE fk_tenant_id = ?", MAPPER, tenantId).stream().findFirst();
    }

    /**
     * Registra l'esecuzione (una riga per tenant). ultima_ok_at prende l'inizio di questa
     * esecuzione se non ha un errore bloccante, altrimenti resta quella precedente.
     */
    public void upsert(SdiRisposteEsecuzione e) {
        jdbcTemplate.update(
                "INSERT INTO sdi_risposte_esecuzione (fk_tenant_id, origine, avviata_at, durata_ms, elaborati, "
                        + "accettati, scartati, non_abbinati, errori, errore, ultima_ok_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CASE WHEN CAST(? AS TEXT) IS NULL THEN CAST(? AS TIMESTAMP) END) "
                        + "ON CONFLICT (fk_tenant_id) DO UPDATE SET "
                        + "  origine = EXCLUDED.origine, avviata_at = EXCLUDED.avviata_at, durata_ms = EXCLUDED.durata_ms, "
                        + "  elaborati = EXCLUDED.elaborati, accettati = EXCLUDED.accettati, scartati = EXCLUDED.scartati, "
                        + "  non_abbinati = EXCLUDED.non_abbinati, errori = EXCLUDED.errori, errore = EXCLUDED.errore, "
                        + "  ultima_ok_at = CASE WHEN EXCLUDED.errore IS NULL THEN EXCLUDED.avviata_at "
                        + "                      ELSE sdi_risposte_esecuzione.ultima_ok_at END, "
                        + "  updated_at = NOW()",
                e.getFkTenantId(), e.getOrigine(), Timestamp.valueOf(e.getAvviataAt()), e.getDurataMs(),
                e.getElaborati(), e.getAccettati(), e.getScartati(), e.getNonAbbinati(), e.getErrori(), e.getErrore(),
                e.getErrore(), Timestamp.valueOf(e.getAvviataAt()));
        log.debug("SdiRisposteEsecuzioneDAO.upsert() - tenantId={} origine={} errore={}",
                e.getFkTenantId(), e.getOrigine(), e.getErrore());
    }

    /** Tenant attivi con la verifica automatica accesa e l'intervallo trascorso a {@code adesso}. */
    public List<Integer> findTenantDaElaborare(LocalDateTime adesso) {
        return jdbcTemplate.queryForList(sqlTenantDaElaborare, Integer.class, Timestamp.valueOf(adesso));
    }

    private static String loadSql(String classpath) {
        try (InputStream is = new ClassPathResource(classpath).getInputStream()) {
            return StreamUtils.copyToString(is, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Impossibile caricare SQL: " + classpath, e);
        }
    }
}
