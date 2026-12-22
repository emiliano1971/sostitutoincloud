-- Grafico ricavi, vista "Prenotazioni (check-in)": voci dello split in fattura PM per mese di
-- check-in, escluse le prenotazioni stornate e cancellate (come i ricavi della dashboard).
-- Stesse regole di imponibile e IVA della fattura PM (voci_fatture_per_mese.sql), con il
-- regime del tenant al posto di quello del documento:
--  * forfettario (parametro 2 = true): imponibile = lordo, IVA 0;
--  * ordinario: imponibile della riga, o lordo / 1.22 per le righe senza imponibile;
--  * voci fuori campo (bollo): lordo, senza IVA.
--
-- Parametri: 1) forfettario  2) forfettario  3) tenantId  4) check-in da (incluso)  5) check-in a (escluso)
SELECT DATE_TRUNC('month', b.checkin_date)::date AS mese,
       bse.tipo_voce                             AS tipo_voce,
       bse.fuori_campo                           AS fuori_campo,
       COALESCE(SUM(CASE WHEN bse.fuori_campo OR ? THEN bse.importo
                         ELSE COALESCE(bse.imponibile, ROUND(bse.importo / 1.22, 2)) END), 0) AS imponibile,
       COALESCE(SUM(CASE WHEN bse.fuori_campo OR ? THEN 0
                         ELSE bse.importo - COALESCE(bse.imponibile, ROUND(bse.importo / 1.22, 2)) END), 0) AS iva
FROM booking_split_economico bse
         JOIN booking b ON b.id = bse.fk_booking_id
         JOIN stato_prenotazione sp ON sp.id = b.fk_stato_prenotazione_id
WHERE bse.fk_tenant_id = ?
  AND bse.include_in_fattura_pm
  AND bse.deleted_at IS NULL
  AND sp.codice NOT IN ('stornata', 'cancelled')
  AND b.checkin_date >= ?
  AND b.checkin_date < ?
GROUP BY DATE_TRUNC('month', b.checkin_date), bse.tipo_voce, bse.fuori_campo
ORDER BY mese
