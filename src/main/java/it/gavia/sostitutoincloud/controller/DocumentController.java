package it.gavia.sostitutoincloud.controller;

import it.gavia.sostitutoincloud.dto.sdi.SdiFileDTO;
import it.gavia.sostitutoincloud.dto.batch.BatchRisultatoDTO;
import it.gavia.sostitutoincloud.dto.batch.GeneraDocumentiBatchDTO;
import it.gavia.sostitutoincloud.dto.batch.InviaSdiBatchDTO;
import it.gavia.sostitutoincloud.dto.document.DocumentDetailDTO;
import it.gavia.sostitutoincloud.dto.document.DocumentFilterDTO;
import it.gavia.sostitutoincloud.dto.document.DocumentGenerateRequestDTO;
import it.gavia.sostitutoincloud.dto.document.DocumentGenerateResponseDTO;
import it.gavia.sostitutoincloud.dto.document.DocumentPageDTO;
import it.gavia.sostitutoincloud.dto.document.DocumentStatoUpdateDTO;
import it.gavia.sostitutoincloud.dto.document.AnnullaInvioManualeRequestDTO;
import it.gavia.sostitutoincloud.dto.document.CambioDataRequestDTO;
import it.gavia.sostitutoincloud.dto.document.EliminaDocumentoRequestDTO;
import it.gavia.sostitutoincloud.dto.document.EliminazioneBatchDTO;
import it.gavia.sostitutoincloud.dto.document.EliminazioneBatchRequestDTO;
import it.gavia.sostitutoincloud.dto.document.EmissioneControlloDTO;
import it.gavia.sostitutoincloud.dto.fiscal.StatoFiscaleRicevutaDTO;
import it.gavia.sostitutoincloud.service.AnnulloNonConsentitoException;
import it.gavia.sostitutoincloud.service.CambioDataNonConsentitoException;
import it.gavia.sostitutoincloud.service.DocumentDataModificaService;
import it.gavia.sostitutoincloud.service.DocumentEliminazioneService;
import it.gavia.sostitutoincloud.service.DocumentGenerationService;
import it.gavia.sostitutoincloud.service.EliminazioneNonConsentitaException;
import it.gavia.sostitutoincloud.service.DocumentPdfService;
import it.gavia.sostitutoincloud.service.FiscalDocumentService;
import it.gavia.sostitutoincloud.dto.sdi.SdiApplicaRequestDTO;
import it.gavia.sostitutoincloud.dto.sdi.SdiEsitoDocumentoDTO;
import it.gavia.sostitutoincloud.dto.sdi.SdiNotificaDTO;
import it.gavia.sostitutoincloud.service.SdiManualeAnnulloService;
import it.gavia.sostitutoincloud.service.SdiRispostaService;
import it.gavia.sostitutoincloud.service.SdiRisposteEsecuzioneService;
import it.gavia.sostitutoincloud.service.SdiRisposteLock;
import it.gavia.sostitutoincloud.service.SdiXmlService;
import it.gavia.sostitutoincloud.util.SecurityUtils;
import lombok.extern.log4j.Log4j2;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api/documents")
@Log4j2
public class DocumentController {

    private final FiscalDocumentService fiscalDocumentService;
    private final DocumentGenerationService documentGenerationService;
    private final DocumentPdfService documentPdfService;
    private final SdiXmlService sdiXmlService;
    private final DocumentEliminazioneService documentEliminazioneService;
    private final SdiManualeAnnulloService sdiManualeAnnulloService;
    private final DocumentDataModificaService documentDataModificaService;
    private final SdiRispostaService sdiRispostaService;
    private final SdiRisposteEsecuzioneService sdiRisposteEsecuzioneService;

    public DocumentController(FiscalDocumentService fiscalDocumentService,
                              DocumentGenerationService documentGenerationService,
                              DocumentPdfService documentPdfService,
                              SdiXmlService sdiXmlService,
                              DocumentEliminazioneService documentEliminazioneService,
                              SdiManualeAnnulloService sdiManualeAnnulloService,
                              DocumentDataModificaService documentDataModificaService,
                              SdiRispostaService sdiRispostaService,
                              SdiRisposteEsecuzioneService sdiRisposteEsecuzioneService) {
        this.documentDataModificaService = documentDataModificaService;
        this.sdiRispostaService = sdiRispostaService;
        this.sdiRisposteEsecuzioneService = sdiRisposteEsecuzioneService;
        this.documentEliminazioneService = documentEliminazioneService;
        this.sdiManualeAnnulloService = sdiManualeAnnulloService;
        this.fiscalDocumentService = fiscalDocumentService;
        this.documentGenerationService = documentGenerationService;
        this.documentPdfService = documentPdfService;
        this.sdiXmlService = sdiXmlService;
    }

    /**
     * Lista documenti paginata. size=0 (default) → dimensione pagina del tenant
     * (tenant_settings.page_size). Filtri e ordinamento valgono su tutti i documenti, non solo
     * sulla pagina. filtroFiscale (da_liquidare | f24_non_pagato | senza_cu): solo ricevute
     * owner attive; valore non valido → 400 via GlobalExceptionHandler.
     */
    @GetMapping
    public ResponseEntity<DocumentPageDTO> findAll(
            @RequestParam(required = false) String stato,
            @RequestParam(required = false) String tipo,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String filtroFiscale,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataTo,
            @RequestParam(required = false) Integer mese,
            @RequestParam(required = false) Integer anno,
            @RequestParam(required = false) Integer ownerId,
            @RequestParam(required = false) String liquidazione,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String dir,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "0") int size) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        DocumentFilterDTO filtro = DocumentFilterDTO.builder()
                .stato(stato).tipo(tipo).search(search).filtroFiscale(filtroFiscale)
                .dataFrom(dataFrom).dataTo(dataTo).mese(mese).anno(anno).ownerId(ownerId)
                .liquidazione(liquidazione).sort(sort).dir(dir)
                .build();
        return ResponseEntity.ok(fiscalDocumentService.findPage(tenantId, filtro, page, size));
    }

    /** Stato fiscale di una ricevuta owner: ritenuta/F24, liquidazione, CU. 404 se non è una ricevuta. */
    @GetMapping("/{id}/stato-fiscale")
    public ResponseEntity<?> statoFiscale(@PathVariable Integer id) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.debug("DocumentController.statoFiscale() - tenantId={} documentId={}", tenantId, id);
        try {
            StatoFiscaleRicevutaDTO dto = fiscalDocumentService.getStatoFiscale(tenantId, id);
            return ResponseEntity.ok(dto);
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }

    @GetMapping("/{id}")
    public ResponseEntity<DocumentDetailDTO> findById(@PathVariable Integer id) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        return fiscalDocumentService.findById(tenantId, id)
                .map(ResponseEntity::ok)
                .orElseThrow(() -> new RuntimeException("Documento non trovato: id=" + id));
    }

    /**
     * Generazione massiva dei documenti mancanti (fattura PM + ricevuta owner).
     * 200 con il riepilogo, anche se tutte le prenotazioni sono scartate (data anteriore al
     * minimo compresa). 422 solo per una data futura, che vale per l'intero lotto.
     */
    @PostMapping("/genera-batch")
    public ResponseEntity<BatchRisultatoDTO> generaBatch(@RequestBody GeneraDocumentiBatchDTO dto) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.generaBatch() - tenantId={} bookings={} dataFattura={} dataRicevuta={} dataEmissione={}",
                tenantId, dto.getBookingIds() != null ? dto.getBookingIds().size() : 0,
                dto.getDataFattura(), dto.getDataRicevuta(), dto.getDataEmissione());
        return ResponseEntity.ok(documentGenerationService.generaBatch(tenantId, dto));
    }

    /** ZIP degli XML SDI dei documenti selezionati (solo download, nessun cambio di stato). */
    @PostMapping("/scarica-xml-batch")
    public ResponseEntity<?> scaricaXmlBatch(@RequestBody InviaSdiBatchDTO dto) {
        return zipXml(dto, false);
    }

    /** ZIP degli XML SDI + marcatura "inviata manualmente" dei documenti inclusi. */
    @PostMapping("/scarica-e-marca-batch")
    public ResponseEntity<?> scaricaEMarcaBatch(@RequestBody InviaSdiBatchDTO dto) {
        return zipXml(dto, true);
    }

    /**
     * Risposta ZIP con il riepilogo in intestazione (X-Batch-Inclusi / -Marcati / -Scartati);
     * 422 se nessun documento è idoneo.
     */
    private ResponseEntity<?> zipXml(InviaSdiBatchDTO dto, boolean marca) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.zipXml() - tenantId={} documenti={} marca={}", tenantId,
                dto.getDocumentIds() != null ? dto.getDocumentIds().size() : 0, marca);
        try {
            SdiXmlService.ZipXmlBatch batch = sdiXmlService.generaZipXml(tenantId, dto.getDocumentIds(), marca);
            String filename = "xml-sdi-" + java.time.LocalDateTime.now()
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".zip";
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType("application/zip"))
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                    .header("X-Batch-Inclusi", String.valueOf(batch.inclusi()))
                    .header("X-Batch-Marcati", String.valueOf(batch.marcati()))
                    .header("X-Batch-Scartati", String.valueOf(batch.scarti().getScartati()))
                    // File inclusi ma che lo SDI scarterebbe (dati ospite): solo avviso
                    .header("X-Batch-Avvisi", String.valueOf(batch.scarti().getAvvisi().size()))
                    .body(batch.zip());
        } catch (IllegalStateException e) {
            log.warn("DocumentController.zipXml() - {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }

    /**
     * Invio massivo allo SDI (tunnel). 200 con il riepilogo; 422 su tutto il lotto se l'invio
     * SDI è disabilitato per il tenant (nessun documento elaborato).
     */
    @PostMapping("/invia-sdi-batch")
    public ResponseEntity<?> inviaSdiBatch(@RequestBody InviaSdiBatchDTO dto) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.inviaSdiBatch() - tenantId={} documenti={}", tenantId,
                dto.getDocumentIds() != null ? dto.getDocumentIds().size() : 0);
        try {
            BatchRisultatoDTO risultato = sdiXmlService.inviaBatch(tenantId, dto.getDocumentIds());
            return ResponseEntity.ok(risultato);
        } catch (IllegalStateException e) {
            log.warn("DocumentController.inviaSdiBatch() - lotto rifiutato: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }

    /**
     * Controllo preventivo della data di emissione: intervallo ammesso (ultimo documento dello
     * stesso tipo e anno → oggi), errore della data e avvisi non bloccanti (F24, CU, anno
     * precedente, invio SDI tardivo). Non scrive nulla. data assente = oggi.
     */
    @GetMapping("/emissione-controllo")
    public ResponseEntity<EmissioneControlloDTO> emissioneControllo(
            @RequestParam Integer bookingId,
            @RequestParam String tipoDocumento,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate data) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        return ResponseEntity.ok(documentGenerationService.controlloEmissione(tenantId, bookingId, tipoDocumento, data));
    }

    @PostMapping("/generate")
    public ResponseEntity<?> generate(@RequestBody DocumentGenerateRequestDTO request) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        try {
            DocumentGenerateResponseDTO result = documentGenerationService.generate(tenantId, request);
            return ResponseEntity.status(HttpStatus.CREATED).body(result);
        } catch (IllegalStateException e) {
            // 422: emissione bloccata (es. fattura PM senza CF ospite).
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }

    /**
     * PDF del documento fiscale (fattura PM / ricevuta owner) generato server-side.
     * Il filename usa il numero documento del documento richiesto.
     */
    @GetMapping("/{id}/pdf")
    public ResponseEntity<?> downloadPdf(@PathVariable Integer id) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.downloadPdf() - tenantId={} documentId={}", tenantId, id);
        try {
            byte[] pdf = documentPdfService.generaPdf(tenantId, id);
            String filename = fiscalDocumentService.findById(tenantId, id)
                    .map(d -> d.getDocumentNumber())
                    .orElse("documento-" + id) + ".pdf";
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_PDF)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                    .body(pdf);
        } catch (NoSuchElementException e) {
            log.warn("DocumentController.downloadPdf() - documento non trovato: id={}", id);
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        } catch (IllegalStateException e) {
            log.warn("DocumentController.downloadPdf() - generazione non possibile: {}", e.getMessage());
            return ResponseEntity.badRequest()
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }

    /**
     * XML SDI del documento generato a runtime (nessun file, nessun progressivo consumato,
     * nessun cambio di stato). 404 non trovato, 422 ricevuta owner o dati mancanti.
     */
    @GetMapping("/{id}/xml")
    public ResponseEntity<?> scaricaXml(@PathVariable Integer id) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.scaricaXml() - tenantId={} documentId={}", tenantId, id);
        try {
            SdiFileDTO file = sdiXmlService.generaXmlRuntime(tenantId, id);
            ResponseEntity.BodyBuilder risposta = ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_XML)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file.getNomeFile() + "\"");
            if (file.getAvviso() != null) {
                // URL-encoded: gli header HTTP non portano caratteri non ASCII
                risposta.header("X-Sdi-Avviso", java.net.URLEncoder.encode(file.getAvviso(),
                        java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20"));
            }
            return risposta.body(file.getContenuto());
        } catch (NoSuchElementException e) {
            log.warn("DocumentController.scaricaXml() - documento non trovato: id={}", id);
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        } catch (IllegalStateException e) {
            log.warn("DocumentController.scaricaXml() - XML non generabile: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }

    /**
     * Marca fattura / NDC come inviata allo SDI fuori dall'applicazione (stato sent_sdi,
     * senza file XML). 404 non trovato, 422 invio non ammesso.
     */
    @PostMapping("/{id}/sdi-manuale")
    public ResponseEntity<?> sdiManuale(@PathVariable Integer id) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.sdiManuale() - tenantId={} documentId={}", tenantId, id);
        try {
            sdiXmlService.segnaInviataManualmente(tenantId, id);
            return ResponseEntity.ok(java.util.Map.of("message", "Documento marcato come inviato manualmente"));
        } catch (NoSuchElementException e) {
            log.warn("DocumentController.sdiManuale() - documento non trovato: id={}", id);
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        } catch (IllegalStateException e) {
            log.warn("DocumentController.sdiManuale() - non ammesso: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }

    /**
     * Genera il file XML SDI (FatturaPA FPR12) del documento e lo porta in stato 'sent_sdi'.
     * Ammesso solo per le fatture PM: la ricevuta owner è un documento interno.
     */
    @PostMapping("/{id}/sdi")
    public ResponseEntity<?> inviaSdi(@PathVariable Integer id) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.inviaSdi() - tenantId={} documentId={}", tenantId, id);
        try {
            String filePath = sdiXmlService.generaEInvia(tenantId, id);
            String progressivo = fiscalDocumentService.findById(tenantId, id)
                    .map(DocumentDetailDTO::getSdiProgressivo)
                    .orElse(null);
            return ResponseEntity.ok(java.util.Map.of(
                    "message", "File SDI generato",
                    "filePath", filePath,
                    "progressivo", progressivo != null ? progressivo : ""));
        } catch (NoSuchElementException e) {
            log.warn("DocumentController.inviaSdi() - documento non trovato: id={}", id);
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        } catch (IllegalStateException e) {
            // 422: invio non ammesso (ricevuta owner, fattura già inviata, dati mancanti)
            log.warn("DocumentController.inviaSdi() - invio non ammesso: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        } catch (Exception e) {
            log.error("DocumentController.inviaSdi() - errore imprevisto per id={}", id, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(java.util.Map.of(
                            "error", "Errore generazione XML SDI",
                            "message", "Errore generazione XML SDI"));
        }
    }

    /**
     * Notifiche SDI del documento (progressivo attuale e storici) in incoming/, non_abbinati/ e
     * archivio, con errori NS e applicabilità. Sola lettura: aperto a chi vede il dettaglio,
     * anche con SDI disabilitato. 404 documento non trovato, 422 tenant senza P.IVA/CF.
     */
    @GetMapping("/{id}/sdi-esito")
    public ResponseEntity<?> sdiEsito(@PathVariable Integer id) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.sdiEsito() - tenantId={} documentId={}", tenantId, id);
        try {
            SdiEsitoDocumentoDTO esito = sdiRispostaService.cercaNotifiche(tenantId, id);
            return ResponseEntity.ok(esito);
        } catch (NoSuchElementException e) {
            return errore(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (IllegalStateException e) {
            return errore(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        }
    }

    /**
     * Applica una notifica SDI al solo documento (stesso effetto dell'elaborazione globale).
     * Solo tenant_admin, come /api/sdi/elabora-risposte. 403 ruolo, 400 nome non valido,
     * 404 documento, 409 verifica delle risposte in corso sul tenant (job o pulsante, stesse
     * cartelle), 422 notifica assente o non applicabile. Funziona anche con SDI disabilitato:
     * sdi_abilitato governa solo gli invii (migration 046).
     */
    @PostMapping("/{id}/sdi-esito/applica")
    public ResponseEntity<?> sdiEsitoApplica(@PathVariable Integer id, @RequestBody SdiApplicaRequestDTO body) {
        if (!SecurityUtils.hasRole("tenant_admin")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        String file = body != null ? body.getFile() : null;
        log.info("DocumentController.sdiEsitoApplica() - tenantId={} documentId={} file={}", tenantId, id, file);
        try {
            String messaggio = sdiRisposteEsecuzioneService.conLockTenant(tenantId,
                    () -> sdiRispostaService.applica(tenantId, id, file));
            return ResponseEntity.ok(java.util.Map.of("message", messaggio));
        } catch (SdiRisposteLock.OperazioneInCorsoException e) {
            return errore(HttpStatus.CONFLICT, e.getMessage());
        } catch (NoSuchElementException e) {
            return errore(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (IllegalArgumentException e) {
            return errore(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (IllegalStateException e) {
            log.warn("DocumentController.sdiEsitoApplica() - non applicabile: {}", e.getMessage());
            return errore(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        }
    }

    /**
     * Carica a mano una notifica SDI del documento in incoming/ (poi si applica con /applica).
     * Solo tenant_admin. 400 file non valido, 404 documento, 409 già presente o verifica delle
     * risposte in corso sul tenant (stesse cartelle), 422 documento senza progressivo. Funziona
     * anche con SDI disabilitato: sdi_abilitato governa solo gli invii (migration 046).
     */
    @PostMapping(value = "/{id}/sdi-esito/carica", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> sdiEsitoCarica(@PathVariable Integer id,
                                            @RequestParam("file") org.springframework.web.multipart.MultipartFile file) {
        if (!SecurityUtils.hasRole("tenant_admin")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.sdiEsitoCarica() - tenantId={} documentId={} file={}",
                tenantId, id, file != null ? file.getOriginalFilename() : null);
        try {
            SdiNotificaDTO notifica = sdiRisposteEsecuzioneService.conLockTenant(tenantId,
                    () -> sdiRispostaService.carica(tenantId, id, file));
            return ResponseEntity.ok(notifica);
        } catch (SdiRisposteLock.OperazioneInCorsoException e) {
            return errore(HttpStatus.CONFLICT, e.getMessage());
        } catch (NoSuchElementException e) {
            return errore(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (IllegalArgumentException e) {
            return errore(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (SdiRispostaService.NotificaGiaPresenteException e) {
            return errore(HttpStatus.CONFLICT, e.getMessage());
        } catch (IllegalStateException e) {
            return errore(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        }
    }

    private static ResponseEntity<?> errore(HttpStatus status, String msg) {
        return ResponseEntity.status(status).body(java.util.Map.of("error", msg, "message", msg));
    }

    /**
     * Controllo dell'eliminazione fisica (fattura PM con la sua ricevuta, oppure ricevuta senza
     * fattura): consentito, blocchi, avvisi e documenti coinvolti. Non scrive nulla. 404 se il
     * documento non esiste per il tenant.
     */
    @GetMapping("/{id}/eliminazione-controllo")
    public ResponseEntity<?> eliminazioneControllo(@PathVariable Integer id) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.debug("DocumentController.eliminazioneControllo() - tenantId={} documentId={}", tenantId, id);
        try {
            return ResponseEntity.ok(documentEliminazioneService.controllo(tenantId, id));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }

    /**
     * Eliminazione fisica. 400 motivo mancante o fuori misura (GlobalExceptionHandler),
     * 404 documento non trovato, 422 con i blocchi se non consentita.
     */
    @PostMapping("/{id}/elimina")
    public ResponseEntity<?> elimina(@PathVariable Integer id, @RequestBody(required = false) EliminaDocumentoRequestDTO request) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.elimina() - tenantId={} documentId={}", tenantId, id);
        try {
            return ResponseEntity.ok(documentEliminazioneService.elimina(
                    tenantId, id, request != null ? request.getMotivo() : null,
                    request != null ? request.getEliminaRicevuta() : null));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        } catch (EliminazioneNonConsentitaException e) {
            log.warn("DocumentController.elimina() - non consentita: {}", e.getBlocchi());
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(java.util.Map.of("error", "Eliminazione non consentita",
                            "message", e.getMessage(), "blocchi", e.getBlocchi()));
        }
    }

    /**
     * Controllo dell'eliminazione in blocco (fatture PM e ricevute, massimo 50): simula l'ordine a
     * ritroso e restituisce eliminabili, bloccati e non tentati. Non scrive nulla. 400 se la
     * selezione è vuota o oltre il limite (GlobalExceptionHandler).
     */
    @PostMapping("/elimina-batch-controllo")
    public ResponseEntity<EliminazioneBatchDTO> eliminaBatchControllo(
            @RequestBody(required = false) EliminazioneBatchRequestDTO request) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.debug("DocumentController.eliminaBatchControllo() - tenantId={} ids={}",
                tenantId, request != null ? request.getDocumentIds() : null);
        return ResponseEntity.ok(documentEliminazioneService.controlloBatch(
                tenantId, request != null ? request.getDocumentIds() : null));
    }

    /**
     * Eliminazione in blocco: 200 sempre con il riepilogo (eliminati, bloccati, non tentati).
     * 400 motivo mancante o fuori misura, selezione vuota o oltre il limite (GlobalExceptionHandler).
     */
    @PostMapping("/elimina-batch")
    public ResponseEntity<EliminazioneBatchDTO> eliminaBatch(
            @RequestBody(required = false) EliminazioneBatchRequestDTO request) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.eliminaBatch() - tenantId={} ids={}",
                tenantId, request != null ? request.getDocumentIds() : null);
        return ResponseEntity.ok(documentEliminazioneService.eliminaBatch(tenantId,
                request != null ? request.getDocumentIds() : null,
                request != null ? request.getMotivo() : null));
    }

    /**
     * Controllo dell'annullo di un invio manuale allo SDI (fattura PM / NDC in sent_sdi senza
     * progressivo né file): consentito, blocchi, avvisi. Non scrive nulla. 404 se non trovato.
     */
    @GetMapping("/{id}/annulla-invio-manuale-controllo")
    public ResponseEntity<?> annullaInvioManualeControllo(@PathVariable Integer id) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.debug("DocumentController.annullaInvioManualeControllo() - tenantId={} documentId={}", tenantId, id);
        try {
            return ResponseEntity.ok(sdiManualeAnnulloService.controllo(tenantId, id));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }

    /**
     * Annullo dell'invio manuale: documento di nuovo 'ready'. 200 con il dettaglio aggiornato,
     * 400 motivo non valido (GlobalExceptionHandler), 404 non trovato, 422 con i blocchi.
     */
    @PostMapping("/{id}/annulla-invio-manuale")
    public ResponseEntity<?> annullaInvioManuale(@PathVariable Integer id,
                                                 @RequestBody(required = false) AnnullaInvioManualeRequestDTO request) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.annullaInvioManuale() - tenantId={} documentId={}", tenantId, id);
        try {
            sdiManualeAnnulloService.annulla(tenantId, id, request != null ? request.getMotivo() : null);
            return ResponseEntity.ok(fiscalDocumentService.findById(tenantId, id).orElseThrow());
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        } catch (AnnulloNonConsentitoException e) {
            log.warn("DocumentController.annullaInvioManuale() - non consentito: {}", e.getBlocchi());
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(java.util.Map.of("error", "Annullo invio manuale non consentito",
                            "message", e.getMessage(), "blocchi", e.getBlocchi()));
        }
    }

    /**
     * Controllo del cambio data (fattura PM / NDC in draft/ready, mai inviata): intervallo
     * ammesso, blocchi, avvisi; con data anche la valutazione di quella data. Non scrive nulla.
     */
    @GetMapping("/{id}/cambio-data-controllo")
    public ResponseEntity<?> cambioDataControllo(
            @PathVariable Integer id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate data) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.debug("DocumentController.cambioDataControllo() - tenantId={} documentId={} data={}", tenantId, id, data);
        try {
            return ResponseEntity.ok(documentDataModificaService.controllo(tenantId, id, data));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }

    /**
     * Cambio data: 200 con il dettaglio riletto, 400 data mancante/invariata o motivo non valido
     * (GlobalExceptionHandler), 404 non trovato, 422 con i blocchi.
     */
    @PostMapping("/{id}/cambio-data")
    public ResponseEntity<?> cambioData(@PathVariable Integer id,
                                        @RequestBody(required = false) CambioDataRequestDTO request) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("DocumentController.cambioData() - tenantId={} documentId={} data={}", tenantId, id,
                request != null ? request.getData() : null);
        try {
            documentDataModificaService.modifica(tenantId, id,
                    request != null ? request.getData() : null, request != null ? request.getMotivo() : null,
                    request != null && Boolean.TRUE.equals(request.getConfermaScadenza()));
            return ResponseEntity.ok(fiscalDocumentService.findById(tenantId, id).orElseThrow());
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        } catch (CambioDataNonConsentitoException e) {
            log.warn("DocumentController.cambioData() - non consentito: {}", e.getBlocchi());
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(java.util.Map.of("error", "Cambio data non consentito",
                            "message", e.getMessage(), "blocchi", e.getBlocchi()));
        }
    }

    @PatchMapping("/{id}/stato")
    public ResponseEntity<?> aggiornaStato(@PathVariable Integer id,
                                           @RequestBody DocumentStatoUpdateDTO request) {
        // IllegalArgumentException (documento/stato non validi) → 400 via GlobalExceptionHandler
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        try {
            DocumentDetailDTO result = fiscalDocumentService.aggiornaStato(tenantId, id, request.getStato());
            return ResponseEntity.ok(result);
        } catch (IllegalStateException e) {
            // 422: 'annullata' non ammesso, si usa l'eliminazione documento
            log.warn("DocumentController.aggiornaStato() - {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(java.util.Map.of("error", e.getMessage(), "message", e.getMessage()));
        }
    }
}
