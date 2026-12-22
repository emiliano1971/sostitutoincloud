import { get, del, patch, post } from '@/lib/apiClient';

export interface SplitEconomico {
  grossAmount: number;
  otaCommissionAmount: number;
  cleaningAmount: number;
  pmFeeAmount: number;
  ownerNetAmount: number;
  withholdingAmount: number;
  aliquotaRitenuta?: number;
  liquidazioneOwner: number;
  touristTaxAmount: number;
  touristTaxIncludedInGross: boolean;
  imponibileFatturaPm?: number;
  ivaScorporataPm?: number;
  fatturaPmTotale?: number;
  /** Marca da bollo addebitata al proprietario (voce fuori campo art. 15 in fattura PM), 0 se assente. */
  bolloAmount?: number;
  warnings?: string[];
  calcoloCompleto?: boolean;
  // Regola di contratto applicata, mostrata sotto la voce. Assenti sugli split storici
  // (prenotazioni con documenti fiscali già emessi).
  pmFeeDescrizione?: string;
  otaDescrizione?: string;
  /** Regime fiscale del PM: 'RF01' ordinario (IVA 22% scorporata) | 'RF19' forfettario (senza IVA). */
  regimeFiscalePm?: string;
}

/** Riga di booking_split_economico (voce di costo dello split). */
export interface BookingSplitRiga {
  id: number;
  fkBookingId: number;
  fkPropertyContractRuleId?: number;
  tipoVoce: string;
  descrizione: string;
  /** Lordo = imponibile × (1 + aliquotaIva/100). */
  importo: number;
  /** Netto IVA esclusa; null sulle righe create prima della migration 020. */
  imponibile?: number | null;
  /** Commissione OTA grezza dal file di import, prima della trasformazione IVA. */
  importoOriginaleFile?: number | null;
  aliquotaIva: number;
  includeInFatturaPm: boolean;
  /** Voce fuori campo IVA art. 15 (rimborso marca da bollo): niente IVA, fuori imponibile. */
  fuoriCampo?: boolean;
  ordinamento: number;
  /** 'calcolato' | 'manuale' | 'import' */
  source: string;
  createdAt?: string;
  updatedAt?: string;
}

export interface FiscalDocumentSummary {
  id: number;
  documentNumber: string;
  tipoDocumento: string;
  statoDocumento: string;
  dataEmissione: string;
  importoTotale: number;
  imponibile: number;
  ritenutaAmount: number;
  bolloAmount: number;
  aliquotaIva?: number;
  canoneLocazione?: number;
  fkDocumentoCollegatoId?: number;
  /** Ultimo invio email accettato dal server SMTP (non la consegna); assente se mai inviato. */
  emailInviataAt?: string;
  emailInviataA?: string;
}

export interface BookingListItem {
  id: number;
  fkPropertyId?: number;
  externalBookingId: string;
  guestName: string;
  propertyName: string;
  fkOwnerId?: number;
  ownerName: string;
  // Il backend omette il campo (Jackson NON_NULL) quando la prenotazione
  // non ha un canale OTA associato — es. inserimento manuale senza canale.
  channelName?: string;
  checkinDate: string;
  checkoutDate: string;
  nights: number;
  guests: number;
  grossAmount: number;
  ownerNetAmount: number;
  /** Provvigione PM imponibile (commissione_pm dello split); 0 per stornate/cancellate. */
  pmNetAmount?: number;
  /** Nazione ospite: 100000100 = Italia, altro = estero. */
  guestCountry?: string;
  /** Paese ISO dell'ospite (assente = non indicato). */
  guestPaeseIso?: string;
  /** Ospite straniero senza paese ISO: invio SDI bloccato. */
  paeseMancante?: boolean;
  /** Bollo addebitato al proprietario (voce 'bollo' dello split). */
  bolloAddebitato?: boolean;
  // Assenti (Jackson NON_NULL) sulle prenotazioni senza tassa di soggiorno valorizzata.
  touristTaxIncludedInGross?: boolean;
  touristTaxAmount?: number;
  statoPrenotazione: string;
  paymentStatus: string;
  documentStatus: string;
  settlementStatus: string;
  createdAt: string;
  // Documenti non annullati, per il download PDF dalla lista (assenti se non emessi)
  fatturaId?: number;
  fatturaNumber?: string;
  ricevutaId?: number;
  ricevutaNumber?: string;
  /** Nota di credito attiva. */
  ndcId?: number;
  ndcNumber?: string;
}

export interface BookingDetail extends BookingListItem {
  fkTenantId: number;
  fkPropertyId: number;
  fkOwnerId: number;
  guestTaxCode?: string;
  guestBirthDate?: string;
  guestSesso?: string;
  guestBirthPlace?: string;
  guestBirthBelfiore?: string;
  guestDocType?: string;
  guestDocNumber?: string;
  guestCountry?: string;
  /** Paese ISO 3166-1 alpha-2 dell'ospite (assente = non indicato). */
  guestPaeseIso?: string;
  /** Paese di nascita ISO (dal file ospiti, sola lettura e solo informativo). */
  guestPaeseNascitaIso?: string;
  /** Città dell'ospite: Comune della Sede dello straniero nella fattura elettronica. */
  guestCitta?: string;
  guestAddress?: string;
  guestPhone?: string;
  /** Email ospite, più indirizzi separati da ; */
  guestEmail?: string;
  /** Bollo addebitato al proprietario (voce 'bollo' dello split, già dedotto dal netto). */
  bolloAddebitato?: boolean;
  bolloImporto?: number;
  regimeFiscaleCodice?: string;
  otaCommissionAmount?: number;
  cleaningAmount?: number;
  pmFeeAmount?: number;
  withholdingAmount?: number;
  touristTaxAmount?: number;
  touristTaxIncludedInGross: boolean;
  touristTaxCollection?: string;
  updatedAt: string;
  // Stato del settlement reale associato (null se nessuno)
  settlementStato?: string;
  settlementId?: number;
  splitEconomico: SplitEconomico;
  // Righe di booking_split_economico ordinate; vuote per le prenotazioni pre-migrazione 018.
  righeSplit?: BookingSplitRiga[];
  /** Somma delle righe split in fattura PM (booking.total_costi_pm). */
  totalCostiPm?: number;
  // Dati immobile per dialog
  propertyAddress?: string;
  propertyCity?: string;
  propertyInternalCode?: string;
  // Dati proprietario per dialog
  ownerTaxCode?: string;
  ownerIban?: string;
  /** "Cognome Nome" (ragione sociale per le società), come nel PDF della ricevuta owner. */
  ownerCognomeNome?: string;
  ownerEmail?: string;
  // Dati tenant per dialog fattura PM
  tenantLegalName?: string;
  tenantVatNumber?: string;
  tenantTaxCode?: string;
  tenantLegalAddress?: string;
  tenantPec?: string;
  // Documenti fiscali associati alla prenotazione
  documenti: FiscalDocumentSummary[];
  /** Righe delle note di credito attive: mostrate in coda allo split, non ricalcolano il netto. */
  righeNdc?: RigaNdc[];
  // Copia di un booking stornato (migration 026): link bidirezionale origine ↔ copia
  fkBookingOrigineId?: number;
  bookingOrigineCodice?: string;
  fkBookingCopiaId?: number;
  bookingCopiaCodice?: string;
  /** Ritenuta già in un F24 pagato/inviato: la NDC registra un credito d'imposta. */
  ritenutaVersata?: boolean;
}

// ── Note di credito (NDC) ────────────────────────────────────────────────────

/** Riga di nota di credito: importi POSITIVI (il documento NDC ha totali negativi). */
export interface RigaNdc {
  id: number;
  fkFiscalDocumentId?: number;
  /** Numero della nota di credito (NC-YYYY-NNNN). */
  documentNumber?: string;
  fkSplitEconomicoId?: number;
  descrizione: string;
  importoStornato: number;
  imponibileStornato?: number;
  aliquotaIva: number;
  ordinamento: number;
}

/** La NDC è sempre totale: le righe le ricava il backend dalle voci della fattura. */
export interface EmettNdcRequest {
  fkFiscalDocumentId: number;
}

/** fiscal_document della NDC creata/annullata (importi negativi). */
export interface NotaCredito {
  id: number;
  documentNumber: string;
  fkBookingId: number;
  fkDocumentoCollegatoId: number;
  totalAmount: number;
  imponibile: number;
  vatAmount: number;
  issueDate: string;
}

/** POST /api/ndc — 400 validazione o NDC già presente, 404 fattura non trovata. */
export async function emettiNdc(data: EmettNdcRequest): Promise<NotaCredito> {
  return post<NotaCredito>('/ndc', data);
}

/** Copia un booking 'stornata' per riemetterne i documenti (POST /api/bookings/{id}/copia). */
export async function copiaBooking(id: number): Promise<BookingDetail> {
  return post<BookingDetail>(`/bookings/${id}/copia`, {});
}

/** DELETE /api/ndc/{id} — 400 se già inviata allo SDI o se il booking è già stato copiato. */
export async function annullaNdc(id: number): Promise<NotaCredito> {
  return del<NotaCredito>(`/ndc/${id}`);
}

/** Pagina della lista prenotazioni (GET /api/bookings). */
export interface BookingPage {
  content: BookingListItem[];
  /** Pagina corrente, 0-based. */
  page: number;
  /** Dimensione pagina effettiva (parametro size o impostazione del tenant). */
  size: number;
  /** Prenotazioni che soddisfano i filtri, su tutte le pagine. */
  totalElements: number;
  totalPages: number;
}

/**
 * Lista prenotazioni paginata: filtri, ordinamento e paginazione sono applicati dal backend.
 * size 0/assente = dimensione pagina del tenant. Ordine di default: check-in decrescente.
 */
export async function getBookings(params: {
  /** Codici stato separati da virgola, oppure 'da_completare' */
  stato?: string;
  /** Codice canale OTA */
  channel?: string;
  /** ID prenotazione, ospite, immobile, proprietario, canale */
  search?: string;
  /** Data check-in (yyyy-MM-dd), estremi inclusi */
  dataFrom?: string;
  dataTo?: string;
  propertyId?: number;
  ownerId?: number;
  /** 'senza_ricevuta' | 'senza_fattura', anche insieme separati da virgola (basta che ne manchi uno) */
  documenti?: string;
  sort?: string;
  dir?: 'asc' | 'desc';
  page?: number;
  size?: number;
} = {}): Promise<BookingPage> {
  const qs = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== null && v !== '') qs.set(k, String(v));
  }
  const query = qs.toString();
  return get<BookingPage>(query ? `/bookings?${query}` : '/bookings');
}

/** Riga dell'elenco "Stranieri senza paese": suggerimento dal vecchio campo nazione, mai applicato da solo. */
export interface PaeseMancante {
  bookingId: number;
  externalBookingId?: string;
  guestName: string;
  checkinDate: string;
  /** Valore del vecchio campo nazione (es. 100000209, 999999999). */
  guestCountry?: string;
  suggerimentoIso?: string;
  suggerimentoNome?: string;
  origineSuggerimento?: string;
}

/** Ospiti stranieri senza paese ISO (invio SDI bloccato). Sola lettura. */
export async function getPaeseMancante(): Promise<PaeseMancante[]> {
  return get<PaeseMancante[]>('/bookings/paese-mancante');
}

export async function getBookingById(id: number): Promise<BookingDetail> {
  return get<BookingDetail>(`/bookings/${id}`);
}

// Disponibile solo nei profili local e test (endpoint backend @Profile).
export async function deleteBooking(id: number): Promise<void> {
  await del<unknown>(`/bookings/${id}`);
}

export interface BookingCreateRequest {
  fkPropertyId: number;
  fkCanaleOtaId?: number;
  externalBookingId?: string;
  checkinDate: string;
  checkoutDate: string;
  guests: number;
  grossAmount: number;
  /** true = il lordo comprende già la tassa di soggiorno, che il backend scorpora dallo split. */
  touristTaxIncludedInGross?: boolean;
  guestName: string;
  guestTaxCode?: string;
  guestBirthDate?: string;
  guestSesso?: string;
  guestBirthPlace?: string;
  guestDocType?: string;
  guestDocNumber?: string;
  guestCountry?: string;
  /** Paese ISO 3166-1 alpha-2, facoltativo. */
  guestPaeseIso?: string;
  guestAddress?: string;
  guestPhone?: string;
  /** Più indirizzi separati da ; */
  guestEmail?: string;
}

/** Inserimento manuale. Split economico, ritenuta e stato sono calcolati dal backend. */
export async function createBooking(data: BookingCreateRequest): Promise<BookingDetail> {
  return post<BookingDetail>('/bookings', data);
}

export interface GuestUpdateRequest {
  guestName: string;
  guestTaxCode?: string;
  guestBirthDate?: string;
  guestSesso?: string;
  guestBirthPlace?: string;
  guestBirthBelfiore?: string;
  guestDocType?: string;
  guestDocNumber?: string;
  guestCountry?: string;
  /** Paese ISO: stringa vuota = rimuovi, assente = invariato. */
  guestPaeseIso?: string;
  guestAddress?: string;
  /** Città: stringa vuota o senza lettere (es. ".") = rimuovi, assente = invariata. */
  guestCitta?: string;
  guestPhone?: string;
  /** Più indirizzi separati da ; — stringa vuota = rimuovi, assente = invariata. */
  guestEmail?: string;
}

export async function updateBookingGuest(id: number, data: GuestUpdateRequest): Promise<BookingDetail> {
  return patch<BookingDetail>(`/bookings/${id}/guest`, data);
}

/** Esito di un'azione massiva sulle prenotazioni selezionate. */
export interface BatchRisultato {
  elaborati: number;
  scartati: number;
  /** es. "Booking BC001: documenti già emessi" */
  dettagliScartati: string[];
  /** Segnalazioni non bloccanti sul lotto, es. "2 fatture con data anteriore al check-out: …" */
  avvisi?: string[];
}

/**
 * Genera i documenti mancanti (fattura PM + ricevuta owner) delle prenotazioni indicate, con una
 * data per tipo. Data futura → 422 per tutto il lotto; data anteriore all'ultimo documento → scarto.
 */
export async function generaDocumentiBatch(bookingIds: number[], dataFattura: string, dataRicevuta: string): Promise<BatchRisultato> {
  return post<BatchRisultato>('/documents/genera-batch', { bookingIds, dataFattura, dataRicevuta });
}

/** Invia fattura + ricevuta all'email ospite delle prenotazioni indicate. */
export async function inviaEmailBatch(bookingIds: number[], oggetto: string, testo: string): Promise<BatchRisultato> {
  return post<BatchRisultato>('/bookings/invia-email-batch', { bookingIds, oggetto, testo });
}

/** Invio via email di fattura PM + ricevuta owner come allegati PDF. */
export async function inviaDocumenti(
  bookingId: number,
  // null = documento non allegato; il backend richiede almeno uno dei due
  data: { destinatari: string; oggetto: string; testo: string; fatturaId?: number | null; ricevutaId?: number | null },
): Promise<{ message: string }> {
  return post<{ message: string }>(`/bookings/${bookingId}/invia-documenti`, data);
}

export interface BookingUpdateSplitRequest {
  /** Omesso = flag invariato. */
  touristTaxIncludedInGross?: boolean;
  /** null = nessun override, torna alla commissione delle regole di contratto. */
  otaCommissionOverride?: number | null;
  /** Legacy: totale pulizie + cambio biancheria; ignorato se arriva uno dei due override separati. */
  cleaningOverride?: number | null;
  /** Solo pulizie impostate a mano; null = dalla regola. */
  pulizieOverride?: number | null;
  /** Solo cambio biancheria impostato a mano; null = dalla regola. */
  cambioBiancheriaOverride?: number | null;
  /** Provvigione PM impostata a mano; null = dalle regole. */
  pmFeeOverride?: number | null;
  /** Tassa di soggiorno impostata a mano (anche 0); null = dalla regola del comune. */
  touristTaxOverride?: number | null;
}

/** Modifica gli input dello split e lo fa ricalcolare al backend. 400 se ci sono documenti emessi. */
export async function updateBookingSplit(
  id: number,
  data: BookingUpdateSplitRequest,
): Promise<BookingDetail> {
  return patch<BookingDetail>(`/bookings/${id}/split`, data);
}

/**
 * Ricalcola lo split dalle regole di contratto correnti: body vuoto = flag tassa invariato
 * e nessun override OTA, quindi anche una commissione forzata o da file torna alla regola.
 */
export async function ricalcolaSplit(id: number): Promise<BookingDetail> {
  return patch<BookingDetail>(`/bookings/${id}/split`, {});
}

/** Voce extra dello split (tipo_voce 'extra'), es. "Parcheggio". */
export interface VoceExtraRequest {
  descrizione: string;
  /** Imponibile (netto IVA esclusa), > 0: il lordo lo calcola il backend con l'IVA del regime PM. */
  imponibile: number;
  /** @deprecated lordo IVA inclusa: usato dal backend solo se manca imponibile. */
  importo?: number;
  /** Omesso = true in creazione, invariato in modifica. */
  includeInFatturaPm?: boolean;
}

/** Aggiunge una voce extra in fondo allo split. 400 se ci sono documenti emessi. */
export async function aggiungiVoceExtra(bookingId: number, data: VoceExtraRequest): Promise<BookingDetail> {
  return post<BookingDetail>(`/bookings/${bookingId}/split/extra`, data);
}

/** Modifica una voce extra. 400 se la riga non è di tipo 'extra', 404 se non esiste. */
export async function aggiornaVoceExtra(
  bookingId: number,
  rigaId: number,
  data: VoceExtraRequest,
): Promise<BookingDetail> {
  return patch<BookingDetail>(`/bookings/${bookingId}/split/${rigaId}`, data);
}

/** Elimina (soft delete) una voce extra. */
export async function eliminaVoceExtra(bookingId: number, rigaId: number): Promise<BookingDetail> {
  return del<BookingDetail>(`/bookings/${bookingId}/split/${rigaId}`);
}

/** Calcola il codice fiscale via backend; ritorna solo la stringa CF. */
export async function calcolaCodiceFiscale(
  cognome: string,
  nome: string,
  dataNascita: string,
  sesso: string,
  comuneNascita: string,
): Promise<string> {
  const res = await post<{ codiceFiscale: string }>('/cf/calcola', {
    cognome, nome, dataNascita, sesso, comuneNascita,
  });
  return res.codiceFiscale;
}

/** Genera un CF fittizio per ospite straniero (progressivo per tenant/anno). */
export async function generaCfEstero(): Promise<string> {
  const res = await get<{ cf: string }>('/cf/estero');
  return res.cf;
}
