-- ============================================
-- Migration 043: archivio dei file originali dell'import prenotazioni/ospiti
-- ============================================
--
-- tenant.import_archivio_abilitato: archiviazione dei file di import attiva per il tenant.
--   Default FALSE per tutti, compresi i tenant esistenti. Si cambia solo da DB: nessun
--   endpoint, DTO o campo nel frontend (non compare in /api/settings né nelle risposte tenant).
--
-- import_file: un record per ogni file originale salvato alla CONFERMA di un import (file
--   prenotazioni e, se presente, file ospiti). Il file sta in
--   {app.storage.import-path}/{path_relativo} = {tenantId}/{anno}/{timestamp}_{import_id}_{tipo}.{ext};
--   il nome originale resta solo qui. Nessun contenuto a DB.
--   delete_after = created_at + N mesi (app.import-file.retention-mesi, default 12), calcolato
--   all'inserimento: il job di retention giornaliero cancella file e riga, e scrive l'audit.
--   Immutabile come audit_log: niente updated_at.
--
-- Esecuzione:
--     psql -h localhost -U sostitutoincloud -d sostitutoincloud \
--          -f docs/db/migrations/043_import_file.sql

BEGIN;

ALTER TABLE tenant ADD COLUMN IF NOT EXISTS import_archivio_abilitato BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN tenant.import_archivio_abilitato IS
    'Archiviazione dei file originali dell''import (import_file) attiva per il tenant. Solo da DB';

CREATE TABLE IF NOT EXISTS import_file (
    id                  SERIAL          PRIMARY KEY,
    fk_tenant_id        INTEGER         NOT NULL REFERENCES tenant(id) ON DELETE CASCADE,
    fk_utente_id        INTEGER         REFERENCES utente(id) ON DELETE SET NULL,
    import_id           UUID            NOT NULL,
    tipo                VARCHAR(12)     NOT NULL CHECK (tipo IN ('prenotazioni', 'ospiti')),
    nome_originale      VARCHAR(255),
    path_relativo       VARCHAR(300)    NOT NULL UNIQUE,
    dimensione_bytes    BIGINT          NOT NULL,
    sha256              CHAR(64)        NOT NULL,
    created_at          TIMESTAMP       NOT NULL DEFAULT NOW(),
    delete_after        TIMESTAMP       NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_import_file_delete_after ON import_file (delete_after);
CREATE INDEX IF NOT EXISTS idx_import_file_tenant ON import_file (fk_tenant_id, created_at);

COMMENT ON TABLE import_file IS
    'File originali dell''import prenotazioni/ospiti salvati alla conferma (solo tenant con '
    'import_archivio_abilitato). Nessun endpoint di download. Retention: delete_after.';
COMMENT ON COLUMN import_file.import_id IS 'importSessionId della conferma: comune al file prenotazioni e al file ospiti';
COMMENT ON COLUMN import_file.path_relativo IS 'Relativo a app.storage.import-path: {tenantId}/{anno}/{file}';

COMMIT;
