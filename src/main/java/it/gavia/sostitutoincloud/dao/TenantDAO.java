package it.gavia.sostitutoincloud.dao;

import it.gavia.sostitutoincloud.dao.mapper.TenantRowMapper;
import it.gavia.sostitutoincloud.model.Tenant;
import lombok.extern.log4j.Log4j2;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Types;
import java.util.List;
import java.util.Optional;

@Log4j2
@Repository
public class TenantDAO {

    private static final String SELECT_ALL =
            "SELECT id, legal_name, display_name, tax_code, vat_number, stato, " +
            "administrative_email, pec, phone, legal_address, cap, comune, provincia, " +
            "activated_at, created_at, updated_at " +
            "FROM tenant";

    private final JdbcTemplate jdbcTemplate;
    private final TenantRowMapper tenantRowMapper = new TenantRowMapper();

    public TenantDAO(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<Tenant> findAll() {
        String sql = SELECT_ALL + " ORDER BY id";
        List<Tenant> result = jdbcTemplate.query(sql, tenantRowMapper);
        log.debug("TenantDAO.findAll() - trovati {} record", result.size());
        return result;
    }

    public Optional<Tenant> findById(Integer id) {
        log.debug("TenantDAO.findById() - id={}", id);
        String sql = SELECT_ALL + " WHERE id = ?";
        List<Tenant> result = jdbcTemplate.query(sql, tenantRowMapper, id);
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    public Optional<Tenant> findByEmail(String email) {
        log.debug("TenantDAO.findByEmail() - email={}", email);
        String sql = SELECT_ALL + " WHERE administrative_email = ?";
        List<Tenant> result = jdbcTemplate.query(sql, tenantRowMapper, email);
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    /**
     * Archiviazione dei file di import attiva per il tenant (migration 043). Letta a parte, fuori
     * da SELECT_ALL e dal model: il flag si cambia solo da DB e non compare in nessun DTO.
     */
    public boolean isImportArchivioAbilitato(Integer id) {
        Boolean v = jdbcTemplate.query("SELECT import_archivio_abilitato FROM tenant WHERE id = ?",
                rs -> rs.next() ? (Boolean) rs.getObject(1) : null, id);
        return Boolean.TRUE.equals(v);
    }

    public boolean existsById(Integer id) {
        log.debug("TenantDAO.existsById() - id={}", id);
        String sql = "SELECT COUNT(*) FROM tenant WHERE id = ?";
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class, id);
        return count != null && count > 0;
    }

    public Optional<Tenant> findByTaxCode(String taxCode) {
        log.debug("TenantDAO.findByTaxCode() - taxCode={}", taxCode);
        String sql = SELECT_ALL + " WHERE tax_code = ?";
        List<Tenant> result = jdbcTemplate.query(sql, tenantRowMapper, taxCode);
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    public Tenant insert(Tenant tenant) {
        String sql = "INSERT INTO tenant " +
                     "(legal_name, display_name, tax_code, vat_number, stato, " +
                     "administrative_email, pec, phone, legal_address, cap, comune, provincia) " +
                     "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, new String[]{"id"});
            ps.setString(1, tenant.getLegalName());
            ps.setString(2, tenant.getDisplayName());
            ps.setString(3, tenant.getTaxCode());
            ps.setObject(4, tenant.getVatNumber());
            ps.setObject(5, tenant.getStato(), Types.OTHER);
            ps.setString(6, tenant.getAdministrativeEmail());
            ps.setObject(7, tenant.getPec());
            ps.setObject(8, tenant.getPhone());
            ps.setString(9, tenant.getLegalAddress());
            ps.setObject(10, tenant.getCap());
            ps.setObject(11, tenant.getComune());
            ps.setObject(12, tenant.getProvincia());
            return ps;
        }, keyHolder);
        Integer id = keyHolder.getKey().intValue();
        log.info("TenantDAO.insert() - id={}", id);
        return findById(id).orElseThrow();
    }

    public Tenant updateStatus(Integer id, String nuovoStato) {
        log.info("TenantDAO.updateStatus() - id={} stato={}", id, nuovoStato);
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "UPDATE tenant SET stato = ?, updated_at = NOW() WHERE id = ?");
            ps.setObject(1, nuovoStato, Types.OTHER);
            ps.setObject(2, id);
            return ps;
        });
        return findById(id).orElseThrow();
    }

    public Tenant update(Tenant tenant) {
        log.info("TenantDAO.update() - id={}", tenant.getId());
        String sql = "UPDATE tenant SET legal_name = ?, display_name = ?, tax_code = ?, " +
                     "vat_number = ?, administrative_email = ?, pec = ?, phone = ?, " +
                     "legal_address = ?, cap = ?, comune = ?, provincia = ?, " +
                     "updated_at = NOW() WHERE id = ?";
        jdbcTemplate.update(sql,
                tenant.getLegalName(),
                tenant.getDisplayName(),
                tenant.getTaxCode(),
                tenant.getVatNumber(),
                tenant.getAdministrativeEmail(),
                tenant.getPec(),
                tenant.getPhone(),
                tenant.getLegalAddress(),
                tenant.getCap(),
                tenant.getComune(),
                tenant.getProvincia(),
                tenant.getId());
        return findById(tenant.getId()).orElseThrow();
    }

    /**
     * Cancellazione fisica del tenant. Usata solo dal cleanup dei tenant di test:
     * owner_profile, property, booking e le altre entità operative hanno FK
     * ON DELETE RESTRICT, quindi un tenant con dati reali fa fallire la delete.
     */
    public int delete(Integer id) {
        log.info("TenantDAO.delete() - id={}", id);
        return jdbcTemplate.update("DELETE FROM tenant WHERE id = ?", id);
    }
}
