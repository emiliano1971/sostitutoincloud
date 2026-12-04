-- ============================================
-- Migration 046: verifica automatica delle risposte SDI per tenant
-- ============================================
--
-- 1. tenant_settings.sdi_risposte_auto / sdi_risposte_intervallo_min: il job schedulato
--    (SdiRisposteJob, un solo tick al minuto per tutti i tenant) esegue per ogni tenant attivo
--    l'equivalente di "Verifica risposte SDI" quando è passato l'intervallo dall'ultima
--    esecuzione. Default spento: nulla cambia finché il super_admin non lo accende.
--    Modificabili solo dal super_admin (/api/admin/tenants/{id}/sdi-risposte), non
--    dall'upsert delle impostazioni del tenant.
--
-- 2. sdi_risposte_esecuzione: ultima esecuzione per tenant (job o pulsante del tenant_admin),
--    una riga per tenant aggiornata con upsert. Tabella a parte perché il job scrive ogni
--    pochi minuti e non deve interferire con il salvataggio di tenant_settings.
--
-- 3. COMMENT di tenant_settings.sdi_abilitato: il flag governa solo gli invii; la lettura
--    delle risposte (pulsante "Verifica risposte SDI", job, "Applica" e "Carica" notifica dal
--    dettaglio documento) non dipende più dal flag.
--
-- Rieseguibile: IF NOT EXISTS e vincolo aggiunto solo se manca.
--
-- Esecuzione:
--     psql -h localhost -U sostitutoincloud -d sostitutoincloud \
--          -f docs/db/migrations/046_sdi_risposte_auto.sql

ALTER TABLE tenant_settings
    ADD COLUMN IF NOT EXISTS sdi_risposte_auto           BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS sdi_risposte_intervallo_min INTEGER NOT NULL DEFAULT 15;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_tenant_settings_sdi_risposte_intervallo') THEN
        ALTER TABLE tenant_settings ADD CONSTRAINT chk_tenant_settings_sdi_risposte_intervallo
            CHECK (sdi_risposte_intervallo_min >= 5);
    END IF;
END $$;

COMMENT ON COLUMN tenant_settings.sdi_risposte_auto IS
    'Verifica automatica delle risposte SDI (job schedulato). Indipendente da sdi_abilitato: '
    'leggere le risposte non trasmette nulla. Modificabile solo dal super_admin.';
COMMENT ON COLUMN tenant_settings.sdi_risposte_intervallo_min IS
    'Minuti tra due verifiche automatiche delle risposte SDI (minimo 5). Conta anche '
    'l esecuzione manuale del pulsante "Verifica risposte SDI".';

COMMENT ON COLUMN tenant_settings.sdi_abilitato IS
    'Governa solo gli invii allo SDI: se false l applicazione non trasmette (invio singolo, riprova, '
    'massivo, auto-invio; sdi_auto_send viene ignorato) e gli XML in uscita restano bloccati. '
    'La lettura delle risposte (Verifica risposte SDI, job automatico, Applica e Carica notifica; '
    'migration 046) non dipende da questo flag: ci sono documenti inviati fuori dall applicazione.';

CREATE TABLE IF NOT EXISTS sdi_risposte_esecuzione (
    id              SERIAL          PRIMARY KEY,
    fk_tenant_id    INTEGER         NOT NULL UNIQUE REFERENCES tenant(id) ON DELETE CASCADE,
    origine         VARCHAR(10)     NOT NULL CHECK (origine IN ('job', 'manuale')),
    avviata_at      TIMESTAMP       NOT NULL,
    durata_ms       INTEGER         NOT NULL DEFAULT 0,
    elaborati       INTEGER         NOT NULL DEFAULT 0,
    accettati       INTEGER         NOT NULL DEFAULT 0,
    scartati        INTEGER         NOT NULL DEFAULT 0,
    non_abbinati    INTEGER         NOT NULL DEFAULT 0,
    errori          INTEGER         NOT NULL DEFAULT 0,
    errore          TEXT,
    ultima_ok_at    TIMESTAMP,
    created_at      TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMP       NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE sdi_risposte_esecuzione IS
    'Ultima verifica delle risposte SDI per tenant (job o pulsante), una riga per tenant (migration 046).';
COMMENT ON COLUMN sdi_risposte_esecuzione.origine IS 'job = verifica automatica; manuale = pulsante del tenant_admin.';
COMMENT ON COLUMN sdi_risposte_esecuzione.avviata_at IS 'Inizio dell ultima esecuzione: base dell intervallo del job.';
COMMENT ON COLUMN sdi_risposte_esecuzione.errori IS 'File non elaborati (non abbinati compresi) o con errore.';
COMMENT ON COLUMN sdi_risposte_esecuzione.errore IS 'Errore che ha impedito l esecuzione (null = eseguita).';
COMMENT ON COLUMN sdi_risposte_esecuzione.ultima_ok_at IS 'Inizio dell ultima esecuzione senza errore bloccante.';

DROP TRIGGER IF EXISTS trg_sdi_risposte_esecuzione_updated_at ON sdi_risposte_esecuzione;
CREATE TRIGGER trg_sdi_risposte_esecuzione_updated_at
    BEFORE UPDATE ON sdi_risposte_esecuzione
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
