import { get } from '@/lib/apiClient';

export interface MensileDTO {
  mese: string;
  meseKey: string;
  ricaviPm: number;
  ricaviOw: number;
  commissioni: number;
  ritenute: number;
}

/** Riga dell'elenco breve della card "Esito KO". */
export interface SdiKoDTO {
  documentId: number;
  documentNumber: string;
  /** 'fattura' | 'nota_credito' */
  tipoDocumento: string;
  /** 'rejected' | 'error' */
  stato: string;
  /** Primo [codice] dell'errore SDI; assente per 'error'. */
  codiceErrore?: string;
  /** yyyy-MM-dd; assente se la data non è nota. */
  dataScarto?: string;
  giorniTrascorsi?: number;
  /** Solo 'rejected' con data: 0 = scade oggi, negativo = termine superato. */
  giorniRimanenti?: number;
  scadenza?: string;
  urgente: boolean;
}

/** Card "Fatturazione elettronica": presente solo per il tenant_admin. */
export interface SdiRiepilogoDTO {
  inAttesa: number;
  inAttesaManuali: number;
  inAttesaPiuVecchioGiorni?: number;
  anno: number;
  accettatiAnno: number;
  mancataConsegnaAnno: number;
  ko: number;
  koUrgenti: number;
  koElenco: SdiKoDTO[];
  giorniTermine: number;
  sogliaUrgenza: number;
  /** 'giorni lav.' oppure 'giorni' (TermineReinvioSdi lato server). */
  unitaGiorni: string;
  nonAbbinati: number;
  nonAbbinatiUltimo?: string;
}

export interface DashboardDTO {
  bookingsDaCompletare: number;
  bookingsInPenale: number;
  /** Prenotazioni 'ready' con check-out passato e senza fattura PM. */
  prenotazioniDaFatturare: number;
  /** Fatture PM e NDC pronte per la trasmissione SDI. */
  fattureDaInviareSDI: number;
  /** false = invio SDI disabilitato: fattureDaInviareSDI vale 0. */
  sdiAbilitato?: boolean;
  f24DaGenerare: number;
  liquidazioniPending: number;
  ricaviMeseCorrente: number;
  ricaviMesePrecedente: number;
  ricaviUltimi12Mesi: MensileDTO[];
  /** Assente per i ruoli diversi da tenant_admin. */
  sdi?: SdiRiepilogoDTO;
}

export async function getDashboard(): Promise<DashboardDTO> {
  return get<DashboardDTO>('/dashboard');
}
