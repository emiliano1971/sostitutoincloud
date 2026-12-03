-- ============================================
-- Migration 041: codice_9 completo, paese di nascita e città dell'ospite
-- ============================================
--
-- nazione.codice_9: regola confermata '100000' + codice_istat (codifica a 9 cifre dei file
--   ospiti, stile Alloggiati). La 040 lo valorizzava solo per l'Italia (100000100); qui si
--   completa per tutte le righe, storici compresi. La risoluzione dell'import ignora comunque
--   gli storici (attivo = FALSE): paese NULL e avviso in anteprima.
--
-- booking.guest_paese_nascita_iso: paese di nascita (colonna "Nazione" del file ospiti),
--   ISO 3166-1 alpha-2, solo informativo. Non incide su guest_country, sul paese della
--   fattura, sul blocco SDI né sul calcolo del CF. Nessuna FK.
--
-- booking.guest_citta: città dell'ospite, usata come Comune della Sede del cessionario
--   straniero nell'XML SDI (se manca: "N.D."). Un valore senza lettere (es. ".") conta come
--   mancante: lo normalizza il codice.
--
-- Nessun aggiornamento delle prenotazioni esistenti: i paesi mancanti si correggono riga per
-- riga dall'elenco "Stranieri senza paese".
--
-- Esecuzione:
--     psql -h localhost -U sostitutoincloud -d sostitutoincloud \
--          -f docs/db/migrations/041_codice9_paese_nascita_citta.sql

BEGIN;

UPDATE nazione SET codice_9 = '100000' || codice_istat WHERE codice_9 IS NULL;

COMMENT ON COLUMN nazione.codice_9 IS 'Codifica a 9 cifre dei file di import: ''100000'' + codice_istat';

ALTER TABLE booking ADD COLUMN IF NOT EXISTS guest_paese_nascita_iso CHAR(2);
ALTER TABLE booking ADD COLUMN IF NOT EXISTS guest_citta VARCHAR(100);

COMMENT ON COLUMN booking.guest_paese_nascita_iso IS 'Paese di nascita ISO alpha-2 (file ospiti, colonna Nazione): solo informativo';
COMMENT ON COLUMN booking.guest_citta IS 'Città dell''ospite: Comune della Sede del cessionario straniero nell''XML SDI';

COMMIT;
