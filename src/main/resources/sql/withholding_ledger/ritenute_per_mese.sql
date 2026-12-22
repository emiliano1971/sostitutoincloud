-- Grafico ricavi, vista "Documenti emessi": ritenute per mese, stesso criterio di F24,
-- liquidazioni e CU (mese di emissione della ricevuta = periodo del registro).
--  * escluse solo le righe 'stornata' (ritenuta stornata prima del versamento);
--  * righe di credito da NDC ('credito_imposta', negative) e la loro parte già usata in un F24
--    ('compensato', negativa) contano nel mese di emissione della NDC, che è il documento della
--    riga (fk_fiscal_document_id). Non si usa il loro periodo: la compensazione parziale crea la
--    riga 'compensato' con il periodo dell'F24 che la usa (F24Service.applicaCrediti). Così il
--    mese della NDC vale sempre l'intero credito, prima e dopo la compensazione;
--  * le ritenute di ricevute annullate restano (il registro non le toglie, l'F24 le ha
--    versate): sono contate anche a parte come segnale per il dettaglio del mese.
--
-- Parametri: 1) tenantId  2) primo giorno da (incluso)  3) primo giorno a (escluso)
WITH righe AS (
    SELECT wl.ritenuta_amount,
           CASE WHEN wl.stato IN ('credito_imposta', 'compensato') AND fd.issue_date IS NOT NULL
                THEN DATE_TRUNC('month', fd.issue_date)::date
                ELSE make_date(wl.periodo_anno, wl.periodo_mese, 1) END AS mese,
           (td.codice = 'ricevuta' AND sd.codice = 'annullata')        AS ricevuta_annullata
    FROM withholding_ledger wl
             LEFT JOIN fiscal_document fd ON fd.id = wl.fk_fiscal_document_id
             LEFT JOIN tipo_documento td ON td.id = fd.fk_tipo_documento_id
             LEFT JOIN stato_documento sd ON sd.id = fd.fk_stato_documento_id
    WHERE wl.fk_tenant_id = ?
      AND wl.stato <> 'stornata'
)
SELECT mese,
       COALESCE(SUM(ritenuta_amount), 0)                                     AS ritenute,
       COALESCE(SUM(ritenuta_amount) FILTER (WHERE ricevuta_annullata), 0)   AS ritenute_ricevute_annullate,
       COUNT(*) FILTER (WHERE ricevuta_annullata)                            AS ricevute_annullate
FROM righe
WHERE mese >= ?
  AND mese < ?
GROUP BY mese
ORDER BY mese
