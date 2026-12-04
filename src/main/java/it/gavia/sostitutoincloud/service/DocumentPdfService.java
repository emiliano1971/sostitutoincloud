package it.gavia.sostitutoincloud.service;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import it.gavia.sostitutoincloud.dao.BookingDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentRigaNdcDAO;
import it.gavia.sostitutoincloud.dao.OwnerProfileDAO;
import it.gavia.sostitutoincloud.dao.PropertyDAO;
import it.gavia.sostitutoincloud.dao.TenantDAO;
import it.gavia.sostitutoincloud.dao.TenantSettingsDAO;
import it.gavia.sostitutoincloud.dao.StatoDocumentoDAO;
import it.gavia.sostitutoincloud.dao.TipoDocumentoDAO;
import it.gavia.sostitutoincloud.model.Booking;
import it.gavia.sostitutoincloud.model.FiscalDocument;
import it.gavia.sostitutoincloud.model.FiscalDocumentRigaNdc;
import it.gavia.sostitutoincloud.model.OwnerProfile;
import it.gavia.sostitutoincloud.model.Property;
import it.gavia.sostitutoincloud.model.Tenant;
import it.gavia.sostitutoincloud.model.StatoDocumento;
import it.gavia.sostitutoincloud.model.TenantSettings;
import it.gavia.sostitutoincloud.model.TipoDocumento;
import it.gavia.sostitutoincloud.util.DocumentoFiscaleUtils;
import it.gavia.sostitutoincloud.util.PdfFont;
import it.gavia.sostitutoincloud.util.TenantAddressUtils;
import lombok.extern.log4j.Log4j2;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Generazione PDF dei documenti fiscali (fattura PM / nota di credito / ricevuta owner) da template HTML
 * con OpenHTMLToPDF. I template usano placeholder {NOME_CAMPO} sostituiti con String.replace()
 * — nessun motore di template.
 *
 * Gli importi replicano la stessa semantica di DocumentGenerationService e dei dialog frontend:
 * i valori dei servizi (OTA, pulizie, provvigione PM) sono LORDI e l'IVA va SCORPORATA.
 */
@Service
@Log4j2
public class DocumentPdfService {

    private static final String TEMPLATE_FATTURA = "fattura-pm.html";
    private static final String TEMPLATE_RICEVUTA = "ricevuta-owner.html";

    // Codici della lookup tipo_documento (lo schema usa 'fattura'/'ricevuta',
    // i termini di dominio sono fattura_pm/ricevuta_owner).
    private static final String CODICE_FATTURA = "fattura";
    private static final String CODICE_RICEVUTA = "ricevuta";
    private static final String CODICE_NOTA_CREDITO = "nota_credito";
    private static final String TIPO_FATTURA_PM = "fattura_pm";
    private static final String TIPO_RICEVUTA_OWNER = "ricevuta_owner";

    private static final DateTimeFormatter DATE_IT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final BigDecimal CENTO = new BigDecimal("100");

    // Percorso di archiviazione PDF: previsto dalla configurazione per un futuro salvataggio
    // su storage. generaPdf() restituisce i byte al chiamante e NON scrive su disco.
    @Value("${app.storage.pdf-path}")
    private String pdfStoragePath;

    @Value("${app.storage.templates-path:}")
    private String templatesPath;

    private final FiscalDocumentDAO fiscalDocumentDAO;
    private final BookingDAO bookingDAO;
    private final OwnerProfileDAO ownerProfileDAO;
    private final PropertyDAO propertyDAO;
    // Non previsti dalla specifica ma necessari: il tenant serve per l'intestazione
    // emittente ({TENANT_*}), il tipo documento per scegliere il template.
    private final TenantDAO tenantDAO;
    private final TipoDocumentoDAO tipoDocumentoDAO;
    private final VociFatturaPmService vociFatturaPmService;
    private final FiscalDocumentRigaNdcDAO rigaNdcDAO;
    // Nota bollo della ricevuta: serve sapere se la fattura della prenotazione è attiva (non annullata)
    private final StatoDocumentoDAO statoDocumentoDAO;
    // Regime PM (tenant_settings.regime_fiscale_pm): etichetta IVA e dicitura del forfettario
    private final TenantSettingsDAO tenantSettingsDAO;

    public DocumentPdfService(FiscalDocumentDAO fiscalDocumentDAO,
                              BookingDAO bookingDAO,
                              OwnerProfileDAO ownerProfileDAO,
                              PropertyDAO propertyDAO,
                              TenantDAO tenantDAO,
                              TipoDocumentoDAO tipoDocumentoDAO,
                              VociFatturaPmService vociFatturaPmService,
                              FiscalDocumentRigaNdcDAO rigaNdcDAO,
                              StatoDocumentoDAO statoDocumentoDAO,
                              TenantSettingsDAO tenantSettingsDAO) {
        this.statoDocumentoDAO = statoDocumentoDAO;
        this.tenantSettingsDAO = tenantSettingsDAO;
        this.vociFatturaPmService = vociFatturaPmService;
        this.rigaNdcDAO = rigaNdcDAO;
        this.fiscalDocumentDAO = fiscalDocumentDAO;
        this.bookingDAO = bookingDAO;
        this.ownerProfileDAO = ownerProfileDAO;
        this.propertyDAO = propertyDAO;
        this.tenantDAO = tenantDAO;
        this.tipoDocumentoDAO = tipoDocumentoDAO;
    }

    public byte[] generaPdf(Integer tenantId, Integer fiscalDocumentId) {
        // 1. Documento + verifica appartenenza al tenant
        FiscalDocument doc = fiscalDocumentDAO.findById(fiscalDocumentId)
                .filter(d -> tenantId.equals(d.getFkTenantId()))
                .orElseThrow(() -> new NoSuchElementException("Documento non trovato: id=" + fiscalDocumentId));

        Tenant tenant = tenantDAO.findById(tenantId)
                .orElseThrow(() -> new NoSuchElementException("Tenant non trovato: id=" + tenantId));

        Booking booking = doc.getFkBookingId() != null
                ? bookingDAO.findById(doc.getFkBookingId()).orElse(null)
                : null;
        if (booking == null) {
            throw new IllegalStateException("Documento senza prenotazione collegata: id=" + fiscalDocumentId);
        }
        Property property = propertyDAO.findById(booking.getFkPropertyId()).orElse(null);
        Integer ownerId = doc.getFkOwnerId() != null
                ? doc.getFkOwnerId()
                : (property != null ? property.getFkOwnerId() : null);
        OwnerProfile owner = ownerId != null ? ownerProfileDAO.findById(ownerId).orElse(null) : null;

        // 2. Tipo documento → template
        String codiceTipo = tipoDocumentoDAO.findById(doc.getFkTipoDocumentoId())
                .map(TipoDocumento::getCodice)
                .orElseThrow(() -> new IllegalStateException(
                        "Tipo documento non risolvibile per il documento id=" + fiscalDocumentId));
        String tipo;
        String templateFile;
        if (CODICE_RICEVUTA.equals(codiceTipo)) {
            tipo = TIPO_RICEVUTA_OWNER;
            templateFile = TEMPLATE_RICEVUTA;
        } else if (CODICE_FATTURA.equals(codiceTipo) || CODICE_NOTA_CREDITO.equals(codiceTipo)) {
            // La nota di credito riusa il layout della fattura PM
            tipo = codiceTipo.equals(CODICE_FATTURA) ? TIPO_FATTURA_PM : CODICE_NOTA_CREDITO;
            templateFile = TEMPLATE_FATTURA;
        } else {
            throw new IllegalStateException("Tipo documento non gestito per il PDF: " + codiceTipo);
        }

        // 3. Template: storage esterno con fallback classpath (stessa strategia di F24PdfService)
        String html;
        try {
            html = loadTemplate(templateFile);
        } catch (IOException e) {
            throw new IllegalStateException("Errore lettura template " + templateFile, e);
        }

        // 4. Sostituzione placeholder
        Map<String, String> campi = TIPO_RICEVUTA_OWNER.equals(tipo)
                ? campiRicevuta(doc, booking, property, owner, tenant)
                : CODICE_NOTA_CREDITO.equals(tipo)
                        ? campiNotaCredito(doc, booking, property, tenant)
                        : campiFattura(doc, booking, property, tenant);
        for (Map.Entry<String, String> e : campi.entrySet()) {
            html = html.replace("{" + e.getKey() + "}", e.getValue());
        }

        // 5. Render PDF: caratteri senza glifo nei font incorporati (es. cinese) → □
        html = PdfFont.perHtml(html, tipo + " id=" + fiscalDocumentId);
        byte[] pdf = renderPdf(html);

        log.info("DocumentPdfService.generaPdf() - docId={} tipo={} bytes={}",
                fiscalDocumentId, tipo, pdf.length);
        return pdf;
    }

    // ────────────────────────────── placeholder ──────────────────────────────

    private Map<String, String> campiFattura(FiscalDocument doc, Booking booking,
                                             Property property, Tenant tenant) {
        // L'aliquota memorizzata sul documento decide lo scorporo:
        // 0 (regime forfettario RF19) → imponibile = lordo, IVA = 0.
        BigDecimal aliquotaIva = nz(doc.getAliquotaIva());

        StringBuilder righe = new StringBuilder();
        // Voci da booking_split_economico (stesse del dettaglio documento e dell'XML SDI);
        // senza righe split (booking pre-migrazione 018) si usano i campi flat del booking.
        List<VociFatturaPmService.VoceFatturaPm> voci = vociFatturaPmService.vociDaSplit(booking.getId());
        if (!voci.isEmpty()) {
            voci.forEach(v -> righe.append(v.fuoriCampo()
                    ? rigaFuoriCampo(v.descrizione(), v.lordo())
                    : rigaFattura(v.descrizione(), v.lordo(), aliquotaIva)));
        } else {
            righe.append(rigaFattura("Riaddebito commissione OTA", nz(booking.getOtaCommissionAmount()), aliquotaIva));
            righe.append(rigaFattura("Riaddebito pulizia finale", nz(booking.getCleaningAmount()), aliquotaIva));
            righe.append(rigaFattura("Provvigione gestione immobiliare", nz(booking.getPmFeeAmount()), aliquotaIva));
        }

        Map<String, String> c = new LinkedHashMap<>();
        c.put("TENANT_LEGAL_NAME", esc(tenant.getLegalName()));
        c.put("TENANT_VAT_NUMBER", esc(tenant.getVatNumber()));
        c.put("TENANT_TAX_CODE", esc(tenant.getTaxCode()));
        c.put("TENANT_LEGAL_ADDRESS", esc(TenantAddressUtils.indirizzoCompleto(tenant)));
        c.put("TENANT_PEC", esc(tenant.getPec()));
        c.put("DOCUMENT_NUMBER", esc(doc.getDocumentNumber()));
        c.put("ISSUE_DATE", data(doc.getIssueDate()));
        c.put("RECIPIENT_NAME", esc(doc.getRecipientName()));
        c.put("RIGA_CF_DESTINATARIO", rigaCfDestinatario(doc.getRecipientTaxCode()));
        c.put("EXTERNAL_BOOKING_ID", esc(booking.getExternalBookingId()));
        c.put("PROPERTY_NAME", esc(property != null ? property.getDisplayName() : null));
        c.put("PROPERTY_ADDRESS", esc(property != null ? property.getAddress() : null));
        c.put("PROPERTY_CITY", esc(property != null ? property.getCity() : null));
        c.put("CHECKIN_DATE", data(booking.getCheckinDate()));
        c.put("CHECKOUT_DATE", data(booking.getCheckoutDate()));
        c.put("NIGHTS", booking.getNights() != null ? String.valueOf(booking.getNights()) : "—");
        c.put("GUESTS", booking.getGuests() != null ? String.valueOf(booking.getGuests()) : "—");
        // Regime forfettario RF19: "Non soggetta IVA" al posto di "IVA 0%" e dicitura sotto i totali
        boolean forfettario = DocumentoFiscaleUtils.isForfettario(tenantSettingsDAO.findByTenantId(tenant.getId())
                .map(TenantSettings::getRegimeFiscalePm).orElse(null));
        c.put("ETICHETTA_IVA", forfettario ? "Non soggetta IVA" : "IVA " + perc(aliquotaIva) + "%");
        c.put("NOTA_REGIME", forfettario
                ? "<div class=\"nota-regime\">" + esc(DocumentoFiscaleUtils.DICITURA_FORFETTARIO) + "</div>"
                : "");
        c.put("RIGHE_FATTURA", righe.toString());
        c.put("TOTAL_IMPONIBILE", importo(doc.getImponibile()));
        c.put("TOTAL_IVA", importo(doc.getVatAmount()));
        c.put("TOTAL_AMOUNT", importo(doc.getTotalAmount()));
        c.put("RIGA_FUORI_CAMPO", rigaTotaleFuoriCampo(doc));
        c.put("DOC_TITLE", "FATTURA");
        c.put("TOTAL_LABEL", "TOTALE FATTURA");
        c.put("RIFERIMENTO_DOCUMENTO", "");
        return c;
    }

    /**
     * Nota di credito: stesso layout della fattura, righe da fiscal_document_riga_ndc e
     * riferimento alla fattura stornata. Importi POSITIVI (come nell'XML TD04): nel DB la
     * NDC ha totali negativi, qui si mostra il valore assoluto con la dicitura "nota di credito".
     */
    private Map<String, String> campiNotaCredito(FiscalDocument doc, Booking booking,
                                                 Property property, Tenant tenant) {
        Map<String, String> c = campiFattura(doc, booking, property, tenant);
        StringBuilder righe = new StringBuilder();
        for (FiscalDocumentRigaNdc r : rigaNdcDAO.findByFiscalDocumentId(doc.getId())) {
            BigDecimal lordo = nz(r.getImportoStornato());
            BigDecimal imponibile = r.getImponibileStornato() != null ? r.getImponibileStornato() : lordo;
            righe.append("<tr>")
                    .append("<td>").append(esc(r.getDescrizione())).append("</td>")
                    .append("<td class=\"text-right\">").append(importo(imponibile)).append("</td>")
                    .append("<td class=\"text-right\">").append(importo(lordo.subtract(imponibile))).append("</td>")
                    .append("<td class=\"text-right\">").append(importo(lordo)).append("</td>")
                    .append("</tr>");
        }
        FiscalDocument fattura = doc.getFkDocumentoCollegatoId() != null
                ? fiscalDocumentDAO.findById(doc.getFkDocumentoCollegatoId()).orElse(null)
                : null;
        c.put("RIGHE_FATTURA", righe.toString());
        c.put("TOTAL_IMPONIBILE", importo(nz(doc.getImponibile()).abs()));
        c.put("TOTAL_IVA", importo(nz(doc.getVatAmount()).abs()));
        c.put("TOTAL_AMOUNT", importo(nz(doc.getTotalAmount()).abs()));
        c.put("RIGA_FUORI_CAMPO", rigaTotaleFuoriCampo(doc));
        c.put("DOC_TITLE", "NOTA DI CREDITO");
        c.put("TOTAL_LABEL", "TOTALE NOTA DI CREDITO");
        c.put("RIFERIMENTO_DOCUMENTO", fattura == null ? "" :
                "<div class=\"riferimento\">A storno della fattura <strong>" + esc(fattura.getDocumentNumber())
                        + "</strong> del " + data(fattura.getIssueDate()) + "</div>");
        return c;
    }

    /**
     * Ricevuta del proprietario all'ospite: emittente = proprietario (locatore),
     * destinatario = ospite (fiscal_document.recipient_*, CF con fallback sul booking).
     * Il totale è il solo canone: nessuna ritenuta, nessuna riga bollo (solo la nota se addebitato).
     * Il tenant compare solo come sostituto d'imposta nelle note.
     */
    private Map<String, String> campiRicevuta(FiscalDocument doc, Booking booking, Property property,
                                              OwnerProfile owner, Tenant tenant) {
        // Canone: colonna dedicata sul documento; fallback = totale meno bollo addebitato.
        BigDecimal canone = doc.getCanoneLocazione() != null
                ? doc.getCanoneLocazione()
                : nz(doc.getTotalAmount()).subtract(nz(doc.getBolloAmount()));
        BigDecimal bollo = nz(doc.getBolloAmount());

        StringBuilder righe = new StringBuilder();
        righe.append(rigaRicevuta(
                "Canone di locazione turistica breve"
                        + (booking.getCheckinDate() != null && booking.getCheckoutDate() != null
                        ? " — dal " + data(booking.getCheckinDate()) + " al " + data(booking.getCheckoutDate())
                        : "")
                        + (booking.getNights() != null
                        ? " — " + booking.getNights() + (booking.getNights() == 1 ? " notte" : " notti") : ""),
                canone));
        // Il bollo non ha mai una riga in ricevuta: compare solo nella nota (NOTA_BOLLO, sotto).
        boolean bolloAddebitato = vociFatturaPmService.vociDaSplit(booking.getId()).stream()
                .anyMatch(VociFatturaPmService.VoceFatturaPm::fuoriCampo);

        String recipientName = doc.getRecipientName() != null && !doc.getRecipientName().isBlank()
                ? doc.getRecipientName() : booking.getGuestName();
        String recipientTaxCode = doc.getRecipientTaxCode() != null && !doc.getRecipientTaxCode().isBlank()
                ? doc.getRecipientTaxCode() : booking.getGuestTaxCode();

        Map<String, String> c = new LinkedHashMap<>();
        // Emittente = proprietario
        c.put("OWNER_COGNOME_NOME", esc(cognomeNomeOwner(owner)));
        c.put("OWNER_COD_FISC", esc(owner != null ? owner.getTaxCode() : null));
        // Destinatario = ospite
        c.put("RECIPIENT_NAME", esc(recipientName));
        c.put("RIGA_CF_DESTINATARIO", rigaCfDestinatario(recipientTaxCode));
        // Sostituto d'imposta = tenant (PM)
        c.put("TENANT_NAME", esc(tenant.getLegalName()));
        c.put("TENANT_PIVA", esc(tenant.getVatNumber()));
        c.put("DOCUMENT_NUMBER", esc(doc.getDocumentNumber()));
        c.put("ISSUE_DATE", data(doc.getIssueDate()));
        c.put("PROPERTY_NAME", esc(property != null ? property.getDisplayName() : null));
        c.put("PROPERTY_CITY", esc(property != null ? property.getCity() : null));
        c.put("RIGHE_RICEVUTA", righe.toString());
        c.put("CANONE", importo(canone));
        // Nota bollo: addebitato al proprietario (voce fuori campo nello split) → anticipato e
        // fatturato dal PM; altrimenti, se c'è un bollo, assolto dal sostituto d'imposta.
        String notaBollo = "";
        if (bolloAddebitato) {
            // Fattura di gestione eliminata (ricevuta lasciata): "da addebitare" finché non è riemessa
            notaBollo = haFatturaAttiva(doc.getFkBookingId())
                    ? "<br/>Marca da bollo anticipata dal sostituto d'imposta e addebitata nella fattura di gestione."
                    : "<br/>Marca da bollo anticipata dal sostituto d'imposta, da addebitare nella fattura di gestione.";
        } else if (bollo.compareTo(BigDecimal.ZERO) > 0) {
            notaBollo = "<br/>Imposta di bollo di &#8364; " + importo(bollo) + " assolta dal sostituto d'imposta.";
        }
        c.put("NOTA_BOLLO", notaBollo);
        return c;
    }

    /**
     * Riga "C.F." del destinatario. Il CF fittizio EST… degli stranieri è un codice interno e non
     * compare su nessun documento: in quel caso la riga è omessa. CF assente → "C.F.: —" (invariato).
     */
    private String rigaCfDestinatario(String cf) {
        if (DocumentoFiscaleUtils.isCfFittizioEstero(cf)) {
            return "";
        }
        return "<div>C.F.: " + esc(cf) + "</div>";
    }

    /** Riga fattura: il valore passato è LORDO, l'IVA viene scorporata. */
    private String rigaFattura(String descrizione, BigDecimal lordo, BigDecimal aliquotaIva) {
        BigDecimal imponibile;
        BigDecimal iva;
        if (aliquotaIva.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal divisore = BigDecimal.ONE.add(aliquotaIva.divide(CENTO, 4, RoundingMode.HALF_UP));
            imponibile = lordo.divide(divisore, 2, RoundingMode.HALF_UP);
            iva = lordo.subtract(imponibile).setScale(2, RoundingMode.HALF_UP);
        } else {
            imponibile = lordo.setScale(2, RoundingMode.HALF_UP);
            iva = BigDecimal.ZERO.setScale(2);
        }
        return "<tr>"
                + "<td>" + esc(descrizione) + "</td>"
                + "<td class=\"text-right\">" + importo(imponibile) + "</td>"
                + "<td class=\"text-right\">" + importo(iva) + "</td>"
                + "<td class=\"text-right\">" + importo(lordo) + "</td>"
                + "</tr>";
    }

    /** Riga di fattura fuori campo IVA art. 15 (rimborso bollo): nessuna IVA, fuori imponibile. */
    private String rigaFuoriCampo(String descrizione, BigDecimal importo) {
        return "<tr>"
                + "<td>" + esc(descrizione) + "</td>"
                + "<td class=\"text-right\">&#8212;</td>"
                + "<td class=\"text-right\">Escl. art. 15</td>"
                + "<td class=\"text-right\">" + importo(importo) + "</td>"
                + "</tr>";
    }

    /**
     * Riga dei totali per le voci fuori campo art. 15: totale − imponibile − IVA (valori
     * assoluti, vale anche per la nota di credito). Vuota se non ci sono voci fuori campo.
     */
    private String rigaTotaleFuoriCampo(FiscalDocument doc) {
        BigDecimal fuoriCampo = nz(doc.getTotalAmount()).abs()
                .subtract(nz(doc.getImponibile()).abs())
                .subtract(nz(doc.getVatAmount()).abs())
                .setScale(2, RoundingMode.HALF_UP);
        if (fuoriCampo.signum() <= 0) {
            return "";
        }
        return "<tr><td>Fuori campo IVA art. 15</td><td class=\"text-right\">"
                + importo(fuoriCampo) + " &#8364;</td></tr>";
    }

    private String rigaRicevuta(String descrizione, BigDecimal importo) {
        return "<tr>"
                + "<td>" + esc(descrizione) + "</td>"
                + "<td class=\"text-right\">" + importo(importo) + "</td>"
                + "</tr>";
    }

    /** "Cognome Nome" del proprietario; per le società la ragione sociale. */
    private String cognomeNomeOwner(OwnerProfile owner) {
        if (owner == null) {
            return null;
        }
        if (owner.getLegalName() != null && !owner.getLegalName().isBlank()) {
            return owner.getLegalName();
        }
        String nome = ((owner.getLastName() != null ? owner.getLastName() : "") + " "
                + (owner.getFirstName() != null ? owner.getFirstName() : "")).trim();
        return nome.isEmpty() ? null : nome;
    }

    // ────────────────────────────── rendering ──────────────────────────────

    private byte[] renderPdf(String html) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            PdfRendererBuilder builder = new PdfRendererBuilder();
            PdfFont.registra(builder);
            builder.withHtmlContent(html, null);
            builder.toStream(baos);
            builder.run();
            return baos.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Errore generazione PDF: " + e.getMessage(), e);
        }
    }

    /**
     * Carica il template: prima da templatesPath (storage esterno, modificabile senza redeploy),
     * fallback sul classpath /templates/.
     */
    private String loadTemplate(String fileName) throws IOException {
        if (templatesPath != null && !templatesPath.isBlank()) {
            File esterno = new File(templatesPath, fileName);
            if (esterno.isFile()) {
                log.debug("DocumentPdfService.loadTemplate() - da storage esterno: {}", esterno.getAbsolutePath());
                return Files.readString(esterno.toPath(), StandardCharsets.UTF_8);
            }
        }
        try (InputStream is = getClass().getResourceAsStream("/templates/" + fileName)) {
            if (is == null) {
                throw new IOException("Template non trovato nel classpath: /templates/" + fileName);
            }
            log.debug("DocumentPdfService.loadTemplate() - da classpath: /templates/{}", fileName);
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    // ────────────────────────────── formattazione ──────────────────────────────

    /** Importo in formato italiano: 1.234,56 */
    private String importo(BigDecimal v) {
        BigDecimal x = nz(v).setScale(2, RoundingMode.HALF_UP);
        return String.format(Locale.ITALY, "%,.2f", x);
    }

    /** Aliquota senza decimali inutili: 22.00 → 22 ; 21.50 → 21,5 */
    private String perc(BigDecimal v) {
        BigDecimal x = nz(v).stripTrailingZeros();
        if (x.scale() < 0) {
            x = x.setScale(0);
        }
        return x.toPlainString().replace('.', ',');
    }

    private String data(LocalDate d) {
        return d != null ? d.format(DATE_IT) : "—";
    }

    private BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    /** Escape dei valori inseriti nell'HTML: il renderer richiede XHTML ben formato. */
    private String esc(String v) {
        if (v == null || v.isBlank()) {
            return "—";
        }
        return v.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    /** Fattura PM non annullata presente sulla prenotazione. */
    private boolean haFatturaAttiva(Integer bookingId) {
        if (bookingId == null) return false;
        Integer tipoFatturaId = tipoDocumentoDAO.findByCodice(CODICE_FATTURA).map(TipoDocumento::getId).orElse(null);
        Integer annullataId = statoDocumentoDAO.findByCodice("annullata").map(StatoDocumento::getId).orElse(null);
        return tipoFatturaId != null && fiscalDocumentDAO.findByBookingId(bookingId).stream()
                .anyMatch(d -> tipoFatturaId.equals(d.getFkTipoDocumentoId())
                        && !java.util.Objects.equals(annullataId, d.getFkStatoDocumentoId()));
    }
}
