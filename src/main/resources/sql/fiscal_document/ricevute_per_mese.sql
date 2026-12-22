-- Grafico ricavi, vista "Documenti emessi": canone delle ricevute (Ricavi OW) per mese di
-- emissione. Escluse le ricevute annullate. Si legge dalle ricevute e non dal registro
-- ritenute perché la riga di registro non è garantita per ogni ricevuta (la registrazione
-- in DocumentGenerationService è best-effort); dal registro arrivano solo le ritenute.
--
-- Parametri: 1) tenantId  2) issue_date da (incluso)  3) issue_date a (escluso)
SELECT DATE_TRUNC('month', fd.issue_date)::date AS mese,
       COALESCE(SUM(fd.imponibile), 0)          AS canone,
       COUNT(*)                                 AS numero
FROM fiscal_document fd
         JOIN tipo_documento td ON td.id = fd.fk_tipo_documento_id
         JOIN stato_documento sd ON sd.id = fd.fk_stato_documento_id
WHERE fd.fk_tenant_id = ?
  AND td.codice = 'ricevuta'
  AND sd.codice <> 'annullata'
  AND fd.issue_date >= ?
  AND fd.issue_date < ?
GROUP BY DATE_TRUNC('month', fd.issue_date)
ORDER BY mese
