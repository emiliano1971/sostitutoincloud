package it.gavia.sostitutoincloud.service;

import com.opencsv.CSVParserBuilder;
import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import com.opencsv.exceptions.CsvException;
import it.gavia.sostitutoincloud.config.ImportSessionCache;
import it.gavia.sostitutoincloud.dto.booking.ContrattoCalcoloResult;
import it.gavia.sostitutoincloud.dao.BookingDAO;
import it.gavia.sostitutoincloud.dao.CanaleOtaDAO;
import it.gavia.sostitutoincloud.dao.OwnerProfileDAO;
import it.gavia.sostitutoincloud.dao.PropertyDAO;
import it.gavia.sostitutoincloud.dao.PropertyOtaCodeDAO;
import it.gavia.sostitutoincloud.dao.StatoPrenotazioneDAO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportConfirmDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportPreviewDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportPreviewRowDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportResultDTO;
import it.gavia.sostitutoincloud.dto.importing.BookingImportRowDTO;
import it.gavia.sostitutoincloud.dto.importing.ForzaturaNazione;
import it.gavia.sostitutoincloud.dto.importing.ImportColumnMappingDTO;
import it.gavia.sostitutoincloud.dto.importing.ImportUploadResponseDTO;
import it.gavia.sostitutoincloud.model.Booking;
import it.gavia.sostitutoincloud.model.CanaleOta;
import it.gavia.sostitutoincloud.model.Nazione;
import it.gavia.sostitutoincloud.model.OwnerProfile;
import it.gavia.sostitutoincloud.model.Property;
import it.gavia.sostitutoincloud.model.StatoPrenotazione;
import it.gavia.sostitutoincloud.util.CittaUtils;
import it.gavia.sostitutoincloud.util.EmailUtils;
import it.gavia.sostitutoincloud.util.ExcelCellUtils;
import it.gavia.sostitutoincloud.util.NazioneUtils;
import it.gavia.sostitutoincloud.util.SecurityUtils;
import lombok.extern.log4j.Log4j2;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.Year;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Log4j2
public class BookingImportService {

    private final BookingDAO bookingDAO;
    private final PropertyDAO propertyDAO;
    private final OwnerProfileDAO ownerProfileDAO;
    private final CanaleOtaDAO canaleOtaDAO;
    private final PropertyOtaCodeDAO propertyOtaCodeDAO;
    private final StatoPrenotazioneDAO statoPrenotazioneDAO;
    private final ImportSessionCache importSessionCache;
    private final AuditService auditService;
    private final ContrattoCalcolatoreService contrattoCalcolatore;
    private final CodiceFiscaleService codiceFiscaleService;
    private final BookingService bookingService;
    private final TouristTaxService touristTaxService;
    private final NazioneService nazioneService;
    private final ImportFileService importFileService;

    public BookingImportService(BookingDAO bookingDAO,
                                PropertyDAO propertyDAO,
                                OwnerProfileDAO ownerProfileDAO,
                                CanaleOtaDAO canaleOtaDAO,
                                PropertyOtaCodeDAO propertyOtaCodeDAO,
                                StatoPrenotazioneDAO statoPrenotazioneDAO,
                                ImportSessionCache importSessionCache,
                                AuditService auditService,
                                ContrattoCalcolatoreService contrattoCalcolatore,
                                CodiceFiscaleService codiceFiscaleService,
                                BookingService bookingService,
                                TouristTaxService touristTaxService,
                                NazioneService nazioneService,
                                ImportFileService importFileService) {
        this.bookingDAO = bookingDAO;
        this.propertyDAO = propertyDAO;
        this.ownerProfileDAO = ownerProfileDAO;
        this.canaleOtaDAO = canaleOtaDAO;
        this.propertyOtaCodeDAO = propertyOtaCodeDAO;
        this.statoPrenotazioneDAO = statoPrenotazioneDAO;
        this.importSessionCache = importSessionCache;
        this.auditService = auditService;
        this.contrattoCalcolatore = contrattoCalcolatore;
        this.codiceFiscaleService = codiceFiscaleService;
        this.bookingService = bookingService;
        this.touristTaxService = touristTaxService;
        this.nazioneService = nazioneService;
        this.importFileService = importFileService;
    }

    // ── campi di sistema import V2 ─────────────────────────────────────────
    // Forzature nazione dall'anteprima import e codici nazione corrispondenti
    private static final String FORZA_ITALIANO = "IT";
    private static final String FORZA_ESTERO = "EST";
    private static final String NAZIONE_ITALIA = "100000100";
    private static final String NAZIONE_ESTERO_GENERICO = "999999999";

    private static final List<String> BOOKING_REQUIRED_FIELDS =
            List.of("BOOKING_ID", "ORIGINE", "STRUTTURA", "CHECKIN", "CHECKOUT", "IMPORTO_TOTALE");

    // Valori STATO (normalizzati) che identificano una prenotazione cancellata/annullata:
    // queste righe vengono escluse dall'anteprima e conteggiate in excludedCount.
    private static final Set<String> STATI_CANCELLATI = Set.of(
            "cancellata", "cancelled", "canceled",
            "annullata", "annullato", "annulled",
            "cancellata/a", "no show",
            "rifiutata", "rejected", "expired");

    // Mapping suggerito: header atteso (normalizzato) → campo di sistema. File prenotazioni.
    // Ordinato per lunghezza chiave decrescente: nel match parziale le chiavi più specifiche
    // vengono provate per prime (Map.ofEntries non garantisce alcun ordine di iterazione).
    private static final Map<String, String> EXPECTED_BOOKING_HEADERS = perLunghezzaDecrescente(Map.ofEntries(
            Map.entry("id", "BOOKING_ID"),
            Map.entry("origine", "ORIGINE"),
            Map.entry("struttura", "STRUTTURA"),
            Map.entry("arrivo", "CHECKIN"),
            Map.entry("check-in", "CHECKIN"),
            Map.entry("checkin", "CHECKIN"),
            Map.entry("check in", "CHECKIN"),
            Map.entry("partenza", "CHECKOUT"),
            Map.entry("check-out", "CHECKOUT"),
            Map.entry("checkout", "CHECKOUT"),
            Map.entry("check out", "CHECKOUT"),
            Map.entry("importo totale", "IMPORTO_TOTALE"),
            Map.entry("persone", "PERSONE"),
            Map.entry("adulti", "ADULTI"),
            Map.entry("bambini", "BAMBINI"),
            Map.entry("neonati", "NEONATI"),
            Map.entry("commissione del canale", "COMMISSIONE"),
            Map.entry("stato", "STATO"),
            Map.entry("cliente", "CLIENTE_NOME"),
            // Flag booleano: il lordo della riga comprende già la tassa di soggiorno.
            // Colonna opzionale — se non mappata il flag resta false (tassa a parte).
            Map.entry("tassa inclusa", "TASSA_INCLUSA"),
            Map.entry("tassa soggiorno inclusa", "TASSA_INCLUSA"),
            Map.entry("tourist tax included", "TASSA_INCLUSA"),
            // Export Booking.com "Arrivo con recapiti" (N° di prenotazione, Casa, Prezzo...).
            // Il simbolo "numero" compare sia come ° (grado) sia come º (ordinale).
            Map.entry("n° di prenotazione", "BOOKING_ID"),
            Map.entry("nº di prenotazione", "BOOKING_ID"),
            Map.entry("numero di prenotazione", "BOOKING_ID"),
            Map.entry("casa", "STRUTTURA"),
            Map.entry("prezzo", "IMPORTO_TOTALE"),
            Map.entry("importo commissione", "COMMISSIONE"),
            Map.entry("nome ospite(i)", "CLIENTE_NOME"),
            Map.entry("nome ospite", "CLIENTE_NOME"),
            // Recapiti ospite. Le chiavi sono già normalizzate (minuscolo): "Email" = "email".
            Map.entry("email", "EMAIL"),
            Map.entry("e-mail", "EMAIL"),
            Map.entry("mail", "EMAIL"),
            Map.entry("telefono", "TELEFONO"),
            Map.entry("phone", "TELEFONO"),
            // Nazione ospite (es. "Paese viaggiatore" AvaiBook, "Booker country" Booking.com):
            // nome del paese in chiaro, usato solo se il file ospiti non dà la nazione.
            Map.entry("paese viaggiatore", "PAESE"),
            Map.entry("paese", "PAESE"),
            Map.entry("nazione", "PAESE"),
            Map.entry("nazione ospite", "PAESE"),
            Map.entry("country", "PAESE"),
            Map.entry("nazionalita", "PAESE"),
            Map.entry("nazionalità", "PAESE"),
            // Città dell'ospite (Sede dello straniero nell'XML): usata se il file ospiti non la dà.
            Map.entry("città", "CITTA"),
            Map.entry("citta", "CITTA"),
            Map.entry("city", "CITTA"),
            // CF ospite: usato solo se il file ospiti non lo fornisce. normalize() non toglie
            // i punti, quindi "c.f." e "cod. fiscale" servono come chiavi esatte.
            Map.entry("codice fiscale", "CF"),
            Map.entry("codice_fiscale", "CF"),
            Map.entry("codicefiscale", "CF"),
            Map.entry("cod. fiscale", "CF"),
            Map.entry("cod fiscale", "CF"),
            Map.entry("cf", "CF"),
            Map.entry("c.f.", "CF"),
            Map.entry("fiscal code", "CF"),
            Map.entry("fiscalcode", "CF"),
            Map.entry("tax code", "CF"),
            Map.entry("taxcode", "CF")
    ));

    /** Copia ordinata per lunghezza chiave decrescente (a parità, alfabetica: ordine stabile). */
    private static Map<String, String> perLunghezzaDecrescente(Map<String, String> m) {
        return m.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, String> e) -> e.getKey().length())
                        .reversed()
                        .thenComparing(Map.Entry::getKey))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                        (a, b) -> a, LinkedHashMap::new));
    }

    // Mapping suggerito: header atteso (normalizzato) → campo di sistema. File ospiti.
    // Stesso ordinamento del file prenotazioni: es. "numero documento" viene provato prima
    // di "documento", così "Numero documento ospite" non finisce su DOCUMENTO.
    private static final Map<String, String> EXPECTED_GUEST_HEADERS = perLunghezzaDecrescente(Map.ofEntries(
            Map.entry("id", "BOOKING_ID"),
            Map.entry("nome", "NOME"),
            Map.entry("cognome", "COGNOME"),
            Map.entry("data di nascita", "DATA_NASCITA"),
            Map.entry("sesso", "SESSO"),
            // Comune di nascita: i file dei vari canali usano nomi diversi per la stessa
            // colonna. Il match parziale di buildSuggestedMapping() non basta, perché nessuna
            // di queste varianti è sottostringa di "comune emittente" (né viceversa).
            Map.entry("comune emittente", "COMUNE_NASCITA"),
            Map.entry("comune di nascita", "COMUNE_NASCITA"),
            Map.entry("comune nascita", "COMUNE_NASCITA"),
            Map.entry("luogo di nascita", "COMUNE_NASCITA"),
            Map.entry("luogo nascita", "COMUNE_NASCITA"),
            // normalize() non toglie gli accenti: serve anche la variante senza.
            Map.entry("città di nascita", "COMUNE_NASCITA"),
            Map.entry("citta di nascita", "COMUNE_NASCITA"),
            // Esatte: senza, il match parziale le aggancerebbe a "località" → CITTA.
            Map.entry("località di nascita", "COMUNE_NASCITA"),
            Map.entry("localita di nascita", "COMUNE_NASCITA"),
            Map.entry("documento", "DOCUMENTO"),
            // Match esatto per le varianti del numero documento: senza, il match parziale
            // le aggancerebbe a "documento" → DOCUMENTO (colonna sbagliata).
            Map.entry("nº documento", "NUM_DOCUMENTO"),
            Map.entry("numero documento", "NUM_DOCUMENTO"),
            Map.entry("n. documento", "NUM_DOCUMENTO"),
            Map.entry("nr documento", "NUM_DOCUMENTO"),
            // Paese di nascita (colonna "Nazione" degli export AvaiBook): solo informativo, non
            // incide su guest_country, paese della fattura, blocco SDI e CF.
            Map.entry("nazione", "NAZIONE_NASCITA"),
            Map.entry("nazione di nascita", "NAZIONE_NASCITA"),
            Map.entry("stato di nascita", "NAZIONE_NASCITA"),
            Map.entry("paese di nascita", "NAZIONE_NASCITA"),
            // Cittadinanza: fonte di guest_country e del paese della fattura (NAZIONE).
            Map.entry("nazionalità", "NAZIONE"),
            Map.entry("nazionalita", "NAZIONE"),
            Map.entry("cittadinanza", "NAZIONE"),
            // Tipo alloggiato (Alloggiati Web): serve a scegliere l'ospite destinatario
            Map.entry("tipo alloggiato", "TIPO_ALLOGGIATO"),
            Map.entry("tipo di ospite", "TIPO_ALLOGGIATO"),
            Map.entry("tipo ospite", "TIPO_ALLOGGIATO"),
            // Città dell'ospite. NON "comune": negli export AvaiBook è il comune di nascita.
            Map.entry("città", "CITTA"),
            Map.entry("citta", "CITTA"),
            Map.entry("city", "CITTA"),
            Map.entry("città di residenza", "CITTA"),
            Map.entry("citta di residenza", "CITTA"),
            Map.entry("località", "CITTA"),
            Map.entry("localita", "CITTA"),
            Map.entry("codice fiscale", "CODICE_FISCALE"),
            Map.entry("codicefiscale", "CODICE_FISCALE"),
            Map.entry("codice_fiscale", "CODICE_FISCALE"),
            Map.entry("cf", "CODICE_FISCALE"),
            Map.entry("indirizzo", "INDIRIZZO"),
            Map.entry("telefono", "TELEFONO"),
            Map.entry("phone", "TELEFONO"),
            Map.entry("email", "EMAIL"),
            Map.entry("e-mail", "EMAIL"),
            Map.entry("mail", "EMAIL")
    ));

    public BookingImportPreviewDTO preview(Integer tenantId, MultipartFile file) throws IOException, CsvException {
        List<String[]> rawRows;
        // Header sulla prima riga: il separatore si rileva lì
        try (CSVReader reader = apriCsv(file.getBytes(), 0)) {
            rawRows = reader.readAll();
        }
        if (rawRows.isEmpty()) throw new IllegalArgumentException("File CSV vuoto");
        rawRows.remove(0); // rimuovi header

        // build lookup maps per tenant
        Map<String, Property> propertyByCode = propertyDAO.findByTenantId(tenantId).stream()
                .collect(Collectors.toMap(Property::getInternalCode, p -> p));
        Map<String, CanaleOta> canaleByCode = canaleOtaDAO.findAll().stream()
                .collect(Collectors.toMap(CanaleOta::getCodice, c -> c));

        List<BookingImportPreviewRowDTO> previewRows = new ArrayList<>();
        List<BookingImportRowDTO> nuoveRows = new ArrayList<>();
        int newCount = 0, dupeCount = 0, errorCount = 0;

        for (int i = 0; i < rawRows.size(); i++) {
            String[] cols = rawRows.get(i);
            int rowNum = i + 2; // 1=header, +1 per 1-based
            BookingImportPreviewRowDTO preview = parseRow(cols, rowNum, tenantId, propertyByCode, canaleByCode);
            previewRows.add(preview);
            switch (preview.getStatus()) {
                case "nuova"     -> { newCount++;   nuoveRows.add(preview.getRawData()); }
                case "duplicata" -> dupeCount++;
                case "errore"    -> errorCount++;
            }
        }

        String sessionId = UUID.randomUUID().toString();
        importSessionCache.store(sessionId, nuoveRows);

        log.info("BookingImportService.preview() - tenantId={} file={} rows={} new={} dupe={} err={}",
                tenantId, file.getOriginalFilename(), rawRows.size(), newCount, dupeCount, errorCount);

        return BookingImportPreviewDTO.builder()
                .fileName(file.getOriginalFilename())
                .totalRows(rawRows.size())
                .newCount(newCount)
                .dupeCount(dupeCount)
                .errorCount(errorCount)
                .rows(previewRows)
                .importSessionId(sessionId)
                .build();
    }

    public BookingImportResultDTO confirm(Integer tenantId, BookingImportConfirmDTO dto) {
        List<BookingImportRowDTO> cached = importSessionCache.get(dto.getImportSessionId());
        if (cached == null) throw new RuntimeException("Sessione import non trovata o scaduta");

        // Selezione: priorità a selectedRowNumbers; fallback a selectedExternalIds; se entrambi vuoti → tutto.
        boolean byRows = dto.getSelectedRowNumbers() != null && !dto.getSelectedRowNumbers().isEmpty();
        Set<Integer> selectedRowNums = byRows ? Set.copyOf(dto.getSelectedRowNumbers()) : Set.of();
        boolean byIds = !byRows && dto.getSelectedExternalIds() != null && !dto.getSelectedExternalIds().isEmpty();
        Set<String> selectedIds = byIds ? Set.copyOf(dto.getSelectedExternalIds()) : Set.of();
        long selezionabili = byRows ? selectedRowNums.size() : (byIds ? selectedIds.size() : cached.size());
        log.info("BookingImportService.confirm() - sessionId={} selectedRows={} totalRows={}",
                dto.getImportSessionId(), selezionabili, cached.size());
        List<Property> properties = propertyDAO.findByTenantId(tenantId);
        Map<String, Property> propertyByCode = properties.stream()
                .collect(Collectors.toMap(Property::getInternalCode, p -> p, (a, b) -> a));
        Map<Integer, Property> propertyById = properties.stream()
                .collect(Collectors.toMap(Property::getId, p -> p, (a, b) -> a));
        List<CanaleOta> canali = canaleOtaDAO.findAll();
        Map<String, CanaleOta> canaleByCode = canali.stream()
                .collect(Collectors.toMap(CanaleOta::getCodice, c -> c, (a, b) -> a));
        Map<Integer, CanaleOta> canaleById = canali.stream()
                .collect(Collectors.toMap(CanaleOta::getId, c -> c, (a, b) -> a));

        Integer statoImportedId = statoPrenotazioneDAO.findByCodice("imported")
                .map(StatoPrenotazione::getId)
                .orElse(1);

        int imported = 0, skipped = 0, errors = 0;
        List<String> errorMessages = new ArrayList<>();

        // Nazione forzata in anteprima ("IT" | "EST") per numero di riga; a parità di riga vince l'ultima.
        Map<Integer, String> forzatureMap = dto.getForzature() == null ? Map.of()
                : dto.getForzature().stream()
                        .filter(f -> f.getRowNumber() != null
                                && (FORZA_ITALIANO.equals(f.getTipo()) || FORZA_ESTERO.equals(f.getTipo())))
                        .collect(Collectors.toMap(ForzaturaNazione::getRowNumber, ForzaturaNazione::getTipo,
                                (a, b) -> b));
        int forzateIt = 0, forzateEst = 0;

        // Archivio dei file originali (solo tenant con import_archivio_abilitato): scritti PRIMA
        // di qualunque insert, così se il salvataggio fallisce l'import si blocca senza scrivere
        // nulla; resi definitivi dopo il ciclo solo se almeno una prenotazione è stata importata.
        ImportFileService.Preparazione archivio = importFileService.prepara(tenantId, dto.getImportSessionId());
        try {
            for (BookingImportRowDTO row : cached) {
                boolean selected;
                if (byRows) {
                    selected = row.getRowNumber() != null && selectedRowNums.contains(row.getRowNumber());
                } else if (byIds) {
                    selected = selectedIds.contains(row.getExternalBookingId());
                } else {
                    selected = true; // nessun filtro → importa tutto
                }
                if (!selected) {
                    skipped++;
                    continue;
                }
                try {
                    // V2: id immobile/canale già risolti in preview; V1: lookup per codice.
                    Property property = row.getFkPropertyId() != null
                            ? propertyById.get(row.getFkPropertyId())
                            : propertyByCode.get(row.getPropertyCode());
                    CanaleOta canale = row.getFkCanaleOtaId() != null
                            ? canaleById.get(row.getFkCanaleOtaId())
                            : canaleByCode.get(row.getChannelCode());

                    Integer fkPropertyId = property != null ? property.getId() : row.getFkPropertyId();
                    Integer fkCanaleOtaId = canale != null ? canale.getId() : row.getFkCanaleOtaId();

                    // Nome ospite: dal merge con il file ospiti se disponibile, altrimenti CLIENTE_NOME del mapping.
                    String guestName = resolveGuestName(row);

                    // Tassa di soggiorno: calcolata PRIMA dello split e prima dell'insert, perché
                    // se è inclusa nel lordo va scorporata dalla base di calcolo (è incassata per
                    // conto del Comune, non è reddito del proprietario e non entra nella ritenuta).
                    boolean tassaInclusa = tassaInclusaEffettiva(row.getTouristTaxIncluded(), canale);

                    // Importo tassa: quello del file se valorizzato, altrimenti la regola del
                    // comune dell'immobile. Un unico valore per lo scorporo e per il booking:
                    // usarne due diversi lasciava lo split incoerente con l'importo salvato.
                    BigDecimal tassaDaRegola = orZero(touristTaxService.calcolaPerBooking(
                            tenantId,
                            property != null ? property.getCity() : null,
                            row.getCheckinDate(),
                            row.getNights(),
                            row.getGuests()));
                    BigDecimal tassa = orZero(row.getTouristTaxAmount()).signum() > 0
                            ? orZero(row.getTouristTaxAmount())
                            : tassaDaRegola;

                    // Tassa inclusa ma nessuna regola per il comune e nessun importo nel file →
                    // tassa 0: il flag resta true e lo scorporo lascia il lordo invariato.
                    BigDecimal grossPerCalcolo = tassaInclusa && tassa.signum() > 0
                            ? orZero(row.getGrossAmount()).subtract(tassa)
                            : orZero(row.getGrossAmount());

                    // Calcolo dello split economico tramite le regole del contratto immobile.
                    // La commissione OTA dal CSV è passata come override. Anche l'importo pulizie
                    // dal file va come override, ma solo di pulizie: il cambio biancheria resta
                    // dalla regola. Solo se > 0: il tracciato legacy mette 0 sulle celle vuote e
                    // uno zero forzato annullerebbe la regola pulizie dell'immobile.
                    BigDecimal pulizieDaFile = orZero(row.getCleaningAmount()).signum() > 0
                            ? row.getCleaningAmount() : null;
                    // Commissione OTA del file: lorda (IVA inclusa, es. Booking.com) o netta (es.
                    // Airbnb) secondo il canale. Senza canale: lorda, il comportamento di prima.
                    // Riguarda solo la commissione: le pulizie dal file restano lorde.
                    boolean commissioneIvata = canale == null || !Boolean.FALSE.equals(canale.getCommissioneIvata());
                    // Valore grezzo del file, prima di qualsiasi trasformazione IVA (riconciliazione)
                    BigDecimal commissioneOriginale = row.getOtaCommissionAmount();
                    ContrattoCalcoloResult calcolo = contrattoCalcolatore.calcola(
                            tenantId,
                            fkPropertyId,
                            fkCanaleOtaId,
                            grossPerCalcolo,
                            row.getOtaCommissionAmount(),  // override dal CSV
                            null,                          // cleaningOverride legacy: non usato
                            pulizieDaFile,                 // pulizie dal file, se presenti
                            null,                          // cambio biancheria dalle regole
                            null,                          // provvigione PM dalle regole
                            row.getNights(),
                            row.getGuests(),
                            // Nessuna voce extra: la prenotazione nasce ora, non ha ancora righe split
                            List.of(),
                            // Importi del file = LORDI (se ne scorpora l'IVA)...
                            true,
                            // ...salvo la commissione OTA di un canale che la dà netta
                            !commissioneIvata);

                    if (calcolo.getWarnings() != null && !calcolo.getWarnings().isEmpty()) {
                        calcolo.getWarnings().forEach(w ->
                                log.warn("BookingImportService.confirm() - booking {}: {}",
                                        row.getExternalBookingId(), w));
                    }

                    // CF ospite: quello del file (o calcolato in preview) ha la precedenza. Per gli
                    // stranieri senza CF il codice fittizio si genera QUI e non in preview: il
                    // progressivo EST conta le righe già presenti a DB, quindi assegnandolo appena
                    // prima dell'insert ogni prenotazione ne riceve uno distinto.
                    String cfOspite = row.getGuestTaxCode();
                    String guestCountry = row.getGuestCountry();
                    String guestPaeseIso = row.getGuestPaeseIso();

                    // Nazione forzata in anteprima: sostituisce quella del file e invalida il CF
                    // dell'altro tipo. Le righe in cache non vengono modificate.
                    String forzatura = forzatureMap.get(row.getRowNumber());
                    if (FORZA_ITALIANO.equals(forzatura)) {
                        forzateIt++;
                        guestCountry = NAZIONE_ITALIA;
                        guestPaeseIso = "IT";
                        if (!blank(cfOspite) && cfOspite.startsWith("EST")) {
                            cfOspite = null;
                        }
                        // CF ricalcolato solo se l'anagrafica è completa; altrimenti resta vuoto
                        if (blank(cfOspite)) {
                            LocalDate nascita = parseDateSafe(row.getGuestBirthDate());
                            cfOspite = nascita == null || blank(row.getGuestBirthPlace()) ? null
                                    : codiceFiscaleService.calcolaSafe(row.getGuestLastName(), row.getGuestFirstName(),
                                            nascita, normalizzaSesso(row.getGuestGender()), row.getGuestBirthPlace())
                                    .orElse(null);
                        }
                        log.debug("BookingImportService.confirm() - booking {}: forzato italiano, CF={}",
                                row.getExternalBookingId(), cfOspite);
                    } else if (FORZA_ESTERO.equals(forzatura)) {
                        forzateEst++;
                        // Il paese estero risolto in anteprima resta; se era italiano o assente si passa
                        // allo straniero generico senza paese ISO (invio SDI bloccato finché non si indica).
                        if (guestPaeseIso == null || "IT".equals(guestPaeseIso)) {
                            guestPaeseIso = null;
                            if (!NazioneUtils.isNazioneEstera(guestCountry)) guestCountry = NAZIONE_ESTERO_GENERICO;
                        }
                        // CF italiano (16 caratteri, non EST) azzerato: si genera il CF fittizio estero
                        if (!blank(cfOspite) && !cfOspite.startsWith("EST") && cfOspite.trim().length() == 16) {
                            cfOspite = null;
                        }
                        log.debug("BookingImportService.confirm() - booking {}: forzato estero",
                                row.getExternalBookingId());
                    }

                    if (blank(cfOspite) && NazioneUtils.isNazioneEstera(guestCountry)) {
                        cfOspite = codiceFiscaleService.generaCfEstero(tenantId, Year.now().getValue());
                        log.debug("BookingImportService.confirm() - booking {}: CF fittizio estero {} (nazione={})",
                                row.getExternalBookingId(), cfOspite, guestCountry);
                    }

                    // Regime fiscale fotografato dal proprietario dell'immobile: l'owner può
                    // cambiarlo in seguito, la prenotazione resta legata a quello di oggi.
                    Integer fkRegimeFiscaleId = property != null && property.getFkOwnerId() != null
                            ? ownerProfileDAO.findById(property.getFkOwnerId())
                                    .map(OwnerProfile::getFkRegimeFiscaleId)
                                    .orElse(null)
                            : null;

                    Booking booking = Booking.builder()
                            .fkTenantId(tenantId)
                            .fkPropertyId(fkPropertyId)
                            .fkOwnerId(property != null ? property.getFkOwnerId() : null)
                            .fkRegimeFiscaleId(fkRegimeFiscaleId)
                            .fkCanaleOtaId(fkCanaleOtaId)
                            .externalBookingId(row.getExternalBookingId())
                            .guestName(guestName)
                            .guestTaxCode(cfOspite)
                            // Anagrafica ospite letta dal file ospiti: da persistere già all'import.
                            // normalizzaSesso è idempotente: copre anche le righe di sessioni
                            // create prima della normalizzazione in lettura.
                            .guestBirthDate(parseDateSafe(row.getGuestBirthDate()))
                            .guestSesso(normalizzaSesso(row.getGuestGender()))
                            .guestBirthPlace(row.getGuestBirthPlace())
                            // Il Belfiore non è nel tracciato: si ricava dal CF (posizioni 12-15).
                            .guestBirthBelfiore(belfioreDaCf(cfOspite))
                            .guestDocType(row.getGuestDocType())
                            .guestDocNumber(row.getGuestDocNumber())
                            .guestCountry(guestCountry)
                            .guestPaeseIso(guestPaeseIso)
                            // Paese di nascita: solo informativo, nessun effetto su fattura, SDI e CF
                            .guestPaeseNascitaIso(row.getGuestPaeseNascitaIso())
                            .guestCitta(CittaUtils.normalizza(row.getGuestCitta()))
                            .guestAddress(row.getGuestAddress())
                            .guestPhone(row.getGuestPhone())
                            .guestEmail(EmailUtils.normalizza(row.getGuestEmail()))
                            .checkinDate(row.getCheckinDate())
                            .checkoutDate(row.getCheckoutDate())
                            .nights(row.getNights())
                            .guests(row.getGuests())
                            .grossAmount(row.getGrossAmount())
                            .otaCommissionAmount(calcolo.getOtaCommissionAmount())
                            .cleaningAmount(calcolo.getCleaningAmount())
                            .pmFeeAmount(calcolo.getPmFeeAmount())
                            .ownerNetAmount(calcolo.getOwnerNetAmount())
                            .withholdingAmount(calcolo.getWithholdingAmount())
                            .aliquotaRitenuta(calcolo.getAliquotaRitenuta())
                            // Stesso importo usato per lo scorporo del lordo (vedi sopra).
                            .touristTaxAmount(tassa)
                            .touristTaxIncludedInGross(tassaInclusa)
                            .touristTaxCollection(canale != null
                                    ? canale.getTouristTaxCollection() : "contanti")
                            .fkStatoPrenotazioneId(statoImportedId)
                            .paymentStatus("pending")
                            .settlementStatus("pending")
                            .build();
                    Booking saved = bookingDAO.insert(booking);
                    // La tassa di soggiorno è già nel booking: calcolata prima dello split, non
                    // serve più l'UPDATE dopo l'insert.
                    // Avanzamento automatico dello stato in base ai dati disponibili (imported/enriched/ready)
                    bookingService.aggiornaStato(saved.getId());
                    // Righe split economico + total_costi_pm. Righe OTA e pulizie 'import' se
                    // l'importo arriva dal file (passato come override al calcolatore), altrimenti
                    // 'calcolato' (cambio biancheria: regola, oppure 'manuale' se manca la regola).
                    // L'import parte da una richiesta autenticata: l'utente è quello che conferma.
                    bookingService.popolaSplitEconomico(
                            saved.getId(),
                            tenantId,
                            calcolo,
                            tassa,
                            tassaInclusa,
                            canale != null ? canale.getNome() : null,
                            SecurityUtils.getCurrentUtenteId(),
                            row.getOtaCommissionAmount() != null ? "import" : "calcolato",
                            pulizieDaFile != null ? "import" : "calcolato",
                            calcolo.getFkRegolaCambioBiancheriaId() != null ? "calcolato" : "manuale",
                            "calcolato",
                            // tassa dal file (vedi sopra) → 'import': il dettaglio la ripassa come
                            // override e le PATCH successive non la rimpiazzano con la regola
                            orZero(row.getTouristTaxAmount()).signum() > 0 ? "import" : "calcolato",
                            commissioneOriginale);
                    imported++;
                } catch (Exception e) {
                    errors++;
                    errorMessages.add(row.getExternalBookingId() + ": " + e.getMessage());
                    log.error("Errore import booking {}: {}", row.getExternalBookingId(), e.getMessage());
                }
            }
        } catch (RuntimeException e) {
            importFileService.annulla(archivio);
            throw e;
        }
        importFileService.finalizza(archivio, imported);

        importSessionCache.remove(dto.getImportSessionId());
        importSessionCache.removeOrigine(dto.getImportSessionId());
        if (!forzatureMap.isEmpty()) {
            log.info("BookingImportService.confirm() - forzature applicate: {} IT, {} EST", forzateIt, forzateEst);
        }
        log.info("BookingImportService.confirm() - tenantId={} imported={} errors={}", tenantId, imported, errors);
        auditService.log("booking.import", "Booking", null,
                "Importate " + imported + " prenotazioni da CSV");

        return BookingImportResultDTO.builder()
                .imported(imported)
                .skipped(skipped)
                .errors(errors)
                .errorMessages(errorMessages)
                .build();
    }

    // ══════════════════════════════════════════════════════════════════════
    // IMPORT V2 — doppio file (prenotazioni + ospiti), mapping colonne manuale
    // ══════════════════════════════════════════════════════════════════════

    /**
     * Step upload: legge gli header dei file (CSV o XLSX), salva i file raw in cache
     * con sessioni separate e genera un mapping colonne suggerito automaticamente.
     */
    public ImportUploadResponseDTO uploadFiles(Integer tenantId, MultipartFile bookingFile, MultipartFile guestFile,
                                               Integer headerRow)
            throws IOException, CsvException {
        if (bookingFile == null || bookingFile.isEmpty()) {
            throw new IllegalArgumentException("File prenotazioni obbligatorio");
        }

        int hRow = headerRow != null ? headerRow : 0;

        byte[] bookingBytes = bookingFile.getBytes();
        ParsedTable bookingTable = readTable(bookingBytes, bookingFile.getOriginalFilename(), hRow);
        String bookingSessionId = UUID.randomUUID().toString();
        importSessionCache.storeRawFile(bookingSessionId, bookingBytes, bookingFile.getOriginalFilename());
        importSessionCache.storeHeaderRow(bookingSessionId, hRow);

        String guestSessionId = null;
        List<String> guestColumns = null;
        Map<String, String> suggestedGuestMapping = null;
        if (guestFile != null && !guestFile.isEmpty()) {
            byte[] guestBytes = guestFile.getBytes();
            ParsedTable guestTable = readTable(guestBytes, guestFile.getOriginalFilename(), hRow);
            guestSessionId = UUID.randomUUID().toString();
            importSessionCache.storeRawFile(guestSessionId, guestBytes, guestFile.getOriginalFilename());
            importSessionCache.storeHeaderRow(guestSessionId, hRow);
            guestColumns = guestTable.headers();
            suggestedGuestMapping = buildSuggestedMapping(guestTable.headers(), EXPECTED_GUEST_HEADERS);
        }

        Map<String, String> suggestedBookingMapping =
                buildSuggestedMapping(bookingTable.headers(), EXPECTED_BOOKING_HEADERS);

        // valori distinti della colonna STATO (se rilevata dal mapping suggerito):
        // servono al frontend per far scegliere all'utente quali escludere. null se non rilevata.
        List<String> statoColumnValues = null;
        String statoCol = suggestedBookingMapping.get("STATO");
        if (statoCol != null && !statoCol.isBlank()) {
            statoColumnValues = bookingTable.rows().stream()
                    .map(r -> r.get(statoCol))
                    .filter(v -> v != null && !v.trim().isEmpty())
                    .map(String::trim)
                    .distinct()
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList();
        }

        log.info("BookingImportService.uploadFiles() - tenantId={} bookingFile={} headerRow={} cols={} guestFile={} statoValues={}",
                tenantId, bookingFile.getOriginalFilename(), hRow, bookingTable.headers().size(),
                guestFile != null ? guestFile.getOriginalFilename() : null,
                statoColumnValues != null ? statoColumnValues.size() : null);

        return ImportUploadResponseDTO.builder()
                .bookingSessionId(bookingSessionId)
                .guestSessionId(guestSessionId)
                .bookingColumns(bookingTable.headers())
                .guestColumns(guestColumns)
                .suggestedBookingMapping(suggestedBookingMapping)
                .suggestedGuestMapping(suggestedGuestMapping)
                .statoColumnValues(statoColumnValues)
                .build();
    }

    /**
     * Step anteprima: rilegge i file raw dalla cache applicando il mapping colonne,
     * merge con il file ospiti per BOOKING_ID, match immobile e calcolo split.
     */
    public BookingImportPreviewDTO previewWithMapping(Integer tenantId, String bookingSessionId,
                                                      String guestSessionId, ImportColumnMappingDTO mapping)
            throws IOException, CsvException {
        byte[] bookingBytes = importSessionCache.getRawFile(bookingSessionId);
        if (bookingBytes == null) throw new RuntimeException("Sessione file prenotazioni non trovata o scaduta");
        if (mapping == null || mapping.getBookingMapping() == null) {
            throw new IllegalArgumentException("Mapping colonne prenotazioni mancante");
        }
        Map<String, String> bMap = mapping.getBookingMapping();
        for (String req : BOOKING_REQUIRED_FIELDS) {
            String col = bMap.get(req);
            if (col == null || col.isBlank()) {
                throw new IllegalArgumentException("Campo obbligatorio non mappato: " + req);
            }
        }

        String fileName = importSessionCache.getFileName(bookingSessionId);
        ParsedTable bookingTable = readTable(bookingBytes, fileName, importSessionCache.getHeaderRow(bookingSessionId));

        // Avvisi sull'anteprima nel suo complesso: una colonna non mappata non produce righe
        // in errore, quindi passerebbe inosservata. Il caso del comune di nascita è silenzioso
        // per le righe che hanno già il CF nel file, dove nessun warning di riga viene emesso.
        List<String> previewWarnings = new ArrayList<>();
        boolean fileOspitiPresente = guestSessionId != null && !guestSessionId.isBlank();
        Map<String, String> guestMapping = mapping.getGuestMapping();
        if (fileOspitiPresente && (guestMapping == null || !guestMapping.containsKey("COMUNE_NASCITA"))) {
            previewWarnings.add("Attenzione: la colonna 'Comune di nascita' non è mappata. "
                    + "Il CF non potrà essere calcolato automaticamente per gli ospiti senza CF nel file.");
        }
        // Paese di nascita mappato ma cittadinanza no: il paese della fattura non viene dal file
        // ospiti ("Nazione" è il paese di nascita), ma dal "Paese viaggiatore" se c'è.
        if (fileOspitiPresente && guestMapping != null && guestMapping.containsKey("NAZIONE_NASCITA")
                && !guestMapping.containsKey("NAZIONE")) {
            previewWarnings.add("Attenzione: la colonna 'Nazionalità' (cittadinanza) non è mappata. "
                    + "Il paese della fattura verrà dal paese del file prenotazioni, se presente.");
        }

        // merge ospiti per BOOKING_ID: tutti gli ospiti, nell'ordine del file. Il destinatario
        // della fattura si sceglie riga per riga in parseRowV2 (scegliDestinatario).
        Map<String, List<GuestData>> guestByBookingId = new LinkedHashMap<>();
        if (guestSessionId != null && !guestSessionId.isBlank()
                && mapping.getGuestMapping() != null && !mapping.getGuestMapping().isEmpty()) {
            byte[] guestBytes = importSessionCache.getRawFile(guestSessionId);
            if (guestBytes != null) {
                ParsedTable guestTable = readTable(guestBytes, importSessionCache.getFileName(guestSessionId),
                        importSessionCache.getHeaderRow(guestSessionId));
                Map<String, String> gMap = mapping.getGuestMapping();
                for (Map<String, String> gRow : guestTable.rows()) {
                    String bookingId = mapVal(gRow, gMap, "BOOKING_ID");
                    // blank() e non isBlank(): con BOOKING_ID non mappato mapVal() ora dà null.
                    if (blank(bookingId)) continue;
                    guestByBookingId.computeIfAbsent(bookingId, k -> new ArrayList<>()).add(GuestData.builder()
                            .firstName(mapVal(gRow, gMap, "NOME"))
                            .lastName(mapVal(gRow, gMap, "COGNOME"))
                            .birthDate(mapVal(gRow, gMap, "DATA_NASCITA"))
                            // Normalizzato subito a M/F: la colonna guest_sesso è CHAR(1) e
                            // CodiceFiscaleService accetta solo M o F.
                            .gender(normalizzaSesso(mapVal(gRow, gMap, "SESSO")))
                            .birthPlace(mapVal(gRow, gMap, "COMUNE_NASCITA"))
                            .docType(mapVal(gRow, gMap, "DOCUMENTO"))
                            .docNumber(mapVal(gRow, gMap, "NUM_DOCUMENTO"))
                            .country(mapVal(gRow, gMap, "NAZIONE"))
                            .nazioneNascita(mapVal(gRow, gMap, "NAZIONE_NASCITA"))
                            .tipoAlloggiato(mapVal(gRow, gMap, "TIPO_ALLOGGIATO"))
                            .citta(mapVal(gRow, gMap, "CITTA"))
                            .codiceFiscale(mapVal(gRow, gMap, "CODICE_FISCALE"))
                            .indirizzo(mapVal(gRow, gMap, "INDIRIZZO"))
                            .telefono(mapVal(gRow, gMap, "TELEFONO"))
                            .email(mapVal(gRow, gMap, "EMAIL"))
                            .build());
                }
            }
        }

        List<BookingImportPreviewRowDTO> previewRows = new ArrayList<>();
        List<BookingImportRowDTO> nuoveRows = new ArrayList<>();
        int newCount = 0, dupeCount = 0, errorCount = 0, warningCount = 0, excludedCount = 0;

        boolean statoMappato = bMap.get("STATO") != null && !bMap.get("STATO").isBlank();

        // Insieme degli stati da escludere: se l'utente ne ha scelti espressamente li usa,
        // altrimenti fallback alla lista hardcodata STATI_CANCELLATI. Confronto normalizzato lowercase.
        Set<String> statiEsclusi;
        if (mapping.getStatiDaEscludere() != null && !mapping.getStatiDaEscludere().isEmpty()) {
            statiEsclusi = mapping.getStatiDaEscludere().stream()
                    .filter(s -> s != null)
                    .map(s -> s.trim().toLowerCase())
                    .collect(Collectors.toSet());
        } else {
            statiEsclusi = STATI_CANCELLATI;
        }

        for (int i = 0; i < bookingTable.rows().size(); i++) {
            Map<String, String> row = bookingTable.rows().get(i);
            int rowNum = i + 2; // 1=header, +1 per 1-based

            // A) filtro prenotazioni da escludere: se STATO è mappato ed è tra gli stati esclusi,
            //    scarta la riga (non la processo, non la aggiungo alla preview).
            if (statoMappato) {
                String stato = mapVal(row, bMap, "STATO").toLowerCase();
                if (statiEsclusi.contains(stato)) {
                    excludedCount++;
                    continue;
                }
            }

            BookingImportPreviewRowDTO preview = parseRowV2(row, rowNum, tenantId, bMap, guestByBookingId);
            previewRows.add(preview);
            if (preview.getSplitWarnings() != null && !preview.getSplitWarnings().isEmpty()) warningCount++;
            switch (preview.getStatus()) {
                case "nuova"     -> { newCount++; nuoveRows.add(preview.getRawData()); }
                case "duplicata" -> dupeCount++;
                case "errore"    -> errorCount++;
            }
        }

        String sessionId = UUID.randomUUID().toString();
        importSessionCache.store(sessionId, nuoveRows);
        // File raw da cui nasce l'anteprima: alla conferma servono all'archivio import
        importSessionCache.storeOrigine(sessionId, bookingSessionId,
                guestSessionId != null && !guestSessionId.isBlank() ? guestSessionId : null);

        log.info("BookingImportService.previewWithMapping() - tenantId={} file={} rows={} new={} dupe={} err={} warn={} excluded={} previewWarnings={}",
                tenantId, fileName, bookingTable.rows().size(), newCount, dupeCount, errorCount, warningCount,
                excludedCount, previewWarnings.size());

        return BookingImportPreviewDTO.builder()
                .fileName(fileName)
                .totalRows(bookingTable.rows().size())
                .newCount(newCount)
                .dupeCount(dupeCount)
                .errorCount(errorCount)
                .warningCount(warningCount)
                .excludedCount(excludedCount)
                .rows(previewRows)
                .importSessionId(sessionId)
                .warnings(previewWarnings)
                .build();
    }

    private BookingImportPreviewRowDTO parseRowV2(Map<String, String> row, int rowNum, Integer tenantId,
            Map<String, String> bMap, Map<String, List<GuestData>> guestByBookingId) {
        String externalId = mapVal(row, bMap, "BOOKING_ID");
        String origine    = mapVal(row, bMap, "ORIGINE");
        String struttura  = mapVal(row, bMap, "STRUTTURA");
        try {
            if (externalId.isBlank()) return errorRowV2(rowNum, externalId, null, null, "BOOKING_ID mancante");

            LocalDate checkin, checkout;
            try { checkin = parseFlexibleDate(mapVal(row, bMap, "CHECKIN")); }
            catch (Exception e) { return errorRowV2(rowNum, externalId, null, origine, "CHECKIN non valida"); }
            try { checkout = parseFlexibleDate(mapVal(row, bMap, "CHECKOUT")); }
            catch (Exception e) { return errorRowV2(rowNum, externalId, null, origine, "CHECKOUT non valida"); }
            if (checkin == null || checkout == null) return errorRowV2(rowNum, externalId, null, origine, "Date check-in/out mancanti");

            BigDecimal gross;
            try { gross = parseAmount(mapVal(row, bMap, "IMPORTO_TOTALE")); }
            catch (Exception e) { return errorRowV2(rowNum, externalId, null, origine, "IMPORTO_TOTALE non valido"); }

            // match immobile: canale_ota.nome (ORIGINE) + property_ota_code.external_id (STRUTTURA)
            Optional<PropertyOtaCodeDAO.PropertyOtaMatch> match =
                    propertyOtaCodeDAO.matchByCanaleNomeAndExternalId(origine, struttura, tenantId);
            if (match.isEmpty()) {
                return errorRowV2(rowNum, externalId, struttura, origine,
                        "Immobile non trovato per ORIGINE='" + origine + "' STRUTTURA='" + struttura + "'");
            }
            PropertyOtaCodeDAO.PropertyOtaMatch m = match.get();

            // Ospiti: PERSONE (totale, bambini compresi) se mappato e valorizzato, altrimenti
            // ADULTI. Conta per la tassa di soggiorno, calcolata a persona per notte.
            int guests = parseIntOr(mapVal(row, bMap, "PERSONE"), 0);
            if (guests <= 0) guests = parseIntOr(mapVal(row, bMap, "ADULTI"), 1);
            if (guests <= 0) guests = 1;
            int nights = (int) Math.max(0, ChronoUnit.DAYS.between(checkin, checkout));
            BigDecimal commissione = parseAmountOr(mapVal(row, bMap, "COMMISSIONE"), null);

            // Ospite destinatario tra quelli del file ospiti per questa prenotazione: nome uguale
            // al Cliente, altrimenti capo famiglia/gruppo, altrimenti il primo (ripiego, con avviso).
            // Senza file ospiti restano CLIENTE_NOME/COGNOME del file prenotazioni.
            SceltaDestinatario scelta = scegliDestinatario(
                    guestByBookingId.get(externalId), mapVal(row, bMap, "CLIENTE_NOME"));
            GuestData guest = scelta != null ? scelta.ospite() : null;
            String firstName = guest != null && !blank(guest.getFirstName()) ? guest.getFirstName() : mapVal(row, bMap, "CLIENTE_NOME");
            String lastName  = guest != null && !blank(guest.getLastName())  ? guest.getLastName()  : mapVal(row, bMap, "CLIENTE_COGNOME");
            String guestName = (orEmpty(firstName) + " " + orEmpty(lastName)).trim();
            boolean nomeMancante = guestName.isBlank();
            if (guestName.isBlank()) guestName = externalId;

            // Tassa di soggiorno inclusa nel lordo: va scorporata dalla base dello split,
            // perché è incassata per conto del Comune, non è reddito del proprietario e non
            // deve entrare nella base della ritenuta.
            // La colonna TASSA_INCLUSA è opzionale: se non è mappata il flag resta null
            // ("non specificato") e vale il default del canale OTA. Il valore grezzo del file
            // finisce nella riga in cache, così confirm() riapplica la stessa regola.
            Boolean tassaInclusaFile = flagTassaInclusaDalFile(mapVal(row, bMap, "TASSA_INCLUSA"));
            CanaleOta canaleRiga = tassaInclusaFile == null
                    ? canaleOtaDAO.findById(m.canaleId()).orElse(null)
                    : null;   // il file decide: nessuna query per il default del canale
            boolean tassaInclusa = tassaInclusaEffettiva(tassaInclusaFile, canaleRiga);

            // La tassa si calcola solo se inclusa nel lordo: così la query per riga in
            // anteprima si paga solo sulle righe che hanno davvero bisogno dello scorporo.
            BigDecimal touristTax = BigDecimal.ZERO;
            if (tassaInclusa) {
                String comuneImmobile = propertyDAO.findById(m.propertyId())
                        .map(Property::getCity).orElse(null);
                touristTax = orZero(touristTaxService.calcolaPerBooking(
                        tenantId, comuneImmobile, checkin, nights, guests));
            }
            BigDecimal grossPerCalcolo = tassaInclusa ? gross.subtract(touristTax) : gross;

            // Commissione del file lorda o netta secondo il canale, come confirm(). Il canale
            // si carica solo se serve (commissione presente e non già letto per la tassa).
            CanaleOta canaleCommissione = commissione == null ? null
                    : canaleRiga != null ? canaleRiga
                    : canaleOtaDAO.findById(m.canaleId()).orElse(null);
            boolean commissioneNetta = canaleCommissione != null
                    && Boolean.FALSE.equals(canaleCommissione.getCommissioneIvata());

            // calcolo split economico
            ContrattoCalcoloResult calcolo = contrattoCalcolatore.calcola(
                    tenantId, m.propertyId(), m.canaleId(), grossPerCalcolo, commissione,
                    null, null, null, null, nights, guests,
                    // come confirm(): nessuna extra, importi del file lordi salvo commissione netta
                    List.of(), true, commissioneNetta);

            String comuneNascita = guest != null ? guest.getBirthPlace() : null;
            String dataNascita   = guest != null ? guest.getBirthDate()  : null;
            String numDocumento  = guest != null ? guest.getDocNumber()  : null;
            String indirizzo     = guest != null ? guest.getIndirizzo()  : null;
            // Telefono: quello del file ospiti ha la precedenza, altrimenti quello del file prenotazioni.
            String telefono      = guest != null && !blank(guest.getTelefono())
                    ? guest.getTelefono() : nullSeBlank(mapVal(row, bMap, "TELEFONO"));
            // Email: quella del file prenotazioni, più quella del file ospiti se diversa (separate da ;).
            String email         = EmailUtils.unisci(
                    EmailUtils.normalizza(mapVal(row, bMap, "EMAIL")),
                    guest != null ? EmailUtils.normalizza(guest.getEmail()) : null);

            // CF ospite: il valore presente nei file ha la precedenza sul calcolo. Prima quello
            // del file ospiti, poi quello del file prenotazioni; un valore vuoto non conta.
            String cfOspite = null;
            String cfFilePrenotazioni = mapVal(row, bMap, "CF");
            if (guest != null && !blank(guest.getCodiceFiscale())) {
                cfOspite = guest.getCodiceFiscale().trim().toUpperCase();
                log.debug("BookingImportService - riga {}: CF dal file: {}", rowNum, cfOspite);
            } else if (!blank(cfFilePrenotazioni)) {
                cfOspite = cfFilePrenotazioni.trim().toUpperCase();
                log.debug("BookingImportService - riga {}: CF dal file prenotazioni: {}", rowNum, cfOspite);
            }

            // warning informativi (non cambiano lo stato riga): split + dati anagrafici incompleti.
            // I dati di nascita servono solo a calcolare il CF: se il file lo fornisce già,
            // segnalarli come mancanti sarebbe fuorviante.
            List<String> warnings = new ArrayList<>(calcolo.getWarnings() != null ? calcolo.getWarnings() : List.of());
            if (cfOspite == null) {
                if (blank(comuneNascita)) warnings.add("CF non calcolabile: comune di nascita mancante");
                if (blank(dataNascita))   warnings.add("CF non calcolabile: data di nascita mancante");
            }
            if (blank(numDocumento))  warnings.add("Documento identificativo mancante");
            if (nomeMancante)         warnings.add("Nome ospite mancante");
            if (scelta != null && scelta.ripiego()) {
                warnings.add("Ospite destinatario scelto per ripiego (primo del file su "
                        + scelta.numeroOspiti() + "): nessun nome uguale al cliente né capo famiglia o capo gruppo");
            }

            // Calcolo automatico del CF solo se il file non lo fornisce e l'anagrafica è completa.
            if (cfOspite == null && !blank(firstName) && !blank(lastName) && !blank(dataNascita)
                    && !blank(comuneNascita) && guest != null && !blank(guest.getGender())) {
                LocalDate nascita = null;
                try { nascita = parseFlexibleDate(dataNascita); } catch (Exception ignore) { }
                if (nascita != null) {
                    Optional<String> cf = codiceFiscaleService.calcolaSafe(
                            lastName, firstName, nascita, guest.getGender(), comuneNascita);
                    if (cf.isPresent()) {
                        cfOspite = cf.get();
                        log.debug("BookingImportService - riga {}: CF calcolato: {}", rowNum, cfOspite);
                        warnings.removeIf(w -> w.startsWith("CF non calcolabile"));
                    }
                }
            }

            // Cittadinanza (paese della fattura): quella del file ospiti (codice a 9 cifre, nome o
            // ISO) ha la precedenza; se manca si usa il paese del file prenotazioni ("Paese
            // viaggiatore"). Risolta sulla lookup nazione: guest_country = codice_9 della nazione
            // attiva, guest_paese_iso = il suo ISO. Uno stato storico o un valore non riconosciuto
            // lascia il paese ISO vuoto, con avviso: per uno straniero l'invio SDI resta bloccato.
            String cittadinanzaFile = guest != null ? valorePaese(guest.getCountry()) : null;
            String paeseFile = valorePaese(mapVal(row, bMap, "PAESE"));
            String guestCountry = null;
            PaeseRisolto cittadinanza = null;
            if (cittadinanzaFile != null) {
                cittadinanza = risolviPaeseFile(cittadinanzaFile, "Cittadinanza", true);
                guestCountry = cittadinanza.attiva() ? cittadinanza.codice9() : cittadinanzaFile;
            } else if (paeseFile != null) {
                cittadinanza = risolviPaeseFile(paeseFile, "Paese del file prenotazioni", true);
                guestCountry = cittadinanza.attiva() ? cittadinanza.codice9()
                        : NazioneUtils.isNazioneEstera(paeseFile) ? NAZIONE_ESTERO_GENERICO : NAZIONE_ITALIA;
                log.debug("BookingImportService - nazione da file prenotazioni: {} → {}", paeseFile, guestCountry);
            }
            if (cittadinanza != null && cittadinanza.avviso() != null) warnings.add(cittadinanza.avviso());
            String guestPaeseIso = cittadinanza != null ? cittadinanza.iso() : null;

            // Paese di nascita: solo informativo (non tocca guest_country, fattura, SDI né CF).
            String nascitaFile = guest != null ? valorePaese(guest.getNazioneNascita()) : null;
            PaeseRisolto nascita = nascitaFile != null
                    ? risolviPaeseFile(nascitaFile, "Paese di nascita", false) : null;
            if (nascita != null && nascita.avviso() != null) warnings.add(nascita.avviso());

            // Città: quella dell'ospite scelto, altrimenti quella del file prenotazioni.
            String guestCitta = CittaUtils.normalizza(guest != null ? guest.getCitta() : null);
            if (guestCitta == null) guestCitta = CittaUtils.normalizza(mapVal(row, bMap, "CITTA"));

            // Ospite straniero senza CF: il codice fittizio (EST+anno+progressivo) NON si genera
            // qui. Il progressivo dipende dalle righe realmente presenti a DB e in preview nulla
            // è ancora inserito: generarlo ora darebbe lo stesso codice a tutte le righe del file.
            // Viene assegnato riga per riga in confirm(), al momento dell'insert.
            if (cfOspite == null && NazioneUtils.isNazioneEstera(guestCountry)) {
                // Per uno straniero comune e data di nascita italiani non servono: i warning
                // sul CF non calcolabile sarebbero fuorvianti.
                warnings.removeIf(w -> w.startsWith("CF non calcolabile"));
                warnings.add("Codice Nazione straniero: il CF verrà generato alla conferma");
                log.debug("BookingImportService - riga {}: ospite straniero (nazione={}), "
                        + "CF fittizio rimandato alla conferma", rowNum, guestCountry);
            }

            boolean duplicata = bookingDAO
                    .findByExternalBookingId(externalId, tenantId, m.canaleId()).isPresent();

            BookingImportRowDTO raw = BookingImportRowDTO.builder()
                    .rowNumber(rowNum)
                    .externalBookingId(externalId)
                    .fkPropertyId(m.propertyId())
                    .fkCanaleOtaId(m.canaleId())
                    .guestName(guestName)
                    .guestTaxCode(cfOspite)
                    .guestFirstName(firstName)
                    .guestLastName(lastName)
                    .guestBirthDate(guest != null ? guest.getBirthDate() : null)
                    .guestGender(guest != null ? guest.getGender() : null)
                    .guestBirthPlace(guest != null ? guest.getBirthPlace() : null)
                    .guestDocType(guest != null ? guest.getDocType() : null)
                    .guestDocNumber(guest != null ? guest.getDocNumber() : null)
                    .guestCountry(guestCountry)
                    .guestPaeseIso(guestPaeseIso)
                    .guestPaeseNascitaIso(nascita != null ? nascita.iso() : null)
                    .guestCitta(guestCitta)
                    .guestAddress(indirizzo)
                    .guestPhone(telefono)
                    .guestEmail(email)
                    .checkinDate(checkin)
                    .checkoutDate(checkout)
                    .nights(nights)
                    .guests(guests)
                    .grossAmount(gross)
                    .otaCommissionAmount(commissione)
                    .status(mapVal(row, bMap, "STATO"))
                    // Valore grezzo del file (null = non specificato): il default del canale
                    // lo riapplica confirm(), che ha già il canale risolto da fkCanaleOtaId.
                    .touristTaxIncluded(tassaInclusaFile)
                    .currency("EUR")
                    .splitWarnings(warnings)
                    .build();

            return BookingImportPreviewRowDTO.builder()
                    .rowNumber(rowNum)
                    .externalBookingId(externalId)
                    .guestName(guestName)
                    .guestTaxCode(cfOspite)
                    // Anagrafica ospite: propagata a confirm(), che la persiste sul booking.
                    // Il Belfiore si ricava dal CF (posizioni 12-15), sia dal file sia calcolato.
                    .guestBirthDate(dataNascita)
                    .guestSesso(guest != null ? guest.getGender() : null)
                    .guestBirthPlace(comuneNascita)
                    .guestBirthBelfiore(belfioreDaCf(cfOspite))
                    .guestDocType(guest != null ? guest.getDocType() : null)
                    .guestDocNumber(numDocumento)
                    .guestCountry(guestCountry)
                    .guestPaeseIso(guestPaeseIso)
                    .guestPaeseNome(cittadinanza != null ? cittadinanza.nome() : null)
                    .guestPaeseNascitaIso(nascita != null ? nascita.iso() : null)
                    .guestPaeseNascitaNome(nascita != null ? nascita.nome() : null)
                    .guestCitta(guestCitta)
                    .ospiteDestinatario(scelta != null ? nomeCompleto(scelta.ospite()) : null)
                    .criterioDestinatario(scelta != null ? scelta.criterio() : null)
                    .numeroOspitiFile(scelta != null ? scelta.numeroOspiti() : null)
                    .propertyCode(struttura)
                    .propertyName(m.propertyName())
                    .fkPropertyId(m.propertyId())
                    .channelCode(origine)
                    .channelName(m.canaleNome())
                    .checkinDate(checkin)
                    .checkoutDate(checkout)
                    .grossAmount(gross)
                    .status(duplicata ? "duplicata" : "nuova")
                    .splitWarnings(warnings)
                    .rawData(raw)
                    .build();

        } catch (Exception e) {
            return errorRowV2(rowNum, externalId, struttura, origine, "Errore parsing: " + e.getMessage());
        }
    }

    private BookingImportPreviewRowDTO errorRowV2(int rowNum, String externalId, String struttura,
                                                  String origine, String msg) {
        return BookingImportPreviewRowDTO.builder()
                .rowNumber(rowNum)
                .externalBookingId(blank(externalId) ? "?" : externalId)
                .propertyCode(struttura)
                .channelCode(origine)
                .status("errore")
                .errorMessage(msg)
                .build();
    }

    /**
     * Flag "tassa inclusa nel lordo" letto dal file: true per true/1/si/sì/yes, false per
     * qualsiasi altro valore esplicito, null se la colonna manca o è vuota. Il null è
     * significativo: distingue "non specificato" da "false esplicito" e fa scattare il
     * default del canale OTA.
     */
    private Boolean flagTassaInclusaDalFile(String valore) {
        if (blank(valore)) return null;
        String v = valore.trim();
        return "true".equalsIgnoreCase(v)
                || "1".equals(v)
                || "si".equalsIgnoreCase(v)
                || "sì".equalsIgnoreCase(v)
                || "yes".equalsIgnoreCase(v);
    }

    /**
     * Flag effettivo: vince il valore esplicito del file (anche false), altrimenti vale il
     * default del canale OTA — es. Airbnb incassa la tassa dentro il lordo, Booking.com no.
     */
    private boolean tassaInclusaEffettiva(Boolean dalFile, CanaleOta canale) {
        if (dalFile != null) return dalFile;
        return canale != null && Boolean.TRUE.equals(canale.getTassaSoggiornoInclusa());
    }

    /** Nome ospite per la fase di confirm: firstName+lastName se presenti, altrimenti guestName precalcolato. */
    private String resolveGuestName(BookingImportRowDTO row) {
        if (!blank(row.getGuestFirstName()) || !blank(row.getGuestLastName())) {
            String name = (orEmpty(row.getGuestFirstName()) + " " + orEmpty(row.getGuestLastName())).trim();
            if (!name.isBlank()) return name;
        }
        return row.getGuestName();
    }

    // ── ospite destinatario e paesi ─────────────────────────────────────────────────

    static final String CRITERIO_UNICO = "unico ospite del file";
    static final String CRITERIO_CLIENTE = "nome uguale al cliente";
    static final String CRITERIO_CAPO_FAMIGLIA = "capo famiglia";
    static final String CRITERIO_CAPO_GRUPPO = "capo gruppo";
    static final String CRITERIO_PRIMO = "primo ospite del file (ripiego)";

    /** Ospite scelto come destinatario, con il criterio usato; ripiego = primo del file. */
    record SceltaDestinatario(GuestData ospite, String criterio, boolean ripiego, int numeroOspiti) {}

    /**
     * Ospite destinatario della fattura tra quelli del file ospiti della stessa prenotazione:
     * <ol>
     *   <li>nome e cognome uguali al "Cliente" del file prenotazioni (senza maiuscole, accenti e
     *       punteggiatura, in qualsiasi ordine);</li>
     *   <li>tipo alloggiato capo famiglia o capo gruppo (anche i codici Alloggiati 17 e 18);</li>
     *   <li>il primo ospite del file (ripiego).</li>
     * </ol>
     * Con un solo ospite è lui, senza ripiego. null se la prenotazione non ha ospiti nel file.
     */
    static SceltaDestinatario scegliDestinatario(List<GuestData> ospiti, String cliente) {
        if (ospiti == null || ospiti.isEmpty()) return null;
        int n = ospiti.size();
        if (n == 1) return new SceltaDestinatario(ospiti.get(0), CRITERIO_UNICO, false, 1);
        String chiaveCliente = chiaveNome(cliente);
        if (chiaveCliente != null) {
            for (GuestData g : ospiti) {
                if (chiaveCliente.equals(chiaveNome(nomeCompleto(g)))) {
                    return new SceltaDestinatario(g, CRITERIO_CLIENTE, false, n);
                }
            }
        }
        for (GuestData g : ospiti) {
            String capo = tipoCapo(g.getTipoAlloggiato());
            if (capo != null) return new SceltaDestinatario(g, capo, false, n);
        }
        return new SceltaDestinatario(ospiti.get(0), CRITERIO_PRIMO, true, n);
    }

    /** "Nome Cognome" dell'ospite del file (vuoto se mancano entrambi). */
    static String nomeCompleto(GuestData g) {
        if (g == null) return null;
        String nome = g.getFirstName() != null ? g.getFirstName().trim() : "";
        String cognome = g.getLastName() != null ? g.getLastName().trim() : "";
        return (nome + " " + cognome).trim();
    }

    /** Testo senza accenti, in minuscolo, con sole lettere e cifre separate da spazi singoli. */
    private static String senzaAccenti(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{Nd}]+", " ")
                .trim();
    }

    /** Chiave di confronto di un nome: parole normalizzate e ordinate. null se vuoto. */
    static String chiaveNome(String nome) {
        if (nome == null) return null;
        String v = senzaAccenti(nome);
        if (v.isEmpty()) return null;
        return Arrays.stream(v.split(" ")).sorted().collect(Collectors.joining(" "));
    }

    /** Criterio "capo famiglia"/"capo gruppo" dal tipo alloggiato, null per gli altri tipi. */
    static String tipoCapo(String tipo) {
        if (tipo == null || tipo.isBlank()) return null;
        String v = senzaAccenti(tipo);
        if (v.equals("17") || v.contains("capo famiglia") || v.contains("capofamiglia")) return CRITERIO_CAPO_FAMIGLIA;
        if (v.equals("18") || v.contains("capo gruppo") || v.contains("capogruppo")) return CRITERIO_CAPO_GRUPPO;
        return null;
    }

    /**
     * Paese del file risolto sulla lookup nazione.
     *
     * @param iso     ISO alpha-2 della nazione attiva (IT per l'Italia), null se storico,
     *                non riconosciuto o senza ISO (Kosovo, Sark)
     * @param codice9 codice a 9 cifre della nazione attiva, null altrimenti
     * @param attiva  trovata tra le nazioni attive
     */
    record PaeseRisolto(String iso, String nome, String codice9, boolean attiva, String avviso) {}

    /**
     * Risolve un paese del file (codice a 9 cifre, ISO, nome italiano o inglese, alias). Gli
     * stati storici non si usano: paese NULL e avviso. Un valore non riconosciuto dà avviso.
     *
     * @param perFattura true per la cittadinanza: avvisa anche dei paesi senza codice ISO,
     *                   per i quali la fattura non potrà essere inviata allo SDI
     */
    private PaeseRisolto risolviPaeseFile(String valore, String etichetta, boolean perFattura) {
        String v = valore.trim();
        Optional<Nazione> trovata = nazioneService.risolviAncheStorici(v);
        if (trovata.isEmpty()) {
            return new PaeseRisolto(null, null, null, false,
                    etichetta + ": valore non riconosciuto ('" + v + "'), paese non assegnato");
        }
        Nazione n = trovata.get();
        if (!Boolean.TRUE.equals(n.getAttivo())) {
            return new PaeseRisolto(null, n.getNomeIt(), null, false,
                    etichetta + ": " + n.getNomeIt() + " è uno stato storico, paese non assegnato");
        }
        String avviso = perFattura && n.getIso2() == null
                ? etichetta + ": " + n.getNomeIt() + " senza codice ISO, la fattura non potrà essere inviata allo SDI"
                : null;
        return new PaeseRisolto(n.getIso2(), n.getNomeIt(), n.getCodice9(), true, avviso);
    }

    // ── lettura tabellare CSV / XLSX / XLS ──────────────────────────────────────────

    private record ParsedTable(List<String> headers, List<Map<String, String>> rows) {}

    private ParsedTable readTable(byte[] content, String fileName, int headerRow) throws IOException, CsvException {
        String lower = fileName != null ? fileName.toLowerCase() : "";
        boolean isExcel = lower.endsWith(".xlsx") || lower.endsWith(".xls");
        return isExcel ? readXlsx(content, headerRow) : readCsv(content, headerRow);
    }

    /**
     * @param headerRow numero di righe da saltare prima dell'header (0 = l'header è la prima riga).
     */
    private ParsedTable readCsv(byte[] content, int headerRow) throws IOException, CsvException {
        int headerIdx = Math.max(0, headerRow);
        try (CSVReader reader = apriCsv(content, headerIdx)) {
            List<String[]> raw = reader.readAll();
            if (raw.size() <= headerIdx) return new ParsedTable(List.of(), List.of());
            List<String> headers = new ArrayList<>();
            for (String h : raw.get(headerIdx)) headers.add(h != null ? h.trim() : "");
            List<Map<String, String>> rows = new ArrayList<>();
            for (int i = headerIdx + 1; i < raw.size(); i++) {
                String[] cols = raw.get(i);
                Map<String, String> m = new LinkedHashMap<>();
                for (int c = 0; c < headers.size(); c++) {
                    m.put(headers.get(c), (c < cols.length && cols[c] != null) ? cols[c].trim() : "");
                }
                rows.add(m);
            }
            return new ParsedTable(headers, rows);
        }
    }

    /**
     * Apre un CSV UTF-8: toglie il BOM (EF BB BF) e usa il separatore rilevato sulla riga
     * dell'header (',' o ';'). Unico punto di apertura dei CSV: readCsv (prenotazioni e
     * ospiti) e preview(). Il BOM va tolto dai byte, prima del parser: né InputStreamReader
     * né trim() lo rimuovono, e davanti a una prima intestazione tra virgolette opencsv non
     * riconoscerebbe più le virgolette.
     *
     * @param headerRow indice (0-based) della riga di intestazione, come in readCsv
     */
    private CSVReader apriCsv(byte[] content, int headerRow) throws IOException {
        int bom = lunghezzaBom(content);
        char sep = rilevaSeparatore(content, bom, headerRow);
        return new CSVReaderBuilder(new InputStreamReader(
                        new ByteArrayInputStream(content, bom, content.length - bom), StandardCharsets.UTF_8))
                .withCSVParser(new CSVParserBuilder().withSeparator(sep).build())
                .build();
    }

    /** 3 se il contenuto inizia con il BOM UTF-8 (EF BB BF), altrimenti 0. */
    private static int lunghezzaBom(byte[] content) {
        return content.length >= 3
                && content[0] == (byte) 0xEF && content[1] == (byte) 0xBB && content[2] == (byte) 0xBF
                ? 3 : 0;
    }

    /**
     * Separatore della riga di intestazione: conta ',' e ';' fuori dalle virgolette (un a-capo
     * dentro le virgolette non chiude la riga). Se il file ha meno righe di headerRow si usa la
     * prima riga. A parità (anche 0 a 0) vince la virgola, il comportamento di prima.
     *
     * @param offset    byte da saltare in testa (BOM)
     * @param headerRow indice (0-based) della riga di intestazione
     */
    private char rilevaSeparatore(byte[] content, int offset, int headerRow) throws IOException {
        int riga = 0;
        int virgole = 0;
        int puntiEVirgola = 0;
        int[] primaRiga = null;          // conteggi della riga 0, per il fallback
        boolean inVirgolette = false;
        boolean precedenteCR = false;    // \r\n conta come un solo a-capo
        try (Reader r = new InputStreamReader(
                new ByteArrayInputStream(content, offset, content.length - offset), StandardCharsets.UTF_8)) {
            int ch;
            while ((ch = r.read()) != -1) {
                if (precedenteCR && ch == '\n') {
                    precedenteCR = false;
                    continue;
                }
                precedenteCR = false;
                if (ch == '"') {
                    inVirgolette = !inVirgolette;   // "" (virgolette raddoppiate) si annulla da solo
                } else if (!inVirgolette) {
                    if (ch == '\n' || ch == '\r') {
                        precedenteCR = ch == '\r';
                        if (riga == 0) primaRiga = new int[]{virgole, puntiEVirgola};
                        if (riga == headerRow) break;
                        riga++;
                        virgole = 0;
                        puntiEVirgola = 0;
                    } else if (ch == ',') {
                        virgole++;
                    } else if (ch == ';') {
                        puntiEVirgola++;
                    }
                }
            }
        }
        // Riga dell'header non raggiunta (file più corto): conteggi della prima riga
        boolean rigaHeaderTrovata = riga == headerRow;
        if (!rigaHeaderTrovata && primaRiga != null) {
            virgole = primaRiga[0];
            puntiEVirgola = primaRiga[1];
        }
        char sep = puntiEVirgola > virgole ? ';' : ',';
        log.debug("BookingImportService.rilevaSeparatore() - headerRow={} rigaHeaderTrovata={} bom={} virgole={} puntiEVirgola={} sep='{}'",
                headerRow, rigaHeaderTrovata, offset > 0, virgole, puntiEVirgola, sep);
        return sep;
    }

    /**
     * @param headerRow indice (0-based) della riga del foglio da usare come header;
     *                  le righe precedenti vengono ignorate, i dati partono dalla successiva.
     */
    private ParsedTable readXlsx(byte[] content, int headerRow) throws IOException {
        // WorkbookFactory riconosce il formato dal contenuto: .xlsx (XSSF) e .xls 97-2003 (HSSF)
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(content))) {
            Sheet sheet = wb.getSheetAt(0);
            // Uno per lettura: DataFormatter non è thread-safe e il service è un singleton
            DataFormatter fmt = new DataFormatter();
            int headerIdx = Math.max(0, headerRow);
            Row headerRowObj = sheet.getRow(headerIdx);
            if (headerRowObj == null) return new ParsedTable(List.of(), List.of());
            List<String> headers = new ArrayList<>();
            int lastCol = headerRowObj.getLastCellNum();
            for (int c = 0; c < lastCol; c++) {
                Cell cell = headerRowObj.getCell(c);
                headers.add(getCellValue(cell, fmt));
            }
            List<Map<String, String>> rows = new ArrayList<>();
            for (int r = headerIdx + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                Map<String, String> m = new LinkedHashMap<>();
                boolean allEmpty = true;
                for (int c = 0; c < headers.size(); c++) {
                    String val = cellToString(row.getCell(c), fmt);
                    if (!val.isEmpty()) allEmpty = false;
                    m.put(headers.get(c), val);
                }
                if (!allEmpty) rows.add(m);
            }
            return new ParsedTable(headers, rows);
        }
    }

    private String cellToString(Cell cell, DataFormatter fmt) {
        if (cell == null) return "";
        // Le date Excel sono celle NUMERIC: vanno intercettate prima di getCellValue(),
        // che altrimenti restituirebbe il numero seriale (es. 46296) invece della data.
        if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            return cell.getLocalDateTimeCellValue().toLocalDate().toString(); // ISO yyyy-MM-dd
        }
        return getCellValue(cell, fmt);
    }

    /** Valore grezzo della cella: logica condivisa con l'import proprietari, vedi ExcelCellUtils. */
    private String getCellValue(Cell cell, DataFormatter fmt) {
        return ExcelCellUtils.getCellValue(cell, fmt);
    }

    // ── mapping suggerito ──────────────────────────────────────────────────────

    private Map<String, String> buildSuggestedMapping(List<String> fileColumns, Map<String, String> expectedHeaders) {
        Map<String, String> suggested = new LinkedHashMap<>();
        for (String col : fileColumns) {
            String norm = normalize(col);
            String field = expectedHeaders.get(norm);
            // Dal secondo tentativo in poi il confronto ignora gli accenti: gli export usano
            // anche l'accento acuto al posto del grave ("Cittá ospite", "Nazionalitá").
            String normSenzaAccenti = senzaDiacritici(norm);
            if (field == null) {
                for (Map.Entry<String, String> e : expectedHeaders.entrySet()) {
                    if (senzaDiacritici(e.getKey()).equals(normSenzaAccenti)) {
                        field = e.getValue();
                        break;
                    }
                }
            }
            if (field == null) {
                // match parziale: l'header atteso è contenuto nel nome colonna (o viceversa).
                // Solo stringhe di almeno 4 caratteri: con chiavi/colonne corte il contains
                // dava falsi positivi ("Paid" → "id" → BOOKING_ID, "In" → "origine").
                for (Map.Entry<String, String> e : expectedHeaders.entrySet()) {
                    String key = senzaDiacritici(e.getKey());
                    if (key.length() >= 4 && normSenzaAccenti.length() >= 4
                            && (normSenzaAccenti.contains(key) || key.contains(normSenzaAccenti))) {
                        field = e.getValue();
                        break;
                    }
                }
            }
            if (field != null && !suggested.containsKey(field)) {
                suggested.put(field, col);
            }
        }
        return suggested;
    }

    private String normalize(String s) {
        return s == null ? "" : s.trim().toLowerCase().replaceAll("\\s+", " ");
    }

    /** Toglie i segni diacritici (à, á → a): solo per confrontare le intestazioni. */
    private static String senzaDiacritici(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    private String mapVal(Map<String, String> row, Map<String, String> mapping, String field) {
        String col = mapping.get(field);
        // Campo non mappato → null, per distinguerlo da una cella mappata ma vuota ("").
        // Senza questa distinzione una colonna non mappata finiva a DB come stringa vuota.
        if (col == null || col.isBlank()) return null;
        String v = row.get(col);
        return v != null ? v.trim() : "";
    }

    private static final DateTimeFormatter[] DATE_FORMATS = {
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy"),
            DateTimeFormatter.ofPattern("d/M/yyyy"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd")
    };

    private LocalDate parseFlexibleDate(String s) {
        if (s == null || s.isBlank()) return null;
        String v = s.trim();
        for (DateTimeFormatter f : DATE_FORMATS) {
            try { return LocalDate.parse(v, f); } catch (DateTimeParseException ignored) { /* prova il prossimo */ }
        }
        throw new IllegalArgumentException("Formato data non riconosciuto: " + s);
    }

    private BigDecimal parseAmount(String s) {
        if (s == null || s.isBlank()) throw new IllegalArgumentException("Importo vuoto");

        // Rimuovi simboli valuta, codici ISO e spazi (incluso U+00A0 non-breaking)
        String v = s.trim()
                .replaceAll("[€$£¥]", "")
                .replaceAll("(?i)\\b(EUR|USD|GBP|CHF|JPY)\\b", "")
                .replaceAll("\\s+", "")
                .replaceAll(" ", "")
                // Apostrofo (anche tipografico ’): prefisso "forza testo" di Excel finito
                // nel valore via CSV/copia-incolla ('1.234,56), o separatore migliaia svizzero (1'234.56)
                .replaceAll("['’]", "")
                .trim();

        if (v.isEmpty()) throw new IllegalArgumentException("Importo non valido: " + s);

        // Determina il formato in base ai separatori presenti
        boolean hasComma = v.contains(",");
        boolean hasDot = v.contains(".");

        if (hasComma && hasDot) {
            // Il separatore che viene ULTIMO è quello decimale
            int lastComma = v.lastIndexOf(',');
            int lastDot = v.lastIndexOf('.');
            if (lastComma > lastDot) {
                // formato europeo: 1.234,56
                v = v.replace(".", "").replace(",", ".");
            } else {
                // formato anglosassone: 1,234.56
                v = v.replace(",", "");
            }
        } else if (hasComma || hasDot) {
            String sep = hasComma ? "," : ".";
            if (v.indexOf(sep) != v.lastIndexOf(sep)) {
                // Stesso separatore ripetuto (1.234.567 / 1,234,567): solo migliaia, senza
                // decimali → intero 1234567.00. Un decimale non può comparire due volte.
                v = v.replace(sep, "");
            } else if (hasComma) {
                // Solo virgola → separatore decimale, es. 380,00
                v = v.replace(",", ".");
            }
            // Solo un punto → già ok
        }

        try {
            return new BigDecimal(v).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Importo non valido: " + s);
        }
    }

    private BigDecimal parseAmountOr(String s, BigDecimal def) {
        try { return parseAmount(s); } catch (Exception e) { return def; }
    }

    private boolean blank(String s) { return s == null || s.isBlank(); }

    private String nullSeBlank(String s) { return blank(s) ? null : s.trim(); }

    /** Paese dal file: null se vuoto o senza lettere né cifre (segnaposto come "." o "-"). */
    private String valorePaese(String s) {
        String v = nullSeBlank(s);
        return v == null || v.codePoints().noneMatch(Character::isLetterOrDigit) ? null : v;
    }

    private String orEmpty(String s) { return s != null ? s : ""; }

    /** Un ospite del file ospiti. Package-private per i test di scegliDestinatario. */
    @lombok.Data
    @lombok.Builder
    static class GuestData {
        private String firstName;
        private String lastName;
        private String birthDate;
        private String gender;
        private String birthPlace;
        private String docType;
        private String docNumber;
        /** Cittadinanza (colonna Nazionalità): fonte di guest_country e del paese della fattura. */
        private String country;
        /** Paese di nascita (colonna Nazione): solo informativo. */
        private String nazioneNascita;
        /** Tipo alloggiato (capo famiglia, capo gruppo, ... o codici 17/18). */
        private String tipoAlloggiato;
        private String citta;
        private String codiceFiscale;
        private String indirizzo;
        private String telefono;
        private String email;
    }

    // ── parsing helpers ──────────────────────────────────────────────────────

    private BookingImportPreviewRowDTO parseRow(String[] cols, int rowNum, Integer tenantId,
            Map<String, Property> propertyByCode, Map<String, CanaleOta> canaleByCode) {
        try {
            if (cols.length < 13) return errorRow(rowNum, cols, "Numero colonne insufficiente");

            String externalId  = col(cols, 0);
            String channelCode = col(cols, 1);
            String propCode    = col(cols, 2);
            String guestName   = col(cols, 3);
            String guestEmail  = col(cols, 4);
            String guestPhone  = col(cols, 5);
            String guestTaxCode= col(cols, 6);
            String checkinStr  = col(cols, 7);
            String checkoutStr = col(cols, 8);
            String nightsStr   = col(cols, 9);
            String guestsStr   = col(cols, 10);
            String status      = col(cols, 11);
            String grossStr    = col(cols, 12);

            if (externalId.isBlank())  return errorRow(rowNum, cols, "external_booking_id mancante");
            if (channelCode.isBlank()) return errorRow(rowNum, cols, "channel_code mancante");
            if (propCode.isBlank())    return errorRow(rowNum, cols, "property_code mancante");
            if (guestName.isBlank())   return errorRow(rowNum, cols, "guest_name mancante");
            if (checkinStr.isBlank())  return errorRow(rowNum, cols, "checkin_date mancante");
            if (checkoutStr.isBlank()) return errorRow(rowNum, cols, "checkout_date mancante");
            if (grossStr.isBlank())    return errorRow(rowNum, cols, "gross_amount mancante");

            LocalDate checkin, checkout;
            try { checkin  = LocalDate.parse(checkinStr);  } catch (DateTimeParseException e) { return errorRow(rowNum, cols, "checkin_date non valida"); }
            try { checkout = LocalDate.parse(checkoutStr); } catch (DateTimeParseException e) { return errorRow(rowNum, cols, "checkout_date non valida"); }

            int nights = nightsStr.isBlank() ? 0 : Integer.parseInt(nightsStr);
            int guests = guestsStr.isBlank() ? 1 : Integer.parseInt(guestsStr);
            BigDecimal gross = new BigDecimal(grossStr);

            // lookup property
            Property property = propertyByCode.get(propCode);
            if (property == null) return errorRow(rowNum, cols, "Immobile '" + propCode + "' non trovato per questo tenant");

            // lookup canale (non bloccante — segnala ma non è errore fatale)
            CanaleOta canale = canaleByCode.get(channelCode.toLowerCase());

            // duplicato? il canale può essere null se il codice non è riconosciuto
            Integer fkCanaleOtaId = canale != null ? canale.getId() : null;
            if (bookingDAO.findByExternalBookingId(externalId, tenantId, fkCanaleOtaId).isPresent()) {
                return BookingImportPreviewRowDTO.builder()
                        .rowNumber(rowNum)
                        .externalBookingId(externalId)
                        .guestName(guestName)
                        .propertyCode(propCode)
                        .propertyName(property.getDisplayName())
                        .channelCode(channelCode)
                        .channelName(canale != null ? canale.getNome() : channelCode)
                        .checkinDate(checkin)
                        .checkoutDate(checkout)
                        .grossAmount(gross)
                        .status("duplicata")
                        .rawData(buildRawDTO(cols))
                        .build();
            }

            return BookingImportPreviewRowDTO.builder()
                    .rowNumber(rowNum)
                    .externalBookingId(externalId)
                    .guestName(guestName)
                    .propertyCode(propCode)
                    .propertyName(property.getDisplayName())
                    .channelCode(channelCode)
                    .channelName(canale != null ? canale.getNome() : channelCode)
                    .checkinDate(checkin)
                    .checkoutDate(checkout)
                    .grossAmount(gross)
                    .status("nuova")
                    .rawData(buildRawDTO(cols))
                    .build();

        } catch (Exception e) {
            return errorRow(rowNum, cols, "Errore parsing: " + e.getMessage());
        }
    }

    private BookingImportRowDTO buildRawDTO(String[] cols) {
        return BookingImportRowDTO.builder()
                .externalBookingId(col(cols, 0))
                .channelCode(col(cols, 1).toLowerCase())
                .propertyCode(col(cols, 2))
                .guestName(col(cols, 3))
                .guestEmail(col(cols, 4))
                .guestPhone(col(cols, 5))
                .guestTaxCode(col(cols, 6))
                .checkinDate(parseDate(col(cols, 7)))
                .checkoutDate(parseDate(col(cols, 8)))
                .nights(parseIntOr(col(cols, 9), 0))
                .guests(parseIntOr(col(cols, 10), 1))
                .status(col(cols, 11))
                .grossAmount(parseDecimalOr(col(cols, 12), BigDecimal.ZERO))
                .otaCommissionAmount(parseDecimalOr(col(cols, 13), BigDecimal.ZERO))
                .cleaningAmount(parseDecimalOr(col(cols, 14), BigDecimal.ZERO))
                .touristTaxAmount(parseDecimalOr(col(cols, 15), BigDecimal.ZERO))
                .touristTaxIncluded(flagTassaInclusaDalFile(col(cols, 16)))
                .currency(col(cols, 17).isBlank() ? "EUR" : col(cols, 17))
                .build();
    }

    private BookingImportPreviewRowDTO errorRow(int rowNum, String[] cols, String msg) {
        return BookingImportPreviewRowDTO.builder()
                .rowNumber(rowNum)
                .externalBookingId(cols.length > 0 ? col(cols, 0) : "?")
                .guestName(cols.length > 3 ? col(cols, 3) : "?")
                .propertyCode(cols.length > 2 ? col(cols, 2) : "?")
                .channelCode(cols.length > 1 ? col(cols, 1) : "?")
                .status("errore")
                .errorMessage(msg)
                .build();
    }

    private String col(String[] cols, int i) {
        return (i < cols.length && cols[i] != null) ? cols[i].trim() : "";
    }

    private LocalDate parseDate(String s) {
        try { return s.isBlank() ? null : LocalDate.parse(s); } catch (Exception e) { return null; }
    }

    /**
     * Data anagrafica dal file ospiti: accetta tutti i formati di DATE_FORMATS
     * (i file OTA usano dd/MM/yyyy) e non solleva eccezioni — un formato non
     * riconosciuto lascia il campo vuoto senza far fallire l'import della riga.
     */
    private LocalDate parseDateSafe(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return parseFlexibleDate(s);
        } catch (Exception e) {
            log.warn("BookingImportService - data anagrafica non riconosciuta: '{}'", s);
            return null;
        }
    }

    /**
     * Sesso dal file ospiti → M/F. I tracciati OTA usano diciture testuali
     * ("Uomo"/"Donna", "Male"/"Female"); la colonna guest_sesso è CHAR(1) e il
     * calcolo del codice fiscale ammette solo M o F.
     */
    /** Codice Belfiore del comune di nascita: posizioni 12-15 del codice fiscale. */
    private String belfioreDaCf(String cf) {
        if (cf == null) return null;
        String v = cf.trim().toUpperCase();
        // Il CF fittizio per stranieri (EST+anno+progressivo) è lungo 16 come uno vero, ma nelle
        // posizioni 12-15 ha cifre del progressivo: estrarle produrrebbe un Belfiore inesistente.
        if (v.startsWith("EST")) return null;
        return v.length() == 16 ? v.substring(11, 15) : null;
    }

    private String normalizzaSesso(String v) {
        if (v == null || v.isBlank()) return null;
        String s = v.trim().toUpperCase();
        if (s.startsWith("M") || s.startsWith("U")) return "M";   // Maschio, Male, Uomo
        if (s.startsWith("F") || s.startsWith("D")) return "F";   // Femmina, Female, Donna
        log.warn("BookingImportService - valore sesso non riconosciuto: '{}'", v);
        return null;
    }

    private int parseIntOr(String s, int def) {
        try { return blank(s) ? def : Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    private BigDecimal parseDecimalOr(String s, BigDecimal def) {
        try { return parseAmount(s); } catch (Exception e) { return def; }
    }

    private BigDecimal orZero(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}
