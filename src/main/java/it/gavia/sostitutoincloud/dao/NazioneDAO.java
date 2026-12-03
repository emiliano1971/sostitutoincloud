package it.gavia.sostitutoincloud.dao;

import it.gavia.sostitutoincloud.model.Nazione;
import lombok.extern.log4j.Log4j2;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** Lookup nazione (migration 040): paesi ISTAT con ISO 3166-1 alpha-2 e alias. */
@Log4j2
@Repository
public class NazioneDAO {

    private static final String SELECT_ALL =
            "SELECT id, codice_istat, codice_9, iso2, nome_it, nome_en, belfiore, tipo, attivo, alias FROM nazione";

    private static final RowMapper<Nazione> MAPPER = (rs, rowNum) -> {
        Array alias = rs.getArray("alias");
        return Nazione.builder()
                .id(rs.getInt("id"))
                .codiceIstat(rs.getString("codice_istat"))
                .codice9(rs.getString("codice_9"))
                .iso2(rs.getString("iso2"))
                .nomeIt(rs.getString("nome_it"))
                .nomeEn(rs.getString("nome_en"))
                .belfiore(rs.getString("belfiore"))
                .tipo(rs.getString("tipo"))
                .attivo(rs.getBoolean("attivo"))
                .alias(alias != null ? Arrays.asList((String[]) alias.getArray()) : List.of())
                .build();
    };

    private final JdbcTemplate jdbcTemplate;

    public NazioneDAO(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Nazioni attive (esclusi gli storici), per nome italiano. */
    public List<Nazione> findAttive() {
        List<Nazione> result = jdbcTemplate.query(SELECT_ALL + " WHERE attivo ORDER BY nome_it", MAPPER);
        log.debug("NazioneDAO.findAttive() - trovate {}", result.size());
        return result;
    }

    /** Nazione attiva con quel codice ISO (case-insensitive). */
    public Optional<Nazione> findAttivaByIso2(String iso2) {
        if (iso2 == null || iso2.isBlank()) return Optional.empty();
        List<Nazione> result = jdbcTemplate.query(
                SELECT_ALL + " WHERE attivo AND iso2 = upper(btrim(?)) ORDER BY id LIMIT 1", MAPPER, iso2);
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    /**
     * Nazione attiva per un valore libero (guest_country, nome dal file): codice a 9 cifre,
     * ISO alpha-2, nome italiano o inglese, alias. Confronto senza maiuscole e spazi esterni.
     */
    public Optional<Nazione> risolvi(String valore) {
        if (valore == null || valore.isBlank()) return Optional.empty();
        String sql = SELECT_ALL + " WHERE attivo AND (codice_9 = btrim(?) OR iso2 = upper(btrim(?)) "
                + "OR lower(nome_it) = lower(btrim(?)) OR lower(nome_en) = lower(btrim(?)) "
                + "OR EXISTS (SELECT 1 FROM unnest(alias) a WHERE lower(a) = lower(btrim(?)))) ORDER BY id LIMIT 1";
        List<Nazione> result = jdbcTemplate.query(sql, MAPPER, valore, valore, valore, valore, valore);
        log.debug("NazioneDAO.risolvi() - valore={} trovata={}", valore, !result.isEmpty());
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    /**
     * Come {@link #risolvi(String)} ma cerca anche tra gli storici (attivo = FALSE), dopo le
     * attive: serve all'import per distinguere "stato storico" da "valore non riconosciuto".
     */
    public Optional<Nazione> risolviAncheStorici(String valore) {
        if (valore == null || valore.isBlank()) return Optional.empty();
        String sql = SELECT_ALL + " WHERE (codice_9 = btrim(?) OR iso2 = upper(btrim(?)) "
                + "OR lower(nome_it) = lower(btrim(?)) OR lower(nome_en) = lower(btrim(?)) "
                + "OR EXISTS (SELECT 1 FROM unnest(alias) a WHERE lower(a) = lower(btrim(?)))) "
                + "ORDER BY attivo DESC, id LIMIT 1";
        List<Nazione> result = jdbcTemplate.query(sql, MAPPER, valore, valore, valore, valore, valore);
        log.debug("NazioneDAO.risolviAncheStorici() - valore={} trovata={} attiva={}", valore,
                !result.isEmpty(), !result.isEmpty() && Boolean.TRUE.equals(result.get(0).getAttivo()));
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }
}
