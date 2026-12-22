package it.gavia.sostitutoincloud.dao;

import it.gavia.sostitutoincloud.dao.mapper.FiscalDocumentRowMapper;
import it.gavia.sostitutoincloud.model.FiscalDocument;
import it.gavia.sostitutoincloud.model.RicaviVoceMese;
import lombok.extern.log4j.Log4j2;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Log4j2
@Repository
public class FiscalDocumentDAO {

    private static final String SELECT_ALL =
            "SELECT id, fk_tenant_id, fk_booking_id, fk_owner_id, fk_tipo_documento_id, fk_sdi_esito_id, " +
            "document_number, issue_date, recipient_name, recipient_tax_code, " +
            "total_amount, vat_amount, aliquota_iva, imponibile, ritenuta_amount, bollo_amount, " +
            "canone_locazione, fk_documento_collegato_id, " +
            "fk_stato_documento_id, sdi_identifier, " +
            "sdi_progressivo, sdi_file_path, sdi_sent_at, sdi_error_msg, " +
            "email_inviata_at, email_inviata_a, sdi_manuale_annullato_at, sdi_esito_at, " +
            "created_at, updated_at FROM fiscal_document";

    private final JdbcTemplate jdbcTemplate;
    private final FiscalDocumentRowMapper fiscalDocumentRowMapper = new FiscalDocumentRowMapper();

    public FiscalDocumentDAO(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<FiscalDocument> findAll() {
        List<FiscalDocument> result = jdbcTemplate.query(SELECT_ALL + " ORDER BY id", fiscalDocumentRowMapper);
        log.debug("FiscalDocumentDAO.findAll() - trovati {} record", result.size());
        return result;
    }

    public Optional<FiscalDocument> findById(Integer id) {
        log.debug("FiscalDocumentDAO.findById() - id={}", id);
        List<FiscalDocument> result = jdbcTemplate.query(SELECT_ALL + " WHERE id = ?", fiscalDocumentRowMapper, id);
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    public List<FiscalDocument> findByTenantId(Integer tenantId) {
        log.debug("FiscalDocumentDAO.findByTenantId() - tenantId={}", tenantId);
        return jdbcTemplate.query(SELECT_ALL + " WHERE fk_tenant_id = ? ORDER BY id", fiscalDocumentRowMapper, tenantId);
    }

    public List<FiscalDocument> findByOwnerAndTenant(Integer tenantId, Integer ownerId) {
        log.debug("FiscalDocumentDAO.findByOwnerAndTenant() - tenantId={}, ownerId={}", tenantId, ownerId);
        String sql = SELECT_ALL + " WHERE fk_tenant_id = ? AND fk_owner_id = ? ORDER BY issue_date DESC";
        return jdbcTemplate.query(sql, fiscalDocumentRowMapper, tenantId, ownerId);
    }

    public List<FiscalDocument> findByBookingId(Integer bookingId) {
        log.debug("FiscalDocumentDAO.findByBookingId() - bookingId={}", bookingId);
        return jdbcTemplate.query(SELECT_ALL + " WHERE fk_booking_id = ? ORDER BY created_at DESC", fiscalDocumentRowMapper, bookingId);
    }

    // ── grafico ricavi della dashboard, vista "Documenti emessi" ───────────────

    /** Canone delle ricevute non annullate per mese di emissione, nell'intervallo [da, a). */
    public Map<YearMonth, BigDecimal> sumRicevutePerMese(Integer tenantId, LocalDate da, LocalDate a) {
        Map<YearMonth, BigDecimal> result = new LinkedHashMap<>();
        jdbcTemplate.query(loadSql("sql/fiscal_document/ricevute_per_mese.sql"),
                rs -> {
                    result.put(YearMonth.from(rs.getObject("mese", LocalDate.class)), rs.getBigDecimal("canone"));
                }, tenantId, da, a);
        log.debug("FiscalDocumentDAO.sumRicevutePerMese() - tenantId={} {}..{} mesi={}", tenantId, da, a, result.size());
        return result;
    }

    /** Voci delle fatture PM non annullate per mese di emissione, nell'intervallo [da, a). */
    public List<RicaviVoceMese> findVociFatturePerMese(Integer tenantId, LocalDate da, LocalDate a) {
        List<RicaviVoceMese> result = jdbcTemplate.query(loadSql("sql/fiscal_document/voci_fatture_per_mese.sql"),
                (rs, i) -> voceMese(rs), tenantId, da, a);
        log.debug("FiscalDocumentDAO.findVociFatturePerMese() - tenantId={} {}..{} righe={}", tenantId, da, a, result.size());
        return result;
    }

    /** Righe delle NDC non annullate (importi negativi) per mese di emissione, nell'intervallo [da, a). */
    public List<RicaviVoceMese> findVociNdcPerMese(Integer tenantId, LocalDate da, LocalDate a) {
        List<RicaviVoceMese> result = jdbcTemplate.query(loadSql("sql/fiscal_document/voci_ndc_per_mese.sql"),
                (rs, i) -> voceMese(rs), tenantId, da, a);
        log.debug("FiscalDocumentDAO.findVociNdcPerMese() - tenantId={} {}..{} righe={}", tenantId, da, a, result.size());
        return result;
    }

    /** Anni di emissione dei documenti del tenant (annullati compresi), dal più recente. */
    public List<Integer> findAnniEmissione(Integer tenantId) {
        return jdbcTemplate.queryForList(
                "SELECT DISTINCT EXTRACT(YEAR FROM issue_date)::int AS anno FROM fiscal_document "
                        + "WHERE fk_tenant_id = ? ORDER BY anno DESC", Integer.class, tenantId);
    }

    private static RicaviVoceMese voceMese(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new RicaviVoceMese(rs.getInt("doc_id"), YearMonth.from(rs.getObject("mese", LocalDate.class)),
                rs.getBigDecimal("doc_imponibile"), rs.getString("tipo_voce"), rs.getBoolean("fuori_campo"),
                rs.getBigDecimal("imponibile"), rs.getBigDecimal("iva"));
    }

    /** Ricevuta di riferimento di una prenotazione: id e numero documento. */
    public record RicevutaRef(Integer id, String numero) { }

    /**
     * Ricevuta attiva più recente (annullate escluse) di ogni prenotazione del settlement, in una
     * sola query. Chiave: booking id. Mappa vuota se nessuna prenotazione ha una ricevuta attiva.
     */
    public Map<Integer, RicevutaRef> findRicevuteAttiveBySettlement(Integer tenantId, Integer settlementId) {
        Map<Integer, RicevutaRef> result = new HashMap<>();
        jdbcTemplate.query(loadSql("sql/fiscal_document/ricevute_attive_per_settlement.sql"),
                rs -> {
                    result.put(rs.getInt("booking_id"),
                            new RicevutaRef(rs.getInt("ricevuta_id"), rs.getString("ricevuta_number")));
                },
                settlementId, tenantId);
        log.debug("FiscalDocumentDAO.findRicevuteAttiveBySettlement() - tenantId={} settlementId={} trovate={}",
                tenantId, settlementId, result.size());
        return result;
    }

    private String loadSql(String classpath) {
        try (InputStream is = new ClassPathResource(classpath).getInputStream()) {
            return StreamUtils.copyToString(is, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Impossibile caricare SQL: " + classpath, e);
        }
    }

    public void deleteByBookingId(Integer bookingId) {
        log.debug("FiscalDocumentDAO.deleteByBookingId() - bookingId={}", bookingId);
        jdbcTemplate.update("DELETE FROM fiscal_document WHERE fk_booking_id = ?", bookingId);
    }

    /**
     * Eliminazione fisica di un documento (DocumentEliminazioneService). FK: righe NDC in
     * CASCADE, fk_documento_collegato_id degli altri documenti a NULL, ledger in RESTRICT
     * (la riga di ritenuta va cancellata prima).
     */
    public int deleteById(Integer id) {
        log.info("FiscalDocumentDAO.deleteById() - id={}", id);
        return jdbcTemplate.update("DELETE FROM fiscal_document WHERE id = ?", id);
    }

    public int countByBookingId(Integer bookingId) {
        log.debug("FiscalDocumentDAO.countByBookingId() - bookingId={}", bookingId);
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM fiscal_document WHERE fk_booking_id = ?", Integer.class, bookingId);
        return count != null ? count : 0;
    }

    public Optional<FiscalDocument> findByDocumentNumber(String documentNumber) {
        log.debug("FiscalDocumentDAO.findByDocumentNumber() - documentNumber={}", documentNumber);
        List<FiscalDocument> result = jdbcTemplate.query(SELECT_ALL + " WHERE document_number = ?", fiscalDocumentRowMapper, documentNumber);
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    public List<FiscalDocument> findByTenantIdAndStatoDocumentoId(Integer tenantId, Integer statoId) {
        log.debug("FiscalDocumentDAO.findByTenantIdAndStatoDocumentoId() - tenantId={}, statoId={}", tenantId, statoId);
        String sql = SELECT_ALL + " WHERE fk_tenant_id = ? AND fk_stato_documento_id = ? ORDER BY id";
        return jdbcTemplate.query(sql, fiscalDocumentRowMapper, tenantId, statoId);
    }

    public List<FiscalDocument> findByTenantIdAndIssueDateBetween(Integer tenantId, LocalDate from, LocalDate to) {
        log.debug("FiscalDocumentDAO.findByTenantIdAndIssueDateBetween() - tenantId={}, from={}, to={}", tenantId, from, to);
        String sql = SELECT_ALL + " WHERE fk_tenant_id = ? AND issue_date BETWEEN ? AND ? ORDER BY issue_date";
        return jdbcTemplate.query(sql, fiscalDocumentRowMapper, tenantId, from, to);
    }

    public Optional<FiscalDocument> findBySdiIdentifier(String sdiIdentifier) {
        log.debug("FiscalDocumentDAO.findBySdiIdentifier() - sdiIdentifier={}", sdiIdentifier);
        List<FiscalDocument> result = jdbcTemplate.query(SELECT_ALL + " WHERE sdi_identifier = ?", fiscalDocumentRowMapper, sdiIdentifier);
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    /**
     * Calcola il prossimo numero progressivo per tenant + tipo documento + anno (in base a issue_date).
     * NB: lo schema usa la colonna FK fk_tipo_documento_id (lookup tipo_documento), non una colonna enum.
     */
    public Integer getNextProgressiveNumber(Integer tenantId, Integer tipoDocumentoId, Integer anno) {
        log.debug("FiscalDocumentDAO.getNextProgressiveNumber() - tenantId={}, tipoDocumentoId={}, anno={}",
                tenantId, tipoDocumentoId, anno);
        // Usa MAX(progressivo)+1 anziché COUNT(*)+1: il count genera duplicati quando ci sono
        // documenti eliminati o numerazioni non contigue. Il progressivo è la terza parte del
        // document_number (es. 'FT-2026-0003' -> 3). COALESCE gestisce l'assenza di documenti -> 1.
        String sql = "SELECT COALESCE(MAX(CAST(SPLIT_PART(document_number, '-', 3) AS INTEGER)), 0) + 1 " +
                "FROM fiscal_document " +
                "WHERE fk_tenant_id = ? AND fk_tipo_documento_id = ? " +
                "AND EXTRACT(YEAR FROM issue_date) = ?";
        Integer next = jdbcTemplate.queryForObject(sql, Integer.class, tenantId, tipoDocumentoId, anno);
        return next != null ? next : 1;
    }

    /**
     * Ultimo documento per data di emissione di tenant + tipo + anno (annullati compresi): a parità
     * di data quello col progressivo più alto. Fissa la data minima ammessa per un nuovo documento.
     */
    public Optional<FiscalDocument> findUltimoPerData(Integer tenantId, Integer tipoDocumentoId, Integer anno) {
        log.debug("FiscalDocumentDAO.findUltimoPerData() - tenantId={}, tipoDocumentoId={}, anno={}",
                tenantId, tipoDocumentoId, anno);
        String sql = SELECT_ALL + " WHERE fk_tenant_id = ? AND fk_tipo_documento_id = ? " +
                "AND EXTRACT(YEAR FROM issue_date) = ? " +
                "ORDER BY issue_date DESC, CAST(SPLIT_PART(document_number, '-', 3) AS INTEGER) DESC LIMIT 1";
        List<FiscalDocument> result = jdbcTemplate.query(sql, fiscalDocumentRowMapper, tenantId, tipoDocumentoId, anno);
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    /**
     * Lock di numerazione per tenant + tipo + anno: serializza controllo della data e assegnazione
     * del numero tra emissioni concorrenti. pg_advisory_xact_lock si rilascia al commit/rollback,
     * quindi va chiamato DENTRO una transazione (fuori verrebbe rilasciato subito).
     */
    public void lockNumerazione(Integer tenantId, Integer tipoDocumentoId, Integer anno) {
        log.debug("FiscalDocumentDAO.lockNumerazione() - tenantId={}, tipoDocumentoId={}, anno={}",
                tenantId, tipoDocumentoId, anno);
        // Chiave a due int4: (tenant, tipo*10000 + anno)
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(?, ?)", rs -> { },
                tenantId, tipoDocumentoId * 10000 + anno);
    }

    /**
     * Genera il numero documento nel formato "{prefix}-{anno}-{numero:04d}", es. "RIC-2026-0003".
     * Il prefix dipende dal tipo logico (RIC per ricevuta, FT per fattura) ed è scelto dal Service.
     */
    public String generateDocumentNumber(Integer tenantId, Integer tipoDocumentoId, String prefix, Integer anno) {
        Integer numero = getNextProgressiveNumber(tenantId, tipoDocumentoId, anno);
        String documentNumber = String.format("%s-%d-%04d", prefix, anno, numero);
        log.debug("FiscalDocumentDAO.generateDocumentNumber() - tenantId={}, prefix={}, anno={}, number={}",
                tenantId, prefix, anno, documentNumber);
        return documentNumber;
    }

    public FiscalDocument insert(FiscalDocument doc) {
        String sql = "INSERT INTO fiscal_document (" +
                "fk_tenant_id, fk_booking_id, fk_owner_id, fk_tipo_documento_id, fk_sdi_esito_id, " +
                "document_number, issue_date, recipient_name, recipient_tax_code, " +
                "total_amount, vat_amount, aliquota_iva, imponibile, ritenuta_amount, bollo_amount, " +
                "canone_locazione, fk_documento_collegato_id, " +
                "fk_stato_documento_id, sdi_identifier" +
                ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, new String[]{"id"});
            ps.setObject(1, doc.getFkTenantId());
            ps.setObject(2, doc.getFkBookingId());
            ps.setObject(3, doc.getFkOwnerId());
            ps.setObject(4, doc.getFkTipoDocumentoId());
            ps.setObject(5, doc.getFkSdiEsitoId());
            ps.setString(6, doc.getDocumentNumber());
            ps.setObject(7, doc.getIssueDate());
            ps.setString(8, doc.getRecipientName());
            ps.setString(9, doc.getRecipientTaxCode());
            ps.setObject(10, doc.getTotalAmount());
            ps.setObject(11, doc.getVatAmount());
            ps.setObject(12, doc.getAliquotaIva());
            ps.setObject(13, doc.getImponibile());
            ps.setObject(14, doc.getRitenutaAmount());
            ps.setObject(15, doc.getBolloAmount());
            ps.setObject(16, doc.getCanoneLocazione());
            ps.setObject(17, doc.getFkDocumentoCollegatoId());
            ps.setObject(18, doc.getFkStatoDocumentoId());
            ps.setString(19, doc.getSdiIdentifier());
            return ps;
        }, keyHolder);
        Integer id = keyHolder.getKey().intValue();
        log.info("FiscalDocumentDAO.insert() - number={} tenantId={}", doc.getDocumentNumber(), doc.getFkTenantId());
        return findById(id).orElseThrow();
    }

    /**
     * Aggiorna il collegamento tra documenti dello stesso booking (ricevuta <-> fattura PM).
     */
    public void updateDocumentoCollegato(Integer id, Integer fkDocumentoCollegatoId) {
        log.debug("FiscalDocumentDAO.updateDocumentoCollegato() - id={}, collegatoId={}", id, fkDocumentoCollegatoId);
        jdbcTemplate.update("UPDATE fiscal_document SET fk_documento_collegato_id = ? WHERE id = ?",
                fkDocumentoCollegatoId, id);
    }

    /**
     * Aggiorna lo stato (lookup stato_documento) di un documento fiscale.
     */
    public void updateStato(Integer id, Integer fkStatoDocumentoId) {
        log.debug("FiscalDocumentDAO.updateStato() - id={}, statoId={}", id, fkStatoDocumentoId);
        jdbcTemplate.update("UPDATE fiscal_document SET fk_stato_documento_id = ?, updated_at = NOW() WHERE id = ?",
                fkStatoDocumentoId, id);
    }

    /**
     * Registra l'esito positivo della generazione del file XML SDI e porta il documento
     * in stato 'sent_sdi'.
     * NB: lo stato è la FK fk_stato_documento_id (lookup stato_documento), non una colonna
     * varchar: l'id viene risolto per codice nella stessa istruzione.
     */
    /**
     * Ultimo invio email del documento accettato dal server SMTP (migration 037): data/ora e
     * destinatari. Sovrascrive l'invio precedente; lo storico resta in audit_log.
     */
    public void updateEmailInviata(Integer id, String destinatari) {
        jdbcTemplate.update("UPDATE fiscal_document SET email_inviata_at = NOW(), email_inviata_a = ?, " +
                "updated_at = NOW() WHERE id = ?", destinatari, id);
        log.info("FiscalDocumentDAO.updateEmailInviata() - id={} destinatari={}", id, destinatari);
    }

    public void updateSdiInfo(Integer id, String sdiProgressivo, String sdiFilePath) {
        String sql = "UPDATE fiscal_document SET sdi_progressivo = ?, sdi_file_path = ?, " +
                "fk_stato_documento_id = (SELECT id FROM stato_documento WHERE codice = 'sent_sdi'), " +
                "sdi_sent_at = NOW(), sdi_error_msg = NULL, sdi_esito_at = NULL, fk_sdi_esito_id = NULL, " +
                "updated_at = NOW() WHERE id = ?";
        jdbcTemplate.update(sql, sdiProgressivo, sdiFilePath, id);
        log.info("FiscalDocumentDAO.updateSdiInfo() - id={} prog={}", id, sdiProgressivo);
    }

    /**
     * Documento inviato allo SDI fuori dall'applicazione: stato sent_sdi senza file.
     * Il progressivo resta quello che c'è (di norma null): non se ne consuma uno nuovo.
     */
    public void updateSdiManuale(Integer id) {
        String sql = "UPDATE fiscal_document SET " +
                "fk_stato_documento_id = (SELECT id FROM stato_documento WHERE codice = 'sent_sdi'), " +
                "sdi_sent_at = NOW(), sdi_file_path = NULL, sdi_error_msg = NULL, sdi_esito_at = NULL, " +
                "fk_sdi_esito_id = NULL, updated_at = NOW() WHERE id = ?";
        jdbcTemplate.update(sql, id);
        log.info("FiscalDocumentDAO.updateSdiManuale() - id={}", id);
    }

    /**
     * Annullo di un invio manuale (migration 038): da sent_sdi a ready, sdi_sent_at azzerata,
     * sdi_manuale_annullato_at = NOW(). UPDATE condizionale: tocca la riga solo se è ancora un
     * invio manuale (sent_sdi senza progressivo né file), così non annulla un documento inviato
     * davvero nel frattempo.
     *
     * @return righe aggiornate (0 = documento cambiato, annullo non eseguito)
     */
    public int annullaSdiManuale(Integer id) {
        int righe = jdbcTemplate.update(
                "UPDATE fiscal_document SET " +
                "fk_stato_documento_id = (SELECT id FROM stato_documento WHERE codice = 'ready'), " +
                "sdi_sent_at = NULL, sdi_manuale_annullato_at = NOW(), updated_at = NOW() " +
                "WHERE id = ? " +
                "AND fk_stato_documento_id = (SELECT id FROM stato_documento WHERE codice = 'sent_sdi') " +
                "AND sdi_progressivo IS NULL AND sdi_file_path IS NULL", id);
        log.info("FiscalDocumentDAO.annullaSdiManuale() - id={} righe={}", id, righe);
        return righe;
    }

    /**
     * Documento immediatamente precedente (prima) o successivo (dopo) nella serie di numerazione:
     * stesso tenant, tipo e anno di issue_date (annullati compresi, come getNextProgressiveNumber),
     * progressivo dal terzo segmento del numero. Usato dal cambio data (DocumentDataModificaService).
     *
     * @param successivo false = progressivo più alto minore di quello dato; true = più basso maggiore
     */
    public Optional<FiscalDocument> findAdiacenteInSerie(Integer tenantId, Integer tipoDocumentoId, Integer anno,
                                                         Integer progressivo, boolean successivo) {
        String sql = SELECT_ALL + " WHERE fk_tenant_id = ? AND fk_tipo_documento_id = ? " +
                "AND EXTRACT(YEAR FROM issue_date) = ? " +
                "AND CAST(SPLIT_PART(document_number, '-', 3) AS INTEGER) " + (successivo ? ">" : "<") + " ? " +
                "ORDER BY CAST(SPLIT_PART(document_number, '-', 3) AS INTEGER) " + (successivo ? "ASC" : "DESC") +
                " LIMIT 1";
        List<FiscalDocument> result = jdbcTemplate.query(sql, fiscalDocumentRowMapper,
                tenantId, tipoDocumentoId, anno, progressivo);
        log.debug("FiscalDocumentDAO.findAdiacenteInSerie() - tenant={} tipo={} anno={} prog={} successivo={} trovato={}",
                tenantId, tipoDocumentoId, anno, progressivo, successivo, !result.isEmpty());
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    /**
     * Cambio della data di un documento mai inviato (DocumentDataModificaService). UPDATE
     * condizionale: solo in draft/ready e senza progressivo né file SDI.
     *
     * @return righe aggiornate (0 = documento cambiato nel frattempo)
     */
    public int updateIssueDate(Integer id, LocalDate nuovaData) {
        int righe = jdbcTemplate.update(
                "UPDATE fiscal_document SET issue_date = ?, updated_at = NOW() " +
                "WHERE id = ? " +
                "AND fk_stato_documento_id IN (SELECT id FROM stato_documento WHERE codice IN ('draft', 'ready')) " +
                "AND sdi_progressivo IS NULL AND sdi_file_path IS NULL", nuovaData, id);
        log.info("FiscalDocumentDAO.updateIssueDate() - id={} data={} righe={}", id, nuovaData, righe);
        return righe;
    }

    public Optional<FiscalDocument> findBySdiProgressivo(String progressivo) {
        log.debug("FiscalDocumentDAO.findBySdiProgressivo() - progressivo={}", progressivo);
        List<FiscalDocument> result = jdbcTemplate.query(
                SELECT_ALL + " WHERE sdi_progressivo = ? ORDER BY id LIMIT 1",
                fiscalDocumentRowMapper, progressivo);
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    /**
     * Esito positivo SDI: porta il documento in stato 'accepted', azzera l'eventuale messaggio
     * d'errore precedente e registra codice (RC o MC, sdi_esito) e momento dell'esito
     * (sdi_esito_at, migration 045).
     * NB: la data di consegna non ha una colonna dedicata su fiscal_document — viene
     * solo tracciata nel log e nell'audit.
     */
    public void updateSdiAccepted(Integer id, String codiceEsito, String dataConsegna) {
        String sql = "UPDATE fiscal_document SET " +
                "fk_stato_documento_id = (SELECT id FROM stato_documento WHERE codice = 'accepted'), " +
                "fk_sdi_esito_id = (SELECT id FROM sdi_esito WHERE codice = ?), sdi_esito_at = NOW(), " +
                "sdi_error_msg = NULL, updated_at = NOW() WHERE id = ?";
        jdbcTemplate.update(sql, codiceEsito, id);
        log.info("FiscalDocumentDAO.updateSdiAccepted() - id={} esito={} dataConsegna={}", id, codiceEsito, dataConsegna);
    }

    /** IdentificativoSdI assegnato dallo SDI al file trasmesso (letto dalle ricevute di esito). */
    public void updateSdiIdentifier(Integer documentId, String sdiIdentifier) {
        jdbcTemplate.update("UPDATE fiscal_document SET sdi_identifier = ?, updated_at = NOW() WHERE id = ?",
                sdiIdentifier, documentId);
        log.info("FiscalDocumentDAO.updateSdiIdentifier() - id={} sdiIdentifier={}", documentId, sdiIdentifier);
    }

    /**
     * Documento scartato dallo SDI: stato 'rejected' con l'elenco degli errori restituiti,
     * esito NS e momento dello scarto (sdi_esito_at, migration 045: da qui il termine di reinvio).
     */
    public void updateSdiRejected(Integer id, String errorMsg) {
        String sql = "UPDATE fiscal_document SET " +
                "fk_stato_documento_id = (SELECT id FROM stato_documento WHERE codice = 'rejected'), " +
                "fk_sdi_esito_id = (SELECT id FROM sdi_esito WHERE codice = 'NS'), sdi_esito_at = NOW(), " +
                "sdi_error_msg = ?, updated_at = NOW() WHERE id = ?";
        jdbcTemplate.update(sql, errorMsg, id);
        log.info("FiscalDocumentDAO.updateSdiRejected() - id={} errori={}", id, errorMsg);
    }

    /**
     * Registra il fallimento della generazione/invio SDI portando il documento in stato 'error'.
     * sdi_esito_at = momento del fallimento; non è un esito SDI, quindi fk_sdi_esito_id = NULL
     * (non resta l'NS di un invio precedente).
     */
    public void updateSdiError(Integer id, String errorMsg) {
        String sql = "UPDATE fiscal_document SET " +
                "fk_stato_documento_id = (SELECT id FROM stato_documento WHERE codice = 'error'), " +
                "fk_sdi_esito_id = NULL, sdi_esito_at = NOW(), sdi_error_msg = ?, updated_at = NOW() WHERE id = ?";
        jdbcTemplate.update(sql, errorMsg, id);
        log.warn("FiscalDocumentDAO.updateSdiError() - id={} error={}", id, errorMsg);
    }
}
