-- ============================================
-- Migration 044: descrizione della Natura IVA N1
-- ============================================
--
-- La lookup NATURA_IVA descriveva N1 come "Escluse art.13 (forfettario)": N1 sono le
-- operazioni escluse ex art. 15 DPR 633/72 (es. rimborso del bollo), e il forfettario
-- usa N2.2. Solo la descrizione cambia: codice e id restano, nessun dato collegato tocca.
-- Rieseguibile: aggiorna solo se la descrizione è ancora diversa.
--
-- Esecuzione:
--     psql -h localhost -U sostitutoincloud -d sostitutoincloud \
--          -f docs/db/migrations/044_natura_n1_descrizione.sql

BEGIN;

UPDATE regime_fiscale
   SET descrizione = 'Escluse ex art. 15'
 WHERE metadata = 'NATURA_IVA'
   AND codice = 'N1'
   AND descrizione IS DISTINCT FROM 'Escluse ex art. 15';

COMMIT;
