package it.gavia.sostitutoincloud.dao;

import it.gavia.sostitutoincloud.dao.mapper.TenantSettingsRowMapper;
import it.gavia.sostitutoincloud.model.TenantSettings;
import lombok.extern.log4j.Log4j2;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Log4j2
@Repository
public class TenantSettingsDAO {

    private static final String SELECT_ALL =
            "SELECT id, fk_tenant_id, withholding_rate_primary, withholding_rate_secondary, " +
            "codice_tributo_f24, document_window_days, cedolare_secca_enabled, " +
            "bollo_importo, bollo_soglia, bollo_addebitato_cliente, " +
            "regime_fiscale_pm, natura_iva_esente, " +
            "data_nascita, sesso, comune_nascita, provincia_nascita, " +
            "sdi_auto_send, sdi_abilitato, deroga_ricevuta_enabled, numerazione_automatica, " +
            "alert_scadenze_documenti, alert_scadenze_f24, notifiche_email, " +
            "fk_canale_ota_default_id, codice_tributo_credito, page_size, email_testo_predefinito, email_oggetto_predefinito, " +
            "sdi_risposte_auto, sdi_risposte_intervallo_min, " +
            "created_at, updated_at FROM tenant_settings";

    /** Minimo di sdi_risposte_intervallo_min (CHECK della migration 046). */
    public static final int SDI_RISPOSTE_INTERVALLO_MIN = 5;

    /** Default di tenant_settings.page_size (migration 028). */
    public static final int DEFAULT_PAGE_SIZE = 50;

    private final JdbcTemplate jdbcTemplate;
    private final TenantSettingsRowMapper rowMapper = new TenantSettingsRowMapper();

    public TenantSettingsDAO(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<TenantSettings> findByTenantId(Integer tenantId) {
        log.debug("TenantSettingsDAO.findByTenantId() - tenantId={}", tenantId);
        List<TenantSettings> result = jdbcTemplate.query(
                SELECT_ALL + " WHERE fk_tenant_id = ?", rowMapper, tenantId);
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    public TenantSettings save(TenantSettings s) {
        log.debug("TenantSettingsDAO.save() - tenantId={}", s.getFkTenantId());
        String sql =
            "INSERT INTO tenant_settings (" +
            "  fk_tenant_id, withholding_rate_primary, withholding_rate_secondary, " +
            "  codice_tributo_f24, document_window_days, cedolare_secca_enabled, " +
            "  bollo_importo, bollo_soglia, bollo_addebitato_cliente, " +
            "  regime_fiscale_pm, natura_iva_esente, " +
            "  data_nascita, sesso, comune_nascita, provincia_nascita, " +
            "  sdi_auto_send, sdi_abilitato, deroga_ricevuta_enabled, numerazione_automatica, " +
            "  alert_scadenze_documenti, alert_scadenze_f24, notifiche_email, " +
            "  fk_canale_ota_default_id, codice_tributo_credito, page_size, email_testo_predefinito, email_oggetto_predefinito" +
            ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)" +
            " ON CONFLICT (fk_tenant_id) DO UPDATE SET" +
            "  withholding_rate_primary    = EXCLUDED.withholding_rate_primary," +
            "  withholding_rate_secondary  = EXCLUDED.withholding_rate_secondary," +
            "  codice_tributo_f24          = EXCLUDED.codice_tributo_f24," +
            "  document_window_days        = EXCLUDED.document_window_days," +
            "  cedolare_secca_enabled      = EXCLUDED.cedolare_secca_enabled," +
            "  bollo_importo               = EXCLUDED.bollo_importo," +
            "  bollo_soglia                = EXCLUDED.bollo_soglia," +
            "  bollo_addebitato_cliente    = EXCLUDED.bollo_addebitato_cliente," +
            "  regime_fiscale_pm           = EXCLUDED.regime_fiscale_pm," +
            "  natura_iva_esente           = EXCLUDED.natura_iva_esente," +
            "  data_nascita                = EXCLUDED.data_nascita," +
            "  sesso                       = EXCLUDED.sesso," +
            "  comune_nascita              = EXCLUDED.comune_nascita," +
            "  provincia_nascita           = EXCLUDED.provincia_nascita," +
            "  sdi_auto_send               = EXCLUDED.sdi_auto_send," +
            "  sdi_abilitato               = EXCLUDED.sdi_abilitato," +
            "  deroga_ricevuta_enabled     = EXCLUDED.deroga_ricevuta_enabled," +
            "  numerazione_automatica      = EXCLUDED.numerazione_automatica," +
            "  alert_scadenze_documenti    = EXCLUDED.alert_scadenze_documenti," +
            "  alert_scadenze_f24          = EXCLUDED.alert_scadenze_f24," +
            "  notifiche_email             = EXCLUDED.notifiche_email," +
            "  fk_canale_ota_default_id    = EXCLUDED.fk_canale_ota_default_id," +
            "  codice_tributo_credito      = EXCLUDED.codice_tributo_credito," +
            "  page_size                   = EXCLUDED.page_size," +
            "  email_testo_predefinito     = EXCLUDED.email_testo_predefinito," +
            "  email_oggetto_predefinito   = EXCLUDED.email_oggetto_predefinito," +
            "  updated_at                  = NOW()" +
            " RETURNING " +
            "  id, fk_tenant_id, withholding_rate_primary, withholding_rate_secondary, " +
            "  codice_tributo_f24, document_window_days, cedolare_secca_enabled, " +
            "  bollo_importo, bollo_soglia, bollo_addebitato_cliente, " +
            "  regime_fiscale_pm, natura_iva_esente, " +
            "  data_nascita, sesso, comune_nascita, provincia_nascita, " +
            "  sdi_auto_send, sdi_abilitato, deroga_ricevuta_enabled, numerazione_automatica, " +
            "  alert_scadenze_documenti, alert_scadenze_f24, notifiche_email, " +
            "  fk_canale_ota_default_id, codice_tributo_credito, page_size, email_testo_predefinito, email_oggetto_predefinito, " +
            "  sdi_risposte_auto, sdi_risposte_intervallo_min, " +
            "  created_at, updated_at";

        return jdbcTemplate.queryForObject(sql, rowMapper,
                s.getFkTenantId(),
                s.getWithholdingRatePrimary(), s.getWithholdingRateSecondary(),
                s.getCodiceTributoF24(), s.getDocumentWindowDays(),
                s.getCedolareSeccaEnabled(),
                s.getBolloImporto(), s.getBolloSoglia(), s.getBolloAddebitatoCliente(),
                s.getRegimeFiscalePm(), s.getNaturaIvaEsente(),
                s.getDataNascita(), s.getSesso(), s.getComuneNascita(), s.getProvinciaNascita(),
                s.getSdiAutoSend(),
                // NOT NULL con default a DB: un null esplicito non attiverebbe il DEFAULT (false)
                Boolean.TRUE.equals(s.getSdiAbilitato()),
                s.getDerogaRicevutaEnabled(), s.getNumerazioneAutomatica(),
                s.getAlertScadenzeDocumenti(), s.getAlertScadenzeF24(),
                s.getNotificheEmail(),
                s.getFkCanaleOtaDefaultId(),
                // NOT NULL con default a DB: un null esplicito non attiverebbe il DEFAULT
                s.getCodiceTributoCreditoImposta() != null ? s.getCodiceTributoCreditoImposta() : "6782",
                s.getPageSize() != null ? s.getPageSize() : DEFAULT_PAGE_SIZE,
                s.getEmailTestoPredefinito(),
                s.getEmailOggettoPredefinito());
    }

    /**
     * Verifica automatica delle risposte SDI (migration 046), separata da {@link #save}: l'upsert
     * delle impostazioni del tenant non elenca queste colonne e non le può toccare. Senza riga di
     * impostazioni la crea con i default di colonna per tutto il resto.
     */
    public void updateSdiRisposte(Integer tenantId, boolean auto, int intervalloMin) {
        log.debug("TenantSettingsDAO.updateSdiRisposte() - tenantId={} auto={} intervallo={}", tenantId, auto, intervalloMin);
        jdbcTemplate.update(
                "INSERT INTO tenant_settings (fk_tenant_id, sdi_risposte_auto, sdi_risposte_intervallo_min) VALUES (?, ?, ?)"
                        + " ON CONFLICT (fk_tenant_id) DO UPDATE SET"
                        + "  sdi_risposte_auto = EXCLUDED.sdi_risposte_auto,"
                        + "  sdi_risposte_intervallo_min = EXCLUDED.sdi_risposte_intervallo_min,"
                        + "  updated_at = NOW()",
                tenantId, auto, intervalloMin);
    }

    /**
     * Cancella le impostazioni di un tenant. La FK è già ON DELETE CASCADE, quindi
     * eliminando il tenant spariscono comunque: resta esplicito per rendere l'ordine
     * del cleanup leggibile e indipendente dai vincoli del DB.
     */
    public int deleteByTenantId(Integer tenantId) {
        int righe = jdbcTemplate.update("DELETE FROM tenant_settings WHERE fk_tenant_id = ?", tenantId);
        log.info("TenantSettingsDAO.deleteByTenantId() - tenantId={} eliminati={}", tenantId, righe);
        return righe;
    }
}
