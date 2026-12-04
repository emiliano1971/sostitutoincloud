-- Tenant da elaborare al tick del job delle risposte SDI (migration 046): attivi, con la
-- verifica automatica accesa e senza esecuzioni (job o pulsante) negli ultimi
-- sdi_risposte_intervallo_min minuti. Parametro: istante corrente (timestamp).
SELECT t.id
FROM tenant t
JOIN tenant_settings ts ON ts.fk_tenant_id = t.id
LEFT JOIN sdi_risposte_esecuzione e ON e.fk_tenant_id = t.id
WHERE t.stato = 'active'
  AND ts.sdi_risposte_auto
  AND (e.avviata_at IS NULL
       OR e.avviata_at <= CAST(? AS TIMESTAMP) - make_interval(mins => ts.sdi_risposte_intervallo_min))
ORDER BY e.avviata_at NULLS FIRST, t.id
