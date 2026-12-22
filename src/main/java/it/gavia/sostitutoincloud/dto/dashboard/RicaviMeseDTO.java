package it.gavia.sostitutoincloud.dto.dashboard;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/** Un mese del grafico ricavi: le due viste, la loro differenza e i segnali per la tabella. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RicaviMeseDTO {

    /** "2026-11". */
    private String meseKey;
    /** "Nov 2026". */
    private String mese;

    /** Per mese di emissione del documento (registro ritenute per le ritenute). */
    private SerieRicaviDTO documenti;
    /** Per mese di check-in della prenotazione. */
    private SerieRicaviDTO prenotazioni;
    /** documenti − prenotazioni. */
    private SerieRicaviDTO differenza;

    /** Prenotazioni con check-in nel mese, non stornate né cancellate, senza ricevuta attiva. */
    private int prenotazioniSenzaRicevuta;
    /** Come sopra, senza fattura PM attiva. */
    private int prenotazioniSenzaFattura;
    /** Prenotazioni a cui manca almeno uno dei due documenti (non la somma dei due conteggi). */
    private int prenotazioniSenzaDocumento;

    /** Righe di NDC senza voce di split (storno di fattura senza voci, righe libere), imponibile negativo. */
    private BigDecimal rettificheNdc;

    /** Ritenute del mese che vengono da ricevute annullate (restano nel registro e nell'F24). */
    private BigDecimal ritenuteRicevuteAnnullate;
    private int ricevuteAnnullateConRitenuta;

    /** Fatture PM e NDC del mese la cui somma delle voci non coincide con fiscal_document.imponibile. */
    private int documentiNonQuadrati;
    /** Somma delle differenze (imponibile del documento − somma delle voci) dei documenti non quadrati. */
    private BigDecimal differenzaQuadratura;
}
