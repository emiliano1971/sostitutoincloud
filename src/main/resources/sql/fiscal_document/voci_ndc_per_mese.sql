-- Grafico ricavi, vista "Documenti emessi": righe delle note di credito non annullate per
-- mese di emissione della NDC (non della fattura stornata), con segno negativo.
--  * righe con fk_split_economico_id: tipo voce della riga di split stornata;
--  * righe senza (storno di una fattura senza voci, o riga libera): tipo_voce NULL,
--    il service le mette in "Rettifiche da nota di credito";
--  * imponibile_stornato è già calcolato da NdcService (lordo per le aliquote 0 e le voci
--    fuori campo); IVA = importo - imponibile.
-- doc_imponibile (negativo nel DB) serve alla quadratura come per le fatture.
--
-- Parametri: 1) tenantId  2) issue_date da (incluso)  3) issue_date a (escluso)
SELECT fd.id                                    AS doc_id,
       DATE_TRUNC('month', fd.issue_date)::date AS mese,
       fd.imponibile                            AS doc_imponibile,
       bse.tipo_voce                            AS tipo_voce,
       COALESCE(bse.fuori_campo, FALSE)         AS fuori_campo,
       -COALESCE(SUM(COALESCE(r.imponibile_stornato, r.importo_stornato)), 0)                 AS imponibile,
       -COALESCE(SUM(r.importo_stornato - COALESCE(r.imponibile_stornato, r.importo_stornato)), 0) AS iva
FROM fiscal_document fd
         JOIN tipo_documento td ON td.id = fd.fk_tipo_documento_id
         JOIN stato_documento sd ON sd.id = fd.fk_stato_documento_id
         LEFT JOIN fiscal_document_riga_ndc r ON r.fk_fiscal_document_id = fd.id
         LEFT JOIN booking_split_economico bse ON bse.id = r.fk_split_economico_id
WHERE fd.fk_tenant_id = ?
  AND td.codice = 'nota_credito'
  AND sd.codice <> 'annullata'
  AND fd.issue_date >= ?
  AND fd.issue_date < ?
GROUP BY fd.id, DATE_TRUNC('month', fd.issue_date), fd.imponibile, bse.tipo_voce, COALESCE(bse.fuori_campo, FALSE)
ORDER BY mese, fd.id
