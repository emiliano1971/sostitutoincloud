package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService.CustomUserDetails;
import it.gavia.sostitutoincloud.dao.FiscalDocumentDAO;
import it.gavia.sostitutoincloud.dao.WithholdingLedgerDAO;
import it.gavia.sostitutoincloud.dto.fiscal.CreditoCompensazioneRequest;
import it.gavia.sostitutoincloud.model.WithholdingLedger;
import it.gavia.sostitutoincloud.dto.booking.BookingFilterDTO;
import it.gavia.sostitutoincloud.dto.booking.BookingListDTO;
import it.gavia.sostitutoincloud.dto.dashboard.RicaviDTO;
import it.gavia.sostitutoincloud.dto.dashboard.RicaviMeseDTO;
import it.gavia.sostitutoincloud.dto.dashboard.SerieRicaviDTO;
import it.gavia.sostitutoincloud.dto.fiscal.F24GenerazioneResultDTO;
import it.gavia.sostitutoincloud.dto.settlement.SettlementCalcolaRequestDTO;
import it.gavia.sostitutoincloud.dto.settlement.SettlementCalcolaResultDTO;
import it.gavia.sostitutoincloud.dto.settlement.SettlementListDTO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Grafico ricavi della dashboard (DashboardRicaviService) con le due viste "Documenti emessi" e
 * "Prenotazioni (check-in)". Ogni test crea un tenant suo dentro la transazione (annullata da
 * @Transactional): i dati reali dei tenant 1 e 9 non entrano nei totali e non vengono toccati.
 * Coerenza con F24 e liquidazione verificata con i service reali sullo stesso mese.
 */
@SpringBootTest
@ActiveProfiles("local")
@Transactional
class DashboardRicaviTest {

    private static final BigDecimal IVA22 = new BigDecimal("0.22");
    private static final BigDecimal RIT21 = new BigDecimal("0.21");
    private static final YearMonth DIC_2026 = YearMonth.of(2026, 12);

    @Autowired DashboardRicaviService service;
    @Autowired BookingService bookingService;
    @Autowired F24Service f24Service;
    @Autowired SettlementService settlementService;
    @Autowired DocumentDataModificaService dataModificaService;
    @Autowired WithholdingLedgerService withholdingLedgerService;
    @Autowired WithholdingLedgerDAO withholdingLedgerDAO;
    @Autowired FiscalDocumentDAO fiscalDocumentDAO;
    @Autowired JdbcTemplate jdbc;

    private int tenantId;
    private int ownerId;
    private int propertyId;
    private int numero;

    @AfterEach
    void esci() {
        SecurityContextHolder.clearContext();
    }

    // ── fixture ──────────────────────────────────────────────────────────────

    private void nuovoTenant(String regime) {
        String suffisso = UUID.randomUUID().toString().substring(0, 8);
        tenantId = jdbc.queryForObject("INSERT INTO tenant (legal_name, display_name, administrative_email, tax_code, "
                + "legal_address) VALUES (?, ?, 'a@test.it', ?, 'Via Prova 1') RETURNING id", Integer.class,
                "Test ricavi " + suffisso, "Test ricavi " + suffisso, "TR" + suffisso);
        jdbc.update("INSERT INTO tenant_settings (fk_tenant_id, regime_fiscale_pm) VALUES (?, ?)", tenantId, regime);
        ownerId = jdbc.queryForObject("INSERT INTO owner_profile (fk_tenant_id, tax_code, first_name, last_name) "
                + "VALUES (?, 'RSSMRA80A01H501U', 'Mario', 'Rossi') RETURNING id", Integer.class, tenantId);
        propertyId = jdbc.queryForObject("INSERT INTO property (fk_tenant_id, fk_owner_id, display_name, internal_code, "
                + "region, city, address) VALUES (?, ?, 'Casa test', ?, 'Lazio', 'Roma', 'Via Prova 2') RETURNING id",
                Integer.class, tenantId, ownerId, "CT-" + suffisso);
        CustomUserDetails utente = new CustomUserDetails("admin@casavacanze.it", "",
                List.of(new SimpleGrantedAuthority("ROLE_TENANT_ADMIN")), tenantId, 1, null, true, false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(utente, null, utente.getAuthorities()));
    }

    private int idLookup(String tabella, String codice) {
        return jdbc.queryForObject("SELECT id FROM " + tabella + " WHERE codice = ?", Integer.class, codice);
    }

    private int booking(LocalDate checkin, LocalDate checkout, BigDecimal canone, BigDecimal ritenuta, String stato) {
        int notti = (int) (checkout.toEpochDay() - checkin.toEpochDay());
        return jdbc.queryForObject("INSERT INTO booking (fk_tenant_id, fk_property_id, fk_owner_id, guest_name, "
                + "checkin_date, checkout_date, nights, guests, gross_amount, owner_net_amount, withholding_amount, "
                + "fk_stato_prenotazione_id) VALUES (?, ?, ?, 'Ospite test', ?, ?, ?, 2, ?, ?, ?, ?) RETURNING id",
                Integer.class, tenantId, propertyId, ownerId, checkin, checkout, notti, canone.add(new BigDecimal("100")),
                canone, ritenuta, idLookup("stato_prenotazione", stato));
    }

    /** Voce dello split; IVA 22% salvo aliquota 0. Ritorna l'id. */
    private int voce(int bookingId, String tipo, String imponibile, boolean conIva) {
        BigDecimal imp = new BigDecimal(imponibile);
        BigDecimal importo = conIva ? imp.add(imp.multiply(IVA22).setScale(2, RoundingMode.HALF_UP)) : imp;
        return voce(bookingId, tipo, imp, importo, conIva ? new BigDecimal("22") : BigDecimal.ZERO);
    }

    private int voce(int bookingId, String tipo, BigDecimal imponibile, BigDecimal importo, BigDecimal aliquota) {
        return jdbc.queryForObject("INSERT INTO booking_split_economico (fk_booking_id, fk_tenant_id, tipo_voce, "
                + "descrizione, imponibile, importo, aliquota_iva, include_in_fattura_pm) VALUES (?, ?, ?, ?, ?, ?, ?, TRUE) "
                + "RETURNING id", Integer.class, bookingId, tenantId, tipo, tipo, imponibile, importo, aliquota);
    }

    private int documento(int bookingId, String tipo, String stato, LocalDate data, BigDecimal imponibile,
                          BigDecimal iva, BigDecimal aliquotaIva, BigDecimal ritenuta) {
        String prefisso = switch (tipo) { case "fattura" -> "FT"; case "ricevuta" -> "RIC"; default -> "NC"; };
        return jdbc.queryForObject("INSERT INTO fiscal_document (fk_tenant_id, fk_booking_id, fk_owner_id, "
                + "fk_tipo_documento_id, document_number, issue_date, recipient_name, total_amount, vat_amount, "
                + "aliquota_iva, imponibile, ritenuta_amount, fk_stato_documento_id) "
                + "VALUES (?, ?, ?, ?, ?, ?, 'Destinatario', ?, ?, ?, ?, ?, ?) RETURNING id", Integer.class,
                tenantId, bookingId, ownerId, idLookup("tipo_documento", tipo),
                prefisso + "-" + data.getYear() + "-" + String.format("%04d", ++numero), data,
                imponibile.add(iva), iva, aliquotaIva, imponibile, ritenuta, idLookup("stato_documento", stato));
    }

    /** Fattura PM con imponibile e IVA = somma delle voci del booking (come l'emissione). */
    private int fattura(int bookingId, String stato, LocalDate data) {
        var somme = jdbc.queryForMap("SELECT COALESCE(SUM(imponibile), 0) AS imp, COALESCE(SUM(importo - imponibile), 0) "
                + "AS iva FROM booking_split_economico WHERE fk_booking_id = ?", bookingId);
        BigDecimal iva = (BigDecimal) somme.get("iva");
        return documento(bookingId, "fattura", stato, data, (BigDecimal) somme.get("imp"), iva,
                iva.signum() == 0 ? BigDecimal.ZERO : new BigDecimal("22"), null);
    }

    private int ricevuta(int bookingId, String stato, LocalDate data, BigDecimal canone, BigDecimal ritenuta) {
        return documento(bookingId, "ricevuta", stato, data, canone, BigDecimal.ZERO, BigDecimal.ZERO, ritenuta);
    }

    private void ledger(int bookingId, int docId, LocalDate data, BigDecimal canone, BigDecimal ritenuta, String stato) {
        jdbc.update("INSERT INTO withholding_ledger (fk_tenant_id, fk_owner_id, fk_booking_id, fk_fiscal_document_id, "
                + "periodo_mese, periodo_anno, canone_locazione, aliquota_ritenuta, ritenuta_amount, data_evento, stato) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, 21, ?, ?, ?)", tenantId, ownerId, bookingId, docId,
                data.getMonthValue(), data.getYear(), canone, ritenuta, data, stato);
    }

    /** Prenotazione completa: split, fattura PM, ricevuta e riga di registro, documenti alla data indicata. */
    private int completa(LocalDate checkin, LocalDate checkout, LocalDate documenti, BigDecimal canone,
                         BigDecimal ritenuta, String ota, String provvigione) {
        int b = booking(checkin, checkout, canone, ritenuta, "doc_issued");
        if (ota != null) voce(b, "commissione_ota", ota, true);
        if (provvigione != null) voce(b, "commissione_pm", provvigione, true);
        fattura(b, "ready", documenti);
        int ric = ricevuta(b, "ready", documenti, canone, ritenuta);
        ledger(b, ric, documenti, canone, ritenuta, "da_versare");
        return b;
    }

    private RicaviMeseDTO mese(RicaviDTO r, String key) {
        return r.getMesi().stream().filter(m -> key.equals(m.getMeseKey())).findFirst().orElseThrow();
    }

    private static void eq(String atteso, BigDecimal valore, String cosa) {
        assertEquals(0, new BigDecimal(atteso).compareTo(valore), cosa + ": atteso " + atteso + ", trovato " + valore);
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    // ── test ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Novembre 2026, 13 ricevute: totali delle due viste, differenza solo dal soggiorno 31/10-02/11, coerenza con F24 e liquidazione")
    void novembre2026() {
        nuovoTenant("RF01");
        // 12 soggiorni di novembre con documenti di novembre (importi della fixture: totali come lo scenario reale)
        String[] canoni = {"150.00", "180.50", "210.00", "95.40", "320.10", "175.25", "240.00", "130.60", "199.99",
                "260.45", "185.00"};
        String[] ota = {"60.00", "72.20", "84.00", "38.16", "128.04", "70.10", "96.00", "52.24", "80.00", "104.18",
                "74.00"};
        String[] provv = {"30.00", "36.10", "42.00", "19.08", "64.02", "35.05", "48.00", "26.12", "40.00", "52.09",
                "37.00"};
        BigDecimal sommaCanoni = BigDecimal.ZERO, sommaRit = BigDecimal.ZERO, sommaOta = BigDecimal.ZERO,
                sommaProvv = BigDecimal.ZERO, sommaIva = BigDecimal.ZERO;
        List<String[]> righe = new ArrayList<>();
        for (int i = 0; i < canoni.length; i++) righe.add(new String[]{canoni[i], ota[i], provv[i]});
        for (String[] r : righe) {
            sommaCanoni = sommaCanoni.add(bd(r[0]));
            sommaRit = sommaRit.add(bd(r[0]).multiply(RIT21).setScale(2, RoundingMode.HALF_UP));
            sommaOta = sommaOta.add(bd(r[1]));
            sommaProvv = sommaProvv.add(bd(r[2]));
            sommaIva = sommaIva.add(bd(r[2]).multiply(IVA22).setScale(2, RoundingMode.HALF_UP));
        }
        // Dodicesimo soggiorno di novembre: chiude i totali dello scenario (canone, ritenuta, OTA, provvigione e IVA)
        BigDecimal canone12 = bd("2463.29").subtract(sommaCanoni);
        BigDecimal rit12 = bd("517.30").subtract(sommaRit);
        BigDecimal ota12 = bd("913.92").subtract(sommaOta);
        BigDecimal provv12 = bd("534.59").subtract(sommaProvv);
        BigDecimal iva12 = bd("117.61").subtract(sommaIva);

        int giorno = 2;
        for (String[] r : righe) {
            LocalDate in = LocalDate.of(2026, 11, giorno);
            completa(in, in.plusDays(2), in.plusDays(3), bd(r[0]), bd(r[0]).multiply(RIT21).setScale(2, RoundingMode.HALF_UP),
                    r[1], r[2]);
            giorno += 2;
        }
        int b12 = booking(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 27), canone12, rit12, "doc_issued");
        voce(b12, "commissione_ota", ota12.toPlainString(), true);
        voce(b12, "commissione_pm", provv12, provv12.add(iva12), new BigDecimal("22"));
        fattura(b12, "ready", LocalDate.of(2026, 11, 28));
        int ric12 = ricevuta(b12, "ready", LocalDate.of(2026, 11, 28), canone12, rit12);
        ledger(b12, ric12, LocalDate.of(2026, 11, 28), canone12, rit12, "da_versare");

        // Soggiorno a cavallo di mese: check-in 31/10, documenti di novembre
        completa(LocalDate.of(2026, 10, 31), LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 3),
                bd("93.81"), bd("19.70"), "42.55", null);

        RicaviDTO r = service.getRicavi(tenantId, "2026", DIC_2026);
        RicaviMeseDTO nov = mese(r, "2026-11");
        SerieRicaviDTO doc = nov.getDocumenti();
        eq("2557.10", doc.getRicaviOw(), "Ricavi OW documenti");
        eq("537.00", doc.getRitenute(), "Ritenute documenti");
        eq("956.47", doc.getCommissioniOta(), "Commissioni OTA documenti");
        eq("534.59", doc.getProvvigionePmImponibile(), "Provvigione imponibile documenti");
        eq("117.61", doc.getProvvigionePmIva(), "IVA provvigione documenti");

        // Vista prenotazioni: lo stesso mese differisce solo per il soggiorno 31/10-02/11
        SerieRicaviDTO diff = nov.getDifferenza();
        eq("93.81", diff.getRicaviOw(), "Δ canone");
        eq("19.70", diff.getRitenute(), "Δ ritenuta");
        eq("42.55", diff.getCommissioniOta(), "Δ commissione");
        eq("0", diff.getProvvigionePmImponibile(), "Δ provvigione");
        eq("0", diff.getProvvigionePmIva(), "Δ IVA provvigione");
        eq("0", diff.getPulizie(), "Δ pulizie");
        // ...che nella vista prenotazioni sta a ottobre
        RicaviMeseDTO ott = mese(r, "2026-10");
        eq("93.81", ott.getPrenotazioni().getRicaviOw(), "ottobre per check-in");
        eq("42.55", ott.getPrenotazioni().getCommissioniOta(), "ottobre per check-in, commissione");
        eq("0", ott.getDocumenti().getRicaviOw(), "nessun documento a ottobre");
        eq("-93.81", ott.getDifferenza().getRicaviOw(), "Δ ottobre opposta a novembre");
        assertEquals(0, nov.getDocumentiNonQuadrati(), "fatture che quadrano con le voci");
        assertEquals(0, nov.getPrenotazioniSenzaDocumento());
        assertEquals(12, r.getMesi().size());

        // Coerenza con F24 e liquidazione sullo stesso mese (nessun arretrato in questo tenant)
        F24GenerazioneResultDTO f24 = f24Service.generaF24(tenantId, 2026, 11);
        eq("537.00", f24.getTotaleRitenute(), "F24 di novembre = ritenute documenti");
        SettlementCalcolaResultDTO liq = settlementService.calcola(tenantId,
                new SettlementCalcolaRequestDTO(11, 2026));
        BigDecimal canoneLiq = liq.getSettlements().stream().map(SettlementListDTO::getTotalAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal ritLiq = liq.getSettlements().stream().map(SettlementListDTO::getWithholdingAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        eq("2557.10", canoneLiq, "liquidazione di novembre = Ricavi OW documenti");
        eq("537.00", ritLiq, "liquidazione di novembre = ritenute documenti");

        // Dopo l'F24 le righe sono 'versata': il grafico non cambia
        eq("537.00", mese(service.getRicavi(tenantId, "2026", DIC_2026), "2026-11").getDocumenti().getRitenute(),
                "ritenute dopo la generazione dell'F24");
    }

    @Test
    @DisplayName("Prenotazioni senza ricevuta o fattura: conteggi del mese uguali al filtro documenti= della lista")
    void senzaDocumento() {
        nuovoTenant("RF01");
        LocalDate in = LocalDate.of(2026, 11, 10);
        int nessuno = booking(in, in.plusDays(2), bd("100"), bd("21"), "ready");
        int soloRicevuta = booking(in, in.plusDays(2), bd("200"), bd("42"), "doc_issued");
        int r = ricevuta(soloRicevuta, "ready", in.plusDays(3), bd("200"), bd("42"));
        ledger(soloRicevuta, r, in.plusDays(3), bd("200"), bd("42"), "da_versare");
        int ricevutaAnnullata = booking(in, in.plusDays(2), bd("150"), bd("31.50"), "doc_issued");
        voce(ricevutaAnnullata, "commissione_pm", "20.00", true);
        fattura(ricevutaAnnullata, "ready", in.plusDays(3));
        ricevuta(ricevutaAnnullata, "annullata", in.plusDays(3), bd("150"), bd("31.50"));
        booking(in, in.plusDays(2), bd("300"), bd("63"), "stornata");   // stornata: non conta
        completa(in, in.plusDays(2), in.plusDays(3), bd("120"), bd("25.20"), "10.00", "15.00");

        RicaviMeseDTO nov = mese(service.getRicavi(tenantId, "2026", DIC_2026), "2026-11");
        assertEquals(2, nov.getPrenotazioniSenzaRicevuta(), "nessun documento + ricevuta annullata");
        assertEquals(2, nov.getPrenotazioniSenzaFattura(), "nessun documento + sola ricevuta");
        assertEquals(3, nov.getPrenotazioniSenzaDocumento(), "le tre incomplete, contate una volta");
        // Vista documenti: solo i documenti attivi (la ricevuta annullata non conta)
        eq("320", nov.getDocumenti().getRicaviOw(), "ricevute attive: 200 + 120");
        // Vista prenotazioni: tutte le non stornate
        eq("570", nov.getPrenotazioni().getRicaviOw(), "100 + 200 + 150 + 120");

        BookingFilterDTO.BookingFilterDTOBuilder f = BookingFilterDTO.builder()
                .dataFrom(LocalDate.of(2026, 11, 1)).dataTo(LocalDate.of(2026, 11, 30));
        Set<Integer> senzaRic = ids(f.documenti("senza_ricevuta").build());
        Set<Integer> senzaFat = ids(f.documenti("senza_fattura").build());
        Set<Integer> senzaDoc = ids(f.documenti("senza_ricevuta,senza_fattura").build());
        assertEquals(Set.of(nessuno, ricevutaAnnullata), senzaRic);
        assertEquals(Set.of(nessuno, soloRicevuta), senzaFat);
        assertEquals(Set.of(nessuno, soloRicevuta, ricevutaAnnullata), senzaDoc);
        assertEquals(5, ids(f.documenti("valore_sconosciuto").build()).size(), "valore non valido = nessun filtro");
    }

    private Set<Integer> ids(BookingFilterDTO filtro) {
        return Set.copyOf(bookingService.findPage(tenantId, filtro, 0, 500).getContent().stream()
                .map(BookingListDTO::getId).toList());
    }

    @Test
    @DisplayName("Nota di credito: negativa nel mese della NDC per voce, righe libere in rettifiche, NDC annullata ignorata")
    void notaDiCredito() {
        nuovoTenant("RF01");
        LocalDate in = LocalDate.of(2026, 11, 5);
        int b = booking(in, in.plusDays(2), bd("300"), bd("63"), "doc_issued");
        voce(b, "commissione_ota", "50.00", true);
        int provv = voce(b, "commissione_pm", "100.00", true);
        int ota = jdbc.queryForObject("SELECT id FROM booking_split_economico WHERE fk_booking_id = ? "
                + "AND tipo_voce = 'commissione_ota'", Integer.class, b);
        int ft = fattura(b, "sent_sdi", in.plusDays(3));

        // NDC di dicembre: storno parziale della provvigione (40 + IVA) e una riga libera (10 + IVA)
        int ndc = documento(b, "nota_credito", "ready", LocalDate.of(2026, 12, 3), bd("-50.00"), bd("-11.00"),
                new BigDecimal("22"), null);
        jdbc.update("UPDATE fiscal_document SET fk_documento_collegato_id = ? WHERE id = ?", ft, ndc);
        rigaNdc(ndc, provv, "48.80", "40.00");
        rigaNdc(ndc, null, "12.20", "10.00");
        // NDC annullata sulla commissione OTA: non conta
        int ndcAnn = documento(b, "nota_credito", "annullata", LocalDate.of(2026, 12, 4), bd("-50.00"), bd("-11.00"),
                new BigDecimal("22"), null);
        rigaNdc(ndcAnn, ota, "61.00", "50.00");

        RicaviDTO r = service.getRicavi(tenantId, "2026", DIC_2026);
        RicaviMeseDTO nov = mese(r, "2026-11");
        RicaviMeseDTO dic = mese(r, "2026-12");
        eq("100", nov.getDocumenti().getProvvigionePmImponibile(), "fattura di novembre invariata");
        eq("50", nov.getDocumenti().getCommissioniOta(), "commissione di novembre invariata");
        eq("-40", dic.getDocumenti().getProvvigionePmImponibile(), "storno provvigione nel mese della NDC");
        eq("-8.80", dic.getDocumenti().getProvvigionePmIva(), "storno IVA provvigione");
        eq("0", dic.getDocumenti().getCommissioniOta(), "NDC annullata ignorata");
        eq("-10", dic.getRettificheNdc(), "riga libera in rettifiche");
        assertEquals(0, dic.getDocumentiNonQuadrati(), "NDC: -40 - 10 = imponibile -50");
        // Vista prenotazioni: lo split non cambia, la NDC non c'entra
        eq("100", nov.getPrenotazioni().getProvvigionePmImponibile(), "vista prenotazioni");
        eq("0", dic.getPrenotazioni().getProvvigionePmImponibile(), "vista prenotazioni dicembre");
    }

    private void rigaNdc(int ndcId, Integer splitId, String importo, String imponibile) {
        jdbc.update("INSERT INTO fiscal_document_riga_ndc (fk_fiscal_document_id, fk_tenant_id, fk_split_economico_id, "
                + "descrizione, importo_stornato, imponibile_stornato, aliquota_iva) VALUES (?, ?, ?, 'Storno', ?, ?, 22)",
                ndcId, tenantId, splitId, bd(importo), bd(imponibile));
    }

    @Test
    @DisplayName("Annullati, ritenute stornate e compensate, crediti d'imposta, ricevuta annullata con ritenuta versata")
    void annullatiERegistro() {
        nuovoTenant("RF01");
        LocalDate in = LocalDate.of(2026, 11, 5);
        LocalDate doc = LocalDate.of(2026, 11, 8);
        // Fattura annullata: esclusa
        int b1 = booking(in, in.plusDays(2), bd("100"), bd("21"), "doc_issued");
        voce(b1, "commissione_pm", "30.00", true);
        fattura(b1, "annullata", doc);
        // Ricevuta annullata con riga di registro 'versata' (caso reale): canone escluso, ritenuta inclusa e segnalata
        int b2 = booking(in, in.plusDays(2), bd("200"), bd("42"), "doc_issued");
        int ricAnn = ricevuta(b2, "annullata", doc, bd("200"), bd("42"));
        ledger(b2, ricAnn, doc, bd("200"), bd("42"), "versata");
        // Ritenuta stornata prima del versamento: esce dalle ritenute, il canone della ricevuta resta
        int b3 = booking(in, in.plusDays(2), bd("300"), bd("63"), "doc_issued");
        int ric3 = ricevuta(b3, "ready", doc, bd("300"), bd("63"));
        ledger(b3, ric3, doc, bd("300"), bd("63"), "stornata");
        // Credito d'imposta da NDC di dicembre (-5) e credito di un'altra NDC di dicembre già compensato
        // (-7) con il periodo dell'F24 che l'ha usato (gennaio 2027, come la compensazione parziale):
        // entrambi contano a dicembre, mese della NDC
        int ndc = documento(b3, "nota_credito", "ready", LocalDate.of(2026, 12, 2), bd("-1"), bd("0"), BigDecimal.ZERO, null);
        ledger(b3, ndc, LocalDate.of(2026, 12, 2), BigDecimal.ZERO, bd("-5.00"), "credito_imposta");
        int ndc2 = documento(b3, "nota_credito", "ready", LocalDate.of(2026, 12, 3), bd("-1"), bd("0"), BigDecimal.ZERO, null);
        ledger(b3, ndc2, LocalDate.of(2027, 1, 16), BigDecimal.ZERO, bd("-7.00"), "compensato");

        RicaviDTO r = service.getRicavi(tenantId, "2026", DIC_2026);
        RicaviMeseDTO nov = mese(r, "2026-11");
        eq("0", nov.getDocumenti().getProvvigionePmImponibile(), "fattura annullata esclusa");
        eq("300", nov.getDocumenti().getRicaviOw(), "ricevuta annullata esclusa, stornata solo nel registro: canone resta");
        eq("42", nov.getDocumenti().getRitenute(), "solo la ritenuta versata della ricevuta annullata");
        eq("42", nov.getRitenuteRicevuteAnnullate(), "segnale ricevuta annullata");
        assertEquals(1, nov.getRicevuteAnnullateConRitenuta());
        eq("-12", mese(r, "2026-12").getDocumenti().getRitenute(),
                "crediti d'imposta nel mese della NDC, compensati compresi");
        eq("0", mese(service.getRicavi(tenantId, "2027", DIC_2026), "2027-01").getDocumenti().getRitenute(),
                "il credito compensato non va nel mese dell'F24 che lo usa");
    }

    @Test
    @DisplayName("Compensazione del credito in un F24: le ritenute del mese della NDC non cambiano (parziale, poi totale)")
    void compensazioneNonCambiaIlMese() {
        nuovoTenant("RF01");
        // Ottobre: due ricevute (63 + 42), F24 di ottobre generato e pagato
        int bA = booking(LocalDate.of(2026, 10, 3), LocalDate.of(2026, 10, 5), bd("300"), bd("63"), "doc_issued");
        int ricA = ricevuta(bA, "ready", LocalDate.of(2026, 10, 6), bd("300"), bd("63"));
        ledger(bA, ricA, LocalDate.of(2026, 10, 6), bd("300"), bd("63"), "da_versare");
        int bB = booking(LocalDate.of(2026, 10, 8), LocalDate.of(2026, 10, 10), bd("200"), bd("42"), "doc_issued");
        int ricB = ricevuta(bB, "ready", LocalDate.of(2026, 10, 11), bd("200"), bd("42"));
        ledger(bB, ricB, LocalDate.of(2026, 10, 11), bd("200"), bd("42"), "da_versare");
        F24GenerazioneResultDTO f24Ott = f24Service.generaF24(tenantId, 2026, 10);
        f24Service.marcaPagato(tenantId, f24Ott.getF24RecordId());

        // NDC di ottobre sulla prenotazione A dopo il versamento: credito d'imposta -63 (service reale)
        int ndc = documento(bA, "nota_credito", "ready", LocalDate.of(2026, 10, 20), bd("-1"), bd("0"), BigDecimal.ZERO, null);
        WithholdingLedger originale = withholdingLedgerDAO.findByFiscalDocumentId(ricA).orElseThrow();
        WithholdingLedger credito = withholdingLedgerService.registraCredito(tenantId, originale,
                fiscalDocumentDAO.findById(ndc).orElseThrow(), bd("-63.00"));

        // Novembre: una ricevuta (84), F24 di novembre generato, dove si userà il credito
        int bC = booking(LocalDate.of(2026, 11, 3), LocalDate.of(2026, 11, 5), bd("400"), bd("84"), "doc_issued");
        int ricC = ricevuta(bC, "ready", LocalDate.of(2026, 11, 6), bd("400"), bd("84"));
        ledger(bC, ricC, LocalDate.of(2026, 11, 6), bd("400"), bd("84"), "da_versare");
        F24GenerazioneResultDTO f24Nov = f24Service.generaF24(tenantId, 2026, 11);

        RicaviDTO prima = service.getRicavi(tenantId, "2026", DIC_2026);
        BigDecimal ottPrima = mese(prima, "2026-10").getDocumenti().getRitenute();
        BigDecimal novPrima = mese(prima, "2026-11").getDocumenti().getRitenute();
        eq("42", ottPrima, "ottobre: 63 + 42 - 63 di credito");
        eq("84", novPrima, "novembre");
        // Confronto con l'F24: ritenute del periodo prima della compensazione = grafico − crediti del mese
        eq("105", f24Ott.getTotaleRitenute(), "F24 di ottobre");
        eq("105", ottPrima.subtract(credito.getRitenutaAmount()), "grafico di ottobre senza il credito = F24");
        eq(f24Nov.getTotaleRitenute().toPlainString(), novPrima, "novembre senza crediti = F24");

        // Compensazione parziale (20 su 63): la riga si spezza, la parte usata prende il periodo di novembre
        f24Service.applicaCrediti(tenantId, 1, f24Nov.getF24RecordId(),
                List.of(new CreditoCompensazioneRequest(credito.getId(), bd("20.00"))));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM withholding_ledger WHERE fk_ledger_origine_id = ? "
                + "AND stato = 'compensato' AND periodo_mese = 11 AND ritenuta_amount = -20.00", Integer.class, credito.getId()),
                "la parte usata ha il periodo dell'F24 di novembre, non quello della NDC");
        RicaviDTO parziale = service.getRicavi(tenantId, "2026", DIC_2026);
        eq(ottPrima.toPlainString(), mese(parziale, "2026-10").getDocumenti().getRitenute(), "ottobre dopo la parziale");
        eq(novPrima.toPlainString(), mese(parziale, "2026-11").getDocumenti().getRitenute(), "novembre dopo la parziale");

        // Compensazione totale (63): rilascia la parziale e la riga di credito diventa 'compensato'
        f24Service.applicaCrediti(tenantId, 1, f24Nov.getF24RecordId(),
                List.of(new CreditoCompensazioneRequest(credito.getId(), bd("63.00"))));
        assertEquals("compensato", withholdingLedgerDAO.findById(credito.getId()).orElseThrow().getStato());
        RicaviDTO totale = service.getRicavi(tenantId, "2026", DIC_2026);
        eq(ottPrima.toPlainString(), mese(totale, "2026-10").getDocumenti().getRitenute(), "ottobre dopo la totale");
        eq(novPrima.toPlainString(), mese(totale, "2026-11").getDocumenti().getRitenute(), "novembre dopo la totale");
    }

    @Test
    @DisplayName("Tenant forfettario (RF19): IVA della provvigione 0 in entrambe le viste")
    void forfettario() {
        nuovoTenant("RF19");
        LocalDate in = LocalDate.of(2026, 11, 5);
        int b = booking(in, in.plusDays(2), bd("400"), bd("84"), "doc_issued");
        voce(b, "commissione_pm", bd("100.00"), bd("100.00"), BigDecimal.ZERO);
        // Voce con aliquota 22 rimasta sullo split: per il forfettario vale il lordo, senza IVA (come l'emissione)
        voce(b, "commissione_ota", bd("50.00"), bd("61.00"), new BigDecimal("22"));
        documento(b, "fattura", "ready", in.plusDays(3), bd("161.00"), BigDecimal.ZERO, BigDecimal.ZERO, null);

        RicaviDTO r = service.getRicavi(tenantId, "2026", DIC_2026);
        RicaviMeseDTO nov = mese(r, "2026-11");
        assertTrue(r.isForfettario());
        eq("0", nov.getDocumenti().getProvvigionePmIva(), "IVA documenti");
        eq("0", nov.getPrenotazioni().getProvvigionePmIva(), "IVA prenotazioni");
        eq("100", nov.getDocumenti().getProvvigionePmImponibile(), "provvigione documenti");
        eq("100", nov.getPrenotazioni().getProvvigionePmImponibile(), "provvigione prenotazioni");
        eq("61", nov.getDocumenti().getCommissioniOta(), "lordo senza scorporo nel forfettario");
        eq("61", nov.getPrenotazioni().getCommissioniOta(), "lordo senza scorporo nel forfettario");
        assertEquals(0, nov.getDocumentiNonQuadrati(), "imponibile forfettario = somma dei lordi");
    }

    @Test
    @DisplayName("Quadratura: fattura il cui imponibile non coincide con le voci → avviso con la differenza")
    void quadratura() {
        nuovoTenant("RF01");
        LocalDate in = LocalDate.of(2026, 11, 5);
        int b = booking(in, in.plusDays(2), bd("400"), bd("84"), "doc_issued");
        voce(b, "commissione_pm", "100.00", true);
        voce(b, "pulizie", "50.00", true);
        voce(b, "bollo", bd("2.00"), bd("2.00"), BigDecimal.ZERO);
        jdbc.update("UPDATE booking_split_economico SET fuori_campo = TRUE WHERE fk_booking_id = ? AND tipo_voce = 'bollo'", b);
        // Imponibile del documento 160 contro voci soggette 150 (il bollo fuori campo non conta)
        documento(b, "fattura", "ready", in.plusDays(3), bd("160.00"), bd("33.00"), new BigDecimal("22"), null);

        RicaviMeseDTO nov = mese(service.getRicavi(tenantId, "2026", DIC_2026), "2026-11");
        assertEquals(1, nov.getDocumentiNonQuadrati());
        eq("10", nov.getDifferenzaQuadratura(), "imponibile documento − voci");
        eq("50", nov.getDocumenti().getPulizie(), "pulizie");
        eq("2", nov.getDocumenti().getAltriRiaddebiti(), "bollo fuori campo negli altri riaddebiti");
    }

    @Test
    @DisplayName("Cambio data della ricevuta da novembre a dicembre: canone e ritenuta passano di mese")
    void cambioData() {
        nuovoTenant("RF01");
        LocalDate in = LocalDate.of(2026, 11, 20);
        int b = booking(in, in.plusDays(2), bd("250"), bd("52.50"), "doc_issued");
        int ric = ricevuta(b, "ready", LocalDate.of(2026, 11, 25), bd("250"), bd("52.50"));
        ledger(b, ric, LocalDate.of(2026, 11, 25), bd("250"), bd("52.50"), "da_versare");

        RicaviDTO prima = service.getRicavi(tenantId, "2026", DIC_2026);
        eq("250", mese(prima, "2026-11").getDocumenti().getRicaviOw(), "prima: novembre");

        // La scadenza dell'F24 di novembre (16/12) è passata: serve la conferma esplicita, come dalla UI
        dataModificaService.modifica(tenantId, ric, LocalDate.of(2026, 12, 2), "Spostamento di prova", true);

        RicaviDTO dopo = service.getRicavi(tenantId, "2026", DIC_2026);
        eq("0", mese(dopo, "2026-11").getDocumenti().getRicaviOw(), "dopo: novembre vuoto");
        eq("0", mese(dopo, "2026-11").getDocumenti().getRitenute(), "dopo: ritenuta via da novembre");
        eq("250", mese(dopo, "2026-12").getDocumenti().getRicaviOw(), "dopo: dicembre");
        eq("52.50", mese(dopo, "2026-12").getDocumenti().getRitenute(), "dopo: ritenuta a dicembre");
        eq("250", mese(dopo, "2026-11").getPrenotazioni().getRicaviOw(), "vista prenotazioni invariata");
    }

    @Test
    @DisplayName("Periodo: ultimi 12 mesi di default, anno solare, valore non valido")
    void periodo() {
        var dodici = DashboardRicaviService.intervallo(null, DIC_2026);
        assertEquals(YearMonth.of(2026, 1), dodici.da());
        assertEquals(DIC_2026, dodici.a());
        var giugno = DashboardRicaviService.intervallo("12m", YearMonth.of(2026, 6));
        assertEquals(YearMonth.of(2025, 7), giugno.da());
        var anno = DashboardRicaviService.intervallo("2025", DIC_2026);
        assertEquals(YearMonth.of(2025, 1), anno.da());
        assertEquals(YearMonth.of(2025, 12), anno.a());
        assertThrows(IllegalArgumentException.class, () -> DashboardRicaviService.intervallo("abc", DIC_2026));
        assertThrows(IllegalArgumentException.class, () -> DashboardRicaviService.intervallo("1850", DIC_2026));

        nuovoTenant("RF01");
        RicaviDTO r = service.getRicavi(tenantId, null, YearMonth.of(2026, 6));
        assertEquals("12m", r.getPeriodo());
        assertEquals("2025-07", r.getDa());
        assertEquals("2026-06", r.getA());
        assertEquals(12, r.getMesi().size());
        assertEquals("Lug 2025", r.getMesi().get(0).getMese());
        assertTrue(r.getAnniDisponibili().isEmpty(), "tenant senza documenti");
    }
}
