-- ============================================================
-- schema-target.sql
-- Schema PostgreSQL 18 — sostitutoincloud PMS fiscale
-- Generato da: docs/db/analisi-mock.md
-- ============================================================

-- ============================================================
-- TIPI ENUM
-- Solo per stati e ruoli con valori fissi e definitivi.
-- Valori suscettibili di crescita o con attributi aggiuntivi
-- sono gestiti tramite tabelle lookup (vedi sezione seguente).
-- ============================================================

CREATE TYPE user_role AS ENUM (
    'super_admin',
    'tenant_admin',
    'pm_user',
    'owner_user'
);

CREATE TYPE tenant_status AS ENUM (
    'draft',
    'active',
    'suspended',
    'closed'
);

CREATE TYPE owner_type AS ENUM (
    'persona_fisica',
    'piva',
    'societa'
);


CREATE TYPE payment_status AS ENUM (
    'pending',
    'received',
    'failed'
);

CREATE TYPE settlement_status AS ENUM (
    'pending',
    'calculated',
    'approved',
    'paid'
);

CREATE TYPE f24_status AS ENUM (
    'draft',
    'ready',
    'sent',
    'paid',
    'error'
);

CREATE TYPE cu_status AS ENUM (
    'draft',
    'generated',
    'sent',
    'delivered'
);

CREATE TYPE tourist_tax_collection AS ENUM (
    'contanti',
    'payment_link',
    'altro'
);


-- ============================================================
-- FUNZIONE updated_at
-- Applica il trigger su ogni tabella che necessita
-- di aggiornamento automatico del campo updated_at.
-- ============================================================

CREATE OR REPLACE FUNCTION set_updated_at()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = NOW();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;


-- ============================================================
-- TABELLE LOOKUP
-- Valori che possono crescere nel tempo o che hanno
-- attributi propri (commissioni, descrizioni, flag).
-- ============================================================

-- Canali OTA (Airbnb, Booking.com, Vrbo, ecc.)
CREATE TABLE canale_ota (
    id                      SERIAL          PRIMARY KEY,
    codice                  VARCHAR(30)     NOT NULL UNIQUE,   -- chiave applicativa es. 'airbnb'
    nome                    VARCHAR(100)    NOT NULL,
    commissione_default_pct DECIMAL(5,2)    NOT NULL DEFAULT 0,
    tassa_soggiorno_inclusa BOOLEAN         NOT NULL DEFAULT FALSE,
    -- migration 021: true = commissione nel file lorda (IVA inclusa), false = netta (es. Airbnb)
    commissione_ivata       BOOLEAN         NOT NULL DEFAULT TRUE,
    attivo                  BOOLEAN         NOT NULL DEFAULT TRUE,
    created_at              TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE canale_ota IS
    'Canali OTA supportati dalla piattaforma. '
    'Gestito come lookup per consentire aggiunta di nuovi canali senza modificare il codice.';
COMMENT ON COLUMN canale_ota.commissione_ivata IS
    'true = commissione nel file di import '
    'è lorda (IVA inclusa, es. Booking.com). '
    'false = commissione nel file è netta, '
    'il sistema aggiunge IVA 22% '
    '(es. Airbnb). '
    'Default true per retrocompatibilità.';

CREATE TRIGGER trg_canale_ota_updated_at
    BEFORE UPDATE ON canale_ota
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Tipologie di immobile (LT, B&B, Affittacamere, ecc.)
CREATE TABLE tipo_immobile (
    id          SERIAL          PRIMARY KEY,
    codice      VARCHAR(10)     NOT NULL UNIQUE,
    descrizione VARCHAR(100)    NOT NULL,
    attivo      BOOLEAN         NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE tipo_immobile IS
    'Tipologie catastali/fiscali di immobile (LT = Locazione Turistica, B&B, ecc.). '
    'Lookup per supportare futuri tipi senza modifiche allo schema.';

CREATE TRIGGER trg_tipo_immobile_updated_at
    BEFORE UPDATE ON tipo_immobile
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Tipologie di documento fiscale
CREATE TABLE tipo_documento (
    id              SERIAL          PRIMARY KEY,
    codice          VARCHAR(20)     NOT NULL UNIQUE,   -- es. 'fattura', 'ricevuta', 'nota_credito'
    descrizione     VARCHAR(100)    NOT NULL,
    richiede_iva    BOOLEAN         NOT NULL DEFAULT FALSE,
    trasmesso_sdi   BOOLEAN         NOT NULL DEFAULT FALSE,
    attivo          BOOLEAN         NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE tipo_documento IS
    'Tipologie di documento fiscale emettibile (fattura elettronica, ricevuta, nota di credito). '
    'Lookup per consentire nuovi tipi (es. fattura PA) senza modificare gli enum.';

CREATE TRIGGER trg_tipo_documento_updated_at
    BEFORE UPDATE ON tipo_documento
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Codici tributo F24
CREATE TABLE codice_tributo (
    id          SERIAL          PRIMARY KEY,
    codice      CHAR(4)         NOT NULL UNIQUE,   -- es. '1919'
    descrizione VARCHAR(250)    NOT NULL,
    attivo      BOOLEAN         NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE codice_tributo IS
    'Codici tributo per modello F24 (es. 1919 = ritenute locazioni brevi ex art. 4 DL 50/2017). '
    'Lookup per supportare futuri codici tributo senza modifiche allo schema.';

CREATE TRIGGER trg_codice_tributo_updated_at
    BEFORE UPDATE ON codice_tributo
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Esiti SDI (Sistema di Interscambio)
CREATE TABLE sdi_esito (
    id          SERIAL          PRIMARY KEY,
    codice      CHAR(2)         NOT NULL UNIQUE,   -- RC, MC, NS, DT, AT
    descrizione VARCHAR(150)    NOT NULL,
    created_at  TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE sdi_esito IS
    'Codici esito restituiti dal SDI per fatture elettroniche. '
    'Lookup perché l Agenzia delle Entrate può introdurre nuovi codici.';

CREATE TRIGGER trg_sdi_esito_updated_at
    BEFORE UPDATE ON sdi_esito
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Regole tassa di soggiorno per comune
CREATE TABLE regola_tassa_soggiorno (
    id                      SERIAL          PRIMARY KEY,
    comune                  VARCHAR(100)    NOT NULL,
    provincia               CHAR(2)         NOT NULL,
    importo_per_notte       DECIMAL(5,2)    NOT NULL,
    max_notti               SMALLINT        NOT NULL DEFAULT 7,
    eta_esenzione           SMALLINT,                   -- NULL = nessuna esenzione per età
                                                        -- valore N = ospiti sotto N anni sono esenti
    valida_dal              DATE            NOT NULL,
    valida_al               DATE,                       -- NULL = ancora in vigore
    attivo                  BOOLEAN         NOT NULL DEFAULT TRUE,
    region                  VARCHAR(100),
    max_amount_per_person   DECIMAL(5,2),
    exemptions              TEXT,
    notes                   TEXT,
    fk_tenant_id            INTEGER         REFERENCES tenant(id) ON DELETE CASCADE,
    created_at              TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE regola_tassa_soggiorno IS
    'Regole comunali per il calcolo della tassa di soggiorno. '
    'eta_esenzione: ospiti con età strettamente inferiore a questo valore sono esenti (NULL = nessuna esenzione). '
    'Lookup perché le tariffe variano per delibera comunale e cambiano nel tempo.';

CREATE TRIGGER trg_regola_tassa_soggiorno_updated_at
    BEFORE UPDATE ON regola_tassa_soggiorno
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Fasce di età della tassa di soggiorno (figlia di regola_tassa_soggiorno)
CREATE TABLE tassa_fascia_eta (
    id              SERIAL          PRIMARY KEY,
    fk_regola_id    INTEGER         NOT NULL REFERENCES regola_tassa_soggiorno(id) ON DELETE CASCADE,
    label           VARCHAR(50)     NOT NULL,
    min_age         SMALLINT        NOT NULL,
    max_age         SMALLINT        NOT NULL,
    reduction_pct   SMALLINT        NOT NULL DEFAULT 0,
    created_at      TIMESTAMP       NOT NULL DEFAULT NOW()
);

-- Stagioni della tassa di soggiorno (figlia di regola_tassa_soggiorno)
CREATE TABLE tassa_stagione (
    id              SERIAL          PRIMARY KEY,
    fk_regola_id    INTEGER         NOT NULL REFERENCES regola_tassa_soggiorno(id) ON DELETE CASCADE,
    label           VARCHAR(50)     NOT NULL,
    start_month     SMALLINT        NOT NULL,
    start_day       SMALLINT        NOT NULL,
    end_month       SMALLINT        NOT NULL,
    end_day         SMALLINT        NOT NULL,
    reduction_pct   SMALLINT        NOT NULL DEFAULT 0,
    created_at      TIMESTAMP       NOT NULL DEFAULT NOW()
);

-- Zone della tassa di soggiorno (figlia di regola_tassa_soggiorno)
CREATE TABLE tassa_zona (
    id              SERIAL          PRIMARY KEY,
    fk_regola_id    INTEGER         NOT NULL REFERENCES regola_tassa_soggiorno(id) ON DELETE CASCADE,
    label           VARCHAR(100)    NOT NULL,
    reduction_pct   SMALLINT        NOT NULL DEFAULT 0,
    created_at      TIMESTAMP       NOT NULL DEFAULT NOW()
);

-- Indici sulle tabelle figlie
CREATE INDEX IF NOT EXISTS idx_fascia_eta_regola
    ON tassa_fascia_eta(fk_regola_id);
CREATE INDEX IF NOT EXISTS idx_stagione_regola
    ON tassa_stagione(fk_regola_id);
CREATE INDEX IF NOT EXISTS idx_zona_regola
    ON tassa_zona(fk_regola_id);


-- Scenari fiscali applicabili alle prenotazioni
CREATE TABLE scenario_fiscale (
    id          SERIAL          PRIMARY KEY,
    codice      VARCHAR(30)     NOT NULL UNIQUE,
    descrizione VARCHAR(200)    NOT NULL,
    attivo      BOOLEAN         NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE scenario_fiscale IS
    'Scenari fiscali che determinano come vengono emessi i documenti per una prenotazione '
    '(es. quale documento emette il PM, quale l owner, aliquote applicabili). '
    'Lookup per consentire nuovi scenari senza modifiche allo schema.';

CREATE TRIGGER trg_scenario_fiscale_updated_at
    BEFORE UPDATE ON scenario_fiscale
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Stati del workflow prenotazione
CREATE TABLE stato_prenotazione (
    id          SERIAL          PRIMARY KEY,
    codice      VARCHAR(30)     NOT NULL UNIQUE,
    descrizione VARCHAR(150)    NOT NULL,
    finale      BOOLEAN         NOT NULL DEFAULT FALSE,   -- TRUE per stati terminali (settled, cancelled)
    attivo      BOOLEAN         NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMP       NOT NULL DEFAULT NOW()
);
-- migration 029: commento allineato al flusso con 'stornata'
COMMENT ON TABLE stato_prenotazione IS
    'Stati del workflow di una prenotazione: imported → enriched → ready → doc_issued → settled; '
    'cancelled per le prenotazioni annullate. '
    'doc_issued/ready → stornata con la nota di credito totale sulla fattura PM: blocca '
    'l''emissione di nuovi documenti e il ricalcolo dello stato; si esce annullando la NDC '
    '(torna doc_issued o ready). Per riemettere i documenti la si copia in una nuova '
    'prenotazione (fk_booking_origine_id): l''originale resta stornata. '
    'finale = TRUE solo per gli stati terminali non reversibili (settled, cancelled). '
    'Lookup per consentire nuovi stati senza modificare il codice.';

CREATE TRIGGER trg_stato_prenotazione_updated_at
    BEFORE UPDATE ON stato_prenotazione
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Stati del workflow documento fiscale
CREATE TABLE stato_documento (
    id          SERIAL          PRIMARY KEY,
    codice      VARCHAR(30)     NOT NULL UNIQUE,
    descrizione VARCHAR(150)    NOT NULL,
    is_error    BOOLEAN         NOT NULL DEFAULT FALSE,   -- TRUE per stati di errore
    finale      BOOLEAN         NOT NULL DEFAULT FALSE,   -- TRUE per stati terminali
    attivo      BOOLEAN         NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE stato_documento IS
    'Stati del ciclo di vita di un documento fiscale (draft → ready → sent_sdi → accepted / rejected). '
    'is_error = TRUE identifica stati anomali che richiedono intervento manuale. '
    'finale = TRUE indica uno stato terminale. '
    'Lookup per consentire nuovi stati (es. nuovi esiti SDI) senza modificare il codice.';

CREATE TRIGGER trg_stato_documento_updated_at
    BEFORE UPDATE ON stato_documento
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Regimi fiscali applicabili ai proprietari
CREATE TABLE regime_fiscale (
    id          SERIAL          PRIMARY KEY,
    codice      VARCHAR(30)     NOT NULL UNIQUE,
    descrizione VARCHAR(150)    NOT NULL,
    attivo      BOOLEAN         NOT NULL DEFAULT TRUE,
    metadata    VARCHAR(50)     NOT NULL DEFAULT 'REGIME_FISCALE',  -- tabella di transcodifica multi-purpose: REGIME_FISCALE | NATURA_IVA | ALIQUOTA_IVA | REGIME_FISCALE_PM
    created_at  TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE regime_fiscale IS
    'Tabella di transcodifica multi-purpose discriminata dal campo metadata: '
    'REGIME_FISCALE (regimi proprietari), NATURA_IVA (codici natura SDI), '
    'ALIQUOTA_IVA (aliquote), REGIME_FISCALE_PM (regimi SDI del PM). '
    'Lookup per supportare nuovi codici senza modificare lo schema.';

CREATE TRIGGER trg_regime_fiscale_updated_at
    BEFORE UPDATE ON regime_fiscale
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- ============================================================
-- TABELLE PRINCIPALI
-- Ordine di creazione rispetta le dipendenze FK.
-- Convenzione: tutte le colonne chiave esterna hanno prefisso fk_.
-- ============================================================

-- Tenant (Agenzie / Property Manager clienti della piattaforma)
CREATE TABLE tenant (
    id                      SERIAL          PRIMARY KEY,
    legal_name              VARCHAR(200)    NOT NULL,
    display_name            VARCHAR(100)    NOT NULL,
    tax_code                VARCHAR(16)     NOT NULL UNIQUE,  -- migration 032: CF 16 caratteri o 11 cifre (= P.IVA)
    vat_number              VARCHAR(11)     UNIQUE,           -- solo 11 cifre, senza prefisso IT
    stato                   tenant_status   NOT NULL DEFAULT 'draft',
    administrative_email    VARCHAR(150)    NOT NULL,
    pec                     VARCHAR(150),
    phone                   VARCHAR(20),
    legal_address           VARCHAR(300)    NOT NULL,           -- via e civico della sede legale
    cap                     VARCHAR(10),                        -- CAP sede legale (XML SDI: Sede/CAP)
    comune                  VARCHAR(100),                       -- comune sede legale (XML SDI: Sede/Comune)
    provincia               CHAR(2),                            -- sigla provincia sede legale (XML SDI: Sede/Provincia)
    activated_at            DATE,
    -- migration 043: archiviazione dei file originali dell'import; solo da DB, nessun DTO
    import_archivio_abilitato BOOLEAN       NOT NULL DEFAULT FALSE,
    created_at              TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE tenant IS
    'Agenzie o Property Manager clienti della piattaforma. '
    'Ogni tenant è un soggetto fiscale autonomo che gestisce i propri owner, immobili e prenotazioni.';

CREATE TRIGGER trg_tenant_updated_at
    BEFORE UPDATE ON tenant
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Utenti della piattaforma
-- fk_owner_id è aggiunto con ALTER TABLE dopo la creazione di owner_profile
-- per evitare dipendenza circolare tenant → utente → owner_profile → tenant.
CREATE TABLE utente (
    id              SERIAL          PRIMARY KEY,
    fk_tenant_id    INTEGER         REFERENCES tenant(id) ON DELETE SET NULL,   -- NULL per super_admin
    email           VARCHAR(150)    NOT NULL UNIQUE,
    first_name      VARCHAR(80)     NOT NULL,
    last_name       VARCHAR(80)     NOT NULL,
    password_hash   VARCHAR(255)    NOT NULL,
    ruolo           user_role       NOT NULL,
    attivo          BOOLEAN         NOT NULL DEFAULT TRUE,
    last_login      TIMESTAMP,
    -- Recupero password via email (migration 012)
    reset_token             VARCHAR(64),                        -- 64 hex, NULL quando non c'è reset in corso
    reset_token_expires_at  TIMESTAMP,                          -- scadenza da app.mail.reset-token-expiry-minutes
    must_change_password    BOOLEAN NOT NULL DEFAULT FALSE,     -- predisposizione cambio obbligatorio al primo accesso
    created_at      TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE utente IS
    'Utenti autenticati della piattaforma. '
    'Il ruolo determina sezioni e operazioni accessibili. '
    'Il super_admin non è vincolato a nessun tenant (fk_tenant_id = NULL).';

CREATE TRIGGER trg_utente_updated_at
    BEFORE UPDATE ON utente
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Proprietari degli immobili
CREATE TABLE owner_profile (
    id              SERIAL          PRIMARY KEY,
    fk_tenant_id    INTEGER         NOT NULL REFERENCES tenant(id) ON DELETE RESTRICT,
    owner_type      owner_type      NOT NULL DEFAULT 'persona_fisica',
    first_name      VARCHAR(80),                -- compilato per owner_type = persona_fisica
    last_name       VARCHAR(80),                -- compilato per owner_type = persona_fisica
    legal_name      VARCHAR(200),               -- compilato per owner_type = piva / societa
    tax_code        VARCHAR(16)     NOT NULL,   -- migration 032: CF 16 caratteri o 11 cifre (= P.IVA)
    vat_number      VARCHAR(11),                -- obbligatoria per piva / societa
    fk_regime_fiscale_id INTEGER         NOT NULL REFERENCES regime_fiscale(id) ON DELETE RESTRICT DEFAULT 1,  -- 1 = 'cedolare_secca'
    email           VARCHAR(150),
    phone           VARCHAR(20),
    iban            VARCHAR(34),                -- IBAN per accredito liquidazioni (max 34 per standard internazionale)
    attivo          BOOLEAN         NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMP       NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_owner_tax_code_per_tenant UNIQUE (fk_tenant_id, tax_code)
);
COMMENT ON TABLE owner_profile IS
    'Proprietari degli immobili gestiti da un tenant. '
    'Può essere persona fisica (first_name/last_name + tax_code) o soggetto con P.IVA (legal_name + vat_number). '
    'fk_regime_fiscale_id referenzia la tabella lookup regime_fiscale.';

CREATE TRIGGER trg_owner_profile_updated_at
    BEFORE UPDATE ON owner_profile
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Collegamento utente ↔ owner_profile (aggiunto dopo owner_profile per evitare dipendenza circolare)
ALTER TABLE utente
    ADD COLUMN fk_owner_id INTEGER REFERENCES owner_profile(id) ON DELETE SET NULL;
COMMENT ON COLUMN utente.fk_owner_id IS
    'Popolato solo per ruolo = owner_user. Collega l utente al profilo proprietario.';


-- Immobili
CREATE TABLE property (
    id                  SERIAL          PRIMARY KEY,
    fk_tenant_id        INTEGER         NOT NULL REFERENCES tenant(id) ON DELETE RESTRICT,
    fk_owner_id         INTEGER         NOT NULL REFERENCES owner_profile(id) ON DELETE RESTRICT,
    fk_pm_user_id       INTEGER         REFERENCES utente(id) ON DELETE SET NULL,       -- property manager assegnato
    fk_tipo_immobile_id INTEGER         REFERENCES tipo_immobile(id) ON DELETE SET NULL,
    internal_code       VARCHAR(20)     NOT NULL,
    display_name        VARCHAR(150)    NOT NULL,
    address             VARCHAR(200)    NOT NULL,
    city                VARCHAR(80)     NOT NULL,
    region              VARCHAR(80)     NOT NULL,
    cin_code            VARCHAR(25),              -- Codice Identificativo Nazionale (formato IT + 6 + 1 + 9 = 18 char)
    attivo              BOOLEAN         NOT NULL DEFAULT TRUE,
    primo_immobile      BOOLEAN         NOT NULL DEFAULT FALSE,   -- primo immobile dell'owner: ritenuta 21% (primario) vs 26% (secondario)
    created_at          TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_property_code_per_tenant UNIQUE (fk_tenant_id, internal_code)
);
COMMENT ON TABLE property IS
    'Immobili gestiti da un tenant per conto di un owner. '
    'Il CIN (Codice Identificativo Nazionale) è obbligatorio per locazioni turistiche dal 2024.';

CREATE TRIGGER trg_property_updated_at
    BEFORE UPDATE ON property
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Codici OTA per immobile (sostituisce l oggetto ota_codes annidato nel frontend)
CREATE TABLE property_ota_code (
    id              SERIAL          PRIMARY KEY,
    fk_property_id  INTEGER         NOT NULL REFERENCES property(id) ON DELETE CASCADE,
    fk_canale_ota_id INTEGER        NOT NULL REFERENCES canale_ota(id) ON DELETE RESTRICT,
    external_id     VARCHAR(60)     NOT NULL,   -- ID assegnato dall OTA alla struttura
    created_at      TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMP       NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_property_per_canale UNIQUE (fk_property_id, fk_canale_ota_id)
);
COMMENT ON TABLE property_ota_code IS
    'Associazione tra immobile e canale OTA con il codice identificativo esterno. '
    'Normalizza l oggetto ota_codes del frontend in righe separate, una per OTA.';

CREATE TRIGGER trg_property_ota_code_updated_at
    BEFORE UPDATE ON property_ota_code
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Regole di imputazione costi per immobile (contratto)
-- Definiscono come il prezzo lordo di una prenotazione viene ripartito tra le voci di costo.
-- Una sola regola per immobile può essere is_remainder = TRUE: assorbe il residuo per
-- garantire la copertura al 100% del lordo.
CREATE TABLE property_contract_rule (
    id                  SERIAL          PRIMARY KEY,
    fk_property_id      INTEGER         NOT NULL REFERENCES property(id) ON DELETE CASCADE,
    fk_tenant_id        INTEGER         NOT NULL REFERENCES tenant(id) ON DELETE RESTRICT,
    fk_canale_ota_id    INTEGER         REFERENCES canale_ota(id) ON DELETE SET NULL,  -- solo per tipo = commissione_ota
    tipo                VARCHAR(30)     NOT NULL,   -- pulizie, commissione_ota, cambio_biancheria, commissione_pm, provvigione_proprietario
    calc_mode           VARCHAR(30)     NOT NULL,   -- fisso, percentuale, fisso_per_notte, fisso_per_persona, percentuale_lordo, rimanenza
    valore              DECIMAL(10,2)   NOT NULL DEFAULT 0,
    is_remainder        BOOLEAN         NOT NULL DEFAULT FALSE,
    -- migration 034: addebita il bollo della ricevuta al proprietario (solo provvigione_proprietario)
    addebita_bollo      BOOLEAN         NOT NULL DEFAULT FALSE,
    ordine              INTEGER         NOT NULL DEFAULT 0,
    attivo              BOOLEAN         NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE property_contract_rule IS
    'Regole di imputazione costi per immobile. Una sola riga per immobile può essere is_remainder = TRUE '
    '(ammessa solo per commissione_pm o provvigione_proprietario) e assorbe il residuo del lordo.';

CREATE INDEX idx_contract_rule_property ON property_contract_rule(fk_property_id);
CREATE INDEX idx_contract_rule_tenant   ON property_contract_rule(fk_tenant_id);

CREATE TRIGGER trg_contract_rule_updated_at
    BEFORE UPDATE ON property_contract_rule
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Prenotazioni
CREATE TABLE booking (
    id                              SERIAL                  PRIMARY KEY,
    fk_tenant_id                    INTEGER                 NOT NULL REFERENCES tenant(id) ON DELETE RESTRICT,
    fk_property_id                  INTEGER                 NOT NULL REFERENCES property(id) ON DELETE RESTRICT,
    fk_owner_id                     INTEGER                 REFERENCES owner_profile(id) ON DELETE RESTRICT, -- proprietario, denormalizzato dalla catena booking→property per query dirette
    fk_canale_ota_id                INTEGER                 REFERENCES canale_ota(id) ON DELETE SET NULL,
    fk_regime_fiscale_id            INTEGER                 REFERENCES regime_fiscale(id) ON DELETE SET NULL, -- regime del proprietario fotografato all'inserimento (migration 017); la FK non vincola metadata='REGIME_FISCALE'
    fk_booking_origine_id           INTEGER                 REFERENCES booking(id) ON DELETE SET NULL, -- migration 026: booking 'stornata' da cui questa prenotazione è stata copiata
    external_booking_id             VARCHAR(100),           -- ID prenotazione sul canale OTA
    guest_name                      VARCHAR(150)            NOT NULL,
    guest_tax_code                  VARCHAR(20),            -- VARCHAR perché può essere codice fiscale estero
    -- Anagrafica ospite (migration 007) per calcolo CF automatico e dati fatturazione
    guest_birth_date                DATE,
    guest_sesso                     CHAR(1),
    guest_birth_place               VARCHAR(100),
    guest_birth_belfiore            CHAR(4),
    guest_doc_type                  VARCHAR(30),
    guest_doc_number                VARCHAR(30),
    guest_country                   VARCHAR(50),
    -- Paese ISO 3166-1 alpha-2 dell'ospite (migration 040, lookup nazione.iso2 senza FK).
    -- NULL = non indicato: per un ospite estero blocca l'invio SDI.
    guest_paese_iso                 CHAR(2),
    -- Paese di nascita ISO (migration 041, colonna "Nazione" del file ospiti): solo informativo,
    -- non incide su guest_country, paese della fattura, blocco SDI e CF.
    guest_paese_nascita_iso         CHAR(2),
    -- Città dell'ospite (migration 041): Comune della Sede del cessionario straniero nell'XML SDI.
    guest_citta                     VARCHAR(100),
    -- Recapiti ospite (migration 013), mappabili dal file ospiti in import
    guest_address                   VARCHAR(200),
    guest_phone                     VARCHAR(30),
    -- migration 031: email ospite, più indirizzi separati da ;
    guest_email                     VARCHAR(500),
    checkin_date                    DATE                    NOT NULL,
    checkout_date                   DATE                    NOT NULL,
    nights                          SMALLINT                NOT NULL,
    guests                          SMALLINT                NOT NULL,
    fk_stato_prenotazione_id        INTEGER                 NOT NULL REFERENCES stato_prenotazione(id) ON DELETE RESTRICT DEFAULT 1,  -- 1 = 'imported'
    payment_status                  payment_status          NOT NULL DEFAULT 'pending',
    -- lo stato documento NON è persistito sulla prenotazione: è calcolato dinamicamente dai fiscal_document associati
    settlement_status               settlement_status       NOT NULL DEFAULT 'pending',
    -- Importi dello split economico, dopo i campi operativi (migration 019): sono i valori
    -- storici, il dettaglio delle voci vive in booking_split_economico (migration 018).
    tourist_tax_amount              DECIMAL(10,2)           NOT NULL DEFAULT 0,
    tourist_tax_included_in_gross   BOOLEAN                 NOT NULL DEFAULT FALSE,
    tourist_tax_collection          tourist_tax_collection  NOT NULL DEFAULT 'contanti',
    gross_amount                    DECIMAL(10,2)           NOT NULL,
    ota_commission_amount           DECIMAL(10,2)           NOT NULL DEFAULT 0,
    cleaning_amount                 DECIMAL(10,2)           NOT NULL DEFAULT 0,
    pm_fee_amount                   DECIMAL(10,2)           NOT NULL DEFAULT 0,
    owner_net_amount                DECIMAL(10,2)           NOT NULL,
    withholding_amount              DECIMAL(10,2)           NOT NULL DEFAULT 0,   -- ritenuta calcolata
    aliquota_ritenuta               DECIMAL(5,2)            NOT NULL DEFAULT 21.00, -- % ritenuta storicizzata (21.00 / 26.00)
    -- migration 018: somma delle voci booking_split_economico con include_in_fattura_pm=true,
    -- aggiornata dal service (non da trigger)
    total_costi_pm                  DECIMAL(10,2)           DEFAULT 0,
    -- migration 035: bollo addebitato al proprietario (voce 'bollo' dello split)
    bollo_addebitato                BOOLEAN                 NOT NULL DEFAULT FALSE,
    bollo_importo                   NUMERIC(10,2)           NOT NULL DEFAULT 0,
    created_at                      TIMESTAMP               NOT NULL DEFAULT NOW(),
    updated_at                      TIMESTAMP               NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_checkout_after_checkin   CHECK (checkout_date > checkin_date),
    CONSTRAINT chk_nights_positive          CHECK (nights > 0),
    CONSTRAINT chk_guests_positive          CHECK (guests > 0),
    -- migration 014: il tenant fa parte della chiave, l'id esterno è univoco solo dentro il tenant
    CONSTRAINT uq_external_booking          UNIQUE (fk_tenant_id, fk_canale_ota_id, external_booking_id)
);
COMMENT ON TABLE booking IS
    'Prenotazioni importate dai canali OTA o inserite manualmente. '
    'Contiene tutti i dati finanziari (lordo, commissioni, netto, ritenute, tassa soggiorno). '
    'fk_stato_prenotazione_id referenzia la tabella lookup; '
    'lo stato documento è derivato a runtime dai fiscal_document associati, non persistito qui; '
    'payment_status e settlement_status restano enum.';

CREATE TRIGGER trg_booking_updated_at
    BEFORE UPDATE ON booking
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

COMMENT ON COLUMN booking.bollo_addebitato IS
    'True se il bollo è stato addebitato al proprietario come voce dello split economico '
    '(fuori campo art. 15 in fattura PM). Aggiornato da popolaSplitEconomico.';
COMMENT ON COLUMN booking.bollo_importo IS
    'Importo del bollo addebitato in euro. 0 se non addebitato. Aggiornato da popolaSplitEconomico.';

COMMENT ON COLUMN booking.guest_email IS
    'Email ospite, più indirizzi separati da punto e virgola. '
    'Importata dal file prenotazioni o inserita manualmente.';

COMMENT ON COLUMN booking.total_costi_pm IS
    'Somma delle voci booking_split_economico '
    'con include_in_fattura_pm=true. '
    'Aggiornato dal service dopo ogni '
    'modifica alle righe split.';


-- Righe di costo dello split economico per prenotazione (migration 018)
CREATE TABLE booking_split_economico (
    id                           SERIAL        PRIMARY KEY,
    fk_booking_id                INTEGER       NOT NULL REFERENCES booking(id) ON DELETE CASCADE,
    fk_tenant_id                 INTEGER       NOT NULL REFERENCES tenant(id) ON DELETE RESTRICT,
    fk_property_contract_rule_id INTEGER       REFERENCES property_contract_rule(id) ON DELETE SET NULL,
    tipo_voce                    VARCHAR(50)   NOT NULL,
    -- 'commissione_ota' | 'pulizie' | 'cambio_biancheria' |
    -- 'commissione_pm' | 'extra' | 'tassa_soggiorno'
    descrizione                  VARCHAR(255)  NOT NULL,
    -- ordine delle tre colonne importo: migration 022 (valore dal file → netto → lordo)
    -- migration 021: commissione OTA grezza dal file di import (prima della trasformazione IVA),
    -- NULL per le altre righe. Valore storico: non si aggiorna
    importo_originale_file       DECIMAL(10,2) DEFAULT NULL,
    -- migration 020: netto IVA esclusa; importo = imponibile × (1 + aliquota_iva/100).
    -- NULL per le righe create prima della 020 (nessun backfill)
    imponibile                   DECIMAL(10,2) DEFAULT NULL,
    importo                      DECIMAL(10,2) NOT NULL,
    aliquota_iva                 DECIMAL(5,2)  NOT NULL DEFAULT 0,
    include_in_fattura_pm        BOOLEAN       NOT NULL DEFAULT TRUE,
    -- migration 034: voce fuori campo IVA art. 15 (bollo): niente IVA, esclusa dall'imponibile
    fuori_campo                  BOOLEAN       NOT NULL DEFAULT FALSE,
    ordinamento                  SMALLINT      NOT NULL DEFAULT 0,
    source                       VARCHAR(20)   NOT NULL DEFAULT 'calcolato',
    -- 'calcolato' | 'manuale' | 'import'
    deleted_at                   TIMESTAMP     DEFAULT NULL,
    created_at                   TIMESTAMP     NOT NULL DEFAULT NOW(),
    updated_at                   TIMESTAMP     NOT NULL DEFAULT NOW(),
    created_by                   INTEGER,
    updated_by                   INTEGER
);
COMMENT ON TABLE booking_split_economico IS
    'Righe di costo dello split economico '
    'per ogni prenotazione. Le voci con '
    'include_in_fattura_pm=true entrano '
    'nella fattura PM. Le voci con '
    'deleted_at valorizzato sono eliminate '
    'logicamente. source indica come è '
    'nata la riga: calcolato=da regole '
    'contratto, manuale=inserita dal PM, '
    'import=dal file di importazione.';
COMMENT ON COLUMN booking_split_economico.tipo_voce IS
    'commissione_ota | pulizie | '
    'cambio_biancheria | commissione_pm | '
    'extra | tassa_soggiorno | bollo';
COMMENT ON COLUMN booking_split_economico.fuori_campo IS
    'Se true la voce è fuori campo IVA art. 15 DPR 633/72 (es. bollo): in fattura PM '
    'senza IVA, esclusa dall imponibile, Natura N1 nell XML SDI.';
COMMENT ON COLUMN property_contract_rule.addebita_bollo IS
    'Se true e tipo=provvigione_proprietario, aggiunge la voce bollo allo split economico '
    '(fuori campo art. 15) sottraendola al netto proprietario. '
    'Si applica solo se il netto proprietario supera tenant_settings.bollo_soglia.';
COMMENT ON COLUMN booking_split_economico.source IS
    'calcolato | manuale | import';

CREATE TRIGGER trg_bse_updated_at
    BEFORE UPDATE ON booking_split_economico
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Documenti fiscali (fatture, ricevute, note di credito)
CREATE TABLE fiscal_document (
    id                      SERIAL          PRIMARY KEY,
    fk_tenant_id            INTEGER         NOT NULL REFERENCES tenant(id) ON DELETE RESTRICT,
    fk_booking_id           INTEGER         NOT NULL REFERENCES booking(id) ON DELETE RESTRICT,
    fk_owner_id             INTEGER         REFERENCES owner_profile(id) ON DELETE RESTRICT, -- proprietario, denormalizzato dalla catena booking→property per query dirette
    fk_tipo_documento_id    INTEGER         NOT NULL REFERENCES tipo_documento(id) ON DELETE RESTRICT,
    fk_sdi_esito_id         INTEGER         REFERENCES sdi_esito(id) ON DELETE SET NULL,
    document_number         VARCHAR(30)     NOT NULL,           -- es. 'FT-2025-0001', 'RIC-2025-0001'
    issue_date              DATE            NOT NULL,
    recipient_name          VARCHAR(150)    NOT NULL,
    recipient_tax_code      VARCHAR(20),                        -- CF destinatario, opzionale per stranieri
    total_amount            DECIMAL(10,2)   NOT NULL,
    vat_amount              DECIMAL(10,2)   NOT NULL DEFAULT 0, -- 0 per ricevute fuori campo IVA
    aliquota_iva            DECIMAL(5,2)    NOT NULL DEFAULT 0.00, -- aliquota IVA % (0 ricevuta, 22 fattura PM)
    imponibile              DECIMAL(10,2),                      -- base imponibile (canone per ricevuta, riaddebiti+provvigione per fattura)
    ritenuta_amount         DECIMAL(10,2),                      -- ritenuta d'acconto 21% (cedolare/sostituto d'imposta)
    bollo_amount            DECIMAL(10,2),                      -- imposta di bollo €2,00 se importo > €77,47
    canone_locazione        DECIMAL(10,2),                      -- canone locazione persistito sulla ricevuta owner
    fk_documento_collegato_id INTEGER       REFERENCES fiscal_document(id) ON DELETE SET NULL,  -- collegamento ricevuta <-> fattura PM dello stesso booking
    fk_stato_documento_id   INTEGER         NOT NULL REFERENCES stato_documento(id) ON DELETE RESTRICT DEFAULT 1,  -- 1 = 'draft'
    sdi_identifier          VARCHAR(50),                        -- identificativo assegnato da SDI
    sdi_progressivo         VARCHAR(20),                        -- ProgressivoInvio del file XML SDI (per tenant/anno)
    sdi_file_path           VARCHAR(500),                       -- percorso del file XML generato in sdi/outgoing
    sdi_sent_at             TIMESTAMP,                          -- data/ora generazione-invio del file SDI
    sdi_error_msg           VARCHAR(500),                       -- messaggio d'errore in caso di stato 'error'
    -- migration 037: ultimo invio email accettato dal server SMTP (non la consegna)
    email_inviata_at        TIMESTAMP,
    email_inviata_a         VARCHAR(500),                       -- destinatari separati da ;
    -- migration 038: ultimo annullo di un invio manuale allo SDI (resta dopo un nuovo invio)
    sdi_manuale_annullato_at TIMESTAMP,
    -- migration 045: ultimo esito SDI (RC/MC/NS) o errore di invio; NULL in attesa
    sdi_esito_at            TIMESTAMP,
    created_at              TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMP       NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_document_number_per_tenant UNIQUE (fk_tenant_id, document_number)
);
COMMENT ON TABLE fiscal_document IS
    'Documenti fiscali emessi per ogni prenotazione. '
    'Di norma ogni booking genera due documenti: fattura PM → ospite (con IVA) '
    'e ricevuta owner → ospite (fuori campo IVA, cedolare secca). '
    'fk_stato_documento_id referenzia la tabella lookup stato_documento.';
COMMENT ON COLUMN fiscal_document.email_inviata_at IS
    'Ultimo invio email del documento accettato dal server SMTP (non conferma la consegna). '
    'NULL se mai inviato da questa funzione.';
COMMENT ON COLUMN fiscal_document.email_inviata_a IS
    'Destinatari dell ultimo invio email, separati da punto e virgola.';
COMMENT ON COLUMN fiscal_document.sdi_manuale_annullato_at IS
    'Data dell ultimo annullo di un invio manuale allo SDI; resta anche dopo un nuovo invio. '
    'NULL se mai annullato.';
COMMENT ON COLUMN fiscal_document.sdi_esito_at IS
    'Migration 045: ultimo esito SDI registrato (RC/MC/NS) o errore di invio (stato error). '
    'NULL finché il documento è in attesa. Storico: da audit_log; per error approssimato con updated_at.';

CREATE TRIGGER trg_fiscal_document_updated_at
    BEFORE UPDATE ON fiscal_document
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Righe delle note di credito (migration 025). La NDC è un fiscal_document di tipo
-- 'nota_credito' collegato alla fattura con fk_documento_collegato_id; numero NC-YYYY-NNNN.
CREATE TABLE fiscal_document_riga_ndc (
    id                      SERIAL          PRIMARY KEY,
    fk_fiscal_document_id   INTEGER         NOT NULL REFERENCES fiscal_document(id) ON DELETE CASCADE,
    fk_tenant_id            INTEGER         NOT NULL REFERENCES tenant(id) ON DELETE RESTRICT,
    fk_split_economico_id   INTEGER         REFERENCES booking_split_economico(id) ON DELETE SET NULL,
    descrizione             VARCHAR(255)    NOT NULL,
    importo_stornato        DECIMAL(10,2)   NOT NULL,   -- positivo nel DB, negativo nel documento
    imponibile_stornato     DECIMAL(10,2),
    aliquota_iva            DECIMAL(5,2)    NOT NULL DEFAULT 0,
    ordinamento             SMALLINT        NOT NULL DEFAULT 0,
    created_at              TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMP       NOT NULL DEFAULT NOW(),
    created_by              INTEGER
);
COMMENT ON TABLE fiscal_document_riga_ndc IS
    'Righe della nota di credito. '
    'importo_stornato è positivo nel DB e negativo nel documento fiscale. '
    'fk_split_economico_id indica la riga di booking_split_economico stornata, '
    'NULL per storno totale o riga libera.';

CREATE INDEX idx_fdrndc_document ON fiscal_document_riga_ndc(fk_fiscal_document_id);
CREATE INDEX idx_fdrndc_tenant   ON fiscal_document_riga_ndc(fk_tenant_id);

CREATE TRIGGER trg_fdrndc_updated_at
    BEFORE UPDATE ON fiscal_document_riga_ndc
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Progressivo invio SDI: contatore per tenant + anno usato nel ProgressivoInvio
-- e nel nome file XML (IT{PIVA}_{PROGRESSIVO}.xml). Incrementato atomicamente
-- con INSERT ... ON CONFLICT DO UPDATE ... RETURNING (SdiProgressivoDAO).
-- Contatore GLOBALE per applicazione (migration 016): una sola riga per applicazione,
-- senza tenant né anno. Il progressivo è alfanumerico base-26 (A-Z) su 5 caratteri;
-- 'DZZZZ' = nulla ancora emesso, il primo incremento produce 'EAAAA'.
CREATE TABLE sdi_progressivo (
    id                  SERIAL PRIMARY KEY,
    applicazione        VARCHAR(50)     NOT NULL DEFAULT 'SDI',
    ultimo_valore_alfa  CHAR(5)         NOT NULL DEFAULT 'DZZZZ' CHECK (ultimo_valore_alfa ~ '^[A-Z]{5}$'),
    valore_massimo      CHAR(5)         NOT NULL DEFAULT 'HZZZZ' CHECK (valore_massimo ~ '^[A-Z]{5}$'),
    updated_at          TIMESTAMP       NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_sdi_applicazione UNIQUE (applicazione)
);
COMMENT ON TABLE sdi_progressivo IS
    'Ultimo progressivo di invio emesso, globale per applicazione. Garantisce unicità '
    'del ProgressivoInvio anche con invii concorrenti (lock di riga SELECT ... FOR UPDATE). '
    'Il progressivo è alfanumerico base-26 (A-Z) su 5 caratteri, con tetto in valore_massimo.';

-- Riga obbligatoria: SdiProgressivoDAO la presuppone esistente, non la crea.
INSERT INTO sdi_progressivo (applicazione, ultimo_valore_alfa, valore_massimo)
VALUES ('SDI', 'DZZZZ', 'HZZZZ');


-- Liquidazioni periodiche proprietari
CREATE TABLE settlement (
    id                  SERIAL              PRIMARY KEY,
    fk_tenant_id        INTEGER             NOT NULL REFERENCES tenant(id) ON DELETE RESTRICT,
    fk_owner_id         INTEGER             NOT NULL REFERENCES owner_profile(id) ON DELETE RESTRICT,
    period              CHAR(7)             NOT NULL,   -- formato YYYY-MM
    total_amount        DECIMAL(10,2)       NOT NULL,
    withholding_amount  DECIMAL(10,2)       NOT NULL DEFAULT 0,
    net_amount          DECIMAL(10,2)       NOT NULL,   -- total_amount - withholding_amount
    stato               settlement_status   NOT NULL DEFAULT 'pending',
    payment_date        DATE,                           -- NULL finché non liquidata
    periodo_mese        SMALLINT,                       -- mese di competenza (1-12), ridondante con period per query veloci
    periodo_anno        SMALLINT,                       -- anno di competenza
    created_at          TIMESTAMP           NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMP           NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_settlement_owner_period   UNIQUE (fk_owner_id, period),
    CONSTRAINT chk_settlement_period_fmt    CHECK (period ~ '^\d{4}-(0[1-9]|1[0-2])$')
);
COMMENT ON TABLE settlement IS
    'Liquidazioni mensili per proprietario: consolida netto e ritenute '
    'di tutte le prenotazioni del periodo. Un solo record per (owner, mese).';

CREATE TRIGGER trg_settlement_updated_at
    BEFORE UPDATE ON settlement
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Associazione prenotazioni ↔ liquidazione
-- Tabella di join immutabile: niente updated_at (le righe non vengono mai modificate).
CREATE TABLE settlement_booking (
    id                  SERIAL      PRIMARY KEY,
    fk_settlement_id    INTEGER     NOT NULL REFERENCES settlement(id) ON DELETE CASCADE,
    fk_booking_id       INTEGER     NOT NULL REFERENCES booking(id) ON DELETE RESTRICT,
    created_at          TIMESTAMP   NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_settlement_booking UNIQUE (fk_settlement_id, fk_booking_id)
);
COMMENT ON TABLE settlement_booking IS
    'Tabella di associazione N:N tra settlement e booking. '
    'Traccia esattamente quali prenotazioni compongono una liquidazione. '
    'Immutabile: le righe vengono solo inserite o cancellate, mai aggiornate.';


-- Versamenti F24 ritenute
CREATE TABLE f24_record (
    id                  SERIAL          PRIMARY KEY,
    fk_tenant_id        INTEGER         NOT NULL REFERENCES tenant(id) ON DELETE RESTRICT,
    fk_codice_tributo_id INTEGER        NOT NULL REFERENCES codice_tributo(id) ON DELETE RESTRICT,
    period              CHAR(7)         NOT NULL,   -- formato YYYY-MM
    total_amount        DECIMAL(10,2)   NOT NULL,
    withholdings_count  SMALLINT        NOT NULL DEFAULT 0,   -- numero di ritenute aggregate nel versamento
    stato               f24_status      NOT NULL DEFAULT 'draft',
    deadline_date       DATE            NOT NULL,
    payment_date        DATE,                       -- NULL finché non pagato
    periodo_mese        SMALLINT,                   -- mese di competenza (1-12), ridondante con period per query veloci
    periodo_anno        SMALLINT,                   -- anno di competenza
    reference_year      SMALLINT,                   -- anno di riferimento fiscale del versamento
    -- migration 027: crediti d'imposta da NDC compensati (riga 2 del modello F24)
    importo_credito         DECIMAL(10,2)   DEFAULT 0,      -- totale crediti compensati
    codice_tributo_credito  VARCHAR(10),                    -- da tenant_settings.codice_tributo_credito
    anno_credito            INTEGER,                        -- anno della NDC più recente compensata
    saldo_netto             DECIMAL(10,2),                  -- total_amount - importo_credito: importo da versare
    -- migration 030: F24 integrativo per un periodo il cui F24 principale è già pagato
    integrativo             BOOLEAN         NOT NULL DEFAULT FALSE,
    fk_f24_principale_id    INTEGER         REFERENCES f24_record(id) ON DELETE SET NULL,
    created_at          TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_f24_period_fmt           CHECK (period ~ '^\d{4}-(0[1-9]|1[0-2])$')
);
-- migration 030: un solo F24 principale per tenant/periodo/codice tributo (gli integrativi no)
CREATE UNIQUE INDEX uq_f24_principale_tenant_period_tributo
    ON f24_record (fk_tenant_id, period, fk_codice_tributo_id)
    WHERE integrativo = FALSE;
COMMENT ON TABLE f24_record IS
    'Versamenti periodici delle ritenute operate tramite modello F24. '
    'Un record principale per mese per codice tributo per tenant, più eventuali integrativi '
    '(migration 030) per le ritenute arrivate dopo il pagamento del principale. '
    'Codice tributo 1919: ritenute sui corrispettivi da locazioni brevi (art. 4 DL 50/2017).';

COMMENT ON COLUMN f24_record.integrativo IS
    'TRUE se è un F24 integrativo per un periodo già pagato. L AdE somma i versamenti per lo stesso periodo.';
COMMENT ON COLUMN f24_record.fk_f24_principale_id IS
    'FK al primo F24 del periodo (quello principale). NULL se questo è il principale.';

CREATE TRIGGER trg_f24_record_updated_at
    BEFORE UPDATE ON f24_record
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Registro analitico delle ritenute operate (una riga per documento fiscale con ritenuta)
CREATE TABLE withholding_ledger (
    id                      SERIAL          PRIMARY KEY,
    fk_tenant_id            INTEGER         NOT NULL REFERENCES tenant(id) ON DELETE RESTRICT,
    fk_owner_id             INTEGER         NOT NULL REFERENCES owner_profile(id) ON DELETE RESTRICT,
    fk_booking_id           INTEGER         NOT NULL REFERENCES booking(id) ON DELETE RESTRICT,
    fk_fiscal_document_id   INTEGER         NOT NULL REFERENCES fiscal_document(id) ON DELETE RESTRICT,
    periodo_mese            SMALLINT        NOT NULL,   -- mese di competenza (1-12)
    periodo_anno            SMALLINT        NOT NULL,   -- anno di competenza
    canone_locazione        DECIMAL(10,2)   NOT NULL,   -- base di calcolo della ritenuta
    aliquota_ritenuta       DECIMAL(5,2)    NOT NULL,   -- % applicata (21.00 / 26.00)
    ritenuta_amount         DECIMAL(10,2)   NOT NULL,   -- importo della ritenuta operata
    data_evento             DATE            NOT NULL,   -- data dell'evento che genera la ritenuta
    stato                   VARCHAR(20)     NOT NULL DEFAULT 'da_versare',  -- da_versare / versata / stornata / credito_imposta (026) / compensato (027)
    fk_f24_record_id        INTEGER         REFERENCES f24_record(id) ON DELETE SET NULL,  -- F24 in cui è confluita
    fk_ndc_id               INTEGER         REFERENCES fiscal_document(id) ON DELETE SET NULL,  -- migration 026: NDC che ha stornato la ritenuta / generato il credito
    fk_ledger_origine_id    INTEGER         REFERENCES withholding_ledger(id) ON DELETE SET NULL,  -- migration 027: riga di credito da cui è stata spezzata la compensazione parziale
    created_at              TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMP       NOT NULL DEFAULT NOW()
);
-- migration 027: indice univoco parziale (le righe nate da uno spezzamento condividono il documento NDC)
CREATE UNIQUE INDEX uq_withholding_per_document ON withholding_ledger(fk_fiscal_document_id)
    WHERE fk_ledger_origine_id IS NULL;
COMMENT ON TABLE withholding_ledger IS
    'Registro analitico delle ritenute d acconto operate, una riga per documento fiscale. '
    'Collega la singola ritenuta (booking + documento) al versamento F24 in cui confluisce. '
    'uq_withholding_per_document garantisce una sola ritenuta per documento fiscale.';

CREATE INDEX idx_withholding_tenant_periodo ON withholding_ledger(fk_tenant_id, periodo_anno, periodo_mese);
CREATE INDEX idx_withholding_owner          ON withholding_ledger(fk_owner_id);
CREATE INDEX idx_withholding_f24            ON withholding_ledger(fk_f24_record_id);

CREATE TRIGGER trg_withholding_updated_at
    BEFORE UPDATE ON withholding_ledger
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Certificazioni Uniche annuali
CREATE TABLE cu_record (
    id              SERIAL          PRIMARY KEY,
    fk_tenant_id    INTEGER         NOT NULL REFERENCES tenant(id) ON DELETE RESTRICT,
    fk_owner_id     INTEGER         NOT NULL REFERENCES owner_profile(id) ON DELETE RESTRICT,
    tax_year        SMALLINT        NOT NULL,
    total_compensi  DECIMAL(10,2)   NOT NULL DEFAULT 0,
    total_ritenute  DECIMAL(10,2)   NOT NULL DEFAULT 0,
    total_imponibile DECIMAL(10,2)  DEFAULT 0,   -- imponibile complessivo certificato
    stato           cu_status       NOT NULL DEFAULT 'draft',
    generated_at    TIMESTAMP,                  -- NULL finché non generata
    sent_at         TIMESTAMP,                  -- NULL finché non trasmessa
    created_at      TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMP       NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_cu_owner_year UNIQUE (fk_owner_id, tax_year)
);
COMMENT ON TABLE cu_record IS
    'Certificazioni Uniche (CU) annuali per proprietario. '
    'Attesta i compensi erogati e le ritenute operate nell anno fiscale. '
    'Un solo record per (owner, anno fiscale).';

CREATE TRIGGER trg_cu_record_updated_at
    BEFORE UPDATE ON cu_record
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();


-- Log di audit
CREATE TABLE audit_log (
    id              SERIAL          PRIMARY KEY,
    fk_tenant_id    INTEGER         REFERENCES tenant(id) ON DELETE SET NULL,   -- NULL per azioni super_admin cross-tenant
    fk_utente_id    INTEGER         REFERENCES utente(id) ON DELETE SET NULL,
    user_email      VARCHAR(150)    NOT NULL,   -- denormalizzato: persiste la traccia anche se l utente viene eliminato
    action          VARCHAR(100)    NOT NULL,   -- es. 'booking.import', 'document.issue', 'tenant.suspend'
    entity_type     VARCHAR(50)     NOT NULL,   -- es. 'Booking', 'FiscalDocument', 'Tenant'
    entity_id       INTEGER,                    -- ID dell entità coinvolta (NULL per azioni senza entità specifica)
    details         TEXT,                       -- descrizione libera — TEXT giustificato per contenuto non predicibile
    ip_address      VARCHAR(45)     NOT NULL,   -- IPv4 max 15 char, IPv6 max 39, totale max 45
    created_at      TIMESTAMP       NOT NULL DEFAULT NOW()
);
COMMENT ON TABLE audit_log IS
    'Log immutabile delle operazioni significative eseguite dagli utenti. '
    'user_email è denormalizzato per mantenere la traccia storica anche dopo eliminazione utente. '
    'Le righe non devono essere mai modificate o cancellate in produzione. '
    'Immutabile come settlement_booking: niente updated_at, niente trigger.';


-- File originali dell'import prenotazioni/ospiti (migration 043)
-- Salvati alla conferma solo se tenant.import_archivio_abilitato. File su disco in
-- {app.storage.import-path}/{path_relativo}; il nome originale resta solo qui.
-- Retention: un job giornaliero cancella file e riga quando delete_after è passato.
CREATE TABLE import_file (
    id                  SERIAL          PRIMARY KEY,
    fk_tenant_id        INTEGER         NOT NULL REFERENCES tenant(id) ON DELETE CASCADE,
    fk_utente_id        INTEGER         REFERENCES utente(id) ON DELETE SET NULL,
    import_id           UUID            NOT NULL,   -- importSessionId, comune ai due file
    tipo                VARCHAR(12)     NOT NULL CHECK (tipo IN ('prenotazioni', 'ospiti')),
    nome_originale      VARCHAR(255),
    path_relativo       VARCHAR(300)    NOT NULL UNIQUE,   -- {tenantId}/{anno}/{file}
    dimensione_bytes    BIGINT          NOT NULL,
    sha256              CHAR(64)        NOT NULL,
    created_at          TIMESTAMP       NOT NULL DEFAULT NOW(),
    delete_after        TIMESTAMP       NOT NULL    -- created_at + N mesi, calcolato all'inserimento
);
CREATE INDEX idx_import_file_delete_after ON import_file (delete_after);
CREATE INDEX idx_import_file_tenant ON import_file (fk_tenant_id, created_at);
COMMENT ON TABLE import_file IS
    'File originali dell''import prenotazioni/ospiti salvati alla conferma (solo tenant con '
    'import_archivio_abilitato). Nessun endpoint di download. Immutabile: niente updated_at.';


-- ============================================================
-- DATI INIZIALI — TABELLE LOOKUP
-- ============================================================

INSERT INTO stato_prenotazione (codice, descrizione, finale) VALUES
    ('imported',   'Importata da OTA, dati grezzi',                FALSE),
    ('enriched',   'Dati arricchiti (CF ospite, tassa soggiorno)', FALSE),
    ('ready',      'Pronta per emissione documento',               FALSE),
    ('doc_issued', 'Documento fiscale emesso',                     FALSE),
    ('settled',    'Liquidata al proprietario',                    TRUE),
    ('cancelled',  'Annullata',                                    TRUE),
    ('stornata',   'Fattura PM stornata con nota di credito',      FALSE);  -- migration 025: reversibile (annullamento NDC)

INSERT INTO stato_documento (codice, descrizione, is_error, finale) VALUES
    ('draft',     'Bozza',                    FALSE, FALSE),
    ('ready',     'Pronto per invio SDI',     FALSE, FALSE),
    ('sent_sdi',  'Inviato a SDI',            FALSE, FALSE),
    ('accepted',  'Accettato da SDI',         FALSE, TRUE),
    ('rejected',  'Rifiutato da SDI',         TRUE,  TRUE),
    ('error',     'Errore generico',          TRUE,  FALSE),
    ('annullata', 'Annullato',                FALSE, TRUE);   -- migration 025: NDC annullata prima dell'invio SDI

INSERT INTO regime_fiscale (codice, descrizione, metadata) VALUES
    ('cedolare_secca', 'Cedolare secca',    'REGIME_FISCALE'),
    ('iva_10',         'IVA 10%',           'REGIME_FISCALE'),
    ('ordinario',      'Regime ordinario',  'REGIME_FISCALE');

-- Codici NATURA_IVA (codici natura SDI per documenti senza IVA)
INSERT INTO regime_fiscale (codice, descrizione, attivo, metadata) VALUES
    ('N1',   'Escluse ex art. 15',                 TRUE, 'NATURA_IVA'),  -- migration 044 (era 'Escluse art.13 (forfettario)')
    ('N2.1', 'Fuori campo IVA art.4 D.L.50/2017',  TRUE, 'NATURA_IVA'),
    ('N2.2', 'Fuori campo IVA altri casi',         TRUE, 'NATURA_IVA'),
    ('N3.5', 'Non imponibili regime margine',      TRUE, 'NATURA_IVA'),
    ('N4',   'Esenti',                             TRUE, 'NATURA_IVA'),
    ('N6.1', 'Inversione contabile rottami',       TRUE, 'NATURA_IVA');

-- Codici ALIQUOTA_IVA
INSERT INTO regime_fiscale (codice, descrizione, attivo, metadata) VALUES
    ('0',  'Esente / Fuori campo IVA', TRUE, 'ALIQUOTA_IVA'),
    ('10', 'IVA 10% (CAV)',            TRUE, 'ALIQUOTA_IVA'),
    ('22', 'IVA 22% (ordinaria)',      TRUE, 'ALIQUOTA_IVA');

-- Codici REGIME_FISCALE_PM (codici SDI ufficiali del PM)
INSERT INTO regime_fiscale (codice, descrizione, attivo, metadata) VALUES
    ('RF01', 'Ordinario',                                    TRUE, 'REGIME_FISCALE_PM'),
    ('RF19', 'Forfettario (art.1, commi 54-89, L.190/2014)', TRUE, 'REGIME_FISCALE_PM');

INSERT INTO canale_ota (codice, nome, commissione_default_pct, tassa_soggiorno_inclusa) VALUES
    ('airbnb',          'Airbnb',           15.00, TRUE),
    ('booking',         'Booking.com',      18.00, FALSE),
    ('vrbo',            'Vrbo',              8.00, FALSE),
    ('expedia',         'Expedia',          15.00, FALSE),
    ('tripadvisor',     'TripAdvisor',       3.00, FALSE),
    ('google_travel',   'Google Travel',     0.00, FALSE),
    ('diretto',         'Diretto',           0.00, FALSE);

INSERT INTO tipo_immobile (codice, descrizione) VALUES
    ('LT',   'Locazione Turistica'),
    ('BB',   'Bed & Breakfast'),
    ('AC',   'Affittacamere'),
    ('CV',   'Casa Vacanze'),
    ('AGR',  'Agriturismo');

INSERT INTO tipo_documento (codice, descrizione, richiede_iva, trasmesso_sdi) VALUES
    ('fattura',         'Fattura elettronica',                      TRUE,  TRUE),
    ('ricevuta',        'Ricevuta semplice (fuori campo IVA)',       FALSE, FALSE),
    ('nota_credito',    'Nota di credito elettronica',              TRUE,  TRUE);

INSERT INTO codice_tributo (codice, descrizione) VALUES
    ('1919', 'Ritenute operate sui corrispettivi dovuti dai condomini — locazioni brevi art. 4 DL 50/2017');

INSERT INTO sdi_esito (codice, descrizione) VALUES
    ('RC', 'Ricevuta di Consegna — fattura consegnata al destinatario'),
    ('MC', 'Mancata Consegna — impossibile recapitare, disponibile in area riservata SDI'),
    ('NS', 'Notifica Scarto — fattura rifiutata per errori formali'),
    ('DT', 'Decorrenza Termini — non ritirata dal destinatario entro 15 giorni'),
    ('AT', 'Attestazione di Trasmissione — per PA: attestato di invio senza esito di consegna');

-- Tasse di soggiorno — fonte: frontend/src/data/tourist-tax.ts
-- eta_esenzione = soglia esclusiva: ospiti con età < eta_esenzione sono esenti
INSERT INTO regola_tassa_soggiorno
    (comune, provincia, importo_per_notte, max_notti, eta_esenzione, valida_dal) VALUES
    ('Venezia', 'VE', 5.00, 5,  10, '2025-04-01'),   -- DCC 77/2024; bassa stagione (gen) -30%
    ('Roma',    'RM', 3.50, 10, 10, '2024-01-01'),   -- cap €35 per persona per soggiorno
    ('Firenze', 'FI', 5.50, 7,  12, '2024-01-01'),
    ('Napoli',  'NA', 3.00, 14, 14, '2024-01-01'),
    ('Genova',  'GE', 2.50, 5,  12, '2024-01-01');   -- max 5 pernottamenti consecutivi

-- Scenari fiscali: nessun dato iniziale predefinito.
-- Definire gli scenari in base all analisi funzionale (es. scenario_A, scenario_B).


-- ============================================================
-- VISTE UTILI
-- ============================================================

-- Vista ricavi mensili (sostituisce mockRevenueData nel frontend)
CREATE VIEW v_ricavi_mensili AS
SELECT
    b.fk_tenant_id,
    DATE_TRUNC('month', b.checkout_date)  AS mese,
    SUM(b.pm_fee_amount)                  AS ricavi_pm,
    SUM(b.owner_net_amount)               AS ricavi_ow,
    SUM(b.ota_commission_amount)          AS commissioni,
    SUM(b.withholding_amount)             AS ritenute
FROM booking b
JOIN stato_prenotazione sp ON sp.id = b.fk_stato_prenotazione_id
WHERE sp.codice NOT IN ('cancelled')
GROUP BY b.fk_tenant_id, DATE_TRUNC('month', b.checkout_date);
COMMENT ON VIEW v_ricavi_mensili IS
    'Aggregazione mensile dei ricavi per tenant. '
    'Sostituisce il mockRevenueData del frontend con dati reali da booking.';


-- ============================================================
-- INDICI CONSIGLIATI
-- Raggruppati per tabella, con nota sulla query che li giustifica.
-- ============================================================

-- tenant
CREATE INDEX idx_tenant_stato
    ON tenant(stato);
    -- ricerca tenant attivi / sospesi in lista admin

-- utente
CREATE INDEX idx_utente_fk_tenant_id
    ON utente(fk_tenant_id);
    -- caricamento utenti per tenant
CREATE INDEX idx_utente_ruolo
    ON utente(ruolo);
    -- filtro per ruolo in gestione utenti
CREATE INDEX idx_utente_reset_token
    ON utente(reset_token)
    WHERE reset_token IS NOT NULL;
    -- lookup del token di reset password; parziale, i token sono pochi e transitori

-- stato_prenotazione / stato_documento / regime_fiscale
CREATE INDEX idx_stato_prenotazione_attivo
    ON stato_prenotazione(attivo);
    -- lista stati attivi per UI (selezione stato)
CREATE INDEX idx_stato_documento_attivo
    ON stato_documento(attivo);
    -- lista stati attivi per UI (selezione stato)
CREATE INDEX idx_regime_fiscale_attivo
    ON regime_fiscale(attivo);
    -- lista regimi attivi per UI (selezione regime)
CREATE INDEX idx_regime_fiscale_metadata
    ON regime_fiscale(metadata);
    -- ricerca codici per tipo di transcodifica (REGIME_FISCALE/NATURA_IVA/ALIQUOTA_IVA/REGIME_FISCALE_PM)

-- owner_profile
CREATE INDEX idx_owner_fk_tenant_id
    ON owner_profile(fk_tenant_id);
    -- lista proprietari di un tenant
CREATE INDEX idx_owner_tax_code
    ON owner_profile(tax_code);
    -- ricerca proprietario per codice fiscale
CREATE INDEX idx_owner_attivo
    ON owner_profile(fk_tenant_id, attivo);
    -- lista proprietari attivi per tenant (query frequente da UI)
CREATE INDEX idx_owner_fk_regime_fiscale_id
    ON owner_profile(fk_regime_fiscale_id);
    -- filtro proprietari per regime fiscale

-- property
CREATE INDEX idx_property_fk_tenant_id
    ON property(fk_tenant_id);
    -- lista immobili di un tenant
CREATE INDEX idx_property_fk_owner_id
    ON property(fk_owner_id);
    -- immobili di un proprietario
CREATE INDEX idx_property_attivo
    ON property(fk_tenant_id, attivo);
    -- lista immobili attivi per tenant

-- property_ota_code
CREATE INDEX idx_property_ota_fk_property_id
    ON property_ota_code(fk_property_id);
    -- codici OTA di un immobile (JOIN frequente)
CREATE INDEX idx_property_ota_fk_canale_id
    ON property_ota_code(fk_canale_ota_id, external_id);
    -- ricerca immobile da ID esterno OTA (import prenotazioni)

-- booking (tabella più interrogata del sistema)
CREATE INDEX idx_booking_fk_tenant_id
    ON booking(fk_tenant_id);
    -- tutti i booking di un tenant
CREATE INDEX idx_booking_fk_property_id
    ON booking(fk_property_id);

CREATE INDEX idx_booking_fk_owner_id
    ON booking(fk_tenant_id, fk_owner_id);
    -- booking di un immobile
CREATE INDEX idx_booking_checkout_date
    ON booking(fk_tenant_id, checkout_date DESC);
    -- lista booking ordinata per checkout (dashboard e report)
CREATE INDEX idx_booking_fk_stato_prenotazione_id
    ON booking(fk_tenant_id, fk_stato_prenotazione_id);
    -- filtro per stato workflow (es. tutti i 'ready' da processare)
CREATE INDEX idx_booking_settlement_status
    ON booking(fk_tenant_id, settlement_status);
    -- filtro per liquidazioni da calcolare
CREATE INDEX idx_booking_guest_tax_code
    ON booking(guest_tax_code);
    -- ricerca per codice fiscale ospite (accesso guest portal)
CREATE INDEX idx_booking_checkin_checkout
    ON booking(fk_property_id, checkin_date, checkout_date);
    -- verifica disponibilità e overlap date
CREATE INDEX idx_booking_fk_regime_fiscale_id
    ON booking(fk_regime_fiscale_id);
    -- filtro prenotazioni per regime fiscale applicato

-- booking_split_economico (migration 018)
CREATE INDEX idx_bse_booking_id
    ON booking_split_economico(fk_booking_id)
    WHERE deleted_at IS NULL;
    -- recupero righe split per booking, escluse le eliminate logicamente
CREATE INDEX idx_bse_tenant_id
    ON booking_split_economico(fk_tenant_id);

-- fiscal_document
CREATE INDEX idx_fiscal_doc_fk_tenant_id
    ON fiscal_document(fk_tenant_id);
    -- lista documenti di un tenant
CREATE INDEX idx_fiscal_doc_fk_booking_id
    ON fiscal_document(fk_booking_id);
    -- documenti di una prenotazione (tipicamente 2)
CREATE INDEX idx_fiscal_doc_fk_owner_id
    ON fiscal_document(fk_tenant_id, fk_owner_id);
    -- documenti di un proprietario (query dirette per owner)
CREATE INDEX idx_fiscal_doc_fk_stato_documento_id
    ON fiscal_document(fk_tenant_id, fk_stato_documento_id);
    -- documenti in lavorazione / errore SDI
CREATE INDEX idx_fiscal_doc_issue_date
    ON fiscal_document(fk_tenant_id, issue_date DESC);
    -- lista documenti per data emissione

-- settlement
CREATE INDEX idx_settlement_fk_tenant_id
    ON settlement(fk_tenant_id);
CREATE INDEX idx_settlement_fk_owner_id
    ON settlement(fk_owner_id);
    -- liquidazioni di un proprietario
CREATE INDEX idx_settlement_period
    ON settlement(fk_tenant_id, period);
    -- liquidazioni di un periodo (generazione F24)
CREATE INDEX idx_settlement_stato
    ON settlement(fk_tenant_id, stato);
    -- liquidazioni da approvare / pagare

-- settlement_booking
CREATE INDEX idx_settlement_booking_fk_settlement_id
    ON settlement_booking(fk_settlement_id);
    -- prenotazioni di una liquidazione
CREATE INDEX idx_settlement_booking_fk_booking_id
    ON settlement_booking(fk_booking_id);
    -- liquidazione a cui appartiene un booking

-- f24_record
CREATE INDEX idx_f24_fk_tenant_period
    ON f24_record(fk_tenant_id, period);
    -- F24 di un periodo per tenant
CREATE INDEX idx_f24_stato
    ON f24_record(fk_tenant_id, stato);
    -- F24 da trasmettere / in scadenza

-- cu_record
CREATE INDEX idx_cu_fk_owner_id
    ON cu_record(fk_owner_id);
    -- CU di un proprietario
CREATE INDEX idx_cu_fk_tenant_year
    ON cu_record(fk_tenant_id, tax_year);
    -- tutte le CU di un tenant per anno

-- audit_log
CREATE INDEX idx_audit_fk_tenant_id
    ON audit_log(fk_tenant_id);
CREATE INDEX idx_audit_action
    ON audit_log(action);
    -- filtro per tipo di azione
CREATE INDEX idx_audit_entity
    ON audit_log(entity_type, entity_id);
    -- storia di una specifica entità
CREATE INDEX idx_audit_created_at
    ON audit_log(created_at DESC);
    -- log in ordine cronologico inverso (più recenti prima)

-- regola_tassa_soggiorno
CREATE INDEX idx_tassa_soggiorno_comune
    ON regola_tassa_soggiorno(comune, provincia);
    -- ricerca regola per comune durante calcolo tassa soggiorno
CREATE INDEX idx_tassa_soggiorno_attivo
    ON regola_tassa_soggiorno(attivo, valida_dal, valida_al);
    -- regole attualmente in vigore

-- ============================================================
-- TENANT SETTINGS
-- ============================================================
CREATE TABLE tenant_settings (
    id                          SERIAL          PRIMARY KEY,
    fk_tenant_id                INTEGER         NOT NULL UNIQUE
                                REFERENCES tenant(id) ON DELETE CASCADE,
    -- Parametri fiscali
    withholding_rate_primary    DECIMAL(5,2)    NOT NULL DEFAULT 21.00,
    withholding_rate_secondary  DECIMAL(5,2)    NOT NULL DEFAULT 26.00,
    codice_tributo_f24          VARCHAR(10)     NOT NULL DEFAULT '1919',
    document_window_days        SMALLINT        NOT NULL DEFAULT 14,
    cedolare_secca_enabled      BOOLEAN         NOT NULL DEFAULT TRUE,
    -- Parametri bollo e regime PM
    bollo_importo               DECIMAL(5,2)    NOT NULL DEFAULT 2.00,
    bollo_soglia                DECIMAL(10,2)   NOT NULL DEFAULT 77.47,
    bollo_addebitato_cliente    BOOLEAN         NOT NULL DEFAULT TRUE,
    regime_fiscale_pm           VARCHAR(10)     NOT NULL DEFAULT 'RF01',   -- RF01 ordinario, RF19 forfettario
    natura_iva_esente           VARCHAR(10)     NOT NULL DEFAULT 'N2.1',   -- natura IVA per operazioni esenti/fuori campo
    -- Policy documentali
    sdi_auto_send               BOOLEAN         NOT NULL DEFAULT FALSE,  -- migration 033: invio SDI manuale di default
    sdi_abilitato               BOOLEAN         NOT NULL DEFAULT FALSE,  -- migration 039: false = trasmissione SDI disabilitata
    deroga_ricevuta_enabled    BOOLEAN         NOT NULL DEFAULT FALSE,
    numerazione_automatica      BOOLEAN         NOT NULL DEFAULT TRUE,
    -- Notifiche
    alert_scadenze_documenti    BOOLEAN         NOT NULL DEFAULT TRUE,
    alert_scadenze_f24          BOOLEAN         NOT NULL DEFAULT TRUE,
    notifiche_email             BOOLEAN         NOT NULL DEFAULT TRUE,
    -- migration 024: canale OTA per le regole commissione_ota dell'import massivo proprietari
    fk_canale_ota_default_id    INTEGER         REFERENCES canale_ota(id) ON DELETE SET NULL,
    -- migration 027: codice tributo per i crediti d'imposta da NDC nel modello F24
    codice_tributo_credito      VARCHAR(10)     NOT NULL DEFAULT '6782',
    -- migration 028: dimensione pagina delle liste paginate (documenti, booking ecc.)
    page_size                   INTEGER         NOT NULL DEFAULT 50,
    -- migration 031: testo predefinito dell'email di invio documenti
    email_testo_predefinito     TEXT,
    -- migration 036: oggetto predefinito dell'email di invio documenti
    email_oggetto_predefinito   VARCHAR(200),
    -- migration 046: verifica automatica delle risposte SDI (solo super_admin)
    sdi_risposte_auto           BOOLEAN         NOT NULL DEFAULT FALSE,
    sdi_risposte_intervallo_min INTEGER         NOT NULL DEFAULT 15,
    created_at                  TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at                  TIMESTAMP       NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_tenant_settings_sdi_risposte_intervallo CHECK (sdi_risposte_intervallo_min >= 5)
);

COMMENT ON TABLE tenant_settings IS
  'Parametri fiscali, policy documentali e notifiche per tenant';
COMMENT ON COLUMN tenant_settings.fk_canale_ota_default_id IS
    'Canale OTA di default usato per le regole commissione_ota '
    'nell import massivo proprietari. '
    'NULL = nessun canale default configurato.';
COMMENT ON COLUMN tenant_settings.page_size IS
    'Dimensione pagina per le liste paginate (documenti, booking ecc.). Default 50.';
COMMENT ON COLUMN tenant_settings.email_testo_predefinito IS
    'Testo predefinito per l email di invio documenti fiscali '
    '(fattura PM e ricevuta owner). Editabile prima dell invio.';
COMMENT ON COLUMN tenant_settings.email_oggetto_predefinito IS
    'Oggetto predefinito per l invio email dei documenti fiscali. '
    'Se NULL o vuoto il frontend usa "Documenti fiscali soggiorno". '
    'Editabile prima di ogni invio.';
COMMENT ON COLUMN tenant_settings.sdi_abilitato IS
    'Governa solo gli invii allo SDI: se false l applicazione non trasmette (invio singolo, riprova, '
    'massivo, auto-invio; sdi_auto_send viene ignorato) e gli XML in uscita restano bloccati. '
    'La lettura delle risposte (Verifica risposte SDI, job automatico, Applica e Carica notifica; '
    'migration 046) non dipende da questo flag: ci sono documenti inviati fuori dall applicazione.';
COMMENT ON COLUMN tenant_settings.sdi_risposte_auto IS
    'Verifica automatica delle risposte SDI (job schedulato). Indipendente da sdi_abilitato: '
    'leggere le risposte non trasmette nulla. Modificabile solo dal super_admin.';
COMMENT ON COLUMN tenant_settings.sdi_risposte_intervallo_min IS
    'Minuti tra due verifiche automatiche delle risposte SDI (minimo 5). Conta anche '
    'l esecuzione manuale del pulsante "Verifica risposte SDI".';

CREATE TRIGGER trg_tenant_settings_updated_at
    BEFORE UPDATE ON tenant_settings
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Ultima verifica delle risposte SDI per tenant (migration 046)
CREATE TABLE sdi_risposte_esecuzione (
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

CREATE TRIGGER trg_sdi_risposte_esecuzione_updated_at
    BEFORE UPDATE ON sdi_risposte_esecuzione
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- ============================================================
-- AGGIORNAMENTI SUCCESSIVI
-- ============================================================

-- Aggiunta tourist_tax_collection a canale_ota
ALTER TABLE canale_ota
  ADD COLUMN IF NOT EXISTS tourist_tax_collection
  VARCHAR(20) DEFAULT 'contanti';

COMMENT ON COLUMN canale_ota.tourist_tax_collection IS
  'Modalità default riscossione tassa soggiorno per questo canale';

-- ============================================================
-- IMPORT TEMPLATE (migration 005)
-- Template di mapping colonne per l'import prenotazioni:
-- salva nome colonne file → campi di sistema per non rimappare ogni volta.
-- ============================================================
CREATE TABLE IF NOT EXISTS import_template (
    id              SERIAL PRIMARY KEY,
    fk_tenant_id    INTEGER NOT NULL
                        REFERENCES tenant(id)
                        ON DELETE CASCADE,
    nome            VARCHAR(100) NOT NULL,
    descrizione     VARCHAR(255),
    header_row      INTEGER NOT NULL DEFAULT 0,
    booking_mapping JSONB NOT NULL DEFAULT '{}',
    guest_mapping   JSONB NOT NULL DEFAULT '{}',
    created_at      TIMESTAMP NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMP NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_import_template_nome
        UNIQUE (fk_tenant_id, nome)
);

CREATE TRIGGER import_template_updated_at
    BEFORE UPDATE ON import_template
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE INDEX IF NOT EXISTS
    idx_import_template_tenant
    ON import_template(fk_tenant_id);

-- ============================================================
-- COMUNE ITALIANO (migration 006)
-- Elenco comuni italiani (fonte ISTAT, 7.894 comuni) con codice
-- catastale Belfiore, usato per il calcolo automatico del codice fiscale.
-- Seed: docs/db/seed-comuni.sql
-- ============================================================
CREATE TABLE IF NOT EXISTS comune_italiano (
    id               SERIAL PRIMARY KEY,
    nome             VARCHAR(150) NOT NULL,
    sigla_provincia  CHAR(2)      NOT NULL,
    regione          VARCHAR(100) NOT NULL,
    codice_belfiore  CHAR(4)      NOT NULL UNIQUE,
    created_at       TIMESTAMP    NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_comune_nome
    ON comune_italiano (LOWER(nome), sigla_provincia);

CREATE INDEX IF NOT EXISTS idx_comune_belfiore
    ON comune_italiano (codice_belfiore);

-- ============================================================
-- NAZIONE (migration 040)
-- Paesi esteri ISTAT (stati, territori, storici) con ISO 3166-1 alpha-2 e alias per l'import.
-- Seed generato da docs/db/scripts/genera_040_nazione.py dal CSV ISTAT
-- "Storico Paesi esteri" (docs/import): 262 righe, 253 attive.
-- codice_9 = '100000' + codice_istat per tutte le righe (migration 041; la 040 lo dava solo
-- all'Italia). iso2 nullable e non univoco (CS su due storici; Kosovo e Sark attivi senza iso2).
-- Alias aggiunti dai valori reali degli export con migration incrementali (042: 'Corea (Rep.)' → 320).
-- ============================================================
CREATE TABLE IF NOT EXISTS nazione (
    id            SERIAL       PRIMARY KEY,
    codice_istat  CHAR(3)      NOT NULL UNIQUE,
    codice_9      CHAR(9)      UNIQUE,
    iso2          CHAR(2),
    nome_it       VARCHAR(100) NOT NULL,
    nome_en       VARCHAR(100) NOT NULL,
    belfiore      CHAR(4),                     -- colonna 'Codice AT' del CSV
    tipo          VARCHAR(30)  NOT NULL,       -- colonna 'Tipo Paese'
    attivo        BOOLEAN      NOT NULL DEFAULT TRUE,   -- FALSE per 'Stato storico'/'Territorio storico'
    alias         TEXT[]       NOT NULL DEFAULT '{}',
    created_at    TIMESTAMP    NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMP    NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_nazione_iso2_attivi ON nazione (iso2) WHERE attivo AND iso2 IS NOT NULL;

CREATE TRIGGER trg_nazione_updated_at BEFORE UPDATE ON nazione
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
