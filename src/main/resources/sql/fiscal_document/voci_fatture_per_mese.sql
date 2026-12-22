-- Grafico ricavi, vista "Documenti emessi": voci delle fatture PM non annullate per mese di
-- emissione, una riga per (fattura, tipo voce, fuori campo).
--
-- La fattura PM non ha righe proprie salvate: le voci sono quelle dello split
-- (include_in_fattura_pm, non eliminate), la stessa fonte di PDF e XML
-- (DocumentGenerationService). Stesse regole di calcolo dell'emissione:
--  * forfettario (documento con aliquota_iva = 0): imponibile = lordo, IVA 0;
--  * ordinario: imponibile della riga, o lordo / 1.22 per le righe senza imponibile
--    (create prima della migration 020); IVA = lordo - imponibile;
--  * voci fuori campo (bollo): lordo, senza IVA, fuori dall'imponibile del documento.
-- doc_imponibile serve al service per la quadratura (somma voci = fiscal_document.imponibile).
-- LEFT JOIN: una fattura senza voci compare con tipo_voce NULL e non quadra.
--
-- Parametri: 1) tenantId  2) issue_date da (incluso)  3) issue_date a (escluso)
SELECT fd.id                                    AS doc_id,
       DATE_TRUNC('month', fd.issue_date)::date AS mese,
       fd.imponibile                            AS doc_imponibile,
       bse.tipo_voce                            AS tipo_voce,
       COALESCE(bse.fuori_campo, FALSE)         AS fuori_campo,
       COALESCE(SUM(CASE WHEN bse.fuori_campo OR fd.aliquota_iva = 0 THEN bse.importo
                         ELSE COALESCE(bse.imponibile, ROUND(bse.importo / 1.22, 2)) END), 0) AS imponibile,
       COALESCE(SUM(CASE WHEN bse.fuori_campo OR fd.aliquota_iva = 0 THEN 0
                         ELSE bse.importo - COALESCE(bse.imponibile, ROUND(bse.importo / 1.22, 2)) END), 0) AS iva
FROM fiscal_document fd
         JOIN tipo_documento td ON td.id = fd.fk_tipo_documento_id
         JOIN stato_documento sd ON sd.id = fd.fk_stato_documento_id
         LEFT JOIN booking_split_economico bse
                   ON bse.fk_booking_id = fd.fk_booking_id
                  AND bse.include_in_fattura_pm
                  AND bse.deleted_at IS NULL
WHERE fd.fk_tenant_id = ?
  AND td.codice = 'fattura'
  AND sd.codice <> 'annullata'
  AND fd.issue_date >= ?
  AND fd.issue_date < ?
GROUP BY fd.id, DATE_TRUNC('month', fd.issue_date), fd.imponibile, bse.tipo_voce, COALESCE(bse.fuori_campo, FALSE)
ORDER BY mese, fd.id
