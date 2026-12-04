package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.dao.BookingDAO;
import it.gavia.sostitutoincloud.dao.BookingSplitEconomicoDAO;
import it.gavia.sostitutoincloud.dao.F24RecordDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentDAO;
import it.gavia.sostitutoincloud.dao.SdiEsitoDAO;
import it.gavia.sostitutoincloud.dao.SettlementDAO;
import it.gavia.sostitutoincloud.dao.StatoDocumentoDAO;
import it.gavia.sostitutoincloud.dao.StatoPrenotazioneDAO;
import it.gavia.sostitutoincloud.dao.TipoDocumentoDAO;
import it.gavia.sostitutoincloud.dto.dashboard.DashboardDTO;
import it.gavia.sostitutoincloud.dto.dashboard.MensileDTO;
import it.gavia.sostitutoincloud.dto.dashboard.SdiRiepilogoDTO;
import it.gavia.sostitutoincloud.model.Booking;
import it.gavia.sostitutoincloud.model.F24Record;
import it.gavia.sostitutoincloud.model.FiscalDocument;
import it.gavia.sostitutoincloud.model.SdiEsito;
import it.gavia.sostitutoincloud.model.Settlement;
import it.gavia.sostitutoincloud.model.StatoDocumento;
import it.gavia.sostitutoincloud.model.TipoDocumento;
import it.gavia.sostitutoincloud.util.TermineReinvioSdi;
import lombok.extern.log4j.Log4j2;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@Log4j2
public class DashboardService {

    private final BookingDAO bookingDAO;
    private final FiscalDocumentDAO fiscalDocumentDAO;
    private final F24RecordDAO f24RecordDAO;
    private final SettlementDAO settlementDAO;
    private final StatoPrenotazioneDAO statoPrenotazioneDAO;
    private final StatoDocumentoDAO statoDocumentoDAO;
    private final BookingSplitEconomicoDAO splitEconomicoDAO;
    private final TipoDocumentoDAO tipoDocumentoDAO;
    private final SdiXmlService sdiXmlService;
    private final SdiEsitoDAO sdiEsitoDAO;
    private final SdiRispostaService sdiRispostaService;

    /** Righe dell'elenco breve della card "Esito KO". */
    static final int MAX_ELENCO_KO = 5;
    /** Primo codice errore nel formato "[codice] descrizione; " di sdi_error_msg. */
    private static final Pattern CODICE_ERRORE = Pattern.compile("\\[([^\\]]+)\\]");

    public DashboardService(BookingDAO bookingDAO,
                            FiscalDocumentDAO fiscalDocumentDAO,
                            F24RecordDAO f24RecordDAO,
                            SettlementDAO settlementDAO,
                            StatoPrenotazioneDAO statoPrenotazioneDAO,
                            StatoDocumentoDAO statoDocumentoDAO,
                            BookingSplitEconomicoDAO splitEconomicoDAO,
                            TipoDocumentoDAO tipoDocumentoDAO,
                            SdiXmlService sdiXmlService,
                            SdiEsitoDAO sdiEsitoDAO,
                            SdiRispostaService sdiRispostaService) {
        this.sdiEsitoDAO = sdiEsitoDAO;
        this.sdiRispostaService = sdiRispostaService;
        this.tipoDocumentoDAO = tipoDocumentoDAO;
        this.sdiXmlService = sdiXmlService;
        this.splitEconomicoDAO = splitEconomicoDAO;
        this.bookingDAO = bookingDAO;
        this.fiscalDocumentDAO = fiscalDocumentDAO;
        this.f24RecordDAO = f24RecordDAO;
        this.settlementDAO = settlementDAO;
        this.statoPrenotazioneDAO = statoPrenotazioneDAO;
        this.statoDocumentoDAO = statoDocumentoDAO;
    }

    /**
     * @param conRiepilogoSdi true solo per TENANT_ADMIN (deciso dal controller): aggiunge il
     *                        blocco "sdi" delle card di fatturazione elettronica
     */
    public DashboardDTO getDashboard(Integer tenantId, boolean conRiepilogoSdi) {
        log.info("DashboardService.getDashboard() - tenantId={} riepilogoSdi={}", tenantId, conRiepilogoSdi);

        List<Booking> allBookings = bookingDAO.findByTenantId(tenantId);

        Map<String, Integer> statoPrenotazioneMap = statoPrenotazioneDAO.findAll().stream()
                .collect(Collectors.toMap(s -> s.getCodice(), s -> s.getId()));

        Map<String, Integer> statoDocumentoMap = statoDocumentoDAO.findAll().stream()
                .collect(Collectors.toMap(s -> s.getCodice(), s -> s.getId()));

        Set<Integer> statiEsclusiIds = Stream.of("doc_issued", "settled", "cancelled", "stornata")
                .map(statoPrenotazioneMap::get)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        LocalDate oggi = LocalDate.now();
        LocalDate penaleThreshold = oggi.minusDays(12);

        int daCompletare = (int) allBookings.stream()
                .filter(b -> !b.getCheckoutDate().isAfter(oggi))
                .filter(b -> !statiEsclusiIds.contains(b.getFkStatoPrenotazioneId()))
                .count();

        int inPenale = (int) allBookings.stream()
                .filter(b -> !b.getCheckoutDate().isAfter(penaleThreshold))
                .filter(b -> !statiEsclusiIds.contains(b.getFkStatoPrenotazioneId()))
                .count();

        List<FiscalDocument> allDocs = fiscalDocumentDAO.findByTenantId(tenantId);
        Map<String, Integer> tipoDocumentoMap = tipoDocumentoDAO.findAll().stream()
                .collect(Collectors.toMap(t -> t.getCodice(), t -> t.getId()));
        Integer tipoFatturaId = tipoDocumentoMap.get("fattura");
        Integer tipoNdcId = tipoDocumentoMap.get("nota_credito");
        Integer statoAnnullataId = statoDocumentoMap.get("annullata");
        Set<Integer> statiInviatiIds = Stream.of("sent_sdi", "accepted")
                .map(statoDocumentoMap::get).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Integer> statiDocPendingIds = Stream.of("draft", "ready")
                .map(statoDocumentoMap::get).filter(Objects::nonNull).collect(Collectors.toSet());

        // A) Prenotazioni da fatturare: regola unica RegolaDaFatturare (stessa del filtro
        //    stati=da_fatturare della lista prenotazioni): ready/doc_issued/settled, check-out
        //    passato, nessuna fattura PM non annullata
        Map<Integer, String> codiceStatoPrenotazione = statoPrenotazioneMap.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getValue, Map.Entry::getKey, (x, y) -> x));
        Set<Integer> bookingConFattura = allDocs.stream()
                .filter(d -> Objects.equals(tipoFatturaId, d.getFkTipoDocumentoId())
                        && !Objects.equals(statoAnnullataId, d.getFkStatoDocumentoId()))
                .map(FiscalDocument::getFkBookingId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        int prenotazioniDaFatturare = (int) allBookings.stream()
                .filter(b -> RegolaDaFatturare.daFatturare(
                        codiceStatoPrenotazione.get(b.getFkStatoPrenotazioneId()),
                        b.getCheckoutDate(), bookingConFattura.contains(b.getId()), oggi))
                .count();

        // B) Fatture da inviare SDI: fatture PM e NDC in draft/ready, escluse le fatture stornate
        //    da una NDC attiva e le NDC su fatture non ancora trasmesse (stesse regole di SdiXmlService)
        Set<Integer> fattureStornateIds = allDocs.stream()
                .filter(d -> Objects.equals(tipoNdcId, d.getFkTipoDocumentoId())
                        && !Objects.equals(statoAnnullataId, d.getFkStatoDocumentoId()))
                .map(FiscalDocument::getFkDocumentoCollegatoId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<Integer> fattureInviateIds = allDocs.stream()
                .filter(d -> Objects.equals(tipoFatturaId, d.getFkTipoDocumentoId())
                        && statiInviatiIds.contains(d.getFkStatoDocumentoId()))
                .map(FiscalDocument::getId)
                .collect(Collectors.toSet());
        // Con invio SDI disabilitato per il tenant la card mostra 0 e "SDI disabilitato"
        boolean sdiAbilitato = sdiXmlService.isSdiAbilitato(tenantId);
        int fattureDaInviareSDI = !sdiAbilitato ? 0 : (int) allDocs.stream()
                .filter(d -> Objects.equals(tipoFatturaId, d.getFkTipoDocumentoId())
                        || Objects.equals(tipoNdcId, d.getFkTipoDocumentoId()))
                .filter(d -> statiDocPendingIds.contains(d.getFkStatoDocumentoId()))
                .filter(d -> !fattureStornateIds.contains(d.getId()))
                .filter(d -> !Objects.equals(tipoNdcId, d.getFkTipoDocumentoId())
                        || (d.getFkDocumentoCollegatoId() != null
                            && fattureInviateIds.contains(d.getFkDocumentoCollegatoId())))
                .count();

        List<F24Record> allF24 = f24RecordDAO.findByTenantId(tenantId);
        int f24DaGenerare = (int) allF24.stream()
                .filter(f -> "draft".equals(f.getStato()) || "ready".equals(f.getStato()))
                .count();

        List<Settlement> allSettlements = settlementDAO.findByTenantId(tenantId);
        int liquidazioniPending = (int) allSettlements.stream()
                .filter(s -> "pending".equals(s.getStato()) || "calculated".equals(s.getStato()))
                .count();

        YearMonth currentMonth = YearMonth.now();
        YearMonth prevMonth = currentMonth.minusMonths(1);

        // Ricavi e grafico: escluse le prenotazioni stornate (NDC) e cancellate, come la
        // provvigione PM (query separata sullo split)
        Set<Integer> statiNonRicaviIds = Stream.of("stornata", "cancelled")
                .map(statoPrenotazioneMap::get)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        List<Booking> bookingsRicavi = allBookings.stream()
                .filter(b -> !statiNonRicaviIds.contains(b.getFkStatoPrenotazioneId()))
                .collect(Collectors.toList());

        BigDecimal ricaviMeseCorrente = bookingsRicavi.stream()
                .filter(b -> YearMonth.from(b.getCheckinDate()).equals(currentMonth))
                .map(Booking::getGrossAmount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal ricaviMesePrecedente = bookingsRicavi.stream()
                .filter(b -> YearMonth.from(b.getCheckinDate()).equals(prevMonth))
                .map(Booking::getGrossAmount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        DateTimeFormatter monthFormatter = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ITALIAN);
        DateTimeFormatter keyFormatter = DateTimeFormatter.ofPattern("yyyy-MM");
        // Provvigione PM imponibile dallo split, escluse stornate/cancellate: una query per i 12 mesi
        Map<YearMonth, BigDecimal> provvigioniPm = splitEconomicoDAO.sumProvvigionePmPerMese(
                tenantId, currentMonth.minusMonths(11), currentMonth.plusMonths(1));
        List<MensileDTO> ricaviUltimi12Mesi = new ArrayList<>();
        for (int i = 11; i >= 0; i--) {
            YearMonth month = currentMonth.minusMonths(i);
            List<Booking> monthBookings = bookingsRicavi.stream()
                    .filter(b -> YearMonth.from(b.getCheckinDate()).equals(month))
                    .collect(Collectors.toList());

            String meseLabel = month.format(monthFormatter);
            meseLabel = meseLabel.substring(0, 1).toUpperCase() + meseLabel.substring(1);

            BigDecimal ricaviPm = provvigioniPm.getOrDefault(month, BigDecimal.ZERO);
            BigDecimal ricaviOw = monthBookings.stream()
                    .map(Booking::getOwnerNetAmount).filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal commissioni = monthBookings.stream()
                    .map(Booking::getOtaCommissionAmount).filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal ritenute = monthBookings.stream()
                    .map(Booking::getWithholdingAmount).filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            ricaviUltimi12Mesi.add(MensileDTO.builder()
                    .mese(meseLabel)
                    .meseKey(month.format(keyFormatter))
                    .ricaviPm(ricaviPm)
                    .ricaviOw(ricaviOw)
                    .commissioni(commissioni)
                    .ritenute(ritenute)
                    .build());
        }

        return DashboardDTO.builder()
                .bookingsDaCompletare(daCompletare)
                .bookingsInPenale(inPenale)
                .prenotazioniDaFatturare(prenotazioniDaFatturare)
                .fattureDaInviareSDI(fattureDaInviareSDI)
                .sdiAbilitato(sdiAbilitato)
                .f24DaGenerare(f24DaGenerare)
                .liquidazioniPending(liquidazioniPending)
                .ricaviMeseCorrente(ricaviMeseCorrente)
                .ricaviMesePrecedente(ricaviMesePrecedente)
                .ricaviUltimi12Mesi(ricaviUltimi12Mesi)
                .sdi(conRiepilogoSdi ? riepilogoSdi(tenantId, allDocs, oggi) : null)
                .build();
    }

    /**
     * Card di fatturazione elettronica, calcolate in memoria sui documenti del tenant già letti
     * (nessuna query per documento). Fatture PM e note di credito, ciascuna una volta; ricevute
     * escluse (non vanno allo SDI), annullati esclusi dal loro stato.
     * - In attesa: sent_sdi, qualsiasi anno.
     * - Esito OK: accepted (RC e MC) con data di emissione nell'anno corrente, come la lista.
     * - Esito KO: rejected + error, qualsiasi anno; termine di reinvio solo per rejected.
     */
    SdiRiepilogoDTO riepilogoSdi(Integer tenantId, List<FiscalDocument> docs, LocalDate oggi) {
        Map<Integer, String> statoPerId = statoDocumentoDAO.findAll().stream()
                .collect(Collectors.toMap(StatoDocumento::getId, StatoDocumento::getCodice));
        Map<Integer, String> tipoPerId = tipoDocumentoDAO.findAll().stream()
                .collect(Collectors.toMap(TipoDocumento::getId, TipoDocumento::getCodice));
        Integer esitoMcId = sdiEsitoDAO.findByCodice("MC").map(SdiEsito::getId).orElse(null);

        List<FiscalDocument> sdiDocs = docs.stream()
                .filter(d -> Set.of("fattura", "nota_credito").contains(tipoPerId.get(d.getFkTipoDocumentoId())))
                .toList();

        List<FiscalDocument> inAttesa = sdiDocs.stream()
                .filter(d -> "sent_sdi".equals(statoPerId.get(d.getFkStatoDocumentoId()))).toList();
        int manuali = (int) inAttesa.stream()
                .filter(d -> d.getSdiProgressivo() == null || d.getSdiProgressivo().isBlank()).count();
        Integer piuVecchio = inAttesa.stream()
                .map(FiscalDocument::getSdiSentAt).filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .map(t -> (int) ChronoUnit.DAYS.between(t.toLocalDate(), oggi))
                .orElse(null);

        List<FiscalDocument> accettati = sdiDocs.stream()
                .filter(d -> "accepted".equals(statoPerId.get(d.getFkStatoDocumentoId())))
                .filter(d -> d.getIssueDate() != null && d.getIssueDate().getYear() == oggi.getYear())
                .toList();
        int mc = (int) accettati.stream()
                .filter(d -> esitoMcId != null && esitoMcId.equals(d.getFkSdiEsitoId())).count();

        List<SdiRiepilogoDTO.KoDTO> ko = sdiDocs.stream()
                .filter(d -> Set.of("rejected", "error").contains(statoPerId.get(d.getFkStatoDocumentoId())))
                .map(d -> rigaKo(d, statoPerId.get(d.getFkStatoDocumentoId()), tipoPerId.get(d.getFkTipoDocumentoId()), oggi))
                .sorted(ORDINE_KO)
                .toList();

        SdiRispostaService.NonAbbinati nonAbbinati = sdiRispostaService.nonAbbinatiDelTenant(tenantId);

        return SdiRiepilogoDTO.builder()
                .inAttesa(inAttesa.size())
                .inAttesaManuali(manuali)
                .inAttesaPiuVecchioGiorni(piuVecchio)
                .anno(oggi.getYear())
                .accettatiAnno(accettati.size())
                .mancataConsegnaAnno(mc)
                .ko(ko.size())
                .koUrgenti((int) ko.stream().filter(SdiRiepilogoDTO.KoDTO::isUrgente).count())
                .koElenco(ko.subList(0, Math.min(MAX_ELENCO_KO, ko.size())))
                .giorniTermine(TermineReinvioSdi.GIORNI_TERMINE)
                .sogliaUrgenza(TermineReinvioSdi.SOGLIA_URGENZA)
                .unitaGiorni(TermineReinvioSdi.unita())
                .nonAbbinati(nonAbbinati.numero())
                .nonAbbinatiUltimo(nonAbbinati.ultimo())
                .build();
    }

    /**
     * Ordine dell'elenco KO: prima gli scarti con termine (rimanenti crescenti, superati in
     * testa), poi gli altri dal più vecchio; a parità il numero documento.
     */
    private static final Comparator<SdiRiepilogoDTO.KoDTO> ORDINE_KO = Comparator
            .comparing((SdiRiepilogoDTO.KoDTO k) -> k.getGiorniRimanenti() == null)
            .thenComparing(SdiRiepilogoDTO.KoDTO::getGiorniRimanenti, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(SdiRiepilogoDTO.KoDTO::getDataScarto, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(SdiRiepilogoDTO.KoDTO::getDocumentNumber, Comparator.nullsLast(Comparator.naturalOrder()));

    private SdiRiepilogoDTO.KoDTO rigaKo(FiscalDocument d, String stato, String tipo, LocalDate oggi) {
        LocalDate data = d.getSdiEsitoAt() != null ? d.getSdiEsitoAt().toLocalDate() : null;
        String codice = null;
        if ("rejected".equals(stato) && d.getSdiErrorMsg() != null) {
            Matcher m = CODICE_ERRORE.matcher(d.getSdiErrorMsg());
            if (m.find()) codice = m.group(1).trim();
        }
        boolean conTermine = "rejected".equals(stato) && data != null;
        return SdiRiepilogoDTO.KoDTO.builder()
                .documentId(d.getId())
                .documentNumber(d.getDocumentNumber())
                .tipoDocumento(tipo)
                .stato(stato)
                .codiceErrore(codice)
                .dataScarto(data)
                .giorniTrascorsi(data != null ? TermineReinvioSdi.giorniTrascorsi(data, oggi) : null)
                .giorniRimanenti(conTermine ? TermineReinvioSdi.giorniRimanenti(data, oggi) : null)
                .scadenza(conTermine ? TermineReinvioSdi.scadenza(data) : null)
                .urgente(conTermine && TermineReinvioSdi.urgente(data, oggi))
                .build();
    }
}
