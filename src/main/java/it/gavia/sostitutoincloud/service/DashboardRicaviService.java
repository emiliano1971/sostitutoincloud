package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.dao.BookingDAO;
import it.gavia.sostitutoincloud.dao.BookingSplitEconomicoDAO;
import it.gavia.sostitutoincloud.dao.FiscalDocumentDAO;
import it.gavia.sostitutoincloud.dao.StatoDocumentoDAO;
import it.gavia.sostitutoincloud.dao.StatoPrenotazioneDAO;
import it.gavia.sostitutoincloud.dao.TenantSettingsDAO;
import it.gavia.sostitutoincloud.dao.TipoDocumentoDAO;
import it.gavia.sostitutoincloud.dao.WithholdingLedgerDAO;
import it.gavia.sostitutoincloud.dto.dashboard.RicaviDTO;
import it.gavia.sostitutoincloud.dto.dashboard.RicaviMeseDTO;
import it.gavia.sostitutoincloud.dto.dashboard.SerieRicaviDTO;
import it.gavia.sostitutoincloud.model.Booking;
import it.gavia.sostitutoincloud.model.FiscalDocument;
import it.gavia.sostitutoincloud.model.RicaviVoceMese;
import it.gavia.sostitutoincloud.model.RitenuteMese;
import it.gavia.sostitutoincloud.model.TenantSettings;
import lombok.extern.log4j.Log4j2;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Grafico "Ricavi" della dashboard del tenant con due viste confrontabili.
 *
 * <p><b>Documenti emessi</b> (default): stesso criterio di F24, liquidazioni e CU, cioè il mese
 * di emissione del documento.
 * <ul>
 *   <li>Ricavi OW: imponibile delle ricevute non annullate, per issue_date. Non dal registro
 *       ritenute: la sua riga non è garantita per ogni ricevuta.</li>
 *   <li>Ritenute: registro ritenute per periodo di competenza (= mese della ricevuta), senza le
 *       sole righe stornate; i crediti d'imposta da NDC (negativi), compensati o no, nel mese
 *       della NDC, così il mese non cambia quando il credito viene usato in un F24; le
 *       ritenute di ricevute annullate restano, come nell'F24, e sono segnalate a parte.</li>
 *   <li>Provvigione, commissioni OTA, pulizie, altri riaddebiti: voci delle fatture PM non
 *       annullate per issue_date, meno le righe delle NDC non annullate nel mese della NDC.</li>
 * </ul>
 *
 * <p><b>Prenotazioni (check-in)</b>: per mese di check-in, stornate e cancellate escluse.
 * Ricavi OW e ritenute dalla prenotazione come prima; le voci dallo split con le stesse regole di
 * imponibile e IVA della fattura PM, così le due viste si confrontano sulla stessa base.
 *
 * <p>Calcolo con query di aggregazione limitate ai mesi mostrati; le prenotazioni (OW, ritenute,
 * conteggi "senza documento") in memoria come il resto della dashboard.
 */
@Service
@Log4j2
public class DashboardRicaviService {

    public static final String PERIODO_12_MESI = "12m";
    static final String REGIME_FORFETTARIO = "RF19";
    private static final DateTimeFormatter MESE_LABEL = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ITALIAN);
    private static final DateTimeFormatter MESE_KEY = DateTimeFormatter.ofPattern("yyyy-MM");

    private final BookingDAO bookingDAO;
    private final FiscalDocumentDAO fiscalDocumentDAO;
    private final WithholdingLedgerDAO withholdingLedgerDAO;
    private final BookingSplitEconomicoDAO splitEconomicoDAO;
    private final StatoPrenotazioneDAO statoPrenotazioneDAO;
    private final StatoDocumentoDAO statoDocumentoDAO;
    private final TipoDocumentoDAO tipoDocumentoDAO;
    private final TenantSettingsDAO tenantSettingsDAO;

    public DashboardRicaviService(BookingDAO bookingDAO,
                                  FiscalDocumentDAO fiscalDocumentDAO,
                                  WithholdingLedgerDAO withholdingLedgerDAO,
                                  BookingSplitEconomicoDAO splitEconomicoDAO,
                                  StatoPrenotazioneDAO statoPrenotazioneDAO,
                                  StatoDocumentoDAO statoDocumentoDAO,
                                  TipoDocumentoDAO tipoDocumentoDAO,
                                  TenantSettingsDAO tenantSettingsDAO) {
        this.bookingDAO = bookingDAO;
        this.fiscalDocumentDAO = fiscalDocumentDAO;
        this.withholdingLedgerDAO = withholdingLedgerDAO;
        this.splitEconomicoDAO = splitEconomicoDAO;
        this.statoPrenotazioneDAO = statoPrenotazioneDAO;
        this.statoDocumentoDAO = statoDocumentoDAO;
        this.tipoDocumentoDAO = tipoDocumentoDAO;
        this.tenantSettingsDAO = tenantSettingsDAO;
    }

    /** Mesi [da, a] inclusi del periodo richiesto. */
    record Intervallo(YearMonth da, YearMonth a) {
        LocalDate inizio() { return da.atDay(1); }
        /** Primo giorno dopo l'ultimo mese (estremo escluso delle query). */
        LocalDate fineEsclusa() { return a.plusMonths(1).atDay(1); }
    }

    /**
     * @param periodo "12m" o null = ultimi 12 mesi fino al mese corrente; "yyyy" = anno solare
     * @throws IllegalArgumentException periodo non valido
     */
    static Intervallo intervallo(String periodo, YearMonth meseCorrente) {
        if (periodo == null || periodo.isBlank() || PERIODO_12_MESI.equalsIgnoreCase(periodo.trim())) {
            return new Intervallo(meseCorrente.minusMonths(11), meseCorrente);
        }
        String p = periodo.trim();
        if (p.matches("\\d{4}")) {
            int anno = Integer.parseInt(p);
            if (anno >= 2000 && anno <= 2100) {
                return new Intervallo(YearMonth.of(anno, 1), YearMonth.of(anno, 12));
            }
        }
        throw new IllegalArgumentException("Periodo non valido: " + periodo + " (atteso 12m oppure un anno, es. 2026)");
    }

    public RicaviDTO getRicavi(Integer tenantId, String periodo) {
        return getRicavi(tenantId, periodo, YearMonth.now());
    }

    RicaviDTO getRicavi(Integer tenantId, String periodo, YearMonth meseCorrente) {
        Intervallo iv = intervallo(periodo, meseCorrente);
        String periodoNorm = periodo == null || periodo.isBlank() ? PERIODO_12_MESI : periodo.trim().toLowerCase(Locale.ROOT);
        boolean forfettario = tenantSettingsDAO.findByTenantId(tenantId)
                .map(TenantSettings::getRegimeFiscalePm)
                .map(REGIME_FORFETTARIO::equals)
                .orElse(false);
        log.info("DashboardRicaviService.getRicavi() - tenantId={} periodo={} {}..{} forfettario={}",
                tenantId, periodoNorm, iv.da(), iv.a(), forfettario);

        // ── Vista "Documenti emessi" ──
        Map<YearMonth, BigDecimal> ricevute = fiscalDocumentDAO.sumRicevutePerMese(tenantId, iv.inizio(), iv.fineEsclusa());
        Map<YearMonth, RitenuteMese> ritenute = withholdingLedgerDAO
                .sumRitenutePerMese(tenantId, iv.da(), iv.a().plusMonths(1)).stream()
                .collect(Collectors.toMap(RitenuteMese::mese, Function.identity()));
        List<RicaviVoceMese> vociDocumenti = new ArrayList<>(
                fiscalDocumentDAO.findVociFatturePerMese(tenantId, iv.inizio(), iv.fineEsclusa()));
        vociDocumenti.addAll(fiscalDocumentDAO.findVociNdcPerMese(tenantId, iv.inizio(), iv.fineEsclusa()));

        // ── Vista "Prenotazioni (check-in)" ──
        Map<Integer, String> codiceStatoPren = statoPrenotazioneDAO.findAll().stream()
                .collect(Collectors.toMap(s -> s.getId(), s -> s.getCodice()));
        List<Booking> bookings = bookingDAO.findByTenantId(tenantId).stream()
                .filter(b -> b.getCheckinDate() != null)
                .filter(b -> !iv.inizio().isAfter(b.getCheckinDate()) && b.getCheckinDate().isBefore(iv.fineEsclusa()))
                .toList();
        List<RicaviVoceMese> vociPrenotazioni = splitEconomicoDAO
                .findVociPerMeseCheckin(tenantId, iv.inizio(), iv.fineEsclusa(), forfettario);

        // Documenti attivi per prenotazione, per i conteggi "senza ricevuta / senza fattura"
        Map<Integer, String> codiceTipo = tipoDocumentoDAO.findAll().stream()
                .collect(Collectors.toMap(t -> t.getId(), t -> t.getCodice()));
        Map<Integer, String> codiceStatoDoc = statoDocumentoDAO.findAll().stream()
                .collect(Collectors.toMap(s -> s.getId(), s -> s.getCodice()));
        Set<Integer> conRicevuta = new HashSet<>();
        Set<Integer> conFattura = new HashSet<>();
        for (FiscalDocument d : fiscalDocumentDAO.findByTenantId(tenantId)) {
            if (d.getFkBookingId() == null || "annullata".equals(codiceStatoDoc.get(d.getFkStatoDocumentoId()))) continue;
            String tipo = codiceTipo.get(d.getFkTipoDocumentoId());
            if ("ricevuta".equals(tipo)) conRicevuta.add(d.getFkBookingId());
            if ("fattura".equals(tipo)) conFattura.add(d.getFkBookingId());
        }

        Map<YearMonth, Accumulo> docs = new HashMap<>();
        Map<YearMonth, Accumulo> pren = new HashMap<>();
        vociDocumenti.forEach(v -> docs.computeIfAbsent(v.mese(), k -> new Accumulo()).aggiungiVoce(v));
        vociPrenotazioni.forEach(v -> pren.computeIfAbsent(v.mese(), k -> new Accumulo()).aggiungiVoce(v));
        Map<YearMonth, Map<Integer, BigDecimal[]>> quadratura = quadraturaPerMese(vociDocumenti);

        Map<YearMonth, int[]> senza = new HashMap<>();   // [senzaRicevuta, senzaFattura, senzaDocumento]
        Set<String> entrambi = Set.of(RegolaSenzaDocumento.SENZA_RICEVUTA, RegolaSenzaDocumento.SENZA_FATTURA);
        for (Booking b : bookings) {
            String stato = codiceStatoPren.get(b.getFkStatoPrenotazioneId());
            if (RegolaSenzaDocumento.STATI_ESCLUSI.contains(stato)) continue;
            YearMonth m = YearMonth.from(b.getCheckinDate());
            Accumulo a = pren.computeIfAbsent(m, k -> new Accumulo());
            a.ricaviOw = a.ricaviOw.add(nz(b.getOwnerNetAmount()));
            a.ritenute = a.ritenute.add(nz(b.getWithholdingAmount()));
            boolean ric = conRicevuta.contains(b.getId());
            boolean fat = conFattura.contains(b.getId());
            int[] c = senza.computeIfAbsent(m, k -> new int[3]);
            if (RegolaSenzaDocumento.corrisponde(Set.of(RegolaSenzaDocumento.SENZA_RICEVUTA), stato, ric, fat)) c[0]++;
            if (RegolaSenzaDocumento.corrisponde(Set.of(RegolaSenzaDocumento.SENZA_FATTURA), stato, ric, fat)) c[1]++;
            if (RegolaSenzaDocumento.corrisponde(entrambi, stato, ric, fat)) c[2]++;
        }

        List<RicaviMeseDTO> mesi = new ArrayList<>();
        for (YearMonth m = iv.da(); !m.isAfter(iv.a()); m = m.plusMonths(1)) {
            Accumulo d = docs.getOrDefault(m, new Accumulo());
            d.ricaviOw = nz(ricevute.get(m));
            RitenuteMese rit = ritenute.get(m);
            d.ritenute = rit != null ? nz(rit.ritenute()) : BigDecimal.ZERO;
            SerieRicaviDTO serieDoc = d.serie();
            SerieRicaviDTO seriePren = pren.getOrDefault(m, new Accumulo()).serie();
            int[] c = senza.getOrDefault(m, new int[3]);

            int nonQuadrati = 0;
            BigDecimal diffQuadratura = BigDecimal.ZERO;
            for (BigDecimal[] q : quadratura.getOrDefault(m, Map.of()).values()) {
                BigDecimal diff = q[0].subtract(q[1]);
                if (diff.signum() != 0) {
                    nonQuadrati++;
                    diffQuadratura = diffQuadratura.add(diff);
                }
            }
            if (nonQuadrati > 0) {
                log.warn("DashboardRicaviService - tenantId={} mese={} {} documenti con voci che non quadrano "
                        + "con l'imponibile (differenza {})", tenantId, m, nonQuadrati, diffQuadratura);
            }

            String label = m.format(MESE_LABEL);
            mesi.add(RicaviMeseDTO.builder()
                    .meseKey(m.format(MESE_KEY))
                    .mese(label.substring(0, 1).toUpperCase(Locale.ITALIAN) + label.substring(1))
                    .documenti(serieDoc)
                    .prenotazioni(seriePren)
                    .differenza(serieDoc.meno(seriePren))
                    .prenotazioniSenzaRicevuta(c[0])
                    .prenotazioniSenzaFattura(c[1])
                    .prenotazioniSenzaDocumento(c[2])
                    .rettificheNdc(d.rettificheNdc)
                    .ritenuteRicevuteAnnullate(rit != null ? nz(rit.ritenuteRicevuteAnnullate()) : BigDecimal.ZERO)
                    .ricevuteAnnullateConRitenuta(rit != null ? rit.ricevuteAnnullate() : 0)
                    .documentiNonQuadrati(nonQuadrati)
                    .differenzaQuadratura(diffQuadratura)
                    .build());
        }

        return RicaviDTO.builder()
                .periodo(periodoNorm)
                .da(iv.da().format(MESE_KEY))
                .a(iv.a().format(MESE_KEY))
                .anniDisponibili(fiscalDocumentDAO.findAnniEmissione(tenantId))
                .forfettario(forfettario)
                .mesi(mesi)
                .build();
    }

    /**
     * Per ogni mese e documento: [imponibile del documento, somma delle voci soggette]. Le voci
     * fuori campo non fanno parte dell'imponibile del documento e restano fuori dalla somma.
     */
    private static Map<YearMonth, Map<Integer, BigDecimal[]>> quadraturaPerMese(List<RicaviVoceMese> voci) {
        Map<YearMonth, Map<Integer, BigDecimal[]>> result = new HashMap<>();
        for (RicaviVoceMese v : voci) {
            BigDecimal[] q = result.computeIfAbsent(v.mese(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(v.docId(), k -> new BigDecimal[]{nz(v.docImponibile()), BigDecimal.ZERO});
            if (!v.fuoriCampo()) {
                q[1] = q[1].add(nz(v.imponibile()));
            }
        }
        return result;
    }

    /** Somme di un mese per una vista. */
    private static final class Accumulo {
        BigDecimal ricaviOw = BigDecimal.ZERO;
        BigDecimal ritenute = BigDecimal.ZERO;
        BigDecimal provvigioneImp = BigDecimal.ZERO;
        BigDecimal provvigioneIva = BigDecimal.ZERO;
        BigDecimal commissioniOta = BigDecimal.ZERO;
        BigDecimal pulizie = BigDecimal.ZERO;
        BigDecimal altri = BigDecimal.ZERO;
        BigDecimal rettificheNdc = BigDecimal.ZERO;

        void aggiungiVoce(RicaviVoceMese v) {
            BigDecimal imp = nz(v.imponibile());
            String tipo = v.tipoVoce();
            if (tipo == null) {
                // Righe NDC senza voce di split; per le fatture senza voci l'importo è 0
                rettificheNdc = rettificheNdc.add(imp);
                return;
            }
            switch (tipo) {
                case "commissione_pm" -> {
                    provvigioneImp = provvigioneImp.add(imp);
                    provvigioneIva = provvigioneIva.add(nz(v.iva()));
                }
                case "commissione_ota" -> commissioniOta = commissioniOta.add(imp);
                case "pulizie", "cambio_biancheria" -> pulizie = pulizie.add(imp);
                default -> altri = altri.add(imp);
            }
        }

        SerieRicaviDTO serie() {
            return SerieRicaviDTO.builder()
                    .ricaviOw(ricaviOw).ritenute(ritenute)
                    .provvigionePmImponibile(provvigioneImp).provvigionePmIva(provvigioneIva)
                    .commissioniOta(commissioniOta).pulizie(pulizie).altriRiaddebiti(altri)
                    .build();
        }
    }

    private static BigDecimal nz(BigDecimal v) {
        return Objects.requireNonNullElse(v, BigDecimal.ZERO);
    }
}
