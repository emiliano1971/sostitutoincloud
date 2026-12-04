package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.dao.SdiRisposteEsecuzioneDAO;
import it.gavia.sostitutoincloud.dto.sdi.SdiElaborazioneResultDTO;
import it.gavia.sostitutoincloud.model.SdiRisposteEsecuzione;
import it.gavia.sostitutoincloud.service.SdiRispostaService.Esecutore;
import it.gavia.sostitutoincloud.service.SdiRisposteLock.OperazioneInCorsoException;
import lombok.extern.log4j.Log4j2;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Unico punto di ingresso della verifica delle risposte SDI (migration 046), per il pulsante
 * "Verifica risposte SDI" e per il job automatico: identificativo fiscale del tenant, lock,
 * cronometro, chiamata a {@link SdiRispostaService#elaboraRisposte(String, Esecutore)} (la stessa
 * logica per entrambi) e registrazione dell'ultima esecuzione in sdi_risposte_esecuzione.
 *
 * <p>La verifica non dipende da tenant_settings.sdi_abilitato: leggere le risposte non trasmette
 * nulla e ci sono documenti inviati fuori dall'applicazione.
 */
@Service
@Log4j2
public class SdiRisposteEsecuzioneService {

    static final String DESCR_JOB = "verifica automatica delle risposte SDI";
    static final String DESCR_MANUALE = "verifica delle risposte SDI";
    static final String DESCR_GLOBALE = "verifica delle risposte SDI di tutti i tenant";
    static final String DESCR_NOTIFICA = "operazione su una notifica SDI";
    static final String MSG_SENZA_PIVA = "Imposta P.IVA o codice fiscale del tenant per elaborare le risposte SDI";

    private final SdiRispostaService sdiRispostaService;
    private final SdiXmlService sdiXmlService;
    private final SdiRisposteLock lock;
    private final SdiRisposteEsecuzioneDAO esecuzioneDAO;

    public SdiRisposteEsecuzioneService(SdiRispostaService sdiRispostaService, SdiXmlService sdiXmlService,
                                        SdiRisposteLock lock, SdiRisposteEsecuzioneDAO esecuzioneDAO) {
        this.sdiRispostaService = sdiRispostaService;
        this.sdiXmlService = sdiXmlService;
        this.lock = lock;
        this.esecuzioneDAO = esecuzioneDAO;
    }

    /**
     * Pulsante del tenant_admin: stessa elaborazione del job, registrata con origine "manuale"
     * (azzera il conteggio dell'intervallo del job).
     *
     * @throws OperazioneInCorsoException job, "Applica" o "Carica" in corso sul tenant (409)
     * @throws IllegalStateException      tenant senza P.IVA né codice fiscale (422)
     */
    public SdiElaborazioneResultDTO eseguiManuale(Integer tenantId) {
        return lock.conTenant(tenantId, DESCR_MANUALE,
                () -> esegui(tenantId, SdiRisposteEsecuzione.ORIGINE_MANUALE, Esecutore.daContesto()));
    }

    /**
     * Pulsante del super_admin: risposte di tutti i tenant, escludendo ogni altra operazione.
     * Non registrata per tenant.
     *
     * @throws OperazioneInCorsoException un'altra verifica o notifica è in corso (409)
     */
    public SdiElaborazioneResultDTO eseguiGlobale() {
        return lock.conTutti(DESCR_GLOBALE, () -> {
            SdiElaborazioneResultDTO r = sdiRispostaService.elaboraRisposte(null, Esecutore.daContesto());
            if (r.getErrore() != null) {
                log.warn("SdiRisposteEsecuzioneService.eseguiGlobale() - {}", r.getErrore());
            }
            return r;
        });
    }

    /**
     * "Applica" e "Carica" dal dettaglio documento: stesse cartelle, stesso lock del tenant.
     *
     * @throws OperazioneInCorsoException verifica (job o pulsante) in corso sul tenant (409)
     */
    public <T> T conLockTenant(Integer tenantId, Supplier<T> azione) {
        return lock.conTenant(tenantId, DESCR_NOTIFICA, azione);
    }

    /**
     * Un tick del job: tenant attivi con la verifica accesa e l'intervallo trascorso (una sola
     * query), poi uno alla volta. Un tenant occupato si salta e si riprova al tick successivo;
     * un errore resta sul suo tenant e non ferma gli altri.
     *
     * @return tenant elaborati
     */
    public int eseguiTick(LocalDateTime adesso) {
        List<Integer> tenant;
        try {
            tenant = esecuzioneDAO.findTenantDaElaborare(adesso);
        } catch (RuntimeException e) {
            log.error("SdiRisposteEsecuzioneService.eseguiTick() - lettura tenant da elaborare non riuscita: {}",
                    e.getMessage(), e);
            return 0;
        }
        if (tenant.isEmpty()) {
            log.debug("SdiRisposteEsecuzioneService.eseguiTick() - nessun tenant da elaborare");
            return 0;
        }
        int eseguiti = 0;
        for (Integer tenantId : tenant) {
            try {
                lock.conTenant(tenantId, DESCR_JOB,
                        () -> esegui(tenantId, SdiRisposteEsecuzione.ORIGINE_JOB, Esecutore.SYSTEM));
                eseguiti++;
            } catch (OperazioneInCorsoException e) {
                log.debug("SdiRisposteEsecuzioneService.eseguiTick() - tenantId={} occupato, al prossimo tick: {}",
                        tenantId, e.getMessage());
            } catch (RuntimeException e) {
                // esegui() registra già i propri errori: qui solo l'imprevisto (es. lettura dello stato)
                log.error("SdiRisposteEsecuzioneService.eseguiTick() - tenantId={} errore: {}",
                        tenantId, e.getMessage(), e);
            }
        }
        return eseguiti;
    }

    /**
     * Esecuzione per un tenant, già sotto lock. Il job non lancia mai: registra l'errore e
     * lo scrive nel log solo se è diverso da quello già registrato. Il pulsante rilancia
     * l'errore (422 senza P.IVA, 500 imprevisto) dopo averlo registrato.
     */
    private SdiElaborazioneResultDTO esegui(Integer tenantId, String origine, Esecutore esecutore) {
        boolean job = SdiRisposteEsecuzione.ORIGINE_JOB.equals(origine);
        LocalDateTime avvio = LocalDateTime.now();
        long t0 = System.nanoTime();
        String erroreRegistrato = esecuzioneDAO.findByTenantId(tenantId).map(SdiRisposteEsecuzione::getErrore).orElse(null);

        SdiElaborazioneResultDTO r = null;
        String errore;
        RuntimeException daRilanciare = null;
        String piva = sdiXmlService.identificativoFiscale(tenantId);
        if (piva == null || piva.isBlank()) {
            errore = "P.IVA o codice fiscale del tenant mancanti";
            daRilanciare = new IllegalStateException(MSG_SENZA_PIVA);
        } else {
            try {
                r = sdiRispostaService.elaboraRisposte(piva, esecutore);
                errore = r.getErrore();
            } catch (RuntimeException e) {
                errore = "Errore imprevisto: " + e.getMessage();
                daRilanciare = e;
            }
        }
        int durataMs = (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - t0) / 1_000_000);

        registra(SdiRisposteEsecuzione.builder()
                .fkTenantId(tenantId)
                .origine(origine)
                .avviataAt(avvio)
                .durataMs(durataMs)
                .elaborati(r != null ? r.getElaborati() : 0)
                .accettati(r != null ? r.getAccettati() : 0)
                .scartati(r != null ? r.getScartati() : 0)
                .nonAbbinati(r != null ? r.getNonAbbinati() : 0)
                .errori(r != null ? r.getErrori() : 0)
                .errore(errore)
                .build());

        if (errore != null) {
            boolean imprevisto = daRilanciare != null && !(daRilanciare instanceof IllegalStateException);
            if (job && Objects.equals(errore, erroreRegistrato)) {
                log.debug("SdiRisposteEsecuzioneService - tenantId={} errore invariato: {}", tenantId, errore);
            } else if (imprevisto) {
                log.error("SdiRisposteEsecuzioneService - tenantId={} origine={}: {}", tenantId, origine, errore,
                        daRilanciare);
            } else {
                log.warn("SdiRisposteEsecuzioneService - tenantId={} origine={}: {}", tenantId, origine, errore);
            }
        } else if (job && erroreRegistrato != null) {
            log.info("SdiRisposteEsecuzioneService - tenantId={} verifica automatica di nuovo regolare", tenantId);
        }

        if (daRilanciare != null && !job) {
            throw daRilanciare;
        }
        return r;
    }

    /** La registrazione non deve far fallire l'elaborazione già fatta. */
    private void registra(SdiRisposteEsecuzione e) {
        try {
            esecuzioneDAO.upsert(e);
        } catch (RuntimeException ex) {
            log.error("SdiRisposteEsecuzioneService - ultima esecuzione non registrata per tenantId={}: {}",
                    e.getFkTenantId(), ex.getMessage(), ex);
        }
    }
}
