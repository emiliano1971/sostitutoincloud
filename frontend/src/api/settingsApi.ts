import { get, put } from '@/lib/apiClient';

/** Ultima verifica delle risposte SDI di un tenant (job automatico o pulsante). */
export interface SdiRisposteEsecuzione {
  origine: 'job' | 'manuale';
  avviataAt: string;
  durataMs: number;
  elaborati: number;
  accettati: number;
  scartati: number;
  nonAbbinati: number;
  errori: number;
  /** Errore che ha impedito l'esecuzione; assente se eseguita. */
  errore?: string;
  ultimaOkAt?: string;
}

/** Verifica automatica delle risposte SDI (GET/PUT /admin/tenants/{id}/sdi-risposte, solo super_admin). */
export interface SdiRisposteConfig {
  auto: boolean;
  /** Minuti tra due verifiche, minimo 5. */
  intervalloMin: number;
  ultima?: SdiRisposteEsecuzione;
}

export interface TenantSettingsDTO {
  // dati aziendali
  legalName: string;
  displayName: string;
  taxCode: string;
  vatNumber?: string;
  administrativeEmail: string;
  pec?: string;
  phone?: string;
  legalAddress: string;   // solo via e civico
  cap?: string;
  comune?: string;
  provincia?: string;
  // parametri fiscali
  withholdingRatePrimary: number;
  withholdingRateSecondary: number;
  codiceTributoF24: string;
  documentWindowDays: number;
  cedolareSeccaEnabled: boolean;
  // parametri bollo e regime PM
  bolloImporto: number;
  bolloSoglia: number;
  bolloAddebitatoCliente: boolean;
  regimeFiscalePm: string;
  naturaIvaEsente: string;
  // dati anagrafici di nascita PM (per F24)
  dataNascita?: string;
  sesso?: string;
  comuneNascita?: string;
  provinciaNascita?: string;
  // policy documentali
  sdiAutoSend: boolean;
  /** false = invii SDI disabilitati (sdiAutoSend ignorato). Non blocca la lettura delle risposte. Default false. */
  sdiAbilitato: boolean;
  /** Verifica automatica delle risposte SDI: sola lettura, la modifica il super_admin. */
  sdiRisposteAuto?: boolean;
  sdiRisposteIntervalloMin?: number;
  /** Ultima verifica delle risposte (job o pulsante); assente se mai eseguita. */
  sdiRisposteUltima?: SdiRisposteEsecuzione;
  derogaRicevutaEnabled: boolean;
  numerazioneAutomatica: boolean;
  // notifiche
  alertScadenzeDocumenti: boolean;
  alertScadenzeF24: boolean;
  notificheEmail: boolean;
  // import massivo proprietari: canale per la regola commissione OTA (in scrittura 0 = nessuno)
  fkCanaleOtaDefaultId?: number | null;
  /** Codice tributo dei crediti d'imposta da NDC nel modello F24 (default 6782). */
  codiceTributoCreditoImposta?: string;
  /** Dimensione pagina delle liste paginate (10..200, default 50). */
  pageSize?: number;
  /** Testo predefinito dell'email di invio documenti (in scrittura "" = svuota). */
  emailTestoPredefinito?: string | null;
  /** Oggetto predefinito dell'email di invio documenti, max 200 (in scrittura "" = svuota). */
  emailOggettoPredefinito?: string | null;
}

export async function getSettings(): Promise<TenantSettingsDTO> {
  return get<TenantSettingsDTO>('/settings');
}

export async function updateSettings(data: Partial<TenantSettingsDTO>): Promise<TenantSettingsDTO> {
  return put<TenantSettingsDTO>('/settings', data);
}
