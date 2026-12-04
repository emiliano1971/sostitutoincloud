package it.gavia.sostitutoincloud.controller;

import it.gavia.sostitutoincloud.dto.sdi.SdiElaborazioneResultDTO;
import it.gavia.sostitutoincloud.dto.sdi.SdiFileDTO;
import it.gavia.sostitutoincloud.service.SdiRisposteEsecuzioneService;
import it.gavia.sostitutoincloud.service.SdiRisposteLock;
import it.gavia.sostitutoincloud.service.SdiXmlService;
import it.gavia.sostitutoincloud.util.SecurityUtils;
import lombok.extern.log4j.Log4j2;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api/sdi")
@Log4j2
public class SdiController {

    private final SdiXmlService sdiXmlService;
    private final SdiRisposteEsecuzioneService sdiRisposteEsecuzioneService;

    public SdiController(SdiXmlService sdiXmlService,
                         SdiRisposteEsecuzioneService sdiRisposteEsecuzioneService) {
        this.sdiXmlService = sdiXmlService;
        this.sdiRisposteEsecuzioneService = sdiRisposteEsecuzioneService;
    }

    /**
     * Scarica il file XML archiviato di un invio SDI.
     * Nessun vincolo di ruolo oltre all'autenticazione — come il download del PDF in
     * DocumentController — ma il documento deve appartenere al tenant del chiamante
     * (il super_admin, che non ha tenant, non è vincolato).
     */
    @GetMapping("/download/{progressivo}")
    public ResponseEntity<?> downloadXml(@PathVariable String progressivo) {
        Integer tenantId = SecurityUtils.hasRole("super_admin") ? null : SecurityUtils.getCurrentTenantId();
        log.info("SdiController.downloadXml() - tenantId={} progressivo={}", tenantId, progressivo);
        try {
            SdiFileDTO file = sdiXmlService.leggiFileXml(tenantId, progressivo);
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_XML)
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"" + file.getNomeFile() + "\"")
                    .body(file.getContenuto());
        } catch (NoSuchElementException e) {
            log.warn("SdiController.downloadXml() - {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        } catch (IllegalStateException e) {
            log.error("SdiController.downloadXml() - errore lettura file: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }

    /**
     * Elabora le risposte SDI presenti in incoming/: aggiorna gli stati dei documenti,
     * archivia le ricevute in elaborati/ e chiude gli invii in outgoing/.
     *
     * Riservato a tenant_admin e super_admin: /api/sdi/** non è sotto /api/admin/**,
     * quindi la SecurityChain lo lascia a isAuthenticated() e il ruolo va verificato qui.
     *
     * <p>Non dipende da tenant_settings.sdi_abilitato (migration 046): leggere le risposte non
     * trasmette nulla e ci sono documenti inviati fuori dall'applicazione. Stessa elaborazione
     * del job automatico (SdiRisposteEsecuzioneService), registrata come esecuzione "manuale".
     * 409 se il job, "Applica" o "Carica" stanno lavorando sullo stesso tenant; 422 se il tenant
     * non ha P.IVA né codice fiscale (senza identificativo non si possono filtrare i file).
     */
    @PostMapping("/elabora-risposte")
    public ResponseEntity<?> elaboraRisposte() {
        log.info("SdiController.elaboraRisposte() chiamato");
        boolean superAdmin = SecurityUtils.hasRole("super_admin");
        if (!superAdmin && !SecurityUtils.hasRole("tenant_admin")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        try {
            // super_admin: risposte di tutti i tenant. tenant_admin: solo le proprie,
            // riconosciute dal prefisso IT{identificativo}_ nel nome file.
            SdiElaborazioneResultDTO result = superAdmin
                    ? sdiRisposteEsecuzioneService.eseguiGlobale()
                    : sdiRisposteEsecuzioneService.eseguiManuale(SecurityUtils.getCurrentTenantId());
            return ResponseEntity.ok(result);
        } catch (SdiRisposteLock.OperazioneInCorsoException e) {
            log.info("SdiController.elaboraRisposte() - 409: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }
}
