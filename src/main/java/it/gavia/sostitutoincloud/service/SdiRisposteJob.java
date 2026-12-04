package it.gavia.sostitutoincloud.service;

import lombok.extern.log4j.Log4j2;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Verifica automatica delle risposte SDI (migration 046): un solo tick per tutti i tenant
 * (app.sdi.risposte-job.tick-ms, default un minuto) che elabora i tenant attivi con
 * sdi_risposte_auto e l'intervallo trascorso. fixedDelay: un tick non parte finché il precedente
 * non è finito. Spento con app.sdi.risposte-job.enabled=false (test). Una sola istanza
 * dell'applicazione (lock in memoria, vedi SchedulingConfig).
 */
@Component
@ConditionalOnProperty(name = "app.sdi.risposte-job.enabled", havingValue = "true", matchIfMissing = true)
@Log4j2
public class SdiRisposteJob {

    private final SdiRisposteEsecuzioneService esecuzioneService;

    public SdiRisposteJob(SdiRisposteEsecuzioneService esecuzioneService) {
        this.esecuzioneService = esecuzioneService;
    }

    @Scheduled(fixedDelayString = "${app.sdi.risposte-job.tick-ms:60000}",
            initialDelayString = "${app.sdi.risposte-job.tick-ms:60000}")
    public void tick() {
        try {
            int eseguiti = esecuzioneService.eseguiTick(LocalDateTime.now());
            log.debug("SdiRisposteJob - tick: tenant elaborati={}", eseguiti);
        } catch (Exception e) {
            // Un errore non deve fermare lo scheduler: si riprova al tick successivo
            log.error("SdiRisposteJob - tick non riuscito: {}", e.getMessage(), e);
        }
    }
}
