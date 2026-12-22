package it.gavia.sostitutoincloud.controller;

import it.gavia.sostitutoincloud.dto.booking.BookingCreateDTO;
import it.gavia.sostitutoincloud.dto.booking.BookingDetailDTO;
import it.gavia.sostitutoincloud.dto.booking.BookingFilterDTO;
import it.gavia.sostitutoincloud.dto.booking.BookingListDTO;
import it.gavia.sostitutoincloud.dto.booking.BookingPageDTO;
import it.gavia.sostitutoincloud.dto.booking.BookingUpdateSplitDTO;
import it.gavia.sostitutoincloud.dto.booking.BookingVoceExtraDTO;
import it.gavia.sostitutoincloud.dto.booking.GuestUpdateDTO;
import it.gavia.sostitutoincloud.dto.booking.PaeseMancanteDTO;
import it.gavia.sostitutoincloud.dto.batch.BatchRisultatoDTO;
import it.gavia.sostitutoincloud.dto.batch.InviaEmailBatchDTO;
import it.gavia.sostitutoincloud.dto.email.InviaDocumentiDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportConfirmDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportPreviewDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportResultDTO;
import it.gavia.sostitutoincloud.dto.importing.ImportPreviewV2RequestDTO;
import it.gavia.sostitutoincloud.dto.importing.ImportUploadResponseDTO;
import it.gavia.sostitutoincloud.service.BookingImportService;
import it.gavia.sostitutoincloud.service.BookingService;
import it.gavia.sostitutoincloud.service.EmailService;
import it.gavia.sostitutoincloud.util.SecurityUtils;
import lombok.extern.log4j.Log4j2;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api/bookings")
@Log4j2
public class BookingController {

    private final BookingService bookingService;
    private final BookingImportService bookingImportService;
    private final EmailService emailService;

    public BookingController(BookingService bookingService, BookingImportService bookingImportService,
                             EmailService emailService) {
        this.bookingService = bookingService;
        this.bookingImportService = bookingImportService;
        this.emailService = emailService;
    }

    @PostMapping("/import")
    public ResponseEntity<?> importPreview(
            @RequestParam("file") MultipartFile file) {
        try {
            Integer tenantId = SecurityUtils.getCurrentTenantId();
            BookingImportPreviewDTO preview = bookingImportService.preview(tenantId, file);
            return ResponseEntity.ok(preview);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/import/confirm")
    public ResponseEntity<BookingImportResultDTO> importConfirm(
            @RequestBody BookingImportConfirmDTO dto) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        return ResponseEntity.ok(bookingImportService.confirm(tenantId, dto));
    }

    // ── Import V2 (doppio file + mapping colonne manuale) ──────────────────

    @PostMapping("/import/upload")
    public ResponseEntity<?> importUpload(
            @RequestParam("bookingFile") MultipartFile bookingFile,
            @RequestParam(value = "guestFile", required = false) MultipartFile guestFile,
            @RequestParam(value = "headerRow", required = false, defaultValue = "0") Integer headerRow) {
        try {
            Integer tenantId = SecurityUtils.getCurrentTenantId();
            ImportUploadResponseDTO result = bookingImportService.uploadFiles(tenantId, bookingFile, guestFile, headerRow);
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            log.warn("BookingController.importUpload() - errore: {}", e.getMessage());
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/import/preview-v2")
    public ResponseEntity<?> importPreviewV2(@RequestBody ImportPreviewV2RequestDTO request) {
        try {
            Integer tenantId = SecurityUtils.getCurrentTenantId();
            BookingImportPreviewDTO preview = bookingImportService.previewWithMapping(
                    tenantId, request.getBookingSessionId(), request.getGuestSessionId(), request.getMapping());
            return ResponseEntity.ok(preview);
        } catch (Exception e) {
            log.warn("BookingController.importPreviewV2() - errore: {}", e.getMessage());
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    /**
     * Lista prenotazioni paginata. size=0 (default) → dimensione pagina del tenant
     * (tenant_settings.page_size). Filtri e ordinamento valgono su tutte le prenotazioni.
     * stato: uno o più codici separati da virgola, oppure 'da_completare'.
     */
    @GetMapping
    public ResponseEntity<BookingPageDTO> findAll(
            @RequestParam(required = false) String stato,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataTo,
            @RequestParam(required = false) Integer propertyId,
            @RequestParam(required = false) Integer ownerId,
            @RequestParam(required = false) String documenti,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String dir,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "0") int size) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        BookingFilterDTO filter = BookingFilterDTO.builder()
                .documenti(documenti)
                .status(stato)
                .channel(channel)
                .q(search)
                .dataFrom(dataFrom)
                .dataTo(dataTo)
                .propertyId(propertyId)
                .ownerId(ownerId)
                .sort(sort)
                .dir(dir)
                .build();
        return ResponseEntity.ok(bookingService.findPage(tenantId, filter, page, size));
    }

    /**
     * Inserimento manuale di una prenotazione. L'accesso per ruolo è già filtrato dalla
     * SecurityChain su /api/bookings/** (tenant_admin, pm_user, super_admin).
     */
    @PostMapping
    public ResponseEntity<?> create(@RequestBody BookingCreateDTO dto) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        try {
            BookingDetailDTO created = bookingService.createManuale(tenantId, dto);
            log.info("BookingController.create() - tenantId={} bookingId={}", tenantId, created.getId());
            return ResponseEntity.status(HttpStatus.CREATED).body(created);
        } catch (IllegalArgumentException e) {
            log.warn("BookingController.create() - tenantId={} richiesta non valida: {}", tenantId, e.getMessage());
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    /**
     * Elenco "Stranieri senza paese": ospiti esteri senza paese ISO (invio SDI bloccato), con il
     * paese suggerito dal vecchio campo nazione. Sola lettura: nulla viene aggiornato.
     */
    @GetMapping("/paese-mancante")
    public ResponseEntity<List<PaeseMancanteDTO>> findPaeseMancante() {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        return ResponseEntity.ok(bookingService.findStranieriSenzaPaese(tenantId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<BookingDetailDTO> findById(@PathVariable Integer id) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        return bookingService.findById(tenantId, id)
                .map(ResponseEntity::ok)
                .orElseThrow(() -> new RuntimeException("Booking non trovato: id=" + id));
    }

    @PatchMapping("/{id}/guest")
    public ResponseEntity<?> updateGuest(@PathVariable Integer id, @RequestBody GuestUpdateDTO dto) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        try {
            return bookingService.updateBookingGuest(tenantId, id, dto)
                    .map(ResponseEntity::ok)
                    .orElseGet(() -> ResponseEntity.notFound().build());
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(java.util.Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException e) {
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    /**
     * Invio via email di fattura PM + ricevuta owner (PDF allegati).
     * 200 {"message"}, 400 dati mancanti o documenti non della prenotazione, 500 errore SMTP.
     */
    /**
     * Invio massivo di fattura + ricevuta agli ospiti delle prenotazioni indicate.
     * 200 sempre con il riepilogo; 400 se manca l'oggetto o la selezione.
     */
    @PostMapping("/invia-email-batch")
    public ResponseEntity<BatchRisultatoDTO> inviaEmailBatch(@RequestBody InviaEmailBatchDTO dto) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("BookingController.inviaEmailBatch() - tenantId={} bookings={}",
                tenantId, dto.getBookingIds() != null ? dto.getBookingIds().size() : 0);
        return ResponseEntity.ok(emailService.inviaBatch(tenantId, dto));
    }

    @PostMapping("/{id}/invia-documenti")
    public ResponseEntity<?> inviaDocumenti(@PathVariable Integer id, @RequestBody InviaDocumentiDTO dto) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.info("BookingController.inviaDocumenti() - tenantId={} bookingId={} fatturaId={} ricevutaId={}",
                tenantId, id, dto.getFatturaId(), dto.getRicevutaId());
        try {
            emailService.inviaDocumenti(tenantId, id, dto.getDestinatari(), dto.getOggetto(), dto.getTesto(),
                    dto.getFatturaId(), dto.getRicevutaId());
            return ResponseEntity.ok(java.util.Map.of("message", "Email inviata a " + dto.getDestinatari().trim()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(java.util.Map.of("error", e.getMessage()));
        } catch (jakarta.mail.MessagingException | org.springframework.mail.MailException e) {
            log.error("BookingController.inviaDocumenti() - invio fallito bookingId={}: {}", id, e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(java.util.Map.of("error", "Invio email fallito: " + e.getMessage()));
        }
    }

    /**
     * Modifica gli input dello split economico (tassa inclusa nel lordo, override commissione
     * OTA) e restituisce la prenotazione con lo split ricalcolato.
     * 400 se la prenotazione ha già documenti fiscali emessi.
     */
    /**
     * Copia di un booking stornato con NDC totale (migration 026).
     * 201 nuovo booking, 400 non stornato o copia già presente, 404 non trovato.
     */
    @PostMapping("/{id}/copia")
    public ResponseEntity<?> copia(@PathVariable Integer id) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        Integer utenteId = SecurityUtils.getCurrentUtenteId();
        log.info("BookingController.copia() - tenantId={} bookingId={}", tenantId, id);
        try {
            BookingDetailDTO copia = bookingService.copiaBooking(tenantId, id, utenteId);
            return ResponseEntity.status(HttpStatus.CREATED).body(copia);
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(java.util.Map.of("error", e.getMessage()));
        } catch (IllegalStateException | IllegalArgumentException e) {
            log.warn("BookingController.copia() - bookingId={} rifiutato: {}", id, e.getMessage());
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    // ── Voci extra dello split (booking_split_economico, tipo_voce='extra') ──

    @PostMapping("/{id}/split/extra")
    public ResponseEntity<?> aggiungiVoceExtra(@PathVariable Integer id, @RequestBody BookingVoceExtraDTO dto) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        try {
            BookingDetailDTO updated = bookingService.aggiungiVoceExtra(tenantId, id, dto);
            log.info("BookingController.aggiungiVoceExtra() - tenantId={} bookingId={}", tenantId, id);
            return ResponseEntity.status(HttpStatus.CREATED).body(updated);
        } catch (NoSuchElementException e) {
            log.warn("BookingController.aggiungiVoceExtra() - tenantId={} bookingId={} non trovato", tenantId, id);
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(java.util.Map.of("error", e.getMessage()));
        } catch (IllegalStateException | IllegalArgumentException e) {
            log.warn("BookingController.aggiungiVoceExtra() - tenantId={} bookingId={} rifiutato: {}",
                    tenantId, id, e.getMessage());
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    @PatchMapping("/{id}/split/{rigaId}")
    public ResponseEntity<?> aggiornaVoceExtra(@PathVariable Integer id, @PathVariable Integer rigaId,
                                               @RequestBody BookingVoceExtraDTO dto) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        try {
            BookingDetailDTO updated = bookingService.aggiornaVoceExtra(tenantId, id, rigaId, dto);
            log.info("BookingController.aggiornaVoceExtra() - tenantId={} bookingId={} rigaId={}", tenantId, id, rigaId);
            return ResponseEntity.ok(updated);
        } catch (NoSuchElementException e) {
            log.warn("BookingController.aggiornaVoceExtra() - tenantId={} bookingId={} rigaId={} non trovato",
                    tenantId, id, rigaId);
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(java.util.Map.of("error", e.getMessage()));
        } catch (IllegalStateException | IllegalArgumentException e) {
            log.warn("BookingController.aggiornaVoceExtra() - tenantId={} bookingId={} rigaId={} rifiutato: {}",
                    tenantId, id, rigaId, e.getMessage());
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{id}/split/{rigaId}")
    public ResponseEntity<?> eliminaVoceExtra(@PathVariable Integer id, @PathVariable Integer rigaId) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        try {
            BookingDetailDTO updated = bookingService.eliminaVoceExtra(tenantId, id, rigaId);
            log.info("BookingController.eliminaVoceExtra() - tenantId={} bookingId={} rigaId={}", tenantId, id, rigaId);
            return ResponseEntity.ok(updated);
        } catch (NoSuchElementException e) {
            log.warn("BookingController.eliminaVoceExtra() - tenantId={} bookingId={} rigaId={} non trovato",
                    tenantId, id, rigaId);
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(java.util.Map.of("error", e.getMessage()));
        } catch (IllegalStateException | IllegalArgumentException e) {
            log.warn("BookingController.eliminaVoceExtra() - tenantId={} bookingId={} rigaId={} rifiutato: {}",
                    tenantId, id, rigaId, e.getMessage());
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }

    @PatchMapping("/{id}/split")
    public ResponseEntity<?> updateSplit(@PathVariable Integer id, @RequestBody BookingUpdateSplitDTO dto) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        try {
            BookingDetailDTO updated = bookingService.updateSplit(tenantId, id, dto);
            log.info("BookingController.updateSplit() - tenantId={} bookingId={}", tenantId, id);
            return ResponseEntity.ok(updated);
        } catch (NoSuchElementException e) {
            log.warn("BookingController.updateSplit() - tenantId={} bookingId={} non trovato", tenantId, id);
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(java.util.Map.of("error", e.getMessage()));
        } catch (IllegalStateException | IllegalArgumentException e) {
            log.warn("BookingController.updateSplit() - tenantId={} bookingId={} rifiutato: {}",
                    tenantId, id, e.getMessage());
            return ResponseEntity.badRequest().body(java.util.Map.of("error", e.getMessage()));
        }
    }
}
