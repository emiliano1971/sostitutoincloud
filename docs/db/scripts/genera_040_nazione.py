#!/usr/bin/env python3
"""
Genera docs/db/migrations/040_nazione_guest_paese_iso.sql dal CSV ISTAT dei paesi esteri.

Uso (dalla root del progetto):
    python3 -I docs/db/scripts/genera_040_nazione.py \
        "docs/import/Storico Paesi esteri_01011990_01122026114234.CSV" \
        docs/db/migrations/040_nazione_guest_paese_iso.sql

Fonte: CSV ISTAT "Storico Paesi esteri" (UTF-8 con BOM, separatore ';'). Nessun dato a memoria:
tutte le righe e tutte le colonne vengono dal CSV, tranne ALIAS_MANUALI (nomi usati nei file
di import che non compaiono nel CSV), elencati sotto e da integrare a mano.

Alias:
  * ALIAS_MANUALI (codice ISTAT → nomi);
  * "Altra descrizione nota", divisa su ';', solo per le righe attive, solo i pezzi senza
    parentesi e senza "ex " (es. 'Moldavia', 'Cabo Verde', 'Curacao'); i pezzi già uguali
    al nome IT/EN sono scartati;
  * un alias che risulterebbe su più righe attive viene scartato e segnalato.
"""
import csv
import sys
from collections import Counter, defaultdict

# Nomi verso l'italiano usati nei file di import (es. "Paese viaggiatore") assenti dal CSV.
ALIAS_MANUALI = {
    "257": ["Ceca (Repubblica)"],   # Repubblica ceca
    "536": ["Stati Uniti"],          # Stati Uniti d'America
}

TIPI_STORICI = {"Stato storico", "Territorio storico"}

# codice_9 (codifica a 9 cifre dei file di import) valorizzato solo per l'Italia: la regola
# '100000' + codice ISTAT non è confermata per gli altri paesi.
ISTAT_ITALIA = "100"
CODICE_9_ITALIA = "100000100"


def sql_str(v):
    return "NULL" if v is None or v == "" else "'" + v.replace("'", "''") + "'"


def sql_array(items):
    if not items:
        return "'{}'::text[]"
    return "ARRAY[" + ", ".join(sql_str(i) for i in items) + "]::text[]"


def main(csv_path, out_path):
    with open(csv_path, encoding="utf-8-sig", newline="") as f:
        righe = list(csv.DictReader(f, delimiter=";"))

    codici = Counter(r["Codice ISTAT"].strip() for r in righe)
    duplicati = [c for c, n in codici.items() if n > 1]
    if duplicati:
        sys.exit(f"Codici ISTAT duplicati nel CSV: {duplicati}")
    for r in righe:
        if len(r["Codice ISTAT"].strip()) != 3 or not r["Codice ISTAT"].strip().isdigit():
            sys.exit(f"Codice ISTAT non di 3 cifre: {r['Codice ISTAT']!r}")

    # Alias candidati
    candidati = defaultdict(list)  # codice → [alias]
    for r in righe:
        cod = r["Codice ISTAT"].strip()
        attivo = r["Tipo Paese"].strip() not in TIPI_STORICI
        nomi = {r["Denominazione IT"].strip().lower(), r["Denominazione EN"].strip().lower()}
        for a in ALIAS_MANUALI.get(cod, []):
            candidati[cod].append(a)
        if attivo:
            for pezzo in (r["Altra descrizione nota"] or "").split(";"):
                p = pezzo.strip()
                if not p or "(" in p or ")" in p or p.lower().startswith("ex ") or p.lower() in nomi:
                    continue
                candidati[cod].append(p)

    uso = Counter(a.lower() for lst in candidati.values() for a in set(lst))
    scartati = sorted({a for lst in candidati.values() for a in lst if uso[a.lower()] > 1})
    alias = {c: sorted({a for a in lst if uso[a.lower()] == 1}, key=str.lower)
             for c, lst in candidati.items()}

    valori = []
    for r in righe:
        cod = r["Codice ISTAT"].strip()
        tipo = r["Tipo Paese"].strip()
        valori.append("    ({}, {}, {}, {}, {}, {}, {}, {}, {})".format(
            sql_str(cod),
            sql_str(CODICE_9_ITALIA if cod == ISTAT_ITALIA else None),
            sql_str(r["Codice ISO 3166 alpha2"].strip()),
            sql_str(r["Denominazione IT"].strip()),
            sql_str(r["Denominazione EN"].strip()),
            sql_str(r["Codice AT"].strip()),
            sql_str(tipo),
            "FALSE" if tipo in TIPI_STORICI else "TRUE",
            sql_array(alias.get(cod, [])),
        ))

    sql = f"""-- ============================================
-- Migration 040: lookup nazione (ISTAT) e paese ISO dell'ospite
-- ============================================
--
-- GENERATA da docs/db/scripts/genera_040_nazione.py dal CSV ISTAT
-- "Storico Paesi esteri_01011990_01122026114234.CSV": non modificare a mano, rigenerare.
--
-- nazione: {len(righe)} righe (stati, territori e storici).
--   codice_istat  3 cifre, univoco (colonna 'Codice ISTAT')
--   codice_9      codifica a 9 cifre dei file di import: valorizzato solo per l'Italia
--                 (100000100); NULL per gli altri ('100000' + codice_istat non confermato)
--   iso2          ISO 3166-1 alpha-2, nullable e NON univoco (es. 'CS' su due storici);
--                 indice parziale sulle righe attive
--   belfiore      colonna 'Codice AT' (Z-code), nullable
--   tipo          colonna 'Tipo Paese'; attivo = FALSE per 'Stato storico'/'Territorio storico'
--   alias         nomi alternativi per l'import: 'Altra descrizione nota' + alias manuali
--
-- booking.guest_paese_iso: paese ISO dell'ospite, nullable, nessuna FK. Per un ospite estero
-- senza paese ISO l'invio SDI è bloccato (CessionarioCommittente richiede IdPaese ISO);
-- Kosovo e Sark sono attivi ma senza iso2: per loro il blocco dice "paese senza codice ISO".
-- Backfill solo per l'Italia; gli altri codici di guest_country restano NULL.
--
-- Esecuzione:
--     psql -h localhost -U sostitutoincloud -d sostitutoincloud \\
--          -f docs/db/migrations/040_nazione_guest_paese_iso.sql

BEGIN;

CREATE TABLE IF NOT EXISTS nazione (
    id            SERIAL       PRIMARY KEY,
    codice_istat  CHAR(3)      NOT NULL UNIQUE,
    codice_9      CHAR(9)      UNIQUE,
    iso2          CHAR(2),
    nome_it       VARCHAR(100) NOT NULL,
    nome_en       VARCHAR(100) NOT NULL,
    belfiore      CHAR(4),
    tipo          VARCHAR(30)  NOT NULL,
    attivo        BOOLEAN      NOT NULL DEFAULT TRUE,
    alias         TEXT[]       NOT NULL DEFAULT '{{}}',
    created_at    TIMESTAMP    NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMP    NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_nazione_iso2_attivi ON nazione (iso2) WHERE attivo AND iso2 IS NOT NULL;

DROP TRIGGER IF EXISTS trg_nazione_updated_at ON nazione;
CREATE TRIGGER trg_nazione_updated_at BEFORE UPDATE ON nazione
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

COMMENT ON TABLE nazione IS 'Paesi esteri ISTAT (stati, territori, storici) con ISO 3166-1 alpha-2 e alias per l import';
COMMENT ON COLUMN nazione.codice_9 IS 'Codifica a 9 cifre dei file di import: solo Italia (100000100), NULL per gli altri';
COMMENT ON COLUMN nazione.iso2 IS 'ISO 3166-1 alpha-2; NULL se ISTAT non lo assegna (es. Kosovo, storici)';

INSERT INTO nazione (codice_istat, codice_9, iso2, nome_it, nome_en, belfiore, tipo, attivo, alias) VALUES
{(","+chr(10)).join(valori)}
ON CONFLICT (codice_istat) DO NOTHING;

ALTER TABLE booking ADD COLUMN IF NOT EXISTS guest_paese_iso CHAR(2);
COMMENT ON COLUMN booking.guest_paese_iso IS
    'Paese ISO 3166-1 alpha-2 dell ospite (lookup nazione.iso2, senza FK). NULL = non indicato: '
    'per un ospite estero blocca l invio SDI.';

-- Backfill: solo gli ospiti italiani (stesse codifiche di NazioneUtils)
UPDATE booking SET guest_paese_iso = 'IT'
WHERE guest_paese_iso IS NULL
  AND lower(btrim(guest_country)) IN ('100000100', 'italia', 'it', 'ita', 'italy');

COMMIT;
"""
    with open(out_path, "w", encoding="utf-8") as f:
        f.write(sql)

    # Riepilogo su stdout
    print(f"righe CSV: {len(righe)}")
    print("per tipo:", dict(Counter(r["Tipo Paese"].strip() for r in righe)))
    print("attive:", sum(1 for r in righe if r["Tipo Paese"].strip() not in TIPI_STORICI))
    iso_attivi = Counter(r["Codice ISO 3166 alpha2"].strip() for r in righe
                         if r["Codice ISO 3166 alpha2"].strip() and r["Tipo Paese"].strip() not in TIPI_STORICI)
    print("iso2 duplicati tra le attive:", [k for k, n in iso_attivi.items() if n > 1] or "nessuno")
    iso_tutti = Counter(r["Codice ISO 3166 alpha2"].strip() for r in righe if r["Codice ISO 3166 alpha2"].strip())
    print("iso2 duplicati in totale:", {k: [x["Codice ISTAT"] + " " + x["Denominazione IT"] + " (" + x["Tipo Paese"] + ")"
                                         for x in righe if x["Codice ISO 3166 alpha2"].strip() == k]
                                     for k, n in iso_tutti.items() if n > 1})
    print("alias totali:", sum(len(v) for v in alias.values()), "su", sum(1 for v in alias.values() if v), "righe")
    print("alias scartati perché su più righe:", scartati or "nessuno")
    for c in sorted(alias):
        if alias[c]:
            nome = next(r["Denominazione IT"] for r in righe if r["Codice ISTAT"].strip() == c)
            print(f"  {c} {nome}: {alias[c]}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
