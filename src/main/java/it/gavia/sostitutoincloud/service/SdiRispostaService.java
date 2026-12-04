package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.dao.AuditLogDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentDAO;
import it.gavia.sostitutoincloud.dao.StatoDocumentoDAO;
import it.gavia.sostitutoincloud.dto.sdi.SdiElaborazioneResultDTO;
import it.gavia.sostitutoincloud.dto.sdi.SdiEsitoDocumentoDTO;
import it.gavia.sostitutoincloud.dto.sdi.SdiNotificaDTO;
import it.gavia.sostitutoincloud.model.AuditLog;
import it.gavia.sostitutoincloud.model.FiscalDocument;
import it.gavia.sostitutoincloud.model.StatoDocumento;
import it.gavia.sostitutoincloud.util.SecurityUtils;
import lombok.extern.log4j.Log4j2;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Elaborazione delle risposte SDI depositate in incoming/ dal tunnel.
 *
 * Per ogni risposta: aggiorna lo stato del documento fiscale, archivia la ricevuta in
 * elaborati/{piva}/{anno}/{progressivo}/, rimuove la fattura da outgoing/ (solo se la copia
 * d'archivio esiste: il ciclo è chiuso) e cancella la risposta da incoming/.
 *
 * Esiti: RC → accepted; MC (mancata consegna) → accepted, la fattura è valida e consegnata
 * nel cassetto fiscale del destinatario; NS → rejected; MT → solo archiviato.
 * Le risposte non abbinabili (nome/XML non validi, progressivo sconosciuto, documento non più
 * 'sent_sdi', es. esito tardivo dopo un "Riprova") vanno in elaborati/non_abbinati/: restando
 * in incoming/ verrebbero rielaborate, e contate come errore, a ogni esecuzione.
 *
 * Due percorsi, con gli stessi pezzi (lettura {@link #leggiNotifica}, applicazione
 * {@link #applicaNotifica}): l'elaborazione globale di incoming/ ({@link #elaboraRisposte}) e
 * quella di un singolo documento ({@link #cercaNotifiche}, {@link #applica}, {@link #carica}).
 *
 * La firma digitale NON viene verificata: è già validata dal tunnel SDI a monte.
 */
@Service
@Log4j2
public class SdiRispostaService {

    /** Nome file risposta SDI: IT{PIVA}_{PROGRESSIVO}_{ESITO}_{N}.xml */
    private static final Pattern NOME_RISPOSTA =
            Pattern.compile("^IT([A-Za-z0-9]+)_([A-Za-z0-9]+)_(RC|NS|MC|MT)_([A-Za-z0-9]+)\\.xml$",
                    Pattern.CASE_INSENSITIVE);
    /** Nome file fattura nei dettagli dell'audit sdi.genera: "Generato XML SDI: IT{PIVA}_{PROG}.xml". */
    private static final Pattern NOME_FATTURA_AUDIT = Pattern.compile("IT[A-Za-z0-9]+_([A-Za-z0-9]+)\\.xml");

    private static final String ESITO_CONSEGNA = "RC";
    private static final String ESITO_SCARTO = "NS";
    private static final String ESITO_MANCATA_CONSEGNA = "MC";
    private static final String ESITO_METADATI = "MT";
    private static final String STATO_SENT_SDI = "sent_sdi";
    private static final String CARTELLA_NON_ABBINATI = "non_abbinati";
    static final String CARTELLA_INCOMING = "incoming";
    static final String CARTELLA_ELABORATI = "elaborati";
    private static final String MOTIVO_NOME_NON_CONFORME = "nome file non conforme a IT{PIVA}_{PROG}_{ESITO}_{N}.xml";
    /** Le notifiche reali sono di pochi KB: il limite multipart di Spring (1 MB) resta come rete. */
    static final int MAX_NOTIFICA_BYTES = 256 * 1024;
    /** Elemento radice atteso per ogni esito (controllo del file caricato a mano). */
    private static final Map<String, String> RADICE_PER_ESITO = Map.of(
            ESITO_CONSEGNA, "RicevutaConsegna",
            ESITO_SCARTO, "NotificaScarto",
            ESITO_MANCATA_CONSEGNA, "NotificaMancataConsegna",
            ESITO_METADATI, "FileMetadati");

    /** Notifica già presente (in incoming, non_abbinati o archivio): il caricamento non sovrascrive. */
    public static class NotificaGiaPresenteException extends IllegalStateException {
        public NotificaGiaPresenteException(String msg) {
            super(msg);
        }
    }

    /**
     * Notifica letta dal file, senza scritture. {@code motivoScarto} valorizzato = non leggibile
     * o non conforme (nome, XML, NomeFile): finisce in non_abbinati nell'elaborazione globale.
     */
    record NotificaSdi(Path file, String nome, String esito, String nomeFileFattura, String progressivo,
                       String pivaFattura, String identificativoSdi, String dataRicezione,
                       String dataConsegna, List<SdiNotificaDTO.Errore> errori, String motivoScarto) {
        boolean leggibile() {
            return motivoScarto == null;
        }
    }

    @Value("${app.storage.sdi-incoming-path}")
    private String sdiIncomingPath;

    @Value("${app.storage.sdi-outgoing-path}")
    private String sdiOutgoingPath;

    @Value("${app.storage.sdi-elaborati-path}")
    private String sdiElaboratiPath;

    private final FiscalDocumentDAO fiscalDocumentDAO;
    private final StatoDocumentoDAO statoDocumentoDAO;
    private final AuditService auditService;
    private final AuditLogDAO auditLogDAO;
    private final SdiXmlService sdiXmlService;

    public SdiRispostaService(FiscalDocumentDAO fiscalDocumentDAO, StatoDocumentoDAO statoDocumentoDAO,
                              AuditService auditService, AuditLogDAO auditLogDAO, SdiXmlService sdiXmlService) {
        this.fiscalDocumentDAO = fiscalDocumentDAO;
        this.statoDocumentoDAO = statoDocumentoDAO;
        this.auditService = auditService;
        this.auditLogDAO = auditLogDAO;
        this.sdiXmlService = sdiXmlService;
    }

    // ────────────────────────────── elaborazione globale ──────────────────────────────

    /**
     * @param tenantPiva identificativo fiscale del tenant (P.IVA o, in mancanza, codice
     *                   fiscale — lo stesso usato nel nome file da SdiXmlService): elabora
     *                   solo le risposte con prefisso IT{tenantPiva}_ e ignora in silenzio
     *                   quelle degli altri tenant. Con null elabora tutto (super_admin).
     */
    public SdiElaborazioneResultDTO elaboraRisposte(String tenantPiva) {
        return elaboraRisposte(tenantPiva, Esecutore.daContesto());
    }

    /**
     * Chi esegue un'elaborazione, per l'audit: il pulsante prende utente ed email dal
     * SecurityContext, il job firma come "system" senza utente (come la retention dell'import).
     * Il tenant dell'audit è sempre quello del documento.
     */
    public record Esecutore(Integer utenteId, String email) {
        public static final Esecutore SYSTEM = new Esecutore(null, "system");

        /** Utente corrente; senza contesto di sicurezza vale SYSTEM. */
        public static Esecutore daContesto() {
            try {
                return new Esecutore(SecurityUtils.getCurrentUtenteId(), SecurityUtils.getCurrentUserEmail());
            } catch (RuntimeException e) {
                return SYSTEM;
            }
        }
    }

    /**
     * Elaborazione delle risposte in incoming/ con il tenant esplicito (P.IVA o CF del nome
     * file) e l'esecutore esplicito: non legge il SecurityContext, quindi la usa anche il job.
     * Le cartelle mancanti o illeggibili non lanciano eccezioni: tornano con {@code errore} e il
     * log lo scrive il chiamante (il job lo scrive solo quando cambia).
     */
    public SdiElaborazioneResultDTO elaboraRisposte(String tenantPiva, Esecutore esecutore) {
        // Stessa normalizzazione applicata da SdiXmlService al nome file.
        String prefisso = tenantPiva != null && !tenantPiva.isBlank()
                ? "IT" + tenantPiva.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ITALY) + "_"
                : null;
        int elaborati = 0;
        int accettati = 0;
        int scartati = 0;
        int metadati = 0;
        int errori = 0;
        int nonAbbinati = 0;
        int delTenant = 0;
        List<String> dettagli = new ArrayList<>();

        Path incoming = Path.of(sdiIncomingPath);
        if (!Files.isDirectory(incoming)) {
            log.debug("SdiRispostaService.elaboraRisposte() - cartella incoming inesistente: {}", incoming);
            return bloccata("Cartella incoming non trovata: " + incoming, 0);
        }

        List<Path> files;
        try (Stream<Path> stream = Files.list(incoming)) {
            files = stream
                    .filter(p -> p.toString().toLowerCase(Locale.ITALY).endsWith(".xml"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        } catch (Exception e) {
            log.debug("SdiRispostaService.elaboraRisposte() - errore lettura incoming", e);
            return bloccata("Errore lettura cartella incoming: " + e.getMessage(), 1);
        }

        for (Path file : files) {
            String nomeRisposta = file.getFileName().toString();

            // Risposte di altri tenant: ignorate senza contarle né segnalarle.
            if (prefisso != null && !nomeRisposta.toUpperCase(Locale.ITALY).startsWith(prefisso)) {
                log.debug("SdiRispostaService - risposta di altro tenant, ignorata: {}", nomeRisposta);
                continue;
            }
            delTenant++;

            NotificaSdi n = leggiNotifica(file);
            if (!n.leggibile()) {
                dettagli.add(nomeRisposta + ": " + n.motivoScarto()
                        + (MOTIVO_NOME_NON_CONFORME.equals(n.motivoScarto()) ? ", spostato in " + CARTELLA_NON_ABBINATI : ""));
                spostaInNonAbbinati(file, n.motivoScarto());
                errori++;
                nonAbbinati++;
                continue;
            }

            try {
                Optional<FiscalDocument> opt = n.progressivo() != null
                        ? fiscalDocumentDAO.findBySdiProgressivo(n.progressivo())
                        : Optional.empty();
                if (opt.isEmpty()) {
                    String motivo = "nessun documento con progressivo " + n.progressivo();
                    dettagli.add(nomeRisposta + ": " + motivo);
                    spostaInNonAbbinati(file, motivo);
                    errori++;
                    nonAbbinati++;
                    continue;
                }
                FiscalDocument fd = opt.get();

                // Gli esiti che cambiano stato valgono solo per un documento in attesa di risposta
                // ('sent_sdi'): altrimenti è un esito tardivo o duplicato. MT si archivia sempre.
                String statoAttuale = statoCodice(fd);
                if (!ESITO_METADATI.equals(n.esito()) && !STATO_SENT_SDI.equals(statoAttuale)) {
                    log.warn("SdiRispostaService - esito ignorato per documento {} in stato {}: "
                            + "progressivo precedente a un Riprova", fd.getDocumentNumber(), statoAttuale);
                    dettagli.add(nomeRisposta + ": esito ignorato, documento " + fd.getDocumentNumber()
                            + " in stato " + statoAttuale);
                    spostaInNonAbbinati(file, "documento " + fd.getDocumentNumber() + " in stato " + statoAttuale);
                    errori++;
                    nonAbbinati++;
                    continue;
                }

                String msgScarto = applicaNotifica(n, fd, esecutore);
                switch (n.esito()) {
                    case ESITO_CONSEGNA, ESITO_MANCATA_CONSEGNA -> accettati++;
                    case ESITO_SCARTO -> {
                        scartati++;
                        dettagli.add(fd.getDocumentNumber() + " scartata: " + msgScarto);
                    }
                    case ESITO_METADATI -> metadati++;
                    default -> { /* il regex ammette solo i quattro esiti */ }
                }
                elaborati++;
            } catch (Exception e) {
                log.error("SdiRispostaService - errore elaborazione {}", nomeRisposta, e);
                dettagli.add(nomeRisposta + ": errore elaborazione — " + e.getMessage());
                errori++;
            }
        }

        // INFO solo se c'era qualcosa del tenant: il job chiama ogni pochi minuti, spesso a vuoto
        if (delTenant > 0) {
            log.info("SdiRispostaService.elaboraRisposte() - prefisso={} elaborati={} accettati={} scartati={} "
                    + "nonAbbinati={} errori={} esecutore={}", prefisso, elaborati, accettati, scartati, nonAbbinati,
                    errori, esecutore.email());
        } else {
            log.debug("SdiRispostaService.elaboraRisposte() - prefisso={} nessuna risposta", prefisso);
        }
        return build(elaborati, accettati, scartati, metadati, errori, nonAbbinati, dettagli);
    }

    // ────────────────────────────── pezzi comuni ──────────────────────────────

    /**
     * Legge una notifica senza scritture: esito dal nome del file, progressivo e P.IVA dal
     * NomeFile della fattura contenuto nell'XML (il riferimento autorevole), identificativo,
     * date ed errori. Non lancia eccezioni: un file non conforme ha {@code motivoScarto}.
     */
    NotificaSdi leggiNotifica(Path file) {
        String nome = file.getFileName().toString();
        Matcher m = NOME_RISPOSTA.matcher(nome);
        if (!m.matches()) {
            return scartata(file, nome, null, MOTIVO_NOME_NON_CONFORME);
        }
        String esito = m.group(3).toUpperCase(Locale.ITALY);
        Document doc;
        try {
            doc = parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return scartata(file, nome, esito, "XML illeggibile: " + e.getMessage());
        }
        return leggiDocumento(file, nome, esito, doc);
    }

    private NotificaSdi leggiDocumento(Path file, String nome, String esito, Document doc) {
        String nomeFileFattura = testo(doc, "NomeFile");
        if (nomeFileFattura == null || !nomeFileFattura.contains("_")) {
            return scartata(file, nome, esito, "elemento NomeFile assente o non valido");
        }
        String base = nomeFileFattura.replace(".xml", "").replace(".XML", "");
        String[] parti = base.split("_");
        String progFattura = parti.length > 1 ? parti[1] : null;
        String pivaFattura = parti[0].length() > 2 ? parti[0].substring(2) : parti[0];
        return new NotificaSdi(file, nome, esito, nomeFileFattura, progFattura, pivaFattura,
                testo(doc, "IdentificativoSdI"), testo(doc, "DataOraRicezione"), testo(doc, "DataOraConsegna"),
                ESITO_SCARTO.equals(esito) ? listaErrori(doc) : List.of(), null);
    }

    private static NotificaSdi scartata(Path file, String nome, String esito, String motivo) {
        return new NotificaSdi(file, nome, esito, null, null, null, null, null, null, List.of(), motivo);
    }

    /**
     * Applica una notifica già abbinata al documento: stato (RC/MC → accepted, NS → rejected,
     * MT nessuno), IdentificativoSdI, archiviazione e audit sdi.risposta.{esito}. Il chiamante
     * ha già verificato lo stato 'sent_sdi' per gli esiti che lo cambiano.
     *
     * @return per NS il testo degli errori salvato su sdi_error_msg, altrimenti null
     */
    private String applicaNotifica(NotificaSdi n, FiscalDocument fd, Esecutore esecutore) throws IOException {
        String msgScarto = null;
        switch (n.esito()) {
            case ESITO_CONSEGNA -> {
                fiscalDocumentDAO.updateSdiAccepted(fd.getId(), ESITO_CONSEGNA, n.dataConsegna());
                log.info("SdiRispostaService - RC: documento {} accettato (consegna {})",
                        fd.getDocumentNumber(), n.dataConsegna());
            }
            case ESITO_SCARTO -> {
                msgScarto = testoErrori(n.errori());
                fiscalDocumentDAO.updateSdiRejected(fd.getId(), tronca(msgScarto));
                log.warn("SdiRispostaService - NS: documento {} scartato: {}", fd.getDocumentNumber(), msgScarto);
            }
            case ESITO_MANCATA_CONSEGNA -> {
                // La fattura è emessa e valida: lo SDI l'ha messa nel cassetto fiscale del
                // destinatario (esito tipico per i privati, CodiceDestinatario 0000000).
                // Non è un errore: un nuovo invio creerebbe una seconda fattura.
                fiscalDocumentDAO.updateSdiAccepted(fd.getId(), ESITO_MANCATA_CONSEGNA, null);
                log.info("SdiRispostaService - MC per {}: fattura consegnata nel cassetto fiscale "
                        + "del destinatario", fd.getDocumentNumber());
            }
            case ESITO_METADATI -> log.info("SdiRispostaService - MT ricevuto per {}", fd.getDocumentNumber());
            default -> { /* il regex ammette solo i quattro esiti */ }
        }

        // IdentificativoSdI: figlio diretto della radice in RC, NS, MC e anche nei metadati
        // MT (stesso valore del file trasmesso). Lo si salva a ogni esito abbinato.
        String sdiId = n.identificativoSdi();
        if (sdiId != null && !sdiId.isBlank()) {
            String id = sdiId.length() > 50 ? sdiId.substring(0, 50) : sdiId;   // VARCHAR(50)
            fiscalDocumentDAO.updateSdiIdentifier(fd.getId(), id);
            log.info("SdiRispostaService - IdentificativoSdI={} salvato per documento {}", id, fd.getDocumentNumber());
        }

        // L'anno viene dalla data di emissione del documento, la stessa usata da
        // SdiXmlService per l'archivio: risposta e fattura finiscono nella stessa cartella.
        String anno = fd.getIssueDate() != null ? String.valueOf(fd.getIssueDate().getYear()) : null;
        archivia(n.file(), n.nomeFileFattura(), n.pivaFattura(), anno, n.progressivo(), n.esito(), fd.getSdiFilePath());

        // Audit esplicito: tenant del documento (anche per la verifica globale del super_admin,
        // che non ha tenant nel contesto) ed esecutore passato dal chiamante ("system" nel job)
        auditService.log("sdi.risposta." + n.esito().toLowerCase(Locale.ITALY), "FiscalDocument", fd.getId(),
                "Ricevuto esito SDI " + n.esito() + " per progressivo " + n.progressivo(),
                fd.getFkTenantId(), esecutore.utenteId(), null, esecutore.email());
        return msgScarto;
    }

    // ────────────────────────────── singolo documento ──────────────────────────────

    /**
     * Notifiche SDI del documento per il progressivo attuale e per quelli storici (audit
     * sdi.genera), in incoming/, elaborati/non_abbinati/ ed elaborati/{piva}/. Sola lettura.
     */
    public SdiEsitoDocumentoDTO cercaNotifiche(Integer tenantId, Integer documentId) {
        FiscalDocument fd = documento(tenantId, documentId);
        String piva = pivaTenant(tenantId);
        String attuale = vuotoANull(fd.getSdiProgressivo());
        List<String> storici = progressiviStorici(tenantId, fd);
        String stato = statoCodice(fd);

        List<SdiNotificaDTO> notifiche = new ArrayList<>();
        Set<String> progressivi = new LinkedHashSet<>();
        if (attuale != null) progressivi.add(attuale);
        progressivi.addAll(storici);
        for (String prog : progressivi) {
            for (Map.Entry<String, List<Path>> cartella : cartelleNotifiche(piva, prog).entrySet()) {
                for (Path file : cartella.getValue()) {
                    notifiche.add(valuta(leggiNotifica(file), cartella.getKey(), fd, stato, piva, storici));
                }
            }
        }
        log.info("SdiRispostaService.cercaNotifiche() - docId={} progressivi={} notifiche={}",
                documentId, progressivi, notifiche.size());
        return SdiEsitoDocumentoDTO.builder()
                .documentId(fd.getId())
                .documentNumber(fd.getDocumentNumber())
                .statoDocumento(stato)
                .progressivoAttuale(attuale)
                .progressiviStorici(storici)
                .notifiche(notifiche)
                .build();
    }

    /**
     * Applica una notifica a un solo documento, con lo stesso effetto dell'elaborazione globale
     * (stato, identificativo, archiviazione, audit). Solo per una notifica in incoming/ o in
     * non_abbinati/, del progressivo attuale e con documento 'sent_sdi' (tranne MT).
     * Le scritture a DB precedono l'archiviazione: se lo spostamento del file fallisce la
     * transazione viene annullata. Non dipende da sdi_abilitato (migration 046): applicare una
     * risposta non trasmette nulla.
     *
     * @throws NoSuchElementException   documento inesistente o di altro tenant
     * @throws IllegalArgumentException nome notifica non conforme
     * @throws IllegalStateException    notifica assente o non applicabile
     */
    @Transactional
    public String applica(Integer tenantId, Integer documentId, String nomeFile) {
        FiscalDocument fd = documento(tenantId, documentId);
        if (nomeFile == null || !NOME_RISPOSTA.matcher(nomeFile).matches()) {
            // Il regex non ammette separatori: niente percorsi fuori dalle cartelle SDI
            throw new IllegalArgumentException("Nome della notifica non valido: " + nomeFile);
        }
        Path inIncoming = Path.of(sdiIncomingPath, nomeFile);
        Path inNonAbbinati = Path.of(sdiElaboratiPath, CARTELLA_NON_ABBINATI, nomeFile);
        Path file;
        String cartella;
        if (Files.isRegularFile(inIncoming)) {
            file = inIncoming;
            cartella = CARTELLA_INCOMING;
        } else if (Files.isRegularFile(inNonAbbinati)) {
            file = inNonAbbinati;
            cartella = CARTELLA_NON_ABBINATI;
        } else {
            throw new IllegalStateException("Notifica " + nomeFile + " non trovata in incoming né in non_abbinati");
        }

        String piva = pivaTenant(tenantId);
        NotificaSdi n = leggiNotifica(file);
        SdiNotificaDTO v = valuta(n, cartella, fd, statoCodice(fd), piva, progressiviStorici(tenantId, fd));
        if (!v.isApplicabile()) {
            throw new IllegalStateException(v.getMotivo() + (v.getAvviso() != null ? ". " + v.getAvviso() : ""));
        }
        try {
            applicaNotifica(n, fd, Esecutore.daContesto());
        } catch (IOException e) {
            throw new IllegalStateException("Archiviazione della notifica " + nomeFile + " non riuscita: " + e.getMessage(), e);
        }
        log.info("SdiRispostaService.applica() - docId={} notifica={} da {}", documentId, nomeFile, cartella);
        return switch (n.esito()) {
            case ESITO_CONSEGNA -> "Esito RC applicato: documento accettato";
            case ESITO_MANCATA_CONSEGNA -> "Esito MC applicato: documento accettato (fattura nel cassetto fiscale del destinatario)";
            case ESITO_SCARTO -> "Esito NS applicato: documento rifiutato";
            default -> "Metadati MT archiviati";
        };
    }

    /**
     * Carica a mano una notifica del documento e la salva in incoming/: si applica poi con
     * {@link #applica}. Controlli: dimensione, nome IT{piva}_{progressivo attuale}_{esito}_{n}.xml,
     * XML sicuro (niente DOCTYPE/XXE), radice coerente con l'esito, NomeFile della fattura del
     * documento, nessuna sovrascrittura. Non dipende da sdi_abilitato (migration 046): caricare
     * una risposta non trasmette nulla.
     *
     * @throws NotificaGiaPresenteException una notifica con lo stesso nome esiste già (409)
     */
    public SdiNotificaDTO carica(Integer tenantId, Integer documentId, MultipartFile upload) {
        FiscalDocument fd = documento(tenantId, documentId);
        String attuale = vuotoANull(fd.getSdiProgressivo());
        if (attuale == null) {
            throw new IllegalStateException("Il documento " + fd.getDocumentNumber() + " non ha un progressivo SDI");
        }
        if (upload == null || upload.isEmpty()) {
            throw new IllegalArgumentException("File della notifica vuoto");
        }
        if (upload.getSize() > MAX_NOTIFICA_BYTES) {
            throw new IllegalArgumentException("File troppo grande: massimo " + (MAX_NOTIFICA_BYTES / 1024) + " KB");
        }
        String piva = pivaTenant(tenantId);
        String nome = upload.getOriginalFilename() != null
                ? Path.of(upload.getOriginalFilename()).getFileName().toString() : "";
        Matcher m = NOME_RISPOSTA.matcher(nome);
        if (!m.matches()) {
            throw new IllegalArgumentException("Nome file non conforme a IT{PIVA}_{PROGRESSIVO}_{ESITO}_{N}.xml: " + nome);
        }
        if (!m.group(1).equalsIgnoreCase(piva)) {
            throw new IllegalArgumentException("La notifica " + nome + " non è del tenant (P.IVA " + m.group(1) + ")");
        }
        String progNome = m.group(2);
        if (!progNome.equals(attuale)) {
            boolean storico = progressiviStorici(tenantId, fd).contains(progNome);
            throw new IllegalArgumentException(storico
                    ? "La notifica è del progressivo precedente " + progNome + ": il documento è stato ritrasmesso con "
                            + attuale + " e l'esito non vale per l'invio attuale"
                    : "Il progressivo della notifica (" + progNome + ") non corrisponde a quello del documento (" + attuale + ")");
        }
        String esito = m.group(3).toUpperCase(Locale.ITALY);

        byte[] contenuto;
        Document doc;
        try {
            contenuto = upload.getBytes();
            doc = parse(new String(contenuto, StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalArgumentException("XML della notifica non valido: " + e.getMessage(), e);
        }
        String radice = RADICE_PER_ESITO.get(esito);
        if (!matchNome(doc.getDocumentElement(), radice)) {
            throw new IllegalArgumentException("Il file non è una notifica " + esito + ": elemento radice "
                    + doc.getDocumentElement().getNodeName() + " invece di " + radice);
        }
        Path destinazione = Path.of(sdiIncomingPath, nome);
        NotificaSdi n = leggiDocumento(destinazione, nome, esito, doc);
        String fatturaAttesa = "IT" + piva + "_" + attuale + ".xml";
        if (!n.leggibile() || !fatturaAttesa.equalsIgnoreCase(n.nomeFileFattura())) {
            throw new IllegalArgumentException("La notifica non riguarda la fattura " + fatturaAttesa
                    + (n.leggibile() ? " (NomeFile: " + n.nomeFileFattura() + ")" : ": " + n.motivoScarto()));
        }

        boolean presente = Files.exists(destinazione)
                || Files.exists(Path.of(sdiElaboratiPath, CARTELLA_NON_ABBINATI, nome))
                || cartelleNotifiche(piva, attuale).values().stream().flatMap(List::stream)
                        .anyMatch(p -> p.getFileName().toString().equalsIgnoreCase(nome));
        if (presente) {
            throw new NotificaGiaPresenteException("La notifica " + nome + " è già presente");
        }
        try {
            Files.createDirectories(destinazione.getParent());
            Files.write(destinazione, contenuto, StandardOpenOption.CREATE_NEW);
        } catch (java.nio.file.FileAlreadyExistsException e) {
            throw new NotificaGiaPresenteException("La notifica " + nome + " è già presente");
        } catch (IOException e) {
            throw new IllegalStateException("Salvataggio della notifica non riuscito: " + e.getMessage(), e);
        }
        auditService.log("sdi.risposta.caricata", "FiscalDocument", fd.getId(),
                "Caricata manualmente la notifica SDI " + nome + " in incoming");
        log.info("SdiRispostaService.carica() - docId={} notifica={} salvata in incoming", documentId, nome);
        return valuta(n, CARTELLA_INCOMING, fd, statoCodice(fd), piva, progressiviStorici(tenantId, fd));
    }

    /**
     * Valutazione di una notifica per il documento: dati da mostrare e se "Applica esito" la può
     * usare. Una notifica di un progressivo precedente (prima di un "Riprova") non si applica:
     * per RC/MC si avvisa del possibile doppio invio.
     */
    private SdiNotificaDTO valuta(NotificaSdi n, String cartella, FiscalDocument fd, String stato,
                                  String piva, List<String> storici) {
        Matcher m = NOME_RISPOSTA.matcher(n.nome());
        String progNome = m.matches() ? m.group(2) : null;
        String attuale = vuotoANull(fd.getSdiProgressivo());
        SdiNotificaDTO.SdiNotificaDTOBuilder b = SdiNotificaDTO.builder()
                .nomeFile(n.nome())
                .cartella(cartella)
                .tipo(n.esito())
                .progressivo(progNome)
                .progressivoAttuale(progNome != null && progNome.equals(attuale))
                .dataRicezione(n.dataRicezione())
                .dataConsegna(n.dataConsegna())
                .identificativoSdi(n.identificativoSdi())
                .errori(n.errori());
        if (!n.leggibile()) {
            return b.erroreLettura(n.motivoScarto()).applicabile(false).motivo("Notifica non leggibile: " + n.motivoScarto()).build();
        }
        if (n.pivaFattura() == null || !n.pivaFattura().equalsIgnoreCase(piva)) {
            return b.applicabile(false).motivo("La notifica riguarda la P.IVA " + n.pivaFattura() + ", non quella del tenant").build();
        }
        if (attuale == null || !attuale.equals(n.progressivo())) {
            if (storici.contains(n.progressivo())) {
                b.motivo("Notifica del progressivo precedente " + n.progressivo() + ": il documento è stato ritrasmesso con "
                        + attuale + " e l'esito non vale per l'invio attuale");
                if (ESITO_CONSEGNA.equals(n.esito()) || ESITO_MANCATA_CONSEGNA.equals(n.esito())) {
                    b.avviso("La trasmissione precedente (" + n.progressivo() + ") risulta consegnata: possibile doppio "
                            + "invio, verificare sul portale AdE");
                }
                return b.applicabile(false).build();
            }
            return b.applicabile(false).motivo("Il NomeFile della notifica (" + n.nomeFileFattura()
                    + ") non corrisponde al progressivo del documento (" + attuale + ")").build();
        }
        if (CARTELLA_ELABORATI.equals(cartella)) {
            return b.applicabile(false).motivo("Notifica già elaborata e archiviata").build();
        }
        if (!ESITO_METADATI.equals(n.esito()) && !STATO_SENT_SDI.equals(stato)) {
            return b.applicabile(false).motivo("Documento in stato " + stato
                    + ": l'esito si applica solo a un documento in attesa di risposta (sent_sdi)").build();
        }
        return b.applicabile(true).build();
    }

    // ────────────────────────────── riepilogo (dashboard) ──────────────────────────────

    /** Esiti non abbinati del tenant: quanti sono e data del più recente (null se nessuno). */
    public record NonAbbinati(int numero, java.time.LocalDateTime ultimo) {
        static final NonAbbinati NESSUNO = new NonAbbinati(0, null);
    }

    /**
     * Notifiche del tenant ferme in elaborati/non_abbinati/. La cartella è unica per tutti i
     * tenant: si contano solo i file con prefisso IT{piva}_ (stessa regola di
     * {@link #elaboraRisposte}); quelli con nome non conforme non sono attribuibili e restano
     * fuori. Sola lettura, una sola scansione della cartella; non lancia eccezioni.
     */
    public NonAbbinati nonAbbinatiDelTenant(Integer tenantId) {
        String piva = sdiXmlService.identificativoFiscale(tenantId);
        if (piva == null || piva.isBlank()) return NonAbbinati.NESSUNO;
        String prefisso = "IT" + piva.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ITALY) + "_";
        Path dir = Path.of(sdiElaboratiPath, CARTELLA_NON_ABBINATI);
        if (!Files.isDirectory(dir)) return NonAbbinati.NESSUNO;
        try (Stream<Path> s = Files.list(dir)) {
            List<Path> files = s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toUpperCase(Locale.ITALY).startsWith(prefisso))
                    .toList();
            java.time.LocalDateTime ultimo = null;
            for (Path p : files) {
                java.time.LocalDateTime t = java.time.LocalDateTime.ofInstant(
                        Files.getLastModifiedTime(p).toInstant(), java.time.ZoneId.systemDefault());
                if (ultimo == null || t.isAfter(ultimo)) ultimo = t;
            }
            return new NonAbbinati(files.size(), ultimo);
        } catch (IOException e) {
            log.warn("SdiRispostaService.nonAbbinatiDelTenant() - lettura {} non riuscita: {}", dir, e.getMessage());
            return NonAbbinati.NESSUNO;
        }
    }

    private FiscalDocument documento(Integer tenantId, Integer documentId) {
        return fiscalDocumentDAO.findById(documentId)
                .filter(d -> tenantId != null && tenantId.equals(d.getFkTenantId()))
                .orElseThrow(() -> new NoSuchElementException("Documento non trovato: id=" + documentId));
    }

    private String pivaTenant(Integer tenantId) {
        String piva = sdiXmlService.identificativoFiscale(tenantId);
        if (piva == null || piva.isBlank()) {
            throw new IllegalStateException("P.IVA o codice fiscale del tenant mancanti: servono per riconoscere le notifiche SDI");
        }
        return piva;
    }

    private String statoCodice(FiscalDocument fd) {
        return statoDocumentoDAO.findById(fd.getFkStatoDocumentoId()).map(StatoDocumento::getCodice).orElse(null);
    }

    /** Progressivi degli invii precedenti dall'audit sdi.genera, escluso quello attuale. */
    private List<String> progressiviStorici(Integer tenantId, FiscalDocument fd) {
        Set<String> out = new LinkedHashSet<>();
        for (AuditLog a : auditLogDAO.findByEntityAndAction(tenantId, "FiscalDocument", fd.getId(), "sdi.genera")) {
            Matcher m = a.getDetails() != null ? NOME_FATTURA_AUDIT.matcher(a.getDetails()) : null;
            if (m != null && m.find()) out.add(m.group(1));
        }
        if (fd.getSdiProgressivo() != null) out.remove(fd.getSdiProgressivo());
        return List.copyOf(out);
    }

    /**
     * Notifiche IT{piva}_{prog}_*.xml per cartella: incoming/, elaborati/non_abbinati/ e
     * l'archivio elaborati/{piva}/{anno}/{prog}/ (o elaborati/{piva}/{prog}/ senza anno).
     */
    private Map<String, List<Path>> cartelleNotifiche(String piva, String prog) {
        Map<String, List<Path>> out = new java.util.LinkedHashMap<>();
        out.put(CARTELLA_INCOMING, notificheIn(Path.of(sdiIncomingPath), piva, prog));
        out.put(CARTELLA_NON_ABBINATI, notificheIn(Path.of(sdiElaboratiPath, CARTELLA_NON_ABBINATI), piva, prog));
        List<Path> archivio = new ArrayList<>();
        Path radice = Path.of(sdiElaboratiPath, piva);
        archivio.addAll(notificheIn(radice.resolve(prog), piva, prog));
        if (Files.isDirectory(radice)) {
            try (Stream<Path> anni = Files.list(radice)) {
                for (Path anno : anni.filter(Files::isDirectory).sorted().toList()) {
                    archivio.addAll(notificheIn(anno.resolve(prog), piva, prog));
                }
            } catch (IOException e) {
                log.warn("SdiRispostaService - lettura archivio {} non riuscita: {}", radice, e.getMessage());
            }
        }
        out.put(CARTELLA_ELABORATI, archivio);
        return out;
    }

    private List<Path> notificheIn(Path dir, String piva, String prog) {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> {
                        Matcher m = NOME_RISPOSTA.matcher(p.getFileName().toString());
                        return m.matches() && m.group(1).equalsIgnoreCase(piva) && m.group(2).equals(prog);
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            log.warn("SdiRispostaService - lettura cartella {} non riuscita: {}", dir, e.getMessage());
            return List.of();
        }
    }

    private static String vuotoANull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    // ────────────────────────────── file ──────────────────────────────

    /**
     * Archivia la risposta in elaborati/{piva}/{anno}/{progressivo}/ e chiude il ciclo:
     * la fattura esce da outgoing/ (tranne per i metadati MT, che non concludono l'invio)
     * e la risposta viene rimossa dalla cartella di partenza (incoming/ o non_abbinati/).
     */
    private void archivia(Path risposta, String nomeFileFattura, String piva, String anno,
                          String progressivo, String esito, String sdiFilePath) throws IOException {
        Path elaboratiDir = anno != null
                ? Path.of(sdiElaboratiPath, piva, anno, progressivo)
                : Path.of(sdiElaboratiPath, piva, progressivo);
        Files.createDirectories(elaboratiDir);
        Files.copy(risposta, elaboratiDir.resolve(risposta.getFileName()), StandardCopyOption.REPLACE_EXISTING);

        if (!ESITO_METADATI.equals(esito)) {
            Path outgoingFile = Path.of(sdiOutgoingPath, nomeFileFattura);
            if (Files.exists(outgoingFile)) {
                // La copia in outgoing/ si cancella solo se l'archivio esiste: cartella calcolata
                // o, in alternativa, il percorso registrato su fiscal_document.sdi_file_path.
                Path archivio = elaboratiDir.resolve(nomeFileFattura);
                boolean archiviato = Files.exists(archivio)
                        || (sdiFilePath != null && !sdiFilePath.isBlank() && Files.exists(Path.of(sdiFilePath)));
                if (archiviato) {
                    Files.delete(outgoingFile);
                    log.debug("SdiRispostaService - rimossa da outgoing: {}", outgoingFile);
                } else {
                    log.warn("SdiRispostaService - archivio non trovato per {}: il file in outgoing/ "
                            + "non viene cancellato", nomeFileFattura);
                }
            }
        }
        Files.delete(risposta);
    }

    /**
     * Esito non abbinabile: spostato in elaborati/non_abbinati/ per non rielaborarlo a ogni
     * esecuzione. Un errore nello spostamento lascia il file in incoming/ (solo log).
     */
    private void spostaInNonAbbinati(Path file, String motivo) {
        String nomeFile = file.getFileName().toString();
        try {
            Path dir = Path.of(sdiElaboratiPath, CARTELLA_NON_ABBINATI);
            Files.createDirectories(dir);
            Files.move(file, dir.resolve(nomeFile), StandardCopyOption.REPLACE_EXISTING);
            log.warn("SdiRispostaService - esito non abbinato spostato in non_abbinati: {} - motivo: {}",
                    nomeFile, motivo);
        } catch (IOException e) {
            log.error("SdiRispostaService - impossibile spostare {} in non_abbinati: {}", nomeFile, e.getMessage(), e);
        }
    }

    // ────────────────────────────── parsing XML ──────────────────────────────

    private Document parse(String xml) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        // Nessuna entità esterna: i file arrivano dall'esterno, va escluso XXE.
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        dbf.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        DocumentBuilder db = dbf.newDocumentBuilder();
        Document doc = db.parse(new InputSource(new StringReader(xml)));
        doc.getDocumentElement().normalize();
        return doc;
    }

    /**
     * Primo elemento con questo nome locale. Confronta anche i nomi con prefisso
     * (es. ns3:NomeFile): le ricevute SDI reali usano namespace con prefisso.
     */
    private String testo(Document doc, String localName) {
        List<Element> found = elementi(doc.getDocumentElement(), localName);
        return found.isEmpty() ? null : found.get(0).getTextContent().trim();
    }

    private List<Element> elementi(Element root, String localName) {
        List<Element> out = new ArrayList<>();
        NodeList all = root.getElementsByTagName("*");
        if (matchNome(root, localName)) {
            out.add(root);
        }
        for (int i = 0; i < all.getLength(); i++) {
            Node n = all.item(i);
            if (n instanceof Element el && matchNome(el, localName)) {
                out.add(el);
            }
        }
        return out;
    }

    private boolean matchNome(Element el, String localName) {
        String ln = el.getLocalName() != null ? el.getLocalName() : el.getNodeName();
        return ln.equals(localName) || el.getNodeName().endsWith(":" + localName);
    }

    /** Errori di ListaErrori: codice ("?" se assente) e descrizione. */
    private List<SdiNotificaDTO.Errore> listaErrori(Document doc) {
        List<SdiNotificaDTO.Errore> out = new ArrayList<>();
        for (Element errore : elementi(doc.getDocumentElement(), "Errore")) {
            List<Element> codici = elementi(errore, "Codice");
            List<Element> descrizioni = elementi(errore, "Descrizione");
            out.add(new SdiNotificaDTO.Errore(
                    codici.isEmpty() ? "?" : codici.get(0).getTextContent().trim(),
                    descrizioni.isEmpty() ? "" : descrizioni.get(0).getTextContent().trim()));
        }
        return out;
    }

    /** Errori nel formato "[codice] descrizione; " salvato su sdi_error_msg. */
    private static String testoErrori(List<SdiNotificaDTO.Errore> errori) {
        StringBuilder msg = new StringBuilder();
        for (SdiNotificaDTO.Errore e : errori) {
            msg.append("[").append(e.getCodice()).append("] ").append(e.getDescrizione()).append("; ");
        }
        return msg.length() > 0 ? msg.toString().trim() : "Scartato dallo SDI senza dettaglio errori";
    }

    private String tronca(String v) {
        if (v == null) return null;
        return v.length() > 500 ? v.substring(0, 500) : v;
    }

    private SdiElaborazioneResultDTO build(int elaborati, int accettati, int scartati,
                                           int metadati, int errori, int nonAbbinati, List<String> dettagli) {
        return SdiElaborazioneResultDTO.builder()
                .elaborati(elaborati)
                .accettati(accettati)
                .scartati(scartati)
                .metadati(metadati)
                .errori(errori)
                .nonAbbinati(nonAbbinati)
                .dettagli(dettagli)
                .build();
    }

    /** Elaborazione non eseguita: un solo errore bloccante, anche nei dettagli per il pulsante. */
    private static SdiElaborazioneResultDTO bloccata(String errore, int errori) {
        return SdiElaborazioneResultDTO.builder()
                .errori(errori)
                .errore(errore)
                .dettagli(List.of(errore))
                .build();
    }
}
