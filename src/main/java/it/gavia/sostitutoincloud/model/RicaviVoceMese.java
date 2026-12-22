package it.gavia.sostitutoincloud.model;

import java.math.BigDecimal;
import java.time.YearMonth;

/**
 * Riga aggregata del grafico ricavi della dashboard: importi di un tipo di voce in un mese.
 *
 * @param docId          documento (fattura PM o NDC) a cui appartiene la riga; null per le
 *                       righe della vista per check-in, che non hanno documento
 * @param mese           mese di emissione del documento o di check-in della prenotazione
 * @param docImponibile  fiscal_document.imponibile del documento, per la quadratura; null
 *                       nella vista per check-in
 * @param tipoVoce       booking_split_economico.tipo_voce; null per le righe di NDC senza
 *                       voce di split (rettifiche) e per i documenti senza voci
 * @param fuoriCampo     voce fuori campo IVA art. 15 (bollo): fuori dall'imponibile del documento
 * @param imponibile     imponibile (negativo per le NDC)
 * @param iva            IVA (negativa per le NDC, 0 per forfettario e fuori campo)
 */
public record RicaviVoceMese(Integer docId, YearMonth mese, BigDecimal docImponibile, String tipoVoce,
                             boolean fuoriCampo, BigDecimal imponibile, BigDecimal iva) {
}
