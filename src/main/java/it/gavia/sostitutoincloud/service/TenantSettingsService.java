package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.util.CodiceFiscalePivaValidator;
import it.gavia.sostitutoincloud.util.SecurityUtils;
import it.gavia.sostitutoincloud.dao.SdiRisposteEsecuzioneDAO;
import it.gavia.sostitutoincloud.dao.TenantDAO;
import it.gavia.sostitutoincloud.dao.TenantSettingsDAO;
import it.gavia.sostitutoincloud.dto.settings.SdiRisposteConfigDTO;
import it.gavia.sostitutoincloud.dto.settings.SdiRisposteEsecuzioneDTO;
import it.gavia.sostitutoincloud.dto.settings.TenantSettingsDTO;
import it.gavia.sostitutoincloud.dto.settings.TenantSettingsUpdateDTO;
import it.gavia.sostitutoincloud.model.Tenant;
import it.gavia.sostitutoincloud.model.TenantSettings;
import lombok.extern.log4j.Log4j2;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.NoSuchElementException;

@Service
@Log4j2
public class TenantSettingsService {

    // Limiti della dimensione pagina impostabile dal tenant
    private static final int PAGE_SIZE_MIN = 10;
    private static final int PAGE_SIZE_MAX = 200;
    /** Lunghezza massima di tenant_settings.email_oggetto_predefinito (VARCHAR(200)). */
    private static final int EMAIL_OGGETTO_MAX = 200;
    /** Default di tenant_settings.sdi_risposte_intervallo_min (migration 046). */
    private static final int SDI_RISPOSTE_INTERVALLO_DEFAULT = 15;

    private final TenantSettingsDAO tenantSettingsDAO;
    private final TenantDAO tenantDAO;
    private final AuditService auditService;
    private final SdiRisposteEsecuzioneDAO sdiRisposteEsecuzioneDAO;

    public TenantSettingsService(TenantSettingsDAO tenantSettingsDAO, TenantDAO tenantDAO,
                                 AuditService auditService, SdiRisposteEsecuzioneDAO sdiRisposteEsecuzioneDAO) {
        this.tenantSettingsDAO = tenantSettingsDAO;
        this.tenantDAO = tenantDAO;
        this.auditService = auditService;
        this.sdiRisposteEsecuzioneDAO = sdiRisposteEsecuzioneDAO;
    }

    // ───────────── verifica automatica delle risposte SDI (migration 046, solo super_admin) ─────────────

    /**
     * Configurazione e ultima esecuzione della verifica automatica delle risposte SDI.
     *
     * @throws NoSuchElementException tenant inesistente (404)
     */
    public SdiRisposteConfigDTO getSdiRisposte(Integer tenantId) {
        tenantDAO.findById(tenantId).orElseThrow(() -> new NoSuchElementException("Tenant non trovato: id=" + tenantId));
        TenantSettings s = tenantSettingsDAO.findByTenantId(tenantId).orElse(null);
        return SdiRisposteConfigDTO.builder()
                .auto(s != null && Boolean.TRUE.equals(s.getSdiRisposteAuto()))
                .intervalloMin(s != null && s.getSdiRisposteIntervalloMin() != null && s.getSdiRisposteIntervalloMin() > 0
                        ? s.getSdiRisposteIntervalloMin() : SDI_RISPOSTE_INTERVALLO_DEFAULT)
                .ultima(ultimaVerificaSdi(tenantId))
                .build();
    }

    /**
     * Modifica dal super_admin (l'endpoint sta sotto /api/admin/**). Indipendente da
     * sdi_abilitato. null = campo invariato; intervallo sotto 5 minuti → 400.
     *
     * @throws NoSuchElementException   tenant inesistente (404)
     * @throws IllegalArgumentException intervallo non valido (400)
     */
    public SdiRisposteConfigDTO updateSdiRisposte(Integer tenantId, SdiRisposteConfigDTO dto) {
        SdiRisposteConfigDTO attuale = getSdiRisposte(tenantId);
        boolean auto = dto.getAuto() != null ? dto.getAuto() : attuale.getAuto();
        int intervallo = dto.getIntervalloMin() != null ? dto.getIntervalloMin() : attuale.getIntervalloMin();
        if (intervallo < TenantSettingsDAO.SDI_RISPOSTE_INTERVALLO_MIN) {
            throw new IllegalArgumentException("Intervallo della verifica automatica: minimo "
                    + TenantSettingsDAO.SDI_RISPOSTE_INTERVALLO_MIN + " minuti");
        }
        tenantSettingsDAO.updateSdiRisposte(tenantId, auto, intervallo);
        log.info("TenantSettingsService.updateSdiRisposte() - tenantId={} auto={} intervallo={}", tenantId, auto, intervallo);
        if (auto != attuale.getAuto() || intervallo != attuale.getIntervalloMin()) {
            try {
                Integer utenteId = null;
                try {
                    utenteId = SecurityUtils.getCurrentUtenteId();
                } catch (RuntimeException e) {
                    // contesto di sicurezza assente: audit senza utente
                }
                auditService.log("settings.sdi_risposte", "TenantSettings", null,
                        "Verifica automatica risposte SDI: " + (auto ? "attiva ogni " + intervallo + " min" : "spenta")
                                + " (prima: " + (attuale.getAuto() ? "attiva ogni " + attuale.getIntervalloMin() + " min" : "spenta") + ")",
                        tenantId, utenteId, null);
            } catch (RuntimeException e) {
                log.warn("TenantSettingsService - audit sdi_risposte non registrato per tenantId={}: {}", tenantId, e.getMessage());
            }
        }
        return getSdiRisposte(tenantId);
    }

    private SdiRisposteEsecuzioneDTO ultimaVerificaSdi(Integer tenantId) {
        return sdiRisposteEsecuzioneDAO.findByTenantId(tenantId).map(SdiRisposteEsecuzioneDTO::da).orElse(null);
    }

    public TenantSettingsDTO getSettings(Integer tenantId) {
        log.info("TenantSettingsService.getSettings() - tenantId={}", tenantId);

        Tenant tenant = tenantDAO.findById(tenantId)
                .orElseThrow(() -> new RuntimeException("Tenant non trovato: id=" + tenantId));

        TenantSettings settings = tenantSettingsDAO.findByTenantId(tenantId)
                .orElseGet(() -> {
                    log.info("Settings non esistenti per tenantId={}, creo defaults", tenantId);
                    return tenantSettingsDAO.save(defaultSettings(tenantId));
                });

        return toDTO(tenant, settings);
    }

    public TenantSettingsDTO updateSettings(Integer tenantId, TenantSettingsUpdateDTO dto) {
        log.info("TenantSettingsService.updateSettings() - tenantId={}", tenantId);

        Tenant tenant = tenantDAO.findById(tenantId)
                .orElseThrow(() -> new RuntimeException("Tenant non trovato: id=" + tenantId));

        if (hasTenantDataChanges(dto)) {
            // Stesse regole di TenantService: P.IVA obbligatoria, CF a 16 o 11 cifre (vuoto = P.IVA)
            String vatNumber = dto.getVatNumber() != null
                    ? CodiceFiscalePivaValidator.normalizza(dto.getVatNumber())
                    : tenant.getVatNumber();
            String taxCode = CodiceFiscalePivaValidator.validaTenant(
                    dto.getTaxCode() != null
                            ? CodiceFiscalePivaValidator.normalizza(dto.getTaxCode())
                            : tenant.getTaxCode(),
                    vatNumber);
            Integer tenantIdCorrente = tenant.getId();
            if (!taxCode.equals(tenant.getTaxCode())) {
                tenantDAO.findByTaxCode(taxCode)
                        .filter(t -> !t.getId().equals(tenantIdCorrente))
                        .ifPresent(t -> { throw new IllegalArgumentException("Tenant con questo codice fiscale già esistente"); });
            }
            Tenant toUpdate = Tenant.builder()
                    .id(tenant.getId())
                    .legalName(dto.getLegalName() != null ? dto.getLegalName() : tenant.getLegalName())
                    .displayName(dto.getDisplayName() != null ? dto.getDisplayName() : tenant.getDisplayName())
                    .taxCode(taxCode)
                    .vatNumber(vatNumber)
                    .administrativeEmail(dto.getAdministrativeEmail() != null ? dto.getAdministrativeEmail() : tenant.getAdministrativeEmail())
                    .pec(dto.getPec() != null ? dto.getPec() : tenant.getPec())
                    .phone(dto.getPhone() != null ? dto.getPhone() : tenant.getPhone())
                    .legalAddress(dto.getLegalAddress() != null ? dto.getLegalAddress() : tenant.getLegalAddress())
                    // Sede scomposta: da riportare sempre, altrimenti l'UPDATE del DAO
                    // azzererebbe cap/comune/provincia non presenti nel builder.
                    .cap(dto.getCap() != null ? dto.getCap() : tenant.getCap())
                    .comune(dto.getComune() != null ? dto.getComune() : tenant.getComune())
                    .provincia(dto.getProvincia() != null ? dto.getProvincia() : tenant.getProvincia())
                    .build();
            tenant = tenantDAO.update(toUpdate);
        }

        TenantSettings existing = tenantSettingsDAO.findByTenantId(tenantId)
                .orElse(defaultSettings(tenantId));

        TenantSettings updated = TenantSettings.builder()
                .fkTenantId(tenantId)
                .withholdingRatePrimary(
                        dto.getWithholdingRatePrimary() != null
                                ? dto.getWithholdingRatePrimary()
                                : existing.getWithholdingRatePrimary())
                .withholdingRateSecondary(
                        dto.getWithholdingRateSecondary() != null
                                ? dto.getWithholdingRateSecondary()
                                : existing.getWithholdingRateSecondary())
                .codiceTributoF24(
                        dto.getCodiceTributoF24() != null
                                ? dto.getCodiceTributoF24()
                                : existing.getCodiceTributoF24())
                .documentWindowDays(
                        dto.getDocumentWindowDays() != null
                                ? dto.getDocumentWindowDays()
                                : existing.getDocumentWindowDays())
                .cedolareSeccaEnabled(
                        dto.getCedolareSeccaEnabled() != null
                                ? dto.getCedolareSeccaEnabled()
                                : existing.getCedolareSeccaEnabled())
                .bolloImporto(
                        dto.getBolloImporto() != null
                                ? dto.getBolloImporto()
                                : existing.getBolloImporto())
                .bolloSoglia(
                        dto.getBolloSoglia() != null
                                ? dto.getBolloSoglia()
                                : existing.getBolloSoglia())
                .bolloAddebitatoCliente(
                        dto.getBolloAddebitatoCliente() != null
                                ? dto.getBolloAddebitatoCliente()
                                : existing.getBolloAddebitatoCliente())
                .regimeFiscalePm(
                        dto.getRegimeFiscalePm() != null
                                ? dto.getRegimeFiscalePm()
                                : existing.getRegimeFiscalePm())
                .naturaIvaEsente(
                        dto.getNaturaIvaEsente() != null
                                ? dto.getNaturaIvaEsente()
                                : existing.getNaturaIvaEsente())
                .dataNascita(
                        dto.getDataNascita() != null
                                ? dto.getDataNascita()
                                : existing.getDataNascita())
                .sesso(
                        dto.getSesso() != null
                                ? dto.getSesso()
                                : existing.getSesso())
                .comuneNascita(
                        dto.getComuneNascita() != null
                                ? dto.getComuneNascita()
                                : existing.getComuneNascita())
                .provinciaNascita(
                        dto.getProvinciaNascita() != null
                                ? dto.getProvinciaNascita()
                                : existing.getProvinciaNascita())
                .sdiAutoSend(
                        dto.getSdiAutoSend() != null
                                ? dto.getSdiAutoSend()
                                : existing.getSdiAutoSend())
                .sdiAbilitato(
                        dto.getSdiAbilitato() != null
                                ? dto.getSdiAbilitato()
                                : existing.getSdiAbilitato())
                .derogaRicevutaEnabled(
                        dto.getDerogaRicevutaEnabled() != null
                                ? dto.getDerogaRicevutaEnabled()
                                : existing.getDerogaRicevutaEnabled())
                .numerazioneAutomatica(
                        dto.getNumerazioneAutomatica() != null
                                ? dto.getNumerazioneAutomatica()
                                : existing.getNumerazioneAutomatica())
                .alertScadenzeDocumenti(
                        dto.getAlertScadenzeDocumenti() != null
                                ? dto.getAlertScadenzeDocumenti()
                                : existing.getAlertScadenzeDocumenti())
                .alertScadenzeF24(
                        dto.getAlertScadenzeF24() != null
                                ? dto.getAlertScadenzeF24()
                                : existing.getAlertScadenzeF24())
                .notificheEmail(
                        dto.getNotificheEmail() != null
                                ? dto.getNotificheEmail()
                                : existing.getNotificheEmail())
                // null = campo non inviato (resta com'è); 0 = rimuovi il canale default
                .fkCanaleOtaDefaultId(
                        dto.getFkCanaleOtaDefaultId() == null
                                ? existing.getFkCanaleOtaDefaultId()
                                : dto.getFkCanaleOtaDefaultId() == 0 ? null : dto.getFkCanaleOtaDefaultId())
                .codiceTributoCreditoImposta(
                        dto.getCodiceTributoCreditoImposta() != null && !dto.getCodiceTributoCreditoImposta().isBlank()
                                ? dto.getCodiceTributoCreditoImposta().trim()
                                : existing.getCodiceTributoCreditoImposta())
                .pageSize(validaPageSize(dto.getPageSize(), existing.getPageSize()))
                // null = non modificare; stringa vuota = rimuovi il testo predefinito
                .emailTestoPredefinito(dto.getEmailTestoPredefinito() == null
                        ? existing.getEmailTestoPredefinito()
                        : dto.getEmailTestoPredefinito().isBlank() ? null : dto.getEmailTestoPredefinito())
                .emailOggettoPredefinito(validaEmailOggetto(dto.getEmailOggettoPredefinito(),
                        existing.getEmailOggettoPredefinito()))
                .build();

        TenantSettings saved = tenantSettingsDAO.save(updated);
        registraCambioSdiAbilitato(tenantId, saved, existing.getSdiAbilitato());
        return toDTO(tenant, saved);
    }

    /**
     * Audit del cambio di sdi_abilitato, solo se il valore cambia davvero. Dopo il salvataggio e
     * protetto: un errore dell'audit non deve far fallire il salvataggio delle impostazioni.
     */
    private void registraCambioSdiAbilitato(Integer tenantId, TenantSettings saved, Boolean prima) {
        boolean precedente = Boolean.TRUE.equals(prima);
        boolean attuale = Boolean.TRUE.equals(saved.getSdiAbilitato());
        if (precedente == attuale) {
            return;
        }
        try {
            Integer utenteId = null;
            try {
                utenteId = SecurityUtils.getCurrentUtenteId();
            } catch (RuntimeException e) {
                // contesto di sicurezza assente: audit senza utente
            }
            auditService.log("settings.sdi_abilitato", "TenantSettings", saved.getId(),
                    attuale ? "Invio SDI abilitato (prima: disabilitato)"
                            : "Invio SDI disabilitato (prima: abilitato)",
                    tenantId, utenteId, null);
        } catch (RuntimeException e) {
            log.warn("TenantSettingsService - audit sdi_abilitato non registrato per tenantId={}: {}",
                    tenantId, e.getMessage());
        }
    }

    /** Canale OTA di default per l'import massivo proprietari; null se non configurato. */
    public Integer getCanaleOtaDefaultId(Integer tenantId) {
        return tenantSettingsDAO.findByTenantId(tenantId)
                .map(TenantSettings::getFkCanaleOtaDefaultId)
                .orElse(null);
    }

    private boolean hasTenantDataChanges(TenantSettingsUpdateDTO dto) {
        return dto.getLegalName() != null
                || dto.getDisplayName() != null
                || dto.getTaxCode() != null
                || dto.getVatNumber() != null
                || dto.getAdministrativeEmail() != null
                || dto.getPec() != null
                || dto.getPhone() != null
                || dto.getLegalAddress() != null
                || dto.getCap() != null
                || dto.getComune() != null
                || dto.getProvincia() != null;
    }

    private TenantSettings defaultSettings(Integer tenantId) {
        return TenantSettings.builder()
                .fkTenantId(tenantId)
                .withholdingRatePrimary(new BigDecimal("21.00"))
                .withholdingRateSecondary(new BigDecimal("21.00"))
                .codiceTributoF24("1919")
                .documentWindowDays(12)
                .cedolareSeccaEnabled(true)
                .bolloImporto(new BigDecimal("2.00"))
                .bolloSoglia(new BigDecimal("77.47"))
                .bolloAddebitatoCliente(true)
                .regimeFiscalePm("RF01")
                .naturaIvaEsente("N2.1")
                // Default invio SDI manuale: l'auto-invio si attiva dalle impostazioni del tenant
                .sdiAutoSend(false)
                // Trasmissione SDI disabilitata finché il tenant non la abilita (migration 039)
                .sdiAbilitato(false)
                .derogaRicevutaEnabled(false)
                .numerazioneAutomatica(true)
                .alertScadenzeDocumenti(true)
                .alertScadenzeF24(true)
                .notificheEmail(true)
                .codiceTributoCreditoImposta("6782")
                .pageSize(TenantSettingsDAO.DEFAULT_PAGE_SIZE)
                .build();
    }

    private TenantSettingsDTO toDTO(Tenant tenant, TenantSettings s) {
        return TenantSettingsDTO.builder()
                .legalName(tenant.getLegalName())
                .displayName(tenant.getDisplayName())
                .taxCode(tenant.getTaxCode())
                .vatNumber(tenant.getVatNumber())
                .administrativeEmail(tenant.getAdministrativeEmail())
                .pec(tenant.getPec())
                .phone(tenant.getPhone())
                .legalAddress(tenant.getLegalAddress())
                .cap(tenant.getCap())
                .comune(tenant.getComune())
                .provincia(tenant.getProvincia())
                .withholdingRatePrimary(s.getWithholdingRatePrimary())
                .withholdingRateSecondary(s.getWithholdingRateSecondary())
                .codiceTributoF24(s.getCodiceTributoF24())
                .documentWindowDays(s.getDocumentWindowDays())
                .cedolareSeccaEnabled(s.getCedolareSeccaEnabled())
                .bolloImporto(s.getBolloImporto())
                .bolloSoglia(s.getBolloSoglia())
                .bolloAddebitatoCliente(s.getBolloAddebitatoCliente())
                .regimeFiscalePm(s.getRegimeFiscalePm())
                .naturaIvaEsente(s.getNaturaIvaEsente())
                .dataNascita(s.getDataNascita())
                .sesso(s.getSesso())
                .comuneNascita(s.getComuneNascita())
                .provinciaNascita(s.getProvinciaNascita())
                .sdiAutoSend(s.getSdiAutoSend())
                .sdiAbilitato(s.getSdiAbilitato())
                .sdiRisposteAuto(Boolean.TRUE.equals(s.getSdiRisposteAuto()))
                .sdiRisposteIntervalloMin(s.getSdiRisposteIntervalloMin() != null && s.getSdiRisposteIntervalloMin() > 0
                        ? s.getSdiRisposteIntervalloMin() : SDI_RISPOSTE_INTERVALLO_DEFAULT)
                .sdiRisposteUltima(ultimaVerificaSdi(tenant.getId()))
                .derogaRicevutaEnabled(s.getDerogaRicevutaEnabled())
                .numerazioneAutomatica(s.getNumerazioneAutomatica())
                .alertScadenzeDocumenti(s.getAlertScadenzeDocumenti())
                .alertScadenzeF24(s.getAlertScadenzeF24())
                .notificheEmail(s.getNotificheEmail())
                .fkCanaleOtaDefaultId(s.getFkCanaleOtaDefaultId())
                .codiceTributoCreditoImposta(s.getCodiceTributoCreditoImposta())
                .pageSize(s.getPageSize())
                .emailTestoPredefinito(s.getEmailTestoPredefinito())
                .emailOggettoPredefinito(s.getEmailOggettoPredefinito())
                .build();
    }

    /** Dimensione pagina delle liste del tenant (default 50 se le impostazioni mancano). */
    public int getPageSize(Integer tenantId) {
        return tenantSettingsDAO.findByTenantId(tenantId)
                .map(TenantSettings::getPageSize)
                .filter(p -> p != null && p > 0)
                .orElse(TenantSettingsDAO.DEFAULT_PAGE_SIZE);
    }

    /** null = non modificare; fuori da 10..200 → 400. */
    /**
     * Oggetto predefinito dell'email documenti: null = non modificare, vuoto o blank = NULL
     * (il frontend usa il default), altrimenti trim e massimo {@value #EMAIL_OGGETTO_MAX} caratteri.
     */
    private String validaEmailOggetto(String richiesto, String attuale) {
        if (richiesto == null) {
            return attuale;
        }
        String oggetto = richiesto.trim();
        if (oggetto.isEmpty()) {
            return null;
        }
        if (oggetto.length() > EMAIL_OGGETTO_MAX) {
            throw new IllegalArgumentException("Oggetto email: massimo " + EMAIL_OGGETTO_MAX
                    + " caratteri (inseriti " + oggetto.length() + ")");
        }
        return oggetto;
    }

    private Integer validaPageSize(Integer richiesto, Integer attuale) {
        if (richiesto == null) {
            return attuale;
        }
        if (richiesto < PAGE_SIZE_MIN || richiesto > PAGE_SIZE_MAX) {
            throw new IllegalArgumentException("Dimensione pagina non valida: " + richiesto
                    + " (ammessa da " + PAGE_SIZE_MIN + " a " + PAGE_SIZE_MAX + ")");
        }
        return richiesto;
    }
}
