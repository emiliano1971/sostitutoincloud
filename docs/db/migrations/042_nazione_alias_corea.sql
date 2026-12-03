-- ============================================
-- Migration 042: alias nazione dai valori reali degli export
-- ============================================
--
-- Alias usati dall'import per risolvere il paese del file ("Paese viaggiatore", nazionalità).
-- La 040 è generata dallo script e non si modifica: gli alias successivi arrivano con
-- migration incrementali come questa. Idempotente: l'alias si aggiunge una volta sola.
--
--   'Corea (Rep.)' → 320 Corea del Sud (KR)
--
-- Esecuzione:
--     psql -h localhost -U sostitutoincloud -d sostitutoincloud \
--          -f docs/db/migrations/042_nazione_alias_corea.sql

BEGIN;

UPDATE nazione
   SET alias = array_append(alias, 'Corea (Rep.)')
 WHERE codice_istat = '320'
   AND NOT ('Corea (Rep.)' = ANY (alias));

COMMIT;
