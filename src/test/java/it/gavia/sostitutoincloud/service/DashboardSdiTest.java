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
import it.gavia.sostitutoincloud.dto.dashboard.SdiRiepilogoDTO;
import it.gavia.sostitutoincloud.model.FiscalDocument;
import it.gavia.sostitutoincloud.model.SdiEsito;
import it.gavia.sostitutoincloud.model.StatoDocumento;
import it.gavia.sostitutoincloud.model.TipoDocumento;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Card "Fatturazione elettronica" della dashboard (DashboardService.riepilogoSdi): conteggi per
 * stato su fatture e note di credito, Esito OK nell'anno, elenco KO con termine di reinvio,
 * e blocco assente quando il chiamante non è tenant_admin.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DashboardSdiTest {

    private static final int FT = 1, RIC = 2, NC = 3;
    private static final int DRAFT = 1, READY = 2, SENT = 3, ACCEPTED = 4, REJECTED = 5, ERROR = 6, ANNULLATA = 7;
    private static final int RC = 1, MC = 2, NS = 3;
    /** Venerdì: scarto di oggi = 5 giorni lav. rimanenti. */
    private static final LocalDate OGGI = LocalDate.of(2026, 12, 4);

    @Mock BookingDAO bookingDAO;
    @Mock FiscalDocumentDAO fiscalDocumentDAO;
    @Mock F24RecordDAO f24RecordDAO;
    @Mock SettlementDAO settlementDAO;
    @Mock StatoPrenotazioneDAO statoPrenotazioneDAO;
    @Mock StatoDocumentoDAO statoDocumentoDAO;
    @Mock BookingSplitEconomicoDAO splitEconomicoDAO;
    @Mock TipoDocumentoDAO tipoDocumentoDAO;
    @Mock SdiXmlService sdiXmlService;
    @Mock SdiEsitoDAO sdiEsitoDAO;
    @Mock SdiRispostaService sdiRispostaService;
    @InjectMocks DashboardService service;

    private final List<FiscalDocument> docs = new ArrayList<>();
    private int nextId = 100;

    @BeforeEach
    void lookup() {
        when(tipoDocumentoDAO.findAll()).thenReturn(List.of(
                TipoDocumento.builder().id(FT).codice("fattura").build(),
                TipoDocumento.builder().id(RIC).codice("ricevuta").build(),
                TipoDocumento.builder().id(NC).codice("nota_credito").build()));
        String[] stati = {"draft", "ready", "sent_sdi", "accepted", "rejected", "error", "annullata"};
        List<StatoDocumento> s = new ArrayList<>();
        for (int i = 0; i < stati.length; i++) s.add(StatoDocumento.builder().id(i + 1).codice(stati[i]).build());
        when(statoDocumentoDAO.findAll()).thenReturn(s);
        when(sdiEsitoDAO.findByCodice("MC")).thenReturn(Optional.of(SdiEsito.builder().id(MC).codice("MC").build()));
        when(sdiRispostaService.nonAbbinatiDelTenant(1)).thenReturn(new SdiRispostaService.NonAbbinati(0, null));
    }

    private FiscalDocument doc(int tipo, int stato, LocalDate emissione) {
        FiscalDocument d = FiscalDocument.builder().id(nextId++).fkTenantId(1).fkTipoDocumentoId(tipo)
                .fkStatoDocumentoId(stato).issueDate(emissione)
                .documentNumber((tipo == NC ? "NC" : tipo == RIC ? "RIC" : "FT") + "-" + emissione.getYear() + "-" + nextId)
                .build();
        docs.add(d);
        return d;
    }

    private FiscalDocument scarto(int tipo, LocalDate dataScarto, String errori) {
        FiscalDocument d = doc(tipo, REJECTED, dataScarto);
        d.setFkSdiEsitoId(NS);
        d.setSdiEsitoAt(dataScarto.atTime(10, 0));
        d.setSdiErrorMsg(errori);
        return d;
    }

    @Test
    @DisplayName("Conteggi: fatture e NDC una volta, ricevute e annullati esclusi, OK solo anno corrente con MC")
    void conteggi() {
        LocalDate quest = LocalDate.of(2026, 3, 1);
        LocalDate scorso = LocalDate.of(2025, 11, 1);
        // In attesa: 2 fatture (una inviata a mano, senza progressivo) + 1 NDC; ricevuta ready esclusa
        FiscalDocument inviata = doc(FT, SENT, quest);
        inviata.setSdiProgressivo("00001");
        inviata.setSdiSentAt(LocalDateTime.of(2026, 11, 20, 9, 0));
        doc(FT, SENT, scorso).setSdiSentAt(LocalDateTime.of(2026, 11, 30, 9, 0));
        FiscalDocument ndcInAttesa = doc(NC, SENT, quest);
        ndcInAttesa.setSdiProgressivo("00002");
        doc(RIC, READY, quest);
        doc(FT, DRAFT, quest);
        // OK: 2 dell'anno (una MC) + 1 NDC RC; una dell'anno scorso non conta
        doc(FT, ACCEPTED, quest).setFkSdiEsitoId(RC);
        doc(FT, ACCEPTED, quest).setFkSdiEsitoId(MC);
        doc(NC, ACCEPTED, quest).setFkSdiEsitoId(RC);
        doc(FT, ACCEPTED, scorso).setFkSdiEsitoId(MC);
        // Annullati: mai contati
        doc(FT, ANNULLATA, quest);
        doc(NC, ANNULLATA, quest);

        SdiRiepilogoDTO r = service.riepilogoSdi(1, docs, OGGI);

        assertEquals(3, r.getInAttesa());
        assertEquals(1, r.getInAttesaManuali(), "fattura senza progressivo: inviata fuori dall'app");
        assertEquals(14, r.getInAttesaPiuVecchioGiorni(), "dal 20/11 al 4/12");
        assertEquals(2026, r.getAnno());
        assertEquals(3, r.getAccettatiAnno());
        assertEquals(1, r.getMancataConsegnaAnno());
        assertEquals(0, r.getKo());
        assertEquals(0, r.getKoUrgenti());
        assertTrue(r.getKoElenco().isEmpty(), "zero scarti: card neutra");
        assertEquals(5, r.getGiorniTermine());
        assertEquals(2, r.getSogliaUrgenza());
        assertEquals("giorni lav.", r.getUnitaGiorni());
    }

    @Test
    @DisplayName("Elenco KO: rejected ed error di ogni anno, prima i più urgenti, al massimo 5, codice errore")
    void elencoKo() {
        // Scarti: oggi (5 rimanenti), il 1/12 (3 trascorsi → 2 rimanenti: urgente), il 20/11 (superato)
        FiscalDocument oggi = scarto(FT, OGGI, "[00305] IdFiscaleIVA non valido; [00417] CF assente;");
        FiscalDocument urgente = scarto(NC, LocalDate.of(2026, 12, 1), "[00313] Paese non valido;");
        FiscalDocument superato = scarto(FT, LocalDate.of(2025, 11, 20), "[00400] Errore;");
        // Errore di invio: nessun termine, nessun codice
        FiscalDocument errore = doc(FT, ERROR, LocalDate.of(2026, 10, 1));
        errore.setSdiEsitoAt(LocalDateTime.of(2026, 10, 2, 8, 0));
        errore.setSdiErrorMsg("Errore generazione XML SDI: x");
        // Scarto senza data (storico non recuperato) e altri due scarti recenti: oltre il limite di 5
        doc(FT, REJECTED, LocalDate.of(2026, 9, 1)).setSdiErrorMsg("[00200] File non conforme;");
        scarto(FT, OGGI, "[00001] a;");
        scarto(FT, OGGI, "[00002] b;");
        // Ricevuta in errore (non va allo SDI): esclusa
        doc(RIC, ERROR, OGGI);

        SdiRiepilogoDTO r = service.riepilogoSdi(1, docs, OGGI);

        assertEquals(7, r.getKo());
        assertEquals(2, r.getKoUrgenti(), "quello del 1/12 e quello superato");
        assertEquals(DashboardService.MAX_ELENCO_KO, r.getKoElenco().size());

        SdiRiepilogoDTO.KoDTO primo = r.getKoElenco().get(0);
        assertEquals(superato.getId(), primo.getDocumentId(), "termine superato in testa");
        assertTrue(primo.getGiorniRimanenti() < 0);
        assertTrue(primo.isUrgente());

        SdiRiepilogoDTO.KoDTO secondo = r.getKoElenco().get(1);
        assertEquals(urgente.getId(), secondo.getDocumentId());
        assertEquals("nota_credito", secondo.getTipoDocumento());
        assertEquals("00313", secondo.getCodiceErrore());
        assertEquals(LocalDate.of(2026, 12, 1), secondo.getDataScarto());
        assertEquals(3, secondo.getGiorniTrascorsi());
        assertEquals(2, secondo.getGiorniRimanenti());
        assertEquals(LocalDate.of(2026, 12, 8).plusDays(1), secondo.getScadenza(), "8/12 festivo: scade il 9");
        assertTrue(secondo.isUrgente());

        SdiRiepilogoDTO.KoDTO diOggi = r.getKoElenco().stream()
                .filter(k -> k.getDocumentId().equals(oggi.getId())).findFirst().orElseThrow();
        assertEquals("00305", diOggi.getCodiceErrore(), "primo codice dell'elenco errori");
        assertEquals(5, diOggi.getGiorniRimanenti());
        assertFalse(diOggi.isUrgente());

        // L'errore di invio è dopo gli scarti con termine e fuori dai primi 5
        assertTrue(r.getKoElenco().stream().noneMatch(k -> k.getDocumentId().equals(errore.getId())));
    }

    @Test
    @DisplayName("Riga error: niente codice né termine, data e giorni trascorsi sì")
    void rigaErrore() {
        FiscalDocument errore = doc(NC, ERROR, LocalDate.of(2026, 11, 30));
        errore.setSdiEsitoAt(LocalDateTime.of(2026, 12, 1, 8, 0));
        errore.setSdiErrorMsg("Errore scrittura file SDI [x]: disco pieno");

        SdiRiepilogoDTO r = service.riepilogoSdi(1, docs, OGGI);

        assertEquals(1, r.getKo());
        assertEquals(0, r.getKoUrgenti());
        SdiRiepilogoDTO.KoDTO k = r.getKoElenco().get(0);
        assertEquals("error", k.getStato());
        assertNull(k.getCodiceErrore(), "il codice si legge solo dagli scarti SDI");
        assertNull(k.getGiorniRimanenti());
        assertNull(k.getScadenza());
        assertEquals(3, k.getGiorniTrascorsi());
        assertFalse(k.isUrgente());
    }

    @Test
    @DisplayName("Non abbinati: numero e data del più recente dal servizio esiti")
    void nonAbbinati() {
        LocalDateTime ultimo = LocalDateTime.of(2026, 12, 3, 9, 41);
        when(sdiRispostaService.nonAbbinatiDelTenant(1)).thenReturn(new SdiRispostaService.NonAbbinati(2, ultimo));
        SdiRiepilogoDTO r = service.riepilogoSdi(1, docs, OGGI);
        assertEquals(2, r.getNonAbbinati());
        assertEquals(ultimo, r.getNonAbbinatiUltimo());
    }

    @Test
    @DisplayName("getDashboard: blocco sdi solo se richiesto (tenant_admin), altrimenti assente e non calcolato")
    void bloccoSoloPerTenantAdmin() {
        when(fiscalDocumentDAO.findByTenantId(1)).thenReturn(docs);
        doc(FT, SENT, OGGI);

        DashboardDTO admin = service.getDashboard(1, true);
        assertNotNull(admin.getSdi());
        assertEquals(1, admin.getSdi().getInAttesa());

        DashboardDTO altri = service.getDashboard(1, false);
        assertNull(altri.getSdi());
        verify(sdiRispostaService, org.mockito.Mockito.times(1)).nonAbbinatiDelTenant(any());
    }

    @Test
    @DisplayName("getDashboard senza blocco sdi: nessuna lettura della cartella non_abbinati")
    void senzaBloccoNessunaLettura() {
        when(fiscalDocumentDAO.findByTenantId(1)).thenReturn(docs);
        service.getDashboard(1, false);
        verify(sdiRispostaService, never()).nonAbbinatiDelTenant(any());
        verify(sdiEsitoDAO, never()).findByCodice(any());
    }
}
