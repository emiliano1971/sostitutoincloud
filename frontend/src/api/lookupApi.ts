import { getConfig } from '@/config/AppConfig';

export interface LookupItem {
  id: number;
  codice: string;
  descrizione: string;
  attivo: boolean;
}

export interface LookupCollection {
  regimiFiscali: LookupItem[];
  regimiFiscaliPm: LookupItem[];
  naturaIva: LookupItem[];
  aliquoteIva: LookupItem[];
  tipiImmobile: LookupItem[];
  canaliOta: LookupItem[];
  tipiDocumento: LookupItem[];
  statiPrenotazione: LookupItem[];
  statiDocumento: LookupItem[];
}

/** Nazione attiva (lookup nazione, migration 040). iso2 assente = paese senza codice ISO (Kosovo, Sark). */
export interface Nazione {
  codiceIstat: string;
  iso2?: string;
  nomeIt: string;
  nomeEn: string;
}

let nazioniCache: Promise<Nazione[]> | null = null;

/** Nazioni attive per il campo "Paese" dell'ospite (GET /api/public/lookup/nazioni), in cache. */
export function getNazioni(): Promise<Nazione[]> {
  if (!nazioniCache) {
    const base = getConfig().apiBaseUrl;
    nazioniCache = fetch(`${base}/public/lookup/nazioni`, { headers: { 'Accept': 'application/json' } })
      .then(res => {
        if (!res.ok) throw new Error(`Nazioni fetch failed: HTTP ${res.status}`);
        return res.json() as Promise<Nazione[]>;
      })
      .catch(err => { nazioniCache = null; throw err; });
  }
  return nazioniCache;
}

export async function getLookups(): Promise<LookupCollection> {
  const base = getConfig().apiBaseUrl;
  const url = `${base}/public/lookup`;
  const res = await fetch(url, { headers: { 'Accept': 'application/json' } });
  if (!res.ok) throw new Error(`Lookup fetch failed: HTTP ${res.status}`);
  return res.json();
}
