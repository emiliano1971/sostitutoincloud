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
  /** Per mese di check-in, importo lordo delle prenotazioni (stornate e cancellate escluse). */
  ricaviMeseCorrente: number;
  ricaviMesePrecedente: number;
  /** Assente per i ruoli diversi da tenant_admin. */
  sdi?: SdiRiepilogoDTO;
}

export async function getDashboard(): Promise<DashboardDTO> {
  return get<DashboardDTO>('/dashboard');
}

/** Serie del grafico ricavi in un mese: importi dei servizi PM imponibili, IVA della provvigione a parte. */
export interface SerieRicavi {
  ricaviOw: number;
  ritenute: number;
  provvigionePmImponibile: number;
  /** 0 per il regime forfettario. */
  provvigionePmIva: number;
  commissioniOta: number;
  /** Pulizie e cambio biancheria. */
  pulizie: number;
  /** Extra, bollo fuori campo e altre voci in fattura PM. */
  altriRiaddebiti: number;
}

export interface RicaviMese {
  /** "2026-11" */
  meseKey: string;
  /** "Nov 2026" */
  mese: string;
  /** Per mese di emissione del documento (ritenute dal registro, come F24 e liquidazioni). */
  documenti: SerieRicavi;
  /** Per mese di check-in. */
  prenotazioni: SerieRicavi;
  /** documenti − prenotazioni */
  differenza: SerieRicavi;
  prenotazioniSenzaRicevuta: number;
  prenotazioniSenzaFattura: number;
  /** Prenotazioni a cui manca almeno uno dei due documenti. */
  prenotazioniSenzaDocumento: number;
  /** Righe di nota di credito senza voce (imponibile negativo). */
  rettificheNdc: number;
  /** Ritenute di ricevute annullate rimaste nel registro (e nell'F24). */
  ritenuteRicevuteAnnullate: number;
  ricevuteAnnullateConRitenuta: number;
  /** Fatture PM / NDC la cui somma delle voci non coincide con l'imponibile del documento. */
  documentiNonQuadrati: number;
  differenzaQuadratura: number;
}

export interface Ricavi {
  /** '12m' oppure l'anno, es. '2026' */
  periodo: string;
  da: string;
  a: string;
  anniDisponibili: number[];
  forfettario: boolean;
  mesi: RicaviMese[];
}

export async function getRicavi(periodo: string): Promise<Ricavi> {
  return get<Ricavi>(`/dashboard/ricavi?periodo=${encodeURIComponent(periodo)}`);
}
