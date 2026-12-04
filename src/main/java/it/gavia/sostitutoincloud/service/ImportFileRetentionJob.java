package it.gavia.sostitutoincloud.service;

import lombok.extern.log4j.Log4j2;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Job giornaliero di retention dell'archivio import: cancella file e righe import_file scaduti
 * (app.import-file.retention-mesi), per tutti i tenant anche con l'archivio spento.
 * Orario da app.import-file.retention-cron, fuso Europe/Rome.
 */
@Component
@Log4j2
public class ImportFileRetentionJob {

    private final ImportFileService importFileService;

    public ImportFileRetentionJob(ImportFileService importFileService) {
        this.importFileService = importFileService;
    }

    @Scheduled(cron = "${app.import-file.retention-cron:0 30 3 * * *}", zone = "Europe/Rome")
    public void esegui() {
        log.info("ImportFileRetentionJob - avvio retention archivio import");
        try {
            importFileService.eliminaScaduti();
        } catch (Exception e) {
            // Un errore non deve fermare lo scheduler: si riprova al giro successivo
            log.error("ImportFileRetentionJob - retention non riuscita: {}", e.getMessage(), e);
        }
    }
}
