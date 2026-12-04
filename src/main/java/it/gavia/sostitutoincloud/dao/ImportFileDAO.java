package it.gavia.sostitutoincloud.dao;

import it.gavia.sostitutoincloud.model.ImportFile;
import lombok.extern.log4j.Log4j2;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

/** Tabella import_file (migration 043): file originali degli import archiviati alla conferma. */
@Log4j2
@Repository
public class ImportFileDAO {

    private static final String SELECT_ALL =
            "SELECT id, fk_tenant_id, fk_utente_id, import_id, tipo, nome_originale, path_relativo, "
            + "dimensione_bytes, sha256, created_at, delete_after FROM import_file";

    private static final RowMapper<ImportFile> MAPPER = (rs, i) -> ImportFile.builder()
            .id(rs.getInt("id"))
            .fkTenantId(rs.getInt("fk_tenant_id"))
            .fkUtenteId((Integer) rs.getObject("fk_utente_id"))
            .importId(rs.getObject("import_id", UUID.class))
            .tipo(rs.getString("tipo"))
            .nomeOriginale(rs.getString("nome_originale"))
            .pathRelativo(rs.getString("path_relativo"))
            .dimensioneBytes(rs.getLong("dimensione_bytes"))
            .sha256(rs.getString("sha256"))
            .createdAt(rs.getTimestamp("created_at").toLocalDateTime())
            .deleteAfter(rs.getTimestamp("delete_after").toLocalDateTime())
            .build();

    private final JdbcTemplate jdbcTemplate;

    public ImportFileDAO(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Inserisce la riga; created_at e delete_after arrivano già calcolati dal servizio. */
    public Integer insert(ImportFile f) {
        Integer id = jdbcTemplate.queryForObject(
                "INSERT INTO import_file (fk_tenant_id, fk_utente_id, import_id, tipo, nome_originale, path_relativo, "
                        + "dimensione_bytes, sha256, created_at, delete_after) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
                Integer.class,
                f.getFkTenantId(), f.getFkUtenteId(), f.getImportId(), f.getTipo(), f.getNomeOriginale(),
                f.getPathRelativo(), f.getDimensioneBytes(), f.getSha256(),
                Timestamp.valueOf(f.getCreatedAt()), Timestamp.valueOf(f.getDeleteAfter()));
        log.info("ImportFileDAO.insert() - id={} tenantId={} tipo={}", id, f.getFkTenantId(), f.getTipo());
        return id;
    }

    /** Righe scadute (delete_after passato), dalle più vecchie, al massimo {@code limit}. */
    public List<ImportFile> findScaduti(int limit) {
        return jdbcTemplate.query(SELECT_ALL + " WHERE delete_after <= NOW() ORDER BY delete_after, id LIMIT ?",
                MAPPER, limit);
    }

    public List<ImportFile> findByImportId(UUID importId) {
        return jdbcTemplate.query(SELECT_ALL + " WHERE import_id = ? ORDER BY id", MAPPER, importId);
    }

    public int delete(Integer id) {
        return jdbcTemplate.update("DELETE FROM import_file WHERE id = ?", id);
    }
}
