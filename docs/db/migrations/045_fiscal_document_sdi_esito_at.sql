-- ============================================
-- Migration 045: data dell'ultimo esito SDI sul documento fiscale
-- ============================================
--
-- fiscal_document.sdi_esito_at = momento in cui l'applicazione ha registrato l'ultimo esito
-- SDI (RC / MC → accepted, NS → rejected) o l'errore di generazione/scrittura del file
-- (stato 'error'). Serve alle card SDI della dashboard (data dello scarto, giorni trascorsi,
-- termine di reinvio). La notifica di scarto non ha una data propria (DataOraRicezione è la
-- ricezione della fattura da parte dello SDI): la data è quella di elaborazione dell'esito.
-- Azzerata quando il documento torna in attesa (nuovo invio, "Riprova", invio manuale).
--
-- Da questa migration anche fk_sdi_esito_id viene valorizzato (RC / MC / NS), così RC e MC
-- si distinguono (prima restava sempre NULL).
--
-- Recupero dello storico, solo sulle righe ancora senza data:
--   - accepted / rejected: data e codice dall'ultima riga di audit_log sdi.risposta.rc|mc|ns
--     del documento (scritta da SdiRispostaService.applicaNotifica). Senza riga di audit
--     (es. stato cambiato a mano) la data resta NULL.
--   - error: APPROSSIMAZIONE con updated_at. Lo stato 'error' non scrive audit: updated_at
--     è l'ultima modifica della riga, di norma il fallimento stesso, ma può essere successiva.
--
-- Rieseguibile: ADD COLUMN IF NOT EXISTS e aggiornamenti solo dove sdi_esito_at è NULL.
--
-- Esecuzione:
--     psql -h localhost -U sostitutoincloud -d sostitutoincloud \
--          -f docs/db/migrations/045_fiscal_document_sdi_esito_at.sql

BEGIN;

ALTER TABLE fiscal_document ADD COLUMN IF NOT EXISTS sdi_esito_at TIMESTAMP;

COMMENT ON COLUMN fiscal_document.sdi_esito_at IS
    'Migration 045: ultimo esito SDI registrato (RC/MC/NS) o errore di invio (stato error). '
    'NULL finché il documento è in attesa. Storico: da audit_log; per error approssimato con updated_at.';

-- accepted / rejected: ultimo esito coerente con lo stato attuale
WITH esiti AS (
    SELECT DISTINCT ON (a.entity_id)
           a.entity_id,
           a.created_at,
           UPPER(SUBSTRING(a.action FROM 'sdi\.risposta\.(rc|mc|ns)$')) AS codice
      FROM audit_log a
      JOIN fiscal_document fd ON fd.id = a.entity_id
      JOIN stato_documento s  ON s.id = fd.fk_stato_documento_id
     WHERE a.entity_type = 'FiscalDocument'
       AND (   (s.codice = 'accepted' AND a.action IN ('sdi.risposta.rc', 'sdi.risposta.mc'))
            OR (s.codice = 'rejected' AND a.action = 'sdi.risposta.ns'))
       AND fd.sdi_esito_at IS NULL
     ORDER BY a.entity_id, a.created_at DESC, a.id DESC
)
UPDATE fiscal_document fd
   SET sdi_esito_at    = e.created_at,
       fk_sdi_esito_id = COALESCE((SELECT id FROM sdi_esito WHERE codice = e.codice), fd.fk_sdi_esito_id)
  FROM esiti e
 WHERE fd.id = e.entity_id
   AND fd.sdi_esito_at IS NULL;

-- error: approssimazione con updated_at (nessun audit dell'errore)
UPDATE fiscal_document fd
   SET sdi_esito_at = fd.updated_at
 WHERE fd.sdi_esito_at IS NULL
   AND fd.fk_stato_documento_id = (SELECT id FROM stato_documento WHERE codice = 'error');

COMMIT;
