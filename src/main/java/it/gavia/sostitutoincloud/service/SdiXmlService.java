package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.dao.BookingDAO;
import it.gavia.sostitutoincloud.dao.BookingSplitEconomicoDAO;
import it.gavia.sostitutoincloud.dao.ComuneItalianoDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentRigaNdcDAO;
import it.gavia.sostitutoincloud.dao.NazioneDAO;
import it.gavia.sostitutoincloud.dao.PropertyDAO;
import it.gavia.sostitutoincloud.dao.SdiProgressivoDAO;
import it.gavia.sostitutoincloud.dao.StatoDocumentoDAO;
import it.gavia.sostitutoincloud.dao.TenantDAO;
import it.gavia.sostitutoincloud.dao.TenantSettingsDAO;
import it.gavia.sostitutoincloud.dao.TipoDocumentoDAO;
import it.gavia.sostitutoincloud.dto.batch.BatchRisultatoDTO;
import it.gavia.sostitutoincloud.dto.sdi.SdiFileDTO;
import it.gavia.sostitutoincloud.model.Booking;
import it.gavia.sostitutoincloud.model.ComuneItaliano;
import it.gavia.sostitutoincloud.model.FiscalDocument;
import it.gavia.sostitutoincloud.model.FiscalDocumentRigaNdc;
import it.gavia.sostitutoincloud.model.Nazione;
import it.gavia.sostitutoincloud.model.Property;
import it.gavia.sostitutoincloud.model.StatoDocumento;
import it.gavia.sostitutoincloud.model.Tenant;
import it.gavia.sostitutoincloud.model.TenantSettings;
import it.gavia.sostitutoincloud.model.TipoDocumento;
import it.gavia.sostitutoincloud.util.CittaUtils;
import it.gavia.sostitutoincloud.util.DocumentoFiscaleUtils;
import it.gavia.sostitutoincloud.util.NazioneUtils;
import lombok.extern.log4j.Log4j2;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.zip.ZipOutputStream;
import java.util.zip.ZipEntry;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generazione del file XML FatturaPA (FPR12) per le fatture PM (TD01) e le relative note di
 * credito (TD04) da trasmettere allo SDI.
 * Le ricevute owner NON vanno allo SDI: sono documenti interni tra PM e proprietario.
 *
 * Il file viene scritto in app.storage.sdi-outgoing-path; la trasmissione effettiva
 * (canale SDI) non è implementata qui.
 */
@Service
@Log4j2
public class SdiXmlService {

    // Codici della lookup tipo_documento: lo schema usa 'fattura'/'ricevuta',
    // i termini di dominio sono fattura_pm/ricevuta_owner.
    private static final String CODICE_FATTURA = "fattura";
    private static final String CODICE_NOTA_CREDITO = "nota_credito";
    /**
     * Stati in cui lo SDI ha già preso in carico il file: nessuna ritrasmissione.
     * 'rejected' NON è incluso: una fattura scartata va corretta e ritrasmessa, ed è
     * il "Riprova" offerto dal dettaglio documento.
     */
    private static final Set<String> STATI_GIA_INVIATI = Set.of("sent_sdi", "accepted");

    /** ProgressivoInvio / nome file dell'XML scaricato prima di qualsiasi invio. */
    private static final String PROGRESSIVO_ANTEPRIMA = "ANTEPRIMA";
    /** Messaggio del 422 con tenant_settings.sdi_abilitato = false (migration 039). */
    public static final String MSG_SDI_DISABILITATO = "Invio SDI disabilitato per questo tenant";

    private static final String VERSIONE = "FPR12";
    private static final String NAMESPACE = "http://ivaservizi.agenziaentrate.gov.it/docs/xsd/fatture/v1.2";
    private static final String CODICE_DEST_ITALIA = "0000000";
    private static final String CODICE_DEST_ESTERO = "XXXXXXX";
    private static final String REGIME_FISCALE_DEFAULT = "RF01";
    private static final String NATURA_ESENTE_DEFAULT = "N2.1";
    private static final String CAP_DEFAULT = "00000";
    /** IdCodice convenzionale per il cessionario estero senza identificativo fiscale. */
    private static final String ID_CODICE_ESTERO_ASSENTE = "0000000";
    /** Prefisso del CF fittizio generato per gli stranieri (CodiceFiscaleService.generaCfEstero). */
    private static final String PREFISSO_CF_ESTERO = "EST";
    private static final int MAX_ID_CODICE = 28;
    private static final int MAX_INDIRIZZO = 60;
    /** Lunghezza massima di Sede/Comune nel tracciato FatturaPA. */
    private static final int MAX_COMUNE = 60;
    /** Lunghezze massime dei campi di testo del tracciato FPR12 (contate dopo la traslitterazione). */
    private static final int MAX_NOME = 60;
    private static final int MAX_DENOMINAZIONE = 80;
    private static final int MAX_DESCRIZIONE = 1000;
    private static final int MAX_CAUSALE = 200;
    private static final int MAX_RIFERIMENTO_NORMATIVO = 100;
    /** Comune della Sede quando il dato manca. */
    static final String COMUNE_ND = "N.D.";
    private static final String PROVINCIA_DEFAULT = "RM";
    private static final DateTimeFormatter DATA_SDI = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final BigDecimal CENTO = new BigDecimal("100");

    /** "Via Roma 1, 00100 Roma RM" → indirizzo / CAP / comune / provincia. */
    private static final Pattern LOCALITA = Pattern.compile("^(\\d{5})\\s+(.+?)(?:\\s+([A-Za-z]{2}))?$");

    @Value("${app.storage.sdi-outgoing-path}")
    private String sdiOutgoingPath;

    @Value("${app.storage.sdi-elaborati-path}")
    private String sdiElaboratiPath;

    // Previsto dalla configurazione per un futuro template XML esterno: l'XML è
    // attualmente costruito in codice (StringBuilder), come da specifica.
    @Value("${app.storage.templates-path:}")
    private String templatesPath;

    private final FiscalDocumentDAO fiscalDocumentDAO;
    private final BookingDAO bookingDAO;
    private final TenantDAO tenantDAO;
    private final TenantSettingsDAO tenantSettingsDAO;
    private final PropertyDAO propertyDAO;
    private final SdiProgressivoDAO sdiProgressivoDAO;
    // Non previsti dalla specifica ma necessari: i tipi/stati sono lookup per codice,
    // il comune serve per la provincia (né tenant né property la memorizzano).
    private final TipoDocumentoDAO tipoDocumentoDAO;
    private final StatoDocumentoDAO statoDocumentoDAO;
    private final ComuneItalianoDAO comuneItalianoDAO;
    private final AuditService auditService;
    private final VociFatturaPmService vociFatturaPmService;
    private final FiscalDocumentRigaNdcDAO rigaNdcDAO;
    private final BookingSplitEconomicoDAO splitEconomicoDAO;
    private final NazioneDAO nazioneDAO;

    public SdiXmlService(FiscalDocumentDAO fiscalDocumentDAO,
                         BookingDAO bookingDAO,
                         TenantDAO tenantDAO,
                         TenantSettingsDAO tenantSettingsDAO,
                         PropertyDAO propertyDAO,
                         SdiProgressivoDAO sdiProgressivoDAO,
                         TipoDocumentoDAO tipoDocumentoDAO,
                         StatoDocumentoDAO statoDocumentoDAO,
                         ComuneItalianoDAO comuneItalianoDAO,
                         AuditService auditService,
                         VociFatturaPmService vociFatturaPmService,
                         FiscalDocumentRigaNdcDAO rigaNdcDAO,
                         BookingSplitEconomicoDAO splitEconomicoDAO,
                         NazioneDAO nazioneDAO) {
        this.nazioneDAO = nazioneDAO;
        this.vociFatturaPmService = vociFatturaPmService;
        this.rigaNdcDAO = rigaNdcDAO;
        this.splitEconomicoDAO = splitEconomicoDAO;
        this.fiscalDocumentDAO = fiscalDocumentDAO;
        this.bookingDAO = bookingDAO;
        this.tenantDAO = tenantDAO;
        this.tenantSettingsDAO = tenantSettingsDAO;
        this.propertyDAO = propertyDAO;
        this.sdiProgressivoDAO = sdiProgressivoDAO;
        this.tipoDocumentoDAO = tipoDocumentoDAO;
        this.statoDocumentoDAO = statoDocumentoDAO;
        this.comuneItalianoDAO = comuneItalianoDAO;
        this.auditService = auditService;
    }

    /**
     * Genera il file XML SDI della fattura PM e ne registra l'invio.
     *
     * @return percorso assoluto del file XML generato
     */
    public String generaEInvia(Integer tenantId, Integer fiscalDocumentId) {
        // 0. Trasmissione abilitata per il tenant (invio singolo, riprova, massivo, auto-invio)
        verificaSdiAbilitato(tenantId);
        // 1. Documento + verifica tenant, tipo e stato
        FiscalDocument doc = caricaTrasmissibile(tenantId, fiscalDocumentId);
        // TD04: la fattura stornata va citata in DatiFattureCollegate (null per la fattura)
        FiscalDocument fatturaCollegata = verificaInviabile(doc);

        // 2. Dati collegati
        Tenant tenant = tenantDAO.findById(tenantId)
                .orElseThrow(() -> new NoSuchElementException("Tenant non trovato: id=" + tenantId));
        Booking booking = doc.getFkBookingId() != null
                ? bookingDAO.findById(doc.getFkBookingId()).orElse(null)
                : null;
        if (booking == null) {
            throw new IllegalStateException("Documento senza prenotazione collegata: id=" + fiscalDocumentId);
        }
        Property property = propertyDAO.findById(booking.getFkPropertyId()).orElse(null);
        TenantSettings settings = tenantSettingsDAO.findByTenantId(tenantId).orElse(null);

        String piva = identificativoFiscale(tenant);
        if (piva.isBlank()) {
            throw new IllegalStateException(
                    "Partita IVA o codice fiscale del tenant mancanti: obbligatori per l'invio SDI");
        }

        // 2b. Dati del cessionario che lo SDI scarterebbe (00313/00417): rifiuto PRIMA del
        // progressivo e fuori dal try, quindi nessun progressivo consumato e documento non in 'error'.
        String blocco = motivoBloccoInvio(booking);
        if (blocco != null) {
            log.warn("SdiXmlService.generaEInvia() - docId={} invio bloccato: {}", fiscalDocumentId, blocco);
            throw new IllegalStateException(blocco);
        }

        // 2c. Caratteri ammessi dal tracciato (errore SDI 00200): XML di prova con progressivo
        // ANTEPRIMA, validato PRIMA del progressivo. Se non è conforme: 422, nessun progressivo
        // consumato e documento non in 'error'. Le traslitterazioni non bloccano.
        List<String> adattamenti = new ArrayList<>();
        String nonAmmesso = DocumentoFiscaleUtils.carattereNonAmmessoSdi(buildXml(doc, fatturaCollegata, booking,
                tenant, settings, property, piva, PROGRESSIVO_ANTEPRIMA, adattamenti));
        if (nonAmmesso != null) {
            log.warn("SdiXmlService.generaEInvia() - docId={} XML non conforme: {}", fiscalDocumentId, nonAmmesso);
            throw new IllegalStateException("XML SDI non conforme al tracciato (" + nonAmmesso
                    + "): invio bloccato prima del progressivo");
        }

        // 3. Progressivo invio (contatore globale atomico)
        String progressivo = sdiProgressivoDAO.getNextProgressivo();

        // 4. Nome file nel formato AdE: IT{PIVA}_{PROGRESSIVO}.xml
        String nomeFile = "IT" + piva + "_" + progressivo + ".xml";

        try {
            // 5. XML definitivo (differisce dalla prova solo per ProgressivoInvio), rivalidato
            String xml = buildXml(doc, fatturaCollegata, booking, tenant, settings, property, piva, progressivo,
                    new ArrayList<>());
            verificaCaratteriSdi(xml);

            // 6-7. Directory e scrittura file in outgoing/ (lo legge il tunnel SDI)
            Path dir = Path.of(sdiOutgoingPath);
            Files.createDirectories(dir);
            Path filePath = dir.resolve(nomeFile);
            Files.writeString(filePath, xml, StandardCharsets.UTF_8);

            // 7b. Copia di archivio in elaborati/{piva}/{anno}/{progressivo}/: l'anno serve solo
            // a raggruppare per esercizio — il progressivo è globale e non si ripete (migration 016).
            // La copia in outgoing/ resta finché non arriva la risposta (la rimuove SdiRispostaService).
            String anno = String.valueOf(doc.getIssueDate().getYear());
            Path elaboratiDir = Path.of(sdiElaboratiPath, piva, anno, progressivo);
            Files.createDirectories(elaboratiDir);
            Path elaboratiFile = elaboratiDir.resolve(nomeFile);
            Files.copy(filePath, elaboratiFile, StandardCopyOption.REPLACE_EXISTING);
            log.info("SdiXmlService: fattura copiata in elaborati: {}", elaboratiFile);

            // 8. Stato documento → sent_sdi. sdi_file_path punta all'archivio in elaborati,
            // che è la copia stabile: quella in outgoing/ viene consumata dal tunnel.
            fiscalDocumentDAO.updateSdiInfo(fiscalDocumentId, progressivo, elaboratiFile.toString());

            // 9. Audit
            auditService.log("sdi.genera", "FiscalDocument", fiscalDocumentId,
                    "Generato XML SDI: " + nomeFile
                            + (adattamenti.isEmpty() ? "" : " — " + avvisoAdattamenti(adattamenti)));

            // 10.
            log.info("SdiXmlService.generaEInvia() - docId={} file={}", fiscalDocumentId, filePath);
            return filePath.toString();
        } catch (IOException e) {
            // Il documento resta tracciato come 'error' con il motivo, così è possibile il retry.
            String msg = "Errore scrittura file SDI " + nomeFile + ": " + e.getMessage();
            fiscalDocumentDAO.updateSdiError(fiscalDocumentId, troncaErrore(msg));
            log.error("SdiXmlService.generaEInvia() - docId={} errore={}", fiscalDocumentId, msg, e);
            throw new IllegalStateException(msg, e);
        } catch (RuntimeException e) {
            String msg = "Errore generazione XML SDI: " + e.getMessage();
            fiscalDocumentDAO.updateSdiError(fiscalDocumentId, troncaErrore(msg));
            log.error("SdiXmlService.generaEInvia() - docId={} errore={}", fiscalDocumentId, msg, e);
            throw e;
        }
    }

    // ────────────────────────────── controlli invio ──────────────────────────────

    /**
     * Documento del tenant di tipo fattura PM o nota di credito.
     *
     * @throws NoSuchElementException documento inesistente o di altro tenant
     * @throws IllegalStateException  tipo non trasmissibile (ricevuta owner)
     */
    private FiscalDocument caricaTrasmissibile(Integer tenantId, Integer fiscalDocumentId) {
        FiscalDocument doc = fiscalDocumentDAO.findById(fiscalDocumentId)
                .filter(d -> tenantId.equals(d.getFkTenantId()))
                .orElseThrow(() -> new NoSuchElementException("Documento non trovato: id=" + fiscalDocumentId));
        String codiceTipo = codiceTipo(doc);
        if (!CODICE_FATTURA.equals(codiceTipo) && !CODICE_NOTA_CREDITO.equals(codiceTipo)) {
            throw new IllegalStateException(
                    "Solo le fatture PM e le note di credito vanno trasmesse allo SDI: la ricevuta owner è un documento interno");
        }
        return doc;
    }

    private String codiceTipo(FiscalDocument doc) {
        return tipoDocumentoDAO.findById(doc.getFkTipoDocumentoId())
                .map(TipoDocumento::getCodice)
                .orElseThrow(() -> new IllegalStateException(
                        "Tipo documento non risolvibile per il documento id=" + doc.getId()));
    }

    // ──────────────────────── abilitazione SDI del tenant ────────────────────────

    /**
     * true se il tenant ha la trasmissione SDI abilitata (tenant_settings.sdi_abilitato).
     * Senza riga di impostazioni vale il default della colonna: disabilitata.
     */
    public boolean isSdiAbilitato(Integer tenantId) {
        return tenantSettingsDAO.findByTenantId(tenantId)
                .map(TenantSettings::getSdiAbilitato)
                .map(Boolean.TRUE::equals)
                .orElse(false);
    }

    /**
     * Unico punto della regola per le trasmissioni avviate dall'utente: con sdi_abilitato = false
     * lancia IllegalStateException (422 nei controller). Non sta in verificaInviabile perché
     * quella vale anche per "Inviata manualmente", che resta disponibile.
     */
    public void verificaSdiAbilitato(Integer tenantId) {
        if (!isSdiAbilitato(tenantId)) {
            log.info("SdiXmlService - trasmissione rifiutata: SDI disabilitato per tenantId={}", tenantId);
            throw new IllegalStateException(MSG_SDI_DISABILITATO);
        }
    }

    /**
     * Auto-invio dopo l'emissione (fattura PM e NDC): sdi_abilitato e sdi_auto_send entrambi
     * true. Se false l'auto-invio semplicemente non parte, senza errori per l'utente.
     */
    public boolean isAutoInvioAttivo(Integer tenantId) {
        return tenantSettingsDAO.findByTenantId(tenantId)
                .map(s -> Boolean.TRUE.equals(s.getSdiAbilitato()) && Boolean.TRUE.equals(s.getSdiAutoSend()))
                .orElse(false);
    }

    /**
     * Regole di trasmissibilità comuni all'invio (file XML) e alla marcatura manuale:
     * non già inviato/accettato, non annullato, fattura senza NDC attiva, NDC con fattura
     * collegata già trasmessa.
     *
     * @return la fattura collegata se doc è una nota di credito, altrimenti null
     * @throws IllegalStateException invio non ammesso
     */
    private FiscalDocument verificaInviabile(FiscalDocument doc) {
        Integer fiscalDocumentId = doc.getId();
        boolean notaCredito = CODICE_NOTA_CREDITO.equals(codiceTipo(doc));

        String statoCodice = statoDocumentoDAO.findById(doc.getFkStatoDocumentoId())
                .map(StatoDocumento::getCodice)
                .orElse(null);
        if (STATI_GIA_INVIATI.contains(statoCodice)) {
            throw new IllegalStateException(notaCredito ? "Nota di credito già inviata allo SDI" : "Fattura già inviata allo SDI");
        }
        if ("annullata".equals(statoCodice)) {
            throw new IllegalStateException("Documento annullato: non trasmissibile allo SDI");
        }
        // Fattura stornata da una NDC attiva (non annullata): non va più trasmessa. Copre anche
        // il booking 'stornata', che con la NDC sempre totale implica una NDC attiva.
        if (!notaCredito) {
            if (haNdcAttiva(doc)) {
                throw new IllegalStateException(
                        "Impossibile inviare allo SDI: esiste una nota di credito attiva per questa fattura");
            }
            return null;
        }

        FiscalDocument fatturaCollegata = fatturaCollegata(doc);
        // Un TD04 storna una fattura trasmessa: se la fattura non è mai andata allo SDI
        // la NDC resta interna (SETUP-NDC-TOTALE.md, punto 2B)
        String statoFattura = statoDocumentoDAO.findById(fatturaCollegata.getFkStatoDocumentoId())
                .map(StatoDocumento::getCodice).orElse(null);
        if (!STATI_GIA_INVIATI.contains(statoFattura)) {
            throw new IllegalStateException("La fattura " + fatturaCollegata.getDocumentNumber()
                    + " non è stata inviata allo SDI: la nota di credito non va trasmessa");
        }
        return fatturaCollegata;
    }

    /** Fattura stornata da una nota di credito collegata non annullata. */
    private boolean haNdcAttiva(FiscalDocument fattura) {
        Integer tipoNdcId = tipoDocumentoDAO.findByCodice(CODICE_NOTA_CREDITO)
                .map(TipoDocumento::getId).orElse(null);
        return fattura.getFkBookingId() != null && tipoNdcId != null
                && fiscalDocumentDAO.findByBookingId(fattura.getFkBookingId()).stream()
                .filter(d -> tipoNdcId.equals(d.getFkTipoDocumentoId()))
                .filter(d -> fattura.getId().equals(d.getFkDocumentoCollegatoId()))
                .anyMatch(d -> !"annullata".equals(statoDocumentoDAO.findById(d.getFkStatoDocumentoId())
                        .map(StatoDocumento::getCodice).orElse(null)));
    }

    private FiscalDocument fatturaCollegata(FiscalDocument ndc) {
        FiscalDocument fattura = ndc.getFkDocumentoCollegatoId() != null
                ? fiscalDocumentDAO.findById(ndc.getFkDocumentoCollegatoId()).orElse(null)
                : null;
        if (fattura == null) {
            throw new IllegalStateException("Nota di credito senza fattura collegata: id=" + ndc.getId());
        }
        return fattura;
    }

    // ────────────────────────────── XML a runtime / invio manuale ──────────────────────────────

    /**
     * XML FatturaPA del documento generato al volo, senza scrivere file né consumare
     * progressivi e senza cambiare stato. Nome file IT{piva}_{progressivo}.xml con il
     * progressivo già assegnato, altrimenti IT{piva}_ANTEPRIMA.xml (stesso valore in
     * ProgressivoInvio). Ammesso in qualsiasi stato.
     *
     * @throws NoSuchElementException documento inesistente o di altro tenant
     * @throws IllegalStateException  ricevuta owner o dati mancanti
     */
    public SdiFileDTO generaXmlRuntime(Integer tenantId, Integer fiscalDocumentId) {
        DatiXml d = caricaDatiXml(tenantId, fiscalDocumentId);
        String progressivo = notBlank(d.doc().getSdiProgressivo()) ? d.doc().getSdiProgressivo() : PROGRESSIVO_ANTEPRIMA;
        List<String> adattamenti = new ArrayList<>();
        String xml = buildXml(d.doc(), d.fatturaCollegata(), d.booking(), d.tenant(), d.settings(), d.property(),
                d.piva(), progressivo, adattamenti);
        String nomeFile = "IT" + d.piva() + "_" + progressivo + ".xml";
        // Download e ZIP non si bloccano: blocco, testi adattati e caratteri non ammessi viaggiano come avviso
        String avvisoTesto = avvisoTesto(xml, adattamenti);
        String avviso = unisci(motivoBloccoInvio(d.booking()), avvisoTesto);
        log.info("SdiXmlService.generaXmlRuntime() - docId={} file={} avviso={}", fiscalDocumentId, nomeFile, avviso);
        return SdiFileDTO.builder()
                .nomeFile(nomeFile)
                .contenuto(xml.getBytes(StandardCharsets.UTF_8))
                .avviso(avviso)
                .avvisoTesto(avvisoTesto)
                .build();
    }

    /**
     * Avviso non bloccante sui testi dell'XML adattati al tracciato (traslitterazioni, alfabeti
     * non latini, tagli) o sui caratteri non ammessi, per il pannello SDI del dettaglio documento.
     * XML costruito in memoria: nessun progressivo, nessuna scrittura.
     *
     * @return null se nulla da segnalare o se l'XML non è generabile (il motivo lo dà il resto del pannello)
     */
    public String avvisoTestoXml(Integer tenantId, Integer fiscalDocumentId) {
        try {
            DatiXml d = caricaDatiXml(tenantId, fiscalDocumentId);
            List<String> adattamenti = new ArrayList<>();
            String xml = buildXml(d.doc(), d.fatturaCollegata(), d.booking(), d.tenant(), d.settings(), d.property(),
                    d.piva(), PROGRESSIVO_ANTEPRIMA, adattamenti);
            return avvisoTesto(xml, adattamenti);
        } catch (RuntimeException e) {
            log.debug("SdiXmlService.avvisoTestoXml() - docId={} XML non generabile: {}", fiscalDocumentId, e.getMessage());
            return null;
        }
    }

    /** Dati per costruire l'XML di un documento (download, ZIP, avviso del dettaglio). */
    private record DatiXml(FiscalDocument doc, FiscalDocument fatturaCollegata, Booking booking, Tenant tenant,
                           TenantSettings settings, Property property, String piva) {}

    private DatiXml caricaDatiXml(Integer tenantId, Integer fiscalDocumentId) {
        FiscalDocument doc = caricaTrasmissibile(tenantId, fiscalDocumentId);
        FiscalDocument fatturaCollegata = CODICE_NOTA_CREDITO.equals(codiceTipo(doc)) ? fatturaCollegata(doc) : null;

        Tenant tenant = tenantDAO.findById(tenantId)
                .orElseThrow(() -> new NoSuchElementException("Tenant non trovato: id=" + tenantId));
        Booking booking = doc.getFkBookingId() != null
                ? bookingDAO.findById(doc.getFkBookingId()).orElse(null)
                : null;
        if (booking == null) {
            throw new IllegalStateException("Documento senza prenotazione collegata: id=" + fiscalDocumentId);
        }
        Property property = propertyDAO.findById(booking.getFkPropertyId()).orElse(null);
        TenantSettings settings = tenantSettingsDAO.findByTenantId(tenantId).orElse(null);
        String piva = identificativoFiscale(tenant);
        if (piva.isBlank()) {
            throw new IllegalStateException(
                    "Partita IVA o codice fiscale del tenant mancanti: obbligatori per l'XML SDI");
        }
        return new DatiXml(doc, fatturaCollegata, booking, tenant, settings, property, piva);
    }

    /** Testi adattati e, per sicurezza, primo carattere non ammesso rimasto nell'XML; null se nulla. */
    private static String avvisoTesto(String xml, List<String> adattamenti) {
        String nonAmmesso = DocumentoFiscaleUtils.carattereNonAmmessoSdi(xml);
        return unisci(adattamenti.isEmpty() ? null : avvisoAdattamenti(adattamenti),
                nonAmmesso == null ? null : "XML non conforme al tracciato SDI: " + nonAmmesso);
    }

    private static String avvisoAdattamenti(List<String> adattamenti) {
        return "Dati adattati ai caratteri ammessi dallo SDI: " + String.join("; ", adattamenti);
    }

    private static String unisci(String a, String b) {
        if (a == null) return b;
        if (b == null) return a;
        return a + " — " + b;
    }

    /**
     * Caratteri ammessi dal tracciato FatturaPA (errore SDI 00200): tab, LF, CR, U+0020–U+007E,
     * U+00A0–U+00FF.
     *
     * @throws IllegalStateException al primo carattere non ammesso
     */
    static void verificaCaratteriSdi(String xml) {
        String nonAmmesso = DocumentoFiscaleUtils.carattereNonAmmessoSdi(xml);
        if (nonAmmesso != null) {
            throw new IllegalStateException("XML SDI non conforme al tracciato: " + nonAmmesso);
        }
    }

    /**
     * Marca il documento come inviato allo SDI fuori dall'applicazione (es. portale AdE):
     * stato sent_sdi senza file e senza progressivo. Stesse regole dell'invio.
     *
     * @throws NoSuchElementException documento inesistente o di altro tenant
     * @throws IllegalStateException  invio non ammesso
     */
    public void segnaInviataManualmente(Integer tenantId, Integer fiscalDocumentId) {
        FiscalDocument doc = caricaTrasmissibile(tenantId, fiscalDocumentId);
        verificaInviabile(doc);
        // Stessi dati del cessionario dell'invio: con un blocco attivo (paese o CF dell'ospite)
        // il documento non si marca, anche dallo ZIP con marcatura (il file resta nello ZIP).
        Booking booking = doc.getFkBookingId() != null ? bookingDAO.findById(doc.getFkBookingId()).orElse(null) : null;
        String blocco = motivoBloccoInvio(booking);
        if (blocco != null) {
            log.warn("SdiXmlService.segnaInviataManualmente() - docId={} marcatura bloccata: {}", fiscalDocumentId, blocco);
            throw new IllegalStateException("Non marcabile come inviata manualmente: " + blocco);
        }
        fiscalDocumentDAO.updateSdiManuale(fiscalDocumentId);
        auditService.log("sdi.manuale", "FiscalDocument", fiscalDocumentId,
                "Marcata come inviata manualmente allo SDI");
        log.info("SdiXmlService.segnaInviataManualmente() - docId={} numero={}",
                fiscalDocumentId, doc.getDocumentNumber());
    }

    // ────────────────────────────── azioni massive ──────────────────────────────

    /** ZIP degli XML di più documenti con il riepilogo di inclusi / scartati / marcati. */
    public record ZipXmlBatch(byte[] zip, int inclusi, int marcati, BatchRisultatoDTO scarti) {}

    /**
     * ZIP degli XML SDI generati a runtime (vedi generaXmlRuntime) per i documenti indicati.
     * Inclusi solo fatture PM e NDC del tenant; scartate ricevute, documenti non trovati e
     * fatture stornate da una NDC attiva. Nome file IT{piva}_{progressivo}.xml, oppure
     * IT{piva}_{numero documento}.xml se il documento non ha progressivo.
     *
     * @param marcaManuale true = dopo l'inclusione marca ogni documento come inviato
     *                     manualmente (segnaInviataManualmente); un errore di marcatura non
     *                     esclude il file dallo ZIP ed è riportato tra gli scarti
     * @throws IllegalStateException nessun documento idoneo (ZIP vuoto)
     */
    public ZipXmlBatch generaZipXml(Integer tenantId, List<Integer> documentIds, boolean marcaManuale) {
        if (documentIds == null || documentIds.isEmpty()) {
            throw new IllegalArgumentException("Nessun documento selezionato");
        }
        BatchRisultatoDTO scarti = new BatchRisultatoDTO();
        int inclusi = 0;
        int marcati = 0;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (Integer docId : documentIds) {
                FiscalDocument doc;
                try {
                    doc = caricaTrasmissibile(tenantId, docId);
                } catch (NoSuchElementException e) {
                    scarti.scartaVoce("documento #" + docId, "non trovato");
                    continue;
                } catch (IllegalStateException e) {
                    scarti.scartaVoce("documento #" + docId, "tipo non supportato (solo fatture e note di credito)");
                    continue;
                }
                String numero = doc.getDocumentNumber() != null ? doc.getDocumentNumber() : "#" + docId;
                if (CODICE_FATTURA.equals(codiceTipo(doc)) && haNdcAttiva(doc)) {
                    scarti.scartaVoce(numero, "fattura stornata da nota di credito");
                    continue;
                }
                SdiFileDTO file;
                try {
                    file = generaXmlRuntime(tenantId, docId);
                } catch (RuntimeException e) {
                    scarti.scartaVoce(numero, "XML non generabile — " + e.getMessage());
                    continue;
                }
                String nomeFile = notBlank(doc.getSdiProgressivo())
                        ? file.getNomeFile()
                        : file.getNomeFile().replace("_" + PROGRESSIVO_ANTEPRIMA + ".xml",
                                "_" + numero.replaceAll("[^A-Za-z0-9._-]", "_") + ".xml");
                zip.putNextEntry(new ZipEntry(nomeFile));
                zip.write(file.getContenuto());
                zip.closeEntry();
                inclusi++;
                // Con la marcatura il motivo finisce nello scarto "incluso ma non marcato": niente
                // avviso, per non contare due volte lo stesso documento
                if (file.getAvviso() != null && !marcaManuale) {
                    scarti.getAvvisi().add(numero + ": " + file.getAvviso());
                } else if (file.getAvvisoTesto() != null && marcaManuale) {
                    // I testi adattati non impediscono la marcatura: restano un avviso
                    scarti.getAvvisi().add(numero + ": " + file.getAvvisoTesto());
                }
                if (marcaManuale) {
                    try {
                        segnaInviataManualmente(tenantId, docId);
                        marcati++;
                    } catch (RuntimeException e) {
                        scarti.scartaVoce(numero, "incluso nello ZIP ma non marcato — " + e.getMessage());
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Errore creazione ZIP: " + e.getMessage(), e);
        }
        if (inclusi == 0) {
            throw new IllegalStateException("Nessun documento idoneo selezionato");
        }
        log.info("SdiXmlService.generaZipXml() - tenantId={} richiesti={} inclusi={} marcati={} scartati={}",
                tenantId, documentIds.size(), inclusi, marcati, scarti.getScartati());
        return new ZipXmlBatch(out.toByteArray(), inclusi, marcati, scarti);
    }

    /**
     * Invio massivo allo SDI: generaEInvia() per ogni documento, con tutti i suoi controlli.
     * I documenti non trovati o non ammessi sono scartati con il motivo; nessun errore blocca
     * i successivi.
     */
    public BatchRisultatoDTO inviaBatch(Integer tenantId, List<Integer> documentIds) {
        if (documentIds == null || documentIds.isEmpty()) {
            throw new IllegalArgumentException("Nessun documento selezionato");
        }
        // Tutto il lotto rifiutato prima del ciclo: nessun documento elaborato
        verificaSdiAbilitato(tenantId);
        BatchRisultatoDTO risultato = new BatchRisultatoDTO();
        for (Integer docId : documentIds) {
            String numero = fiscalDocumentDAO.findById(docId)
                    .filter(d -> tenantId.equals(d.getFkTenantId()))
                    .map(FiscalDocument::getDocumentNumber)
                    .orElse("documento #" + docId);
            try {
                generaEInvia(tenantId, docId);
                risultato.elaborato();
            } catch (NoSuchElementException e) {
                risultato.scartaVoce(numero, "non trovato");
            } catch (RuntimeException e) {
                risultato.scartaVoce(numero, e.getMessage());
            }
        }
        log.info("SdiXmlService.inviaBatch() - tenantId={} richiesti={} inviati={} scartati={}",
                tenantId, documentIds.size(), risultato.getElaborati(), risultato.getScartati());
        return risultato;
    }

    /**
     * Legge il file XML archiviato di un invio, per il download dal dettaglio documento.
     *
     * @param tenantId    tenant del chiamante; con null (super_admin) nessun vincolo
     * @param progressivo progressivo di invio SDI
     * @throws NoSuchElementException documento non trovato, di altro tenant, oppure file assente
     */
    public SdiFileDTO leggiFileXml(Integer tenantId, String progressivo) {
        FiscalDocument doc = fiscalDocumentDAO.findBySdiProgressivo(progressivo)
                .filter(d -> tenantId == null || tenantId.equals(d.getFkTenantId()))
                .orElseThrow(() -> new NoSuchElementException(
                        "Documento non trovato per progressivo SDI " + progressivo));

        if (doc.getSdiFilePath() == null || doc.getSdiFilePath().isBlank()) {
            throw new NoSuchElementException(
                    "Nessun file XML registrato per il progressivo " + progressivo);
        }
        Path path = Path.of(doc.getSdiFilePath());
        if (!Files.isRegularFile(path)) {
            throw new NoSuchElementException("File XML non presente su disco: " + path);
        }
        try {
            byte[] contenuto = Files.readAllBytes(path);
            log.info("SdiXmlService.leggiFileXml() - progressivo={} file={} bytes={}",
                    progressivo, path.getFileName(), contenuto.length);
            return SdiFileDTO.builder()
                    .nomeFile(path.getFileName().toString())
                    .contenuto(contenuto)
                    .build();
        } catch (IOException e) {
            throw new IllegalStateException("Errore lettura file XML " + path + ": " + e.getMessage(), e);
        }
    }

    // ────────────────────────────── costruzione XML ──────────────────────────────

    /**
     * @param fatturaCollegata fattura stornata se doc è una nota di credito (TD04), altrimenti null.
     *                         Nel TD04 tutti gli importi sono POSITIVI: è il tipo documento a
     *                         indicare lo storno (nel DB la NDC ha importi negativi).
     * @param adattamenti      in uscita: campi di testo adattati al tracciato (traslitterati,
     *                         ridotti o tagliati), per avvisi e audit. Solo l'XML cambia: dati e PDF no.
     */
    private String buildXml(FiscalDocument doc, FiscalDocument fatturaCollegata, Booking booking, Tenant tenant,
                            TenantSettings settings, Property property,
                            String piva, String progressivo, List<String> adattamenti) {
        boolean notaCredito = fatturaCollegata != null;
        Cessionario cessionario = classificaCessionario(booking);
        boolean ospiteItaliano = cessionario.italiano();
        BigDecimal aliquota = nz(doc.getAliquotaIva());
        String regime = settings != null && settings.getRegimeFiscalePm() != null
                ? settings.getRegimeFiscalePm() : REGIME_FISCALE_DEFAULT;
        boolean forfettario = DocumentoFiscaleUtils.isForfettario(regime);
        // RF19: sempre N2.2, l'impostazione natura_iva_esente del tenant è ignorata.
        // Altri regimi: impostazione del tenant (invariato).
        String natura = forfettario
                ? DocumentoFiscaleUtils.NATURA_FORFETTARIO
                : settings != null && settings.getNaturaIvaEsente() != null
                        ? settings.getNaturaIvaEsente() : NATURA_ESENTE_DEFAULT;
        Indirizzo sedeTenant = sedeTenant(tenant);
        List<Linea> linee = notaCredito ? buildLineeNdc(doc) : buildLinee(doc, booking, aliquota);

        // Riepilogo per aliquota del documento (voci soggette) + riepilogo N1 delle voci fuori campo
        BigDecimal totImponibile = linee.stream().filter(l -> !l.fuoriCampo()).map(l -> l.imponibile)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totImposta = linee.stream().filter(l -> !l.fuoriCampo()).map(l -> l.imposta)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totFuoriCampo = linee.stream().filter(Linea::fuoriCampo).map(l -> l.imponibile)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        // Importo documento sempre positivo (TD04 compreso)
        BigDecimal totaleDocumento = nz(doc.getTotalAmount()).abs();
        if (doc.getImponibile() != null && totImponibile.compareTo(doc.getImponibile().abs()) != 0) {
            log.warn("SdiXmlService - imponibile righe {} != imponibile documento {} (docId={})",
                    totImponibile, doc.getImponibile(), doc.getId());
        }

        StringBuilder x = new StringBuilder(4096);
        x.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        x.append("<FatturaElettronica versione=\"").append(VERSIONE)
                .append("\" xmlns=\"").append(NAMESPACE).append("\">\n");

        // ── HEADER ──
        x.append("  <FatturaElettronicaHeader xmlns=\"\">\n");
        x.append("    <DatiTrasmissione>\n");
        x.append("      <IdTrasmittente>\n");
        x.append("        <IdPaese>IT</IdPaese>\n");
        x.append("        <IdCodice>").append(esc(piva)).append("</IdCodice>\n");
        x.append("      </IdTrasmittente>\n");
        x.append("      <ProgressivoInvio>").append(esc(progressivo)).append("</ProgressivoInvio>\n");
        x.append("      <FormatoTrasmissione>").append(VERSIONE).append("</FormatoTrasmissione>\n");
        x.append("      <CodiceDestinatario>")
                .append(ospiteItaliano ? CODICE_DEST_ITALIA : CODICE_DEST_ESTERO)
                .append("</CodiceDestinatario>\n");
        // Nessuna PECDestinatario: il cessionario è un consumatore (ospite). Con 0000000 senza PEC
        // lo SDI mette la fattura nell'area riservata del cliente; la PEC del tenant (cedente) la
        // farebbe recapitare al PM stesso. Con XXXXXXX la PEC non è ammessa.
        x.append("    </DatiTrasmissione>\n");

        // ── CEDENTE/PRESTATORE = PM (tenant) ──
        x.append("    <CedentePrestatore>\n");
        x.append("      <DatiAnagrafici>\n");
        if (notBlank(tenant.getVatNumber())) {
            x.append("        <IdFiscaleIVA>\n");
            x.append("          <IdPaese>IT</IdPaese>\n");
            x.append("          <IdCodice>").append(esc(soloAlfanumerico(tenant.getVatNumber()))).append("</IdCodice>\n");
            x.append("        </IdFiscaleIVA>\n");
        }
        if (notBlank(tenant.getTaxCode())) {
            x.append("        <CodiceFiscale>").append(esc(soloAlfanumerico(tenant.getTaxCode()))).append("</CodiceFiscale>\n");
        }
        x.append("        <Anagrafica>\n");
        if (notBlank(tenant.getLegalName())) {
            x.append("          <Denominazione>")
                    .append(testo(adattamenti, "Denominazione cedente", tenant.getLegalName(), MAX_DENOMINAZIONE))
                    .append("</Denominazione>\n");
        } else {
            String[] nc = splitNomeCognome(tenant.getDisplayName());
            x.append("          <Nome>").append(testo(adattamenti, "Nome cedente", nc[0], MAX_NOME)).append("</Nome>\n");
            x.append("          <Cognome>").append(testo(adattamenti, "Cognome cedente", nc[1], MAX_NOME)).append("</Cognome>\n");
        }
        x.append("        </Anagrafica>\n");
        x.append("        <RegimeFiscale>").append(esc(regime)).append("</RegimeFiscale>\n");
        x.append("      </DatiAnagrafici>\n");
        x.append("      <Sede>\n");
        x.append("        <Indirizzo>").append(testo(adattamenti, "Indirizzo cedente", sedeTenant.indirizzo, MAX_INDIRIZZO))
                .append("</Indirizzo>\n");
        x.append("        <CAP>").append(esc(sedeTenant.cap)).append("</CAP>\n");
        x.append("        <Comune>").append(testo(adattamenti, "Comune cedente", sedeTenant.comune, MAX_COMUNE))
                .append("</Comune>\n");
        if (notBlank(sedeTenant.provincia)) {
            x.append("        <Provincia>").append(esc(sedeTenant.provincia)).append("</Provincia>\n");
        }
        x.append("        <Nazione>IT</Nazione>\n");
        x.append("      </Sede>\n");
        x.append("    </CedentePrestatore>\n");

        // ── CESSIONARIO/COMMITTENTE = ospite ──
        String cfOspite = booking.getGuestTaxCode() != null ? booking.getGuestTaxCode().trim() : "";
        x.append("    <CessionarioCommittente>\n");
        x.append("      <DatiAnagrafici>\n");
        if (ospiteItaliano) {
            if (notBlank(cfOspite)) {
                x.append("        <CodiceFiscale>").append(esc(soloAlfanumerico(cfOspite))).append("</CodiceFiscale>\n");
            }
        } else {
            // Straniero (CodiceDestinatario XXXXXXX): IdFiscaleIVA sempre presente (00313/00417) con
            // IdPaese ISO e IdCodice = identificativo estero, oppure 0000000 se manca (CF fittizio
            // EST... o nessun CF). Senza paese ISO l'invio è bloccato; qui si arriva solo dal
            // download/ZIP, che riportano l'avviso, e IdPaese resta XX.
            // Codice: solo A-Z e 0-9 (ASCII), taglio diretto
            String idCodice = notBlank(cfOspite) && !cfEstero(cfOspite) ? soloAlfanumerico(cfOspite) : "";
            idCodice = idCodice.substring(0, Math.min(idCodice.length(), MAX_ID_CODICE));
            x.append("        <IdFiscaleIVA>\n");
            x.append("          <IdPaese>").append(esc(paeseXml(cessionario))).append("</IdPaese>\n");
            x.append("          <IdCodice>").append(esc(idCodice.isEmpty() ? ID_CODICE_ESTERO_ASSENTE : idCodice))
                    .append("</IdCodice>\n");
            x.append("        </IdFiscaleIVA>\n");
        }
        x.append("        <Anagrafica>\n");
        String nomeOspite = notBlank(booking.getGuestName()) ? booking.getGuestName().trim() : "Cliente";
        if (nomeOspite.contains(" ")) {
            String[] nc = splitNomeCognome(nomeOspite);
            x.append("          <Nome>").append(testo(adattamenti, "Nome ospite", nc[0], MAX_NOME)).append("</Nome>\n");
            x.append("          <Cognome>").append(testo(adattamenti, "Cognome ospite", nc[1], MAX_NOME)).append("</Cognome>\n");
        } else {
            x.append("          <Denominazione>")
                    .append(testo(adattamenti, "Nome ospite", nomeOspite, MAX_DENOMINAZIONE))
                    .append("</Denominazione>\n");
        }
        x.append("        </Anagrafica>\n");
        x.append("      </DatiAnagrafici>\n");
        // Sede obbligatoria. Italiano: comune dell'immobile con indirizzo/CAP generici (invariato).
        // Straniero: città dell'ospite se presente (un valore senza lettere conta come mancante),
        // altrimenti "N.D.": il comune dell'immobile non è la sua sede.
        String comuneOspite;
        if (ospiteItaliano) {
            comuneOspite = property != null && notBlank(property.getCity()) ? property.getCity() : COMUNE_ND;
        } else {
            String citta = CittaUtils.normalizza(booking.getGuestCitta());
            comuneOspite = citta != null ? citta : COMUNE_ND;
        }
        // Straniero: indirizzo dell'ospite se presente (non usato per l'italiano, invariato)
        String indirizzoOspite = !ospiteItaliano && notBlank(booking.getGuestAddress())
                ? booking.getGuestAddress().trim() : "Via generica 1";
        x.append("      <Sede>\n");
        x.append("        <Indirizzo>").append(testo(adattamenti, "Indirizzo ospite", indirizzoOspite, MAX_INDIRIZZO))
                .append("</Indirizzo>\n");
        x.append("        <CAP>").append(CAP_DEFAULT).append("</CAP>\n");
        x.append("        <Comune>").append(testo(adattamenti, "Comune ospite", comuneOspite, MAX_COMUNE))
                .append("</Comune>\n");
        if (ospiteItaliano) {
            // Provincia cercata con il nome originale del comune (non traslitterato)
            x.append("        <Provincia>").append(esc(provinciaDaComune(comuneOspite))).append("</Provincia>\n");
        }
        x.append("        <Nazione>").append(esc(ospiteItaliano ? "IT" : paeseXml(cessionario))).append("</Nazione>\n");
        x.append("      </Sede>\n");
        x.append("    </CessionarioCommittente>\n");
        x.append("  </FatturaElettronicaHeader>\n");

        // ── BODY ──
        x.append("  <FatturaElettronicaBody xmlns=\"\">\n");
        x.append("    <DatiGenerali>\n");
        x.append("      <DatiGeneraliDocumento>\n");
        x.append("        <TipoDocumento>").append(notaCredito ? "TD04" : "TD01").append("</TipoDocumento>\n");
        x.append("        <Divisa>EUR</Divisa>\n");
        x.append("        <Data>").append(doc.getIssueDate().format(DATA_SDI)).append("</Data>\n");
        x.append("        <Numero>").append(esc(doc.getDocumentNumber())).append("</Numero>\n");
        if (nz(doc.getBolloAmount()).compareTo(BigDecimal.ZERO) > 0) {
            x.append("        <DatiBollo>\n");
            x.append("          <BolloVirtuale>SI</BolloVirtuale>\n");
            x.append("          <ImportoBollo>").append(imp(doc.getBolloAmount())).append("</ImportoBollo>\n");
            x.append("        </DatiBollo>\n");
        }
        x.append("        <ImportoTotaleDocumento>").append(imp(totaleDocumento))
                .append("</ImportoTotaleDocumento>\n");
        if (forfettario) {
            // Dicitura del forfettario (Causale: max 200 caratteri), anche nel TD04
            x.append("        <Causale>")
                    .append(testo(adattamenti, "Causale", DocumentoFiscaleUtils.DICITURA_FORFETTARIO, MAX_CAUSALE))
                    .append("</Causale>\n");
        }
        x.append("      </DatiGeneraliDocumento>\n");
        if (notaCredito) {
            x.append("      <DatiFattureCollegate>\n");
            x.append("        <IdDocumento>").append(esc(fatturaCollegata.getDocumentNumber())).append("</IdDocumento>\n");
            x.append("        <Data>").append(fatturaCollegata.getIssueDate().format(DATA_SDI)).append("</Data>\n");
            x.append("      </DatiFattureCollegate>\n");
        }
        x.append("    </DatiGenerali>\n");

        x.append("    <DatiBeniServizi>\n");
        int n = 1;
        for (Linea l : linee) {
            x.append("      <DettaglioLinee>\n");
            x.append("        <NumeroLinea>").append(n).append("</NumeroLinea>\n");
            x.append("        <Descrizione>")
                    .append(testo(adattamenti, "Descrizione riga " + n, l.descrizione, MAX_DESCRIZIONE))
                    .append("</Descrizione>\n");
            n++;
            x.append("        <Quantita>1.00</Quantita>\n");
            x.append("        <PrezzoUnitario>").append(imp(l.imponibile)).append("</PrezzoUnitario>\n");
            x.append("        <PrezzoTotale>").append(imp(l.imponibile)).append("</PrezzoTotale>\n");
            if (l.fuoriCampo()) {
                // AliquotaIVA è obbligatoria in DettaglioLinee: 0.00 con Natura N1
                x.append("        <AliquotaIVA>0.00</AliquotaIVA>\n");
                x.append("        <Natura>").append(NATURA_ESCLUSA_ART15).append("</Natura>\n");
            } else {
                x.append("        <AliquotaIVA>").append(imp(aliquota)).append("</AliquotaIVA>\n");
                if (aliquota.compareTo(BigDecimal.ZERO) == 0) {
                    x.append("        <Natura>").append(esc(natura)).append("</Natura>\n");
                }
            }
            x.append("      </DettaglioLinee>\n");
        }
        x.append("      <DatiRiepilogo>\n");
        x.append("        <AliquotaIVA>").append(imp(aliquota)).append("</AliquotaIVA>\n");
        boolean conNatura = aliquota.compareTo(BigDecimal.ZERO) == 0;
        if (conNatura) {
            x.append("        <Natura>").append(esc(natura)).append("</Natura>\n");
        }
        x.append("        <ImponibileImporto>").append(imp(totImponibile)).append("</ImponibileImporto>\n");
        x.append("        <Imposta>").append(imp(totImposta)).append("</Imposta>\n");
        if (!conNatura) {
            // EsigibilitaIVA solo per le operazioni con imposta: nessuna per le Nature N*
            x.append("        <EsigibilitaIVA>I</EsigibilitaIVA>\n");
        }
        if (conNatura && forfettario) {
            // RiferimentoNormativo: max 100 caratteri, la dicitura ne ha 85
            x.append("        <RiferimentoNormativo>")
                    .append(testo(adattamenti, "RiferimentoNormativo", DocumentoFiscaleUtils.DICITURA_FORFETTARIO,
                            MAX_RIFERIMENTO_NORMATIVO))
                    .append("</RiferimentoNormativo>\n");
        }
        x.append("      </DatiRiepilogo>\n");
        if (totFuoriCampo.signum() > 0) {
            x.append("      <DatiRiepilogo>\n");
            x.append("        <AliquotaIVA>0.00</AliquotaIVA>\n");
            x.append("        <Natura>").append(NATURA_ESCLUSA_ART15).append("</Natura>\n");
            x.append("        <ImponibileImporto>").append(imp(totFuoriCampo)).append("</ImponibileImporto>\n");
            x.append("        <Imposta>0.00</Imposta>\n");
            x.append("      </DatiRiepilogo>\n");
        }
        x.append("    </DatiBeniServizi>\n");

        // DatiPagamento è facoltativo: omesso nella nota di credito (nessun incasso)
        if (!notaCredito) {
            x.append("    <DatiPagamento>\n");
            x.append("      <CondizioniPagamento>TP02</CondizioniPagamento>\n");
            x.append("      <DettaglioPagamento>\n");
            x.append("        <ModalitaPagamento>MP05</ModalitaPagamento>\n");
            x.append("        <ImportoPagamento>").append(imp(totaleDocumento)).append("</ImportoPagamento>\n");
            x.append("      </DettaglioPagamento>\n");
            x.append("    </DatiPagamento>\n");
        }
        x.append("  </FatturaElettronicaBody>\n");
        x.append("</FatturaElettronica>\n");
        return x.toString();
    }

    /** Riga di dettaglio con imponibile scorporato dal lordo. */
    /** fuoriCampo = voce esclusa art. 15 DPR 633/72 (rimborso bollo): AliquotaIVA 0, Natura N1. */
    private record Linea(String descrizione, BigDecimal imponibile, BigDecimal imposta, boolean fuoriCampo) {
        Linea(String descrizione, BigDecimal imponibile, BigDecimal imposta) {
            this(descrizione, imponibile, imposta, false);
        }
    }

    /** Natura delle operazioni escluse ex art. 15 DPR 633/72 (rimborso marca da bollo). */
    private static final String NATURA_ESCLUSA_ART15 = "N1";

    /**
     * Righe della fattura PM. Non esiste una tabella fiscal_document_line: le voci sono
     * ricavate dal booking con la stessa logica di DocumentGenerationService e del PDF —
     * i valori dei servizi sono LORDI e l'IVA va SCORPORATA.
     */
    private List<Linea> buildLinee(FiscalDocument doc, Booking booking, BigDecimal aliquota) {
        List<Linea> linee = new ArrayList<>();
        // Voci da booking_split_economico (stesse del dettaglio documento e del PDF); senza
        // righe split (booking pre-migrazione 018) si usano i campi flat del booking.
        // L'aliquota resta quella del documento: le righe split hanno sempre 22, anche in RF19.
        List<VociFatturaPmService.VoceFatturaPm> voci = vociFatturaPmService.vociDaSplit(booking.getId());
        if (!voci.isEmpty()) {
            voci.forEach(v -> {
                if (v.fuoriCampo()) {
                    // Fuori campo art. 15: importo senza IVA, nessuno scorporo
                    linee.add(new Linea(v.descrizione(), v.lordo().setScale(2, RoundingMode.HALF_UP),
                            BigDecimal.ZERO.setScale(2), true));
                } else {
                    aggiungiLinea(linee, v.descrizione(), v.lordo(), aliquota);
                }
            });
        } else {
            aggiungiLinea(linee, "Riaddebito commissione OTA", nz(booking.getOtaCommissionAmount()), aliquota);
            aggiungiLinea(linee, "Riaddebito pulizia finale", nz(booking.getCleaningAmount()), aliquota);
            aggiungiLinea(linee, "Provvigione gestione immobiliare", nz(booking.getPmFeeAmount()), aliquota);
        }
        if (linee.isEmpty()) {
            // Nessun importo dettagliabile: riga sintetica sull'imponibile del documento.
            BigDecimal imponibile = nz(doc.getImponibile()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal imposta = nz(doc.getVatAmount()).setScale(2, RoundingMode.HALF_UP);
            linee.add(new Linea("Servizi di gestione locazione turistica breve", imponibile, imposta));
        }
        return linee;
    }

    /**
     * Righe della nota di credito da fiscal_document_riga_ndc: importi positivi, imponibile
     * della riga (scorporato all'emissione) e imposta = lordo - imponibile.
     */
    private List<Linea> buildLineeNdc(FiscalDocument doc) {
        List<Linea> linee = new ArrayList<>();
        for (FiscalDocumentRigaNdc r : rigaNdcDAO.findByFiscalDocumentId(doc.getId())) {
            BigDecimal lordo = nz(r.getImportoStornato()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal imponibile = r.getImponibileStornato() != null
                    ? r.getImponibileStornato().setScale(2, RoundingMode.HALF_UP) : lordo;
            boolean fuoriCampo = r.getFkSplitEconomicoId() != null
                    && splitEconomicoDAO.findById(r.getFkSplitEconomicoId())
                            .map(sp -> Boolean.TRUE.equals(sp.getFuoriCampo())).orElse(false);
            linee.add(fuoriCampo
                    ? new Linea(r.getDescrizione(), lordo, BigDecimal.ZERO.setScale(2), true)
                    : new Linea(r.getDescrizione(), imponibile, lordo.subtract(imponibile)));
        }
        if (linee.isEmpty()) {
            throw new IllegalStateException("Nota di credito senza righe: id=" + doc.getId());
        }
        return linee;
    }

    private void aggiungiLinea(List<Linea> linee, String descrizione, BigDecimal lordo, BigDecimal aliquota) {
        if (lordo.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        BigDecimal imponibile;
        BigDecimal imposta;
        if (aliquota.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal divisore = BigDecimal.ONE.add(aliquota.divide(CENTO, 4, RoundingMode.HALF_UP));
            imponibile = lordo.divide(divisore, 2, RoundingMode.HALF_UP);
            imposta = lordo.subtract(imponibile).setScale(2, RoundingMode.HALF_UP);
        } else {
            imponibile = lordo.setScale(2, RoundingMode.HALF_UP);
            imposta = BigDecimal.ZERO.setScale(2);
        }
        linee.add(new Linea(descrizione, imponibile, imposta));
    }

    // ────────────────────────────── helper ──────────────────────────────

    /** Cessionario: italiano o estero, con il paese ISO (null = estero senza paese). */
    record Cessionario(boolean italiano, String paeseIso) {}

    /**
     * Classificazione unica del cessionario per l'XML e per il blocco dell'invio.
     * Con guest_paese_iso decide quello (IT = italiano). Senza, l'ospite è estero se la nazione
     * (guest_country) è estera secondo NazioneUtils oppure il CF è il fittizio EST...;
     * altrimenti è italiano: anche con guest_country vuoto, come prima.
     */
    Cessionario classificaCessionario(Booking booking) {
        String iso = notBlank(booking.getGuestPaeseIso()) ? booking.getGuestPaeseIso().trim().toUpperCase(Locale.ROOT) : null;
        if (iso != null) {
            return new Cessionario("IT".equals(iso), iso);
        }
        String cf = booking.getGuestTaxCode();
        boolean estero = NazioneUtils.isNazioneEstera(booking.getGuestCountry()) || (notBlank(cf) && cfEstero(cf));
        return new Cessionario(!estero, estero ? null : "IT");
    }

    /**
     * Motivo per cui lo SDI scarterebbe la fattura per i dati del cessionario, o null se inviabile.
     * Blocca l'invio (generaEInvia, quindi singolo, Riprova, massivo, auto-invio); per download
     * e ZIP è solo un avviso. Mostrato anche nella card SDI del dettaglio documento.
     */
    public String motivoBloccoInvio(Booking booking) {
        if (booking == null) {
            return null;
        }
        Cessionario c = classificaCessionario(booking);
        String rif = notBlank(booking.getExternalBookingId()) ? booking.getExternalBookingId() : "#" + booking.getId();
        String cf = notBlank(booking.getGuestTaxCode()) ? booking.getGuestTaxCode().trim() : null;
        if (c.italiano()) {
            if (cf == null) {
                return "Codice fiscale dell'ospite italiano mancante: indicarlo nella scheda ospite della prenotazione "
                        + rif + " prima dell'invio allo SDI";
            }
            if (cfEstero(cf)) {
                return "L'ospite italiano ha il codice fiscale fittizio per stranieri (" + cf + "): indicare il "
                        + "codice fiscale reale, o il paese estero, nella scheda ospite della prenotazione " + rif
                        + " prima dell'invio allo SDI";
            }
            return null;
        }
        if (c.paeseIso() == null) {
            Optional<Nazione> nazione = nazioneDAO.risolvi(booking.getGuestCountry());
            if (nazione.isPresent() && nazione.get().getIso2() == null) {
                return "Paese dell'ospite senza codice ISO (" + nazione.get().getNomeIt() + "): lo SDI richiede il "
                        + "codice ISO del paese, la fattura della prenotazione " + rif + " non può essere inviata";
            }
            return "Paese dell'ospite mancante: indicarlo nella scheda ospite della prenotazione " + rif
                    + " prima dell'invio allo SDI";
        }
        return null;
    }

    private static boolean cfEstero(String cf) {
        return cf.trim().toUpperCase(Locale.ROOT).startsWith(PREFISSO_CF_ESTERO);
    }

    /** IdPaese/Nazione del cessionario estero; XX solo nell'XML di download senza paese. */
    private static String paeseXml(Cessionario c) {
        return c.paeseIso() != null ? c.paeseIso() : "XX";
    }

    /**
     * Campo di testo dell'XML: reso conforme al tracciato (DocumentoFiscaleUtils.testoSdi, con
     * taglio a max caratteri), poi escape XML. Se il valore cambia l'adattamento è annotato.
     */
    private String testo(List<String> adattamenti, String campo, String valore, int max) {
        DocumentoFiscaleUtils.TestoSdi t = DocumentoFiscaleUtils.testoSdi(valore, max);
        if (t.modificato()) {
            String voce = campo + " '" + valore.trim() + "' → '" + t.testo() + "'";
            if (t.alfabetoNonLatino()) {
                voce += campo.startsWith("Nome") || campo.startsWith("Cognome") || campo.startsWith("Denominazione")
                        ? " (Nome in alfabeto non latino: inserire a mano la forma in caratteri latini)"
                        : " (testo in alfabeto non latino: inserire a mano la forma in caratteri latini)";
            }
            adattamenti.add(voce);
        }
        return esc(t.testo());
    }

    /** Identificativo per il nome file e IdTrasmittente: partita IVA, altrimenti codice fiscale. */
    /**
     * Identificativo del tenant usato nei nomi file SDI (IT{identificativo}_{progressivo}.xml),
     * stessa regola dell'invio; stringa vuota se il tenant non ha né P.IVA né codice fiscale.
     */
    public String identificativoFiscale(Integer tenantId) {
        return tenantDAO.findById(tenantId).map(this::identificativoFiscale).orElse("");
    }

    private String identificativoFiscale(Tenant tenant) {
        if (notBlank(tenant.getVatNumber())) {
            return soloAlfanumerico(tenant.getVatNumber());
        }
        return notBlank(tenant.getTaxCode()) ? soloAlfanumerico(tenant.getTaxCode()) : "";
    }

    private String provinciaDaComune(String comune) {
        if (!notBlank(comune)) {
            return PROVINCIA_DEFAULT;
        }
        return comuneItalianoDAO.findByNomeEsatto(comune.trim())
                .map(ComuneItaliano::getSiglaProvincia)
                .filter(this::notBlank)
                .orElse(PROVINCIA_DEFAULT);
    }

    /**
     * Sede del cedente dai campi dedicati cap/comune/provincia (migration 011).
     * Se non sono valorizzati (tenant creati prima della migration) si ripiega sul
     * parsing di legal_address, mantenendo la retrocompatibilità.
     */
    private Indirizzo sedeTenant(Tenant tenant) {
        boolean campiPresenti = notBlank(tenant.getCap()) && notBlank(tenant.getComune());
        if (!campiPresenti) {
            log.warn("SdiXmlService - sede legale non scomposta per tenantId={}: fallback sul parsing di legal_address",
                    tenant.getId());
            return parseIndirizzo(tenant.getLegalAddress());
        }
        Indirizzo out = new Indirizzo();
        // legal_address contiene solo via e civico: CAP, comune e provincia sono campi dedicati.
        out.indirizzo = notBlank(tenant.getLegalAddress()) ? tenant.getLegalAddress().trim() : "N.D.";
        out.cap = tenant.getCap().trim();
        out.comune = tenant.getComune().trim();
        out.provincia = notBlank(tenant.getProvincia())
                ? tenant.getProvincia().trim().toUpperCase(Locale.ITALY)
                : provinciaDaComune(out.comune);
        return out;
    }

    /** Fallback: il tenant ha solo legal_address come stringa unica, va scomposto. */
    private Indirizzo parseIndirizzo(String legalAddress) {
        Indirizzo out = new Indirizzo();
        out.indirizzo = "N.D.";
        out.cap = CAP_DEFAULT;
        out.comune = "N.D.";
        out.provincia = null;
        if (!notBlank(legalAddress)) {
            return out;
        }
        String[] parti = legalAddress.split(",", 2);
        out.indirizzo = parti[0].trim();
        if (parti.length < 2) {
            return out;
        }
        Matcher m = LOCALITA.matcher(parti[1].trim());
        if (m.matches()) {
            out.cap = m.group(1);
            out.comune = m.group(2).trim();
            out.provincia = m.group(3) != null
                    ? m.group(3).toUpperCase(Locale.ITALY)
                    : provinciaDaComune(out.comune);
        } else {
            out.comune = parti[1].trim();
            out.provincia = provinciaDaComune(out.comune);
        }
        return out;
    }

    private static class Indirizzo {
        String indirizzo;
        String cap;
        String comune;
        String provincia;
    }

    /** Split su primo spazio: prima parola = nome, resto = cognome. */
    private String[] splitNomeCognome(String nominativo) {
        String v = notBlank(nominativo) ? nominativo.trim() : "N.D.";
        int i = v.indexOf(' ');
        if (i <= 0) {
            return new String[]{v, v};
        }
        return new String[]{v.substring(0, i).trim(), v.substring(i + 1).trim()};
    }

    /** Importi SDI: punto come separatore decimale, 2 decimali. */
    private String imp(BigDecimal v) {
        return String.format(Locale.US, "%.2f", nz(v).setScale(2, RoundingMode.HALF_UP));
    }

    private String soloAlfanumerico(String v) {
        return v == null ? "" : v.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ITALY);
    }

    private String troncaErrore(String msg) {
        if (msg == null) return null;
        return msg.length() > 500 ? msg.substring(0, 500) : msg;
    }

    private boolean notBlank(String v) {
        return v != null && !v.isBlank();
    }

    private BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    private String esc(String v) {
        if (v == null) {
            return "";
        }
        return v.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
