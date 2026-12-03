import { useState, useEffect, Fragment } from 'react';
import { useParams, useNavigate, Link } from 'react-router-dom';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Separator } from '@/components/ui/separator';
import { Switch } from '@/components/ui/switch';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { ArrowLeft, FileText, Receipt, ReceiptText, User, Home, Calendar, CreditCard, Loader2, AlertCircle, Pencil, Check, X, RotateCcw, RefreshCw, Plus, Trash2, ChevronDown, ChevronUp, Copy, FileDown, Mail, Phone, Send } from 'lucide-react';
import { getContractRules, type ContractRule } from '@/api/contractApi';
import { cn } from '@/lib/utils';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip';
import GuestEditDialog from '@/components/GuestEditDialog';
import { etichettaPaese, stranieroSenzaPaese, useNazioni } from '@/components/PaeseSelect';
import {
  getBookingById,
  updateBookingSplit,
  ricalcolaSplit,
  aggiungiVoceExtra,
  aggiornaVoceExtra,
  eliminaVoceExtra,
  copiaBooking,
  inviaDocumenti,
  type BookingSplitRiga,
  type BookingDetail as BookingDetailType,
  type BookingUpdateSplitRequest,
} from '@/api/bookingApi';
import { generateDocument, downloadDocumentPdf, type AvvisoEmissione, type DocumentGenerateResponse } from '@/api/documentApi';
import { ricalcolaF24 } from '@/api/f24Api';
import { ToastAction } from '@/components/ui/toast';
import type { Booking, OwnerProfile, Property } from '@/types';
import { toast } from '@/hooks/use-toast';
import { useLookup } from '@/contexts/LookupContext';
import InvoicePMDialog from '@/components/booking/InvoicePMDialog';
import ReceiptOwnerDialog from '@/components/booking/ReceiptOwnerDialog';
import { labelStatoPrenotazione } from '@/lib/statiLabels';
import { getSettings, type TenantSettingsDTO } from '@/api/settingsApi';
import { dataInvioEmail, oggettoEmailIniziale, testoEmailInviata } from '@/lib/emailDocumenti';

const paymentLabels: Record<string, string> = {
  pending: 'In attesa',
  received: 'Ricevuto',   // valore reale dell'enum payment_status
  paid: 'Pagato',
  failed: 'Fallito',
  refunded: 'Rimborsato',
};

const settlementLabels: Record<string, string> = {
  pending: 'In attesa',
  calculated: 'Calcolata',
  approved: 'Approvata',
  paid: 'Pagata',
};

// Stato della ricevuta owner: le descrizioni della lookup stato_documento sono orientate
// allo SDI ("Pronto per invio SDI", "Inviato a SDI") — corrette per la fattura PM, fuorvianti
// per la ricevuta, che è un documento interno e non viene trasmessa. Qui le etichette sono
// quindi locali; per gli stati non previsti si ricade sulla lookup.
const statoRicevutaLabels: Record<string, string> = {
  draft: 'Bozza',
  ready: 'Emesso',
};

// Colori badge per stato settlement: null/pending grigio, calculated blu, approved arancione, paid verde
const settlementBadgeColors: Record<string, string> = {
  pending: 'bg-muted text-muted-foreground',
  calculated: 'bg-blue-100 text-blue-700 dark:bg-blue-950/30 dark:text-blue-300',
  approved: 'bg-warning/10 text-warning',
  paid: 'bg-success/10 text-success',
};

function toDialogBooking(b: BookingDetailType): Booking {
  const s = b.splitEconomico;
  return {
    booking_id: String(b.id),
    tenant_id: String(b.fkTenantId),
    property_id: String(b.fkPropertyId),
    property_name: b.propertyName,
    owner_name: b.ownerName,
    owner_cognome_nome: b.ownerCognomeNome,
    guest_name: b.guestName,
    external_booking_id: b.externalBookingId,
    channel_name: b.channelName ?? '',
    guest_tax_code: b.guestTaxCode ?? '',
    checkin_date: b.checkinDate,
    checkout_date: b.checkoutDate,
    nights: b.nights,
    guests: b.guests,
    gross_amount: s.grossAmount,
    ota_commission_amount: s.otaCommissionAmount,
    cleaning_amount: s.cleaningAmount,
    pm_fee_amount: s.pmFeeAmount,
    owner_net_amount: s.ownerNetAmount,
    withholding_amount: s.withholdingAmount,
    aliquota_ritenuta: s.aliquotaRitenuta,
    tourist_tax_amount: s.touristTaxAmount,
    tourist_tax_included_in_gross: s.touristTaxIncludedInGross,
    tourist_tax_collection: (b.touristTaxCollection as Booking['tourist_tax_collection']) ?? 'altro',
    booking_status: b.statoPrenotazione as Booking['booking_status'],
    payment_status: b.paymentStatus as Booking['payment_status'],
    document_status: b.documentStatus as Booking['document_status'],
    settlement_status: b.settlementStatus as Booking['settlement_status'],
    regime_fiscale_codice: b.regimeFiscaleCodice ?? '',
    created_at: b.createdAt,
    documenti: b.documenti,
  };
}

/** Etichetta del tipo di regola: quella del backend (tipoLabel), altrimenti una di ripiego. */
const labelTipoVoce = (r: ContractRule) => {
  const labels: Record<string, string> = {
    commissione_ota: 'Commissione OTA',
    pulizie: 'Pulizie',
    cambio_biancheria: 'Cambio biancheria',
    commissione_pm: 'Commissione PM',
    provvigione_proprietario: 'Provvigione proprietario',
    extra: 'Extra',
  };
  return r.tipoLabel || labels[r.tipo] || r.tipo;
};

/** Valore della regola in forma leggibile, es. "18% sul lordo", "€50,00 fisso". */
const formatRegola = (r: ContractRule) => {
  const euro = (v: number) => `€${v.toLocaleString('it-IT', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
  const pct = (v: number) => `${v.toLocaleString('it-IT', { maximumFractionDigits: 2 })}%`;
  if (r.isRemainder || r.calcMode === 'rimanenza') return 'rimanenza';
  switch (r.calcMode) {
    case 'percentuale':
    case 'percentuale_lordo': return `${pct(r.valore)} sul lordo`;
    case 'percentuale_netto': return `${pct(r.valore)} sul netto`;
    case 'fisso': return `${euro(r.valore)} fisso`;
    case 'fisso_per_notte': return `${euro(r.valore)} /notte`;
    case 'fisso_per_persona': return `${euro(r.valore)} /persona`;
    default: return r.calcModeLabel ? `${r.valore} (${r.calcModeLabel})` : String(r.valore);
  }
};

/** Voci dello split con importo impostabile a mano, e campo di override corrispondente. */
type VoceModificabile = 'ota' | 'pulizie' | 'cambio_biancheria' | 'pm' | 'tassa';
const CAMPO_OVERRIDE = {
  ota: 'otaCommissionOverride',
  pulizie: 'pulizieOverride',
  cambio_biancheria: 'cambioBiancheriaOverride',
  pm: 'pmFeeOverride',
  tassa: 'touristTaxOverride',
} as const satisfies Record<VoceModificabile, keyof BookingUpdateSplitRequest>;

/**
 * Editor inline di un importo dello split: si digita in percentuale (sulla base di calcolo)
 * o in euro, i due valori restano sincronizzati e l'altra unità è sempre visibile come
 * riferimento. Al server si manda sempre e solo l'importo (onApplica).
 */
const EditorImporto = ({
  importoIniziale, base, disabled, onApplica, onAnnulla, showMinus = true,
}: {
  importoIniziale: number;
  /** Base su cui leggere la % (lordo, al netto della tassa se inclusa). */
  base: number;
  disabled: boolean;
  onApplica: (importo: number) => void;
  onAnnulla: () => void;
  /** "-" davanti all'importo: false sulle righe mostrate in positivo (tassa "(extra)" in fondo). */
  showMinus?: boolean;
}) => {
  const pctDaImporto = (importo: number) =>
    base > 0 ? ((importo / base) * 100).toFixed(2) : '0.00';
  const importoDaPct = (pct: number) => ((pct / 100) * base).toFixed(2);

  // Default in euro: l'importo è il dato che si corregge di solito; la % resta col toggle
  const [mode, setMode] = useState<'pct' | 'eur'>('eur');
  const [valore, setValore] = useState(String(importoIniziale));
  const [pct, setPct] = useState(pctDaImporto(importoIniziale));

  return (
    <div className="flex items-center gap-1">
      {showMinus && <span className="text-sm text-destructive">-</span>}
      {/* Toggle % / € — cambiando modalità il valore dell'altra unità viene
          ricalcolato, così non si perde quanto già digitato. */}
      <button
        onClick={() => { setMode('pct'); setPct(pctDaImporto(parseFloat(valore || '0'))); }}
        title="Modifica in percentuale"
        className={`text-xs px-1 rounded border ${
          mode === 'pct' ? 'bg-primary text-primary-foreground border-primary' : 'text-muted-foreground'
        }`}
      >
        %
      </button>
      <button
        onClick={() => { setMode('eur'); setValore(importoDaPct(parseFloat(pct || '0'))); }}
        title="Modifica in euro"
        className={`text-xs px-1 rounded border ${
          mode === 'eur' ? 'bg-primary text-primary-foreground border-primary' : 'text-muted-foreground'
        }`}
      >
        €
      </button>

      {mode === 'pct' ? (
        <Input
          type="number"
          value={pct}
          onChange={e => { setPct(e.target.value); setValore(importoDaPct(parseFloat(e.target.value || '0'))); }}
          className="w-20 h-6 text-xs"
          min="0"
          max="100"
          step="0.01"
          autoFocus
          placeholder="0.00"
        />
      ) : (
        <Input
          type="number"
          value={valore}
          onChange={e => { setValore(e.target.value); setPct(pctDaImporto(parseFloat(e.target.value || '0'))); }}
          className="w-24 h-6 text-xs"
          min="0"
          step="0.01"
          autoFocus
          placeholder="0.00"
        />
      )}

      {/* L'altra unità sempre visibile come riferimento */}
      <span className="text-xs text-muted-foreground whitespace-nowrap">
        {mode === 'pct' ? `= €${(parseFloat(valore || '0') || 0).toFixed(2)}` : `= ${pct || '0.00'}%`}
      </span>

      <button
        onClick={() => onApplica(parseFloat(valore))}
        disabled={disabled || valore.trim() === '' || Number.isNaN(parseFloat(valore))}
        title="Applica"
        className="disabled:opacity-40"
      >
        <Check className="h-3 w-3 text-green-600" />
      </button>
      <button onClick={onAnnulla} title="Annulla">
        <X className="h-3 w-3 text-destructive" />
      </button>
    </div>
  );
};

/**
 * Imponibile (netto) di una riga split. Le righe create prima della migration 020 non lo
 * hanno: si ricava scorporando l'IVA dal lordo, importo / (1 + aliquota/100).
 */
const nettoRiga = (r: BookingSplitRiga): number =>
  r.imponibile ?? (r.aliquotaIva > 0
    ? Math.round((r.importo / (1 + r.aliquotaIva / 100)) * 100) / 100
    : r.importo);

/**
 * Colonne delle voci con IVA: etichetta | Netto | IVA | Totale. Larghezze fisse (non auto):
 * ogni riga è una griglia a sé, con colonne auto non sarebbero incolonnate fra le righe.
 *
 * Affiancata, l'etichetta ha almeno 180px: serve una card di ~512px. Dove la card è più
 * stretta (misurata: 390px mobile; 768px → 464px, con la sidebar che compare da md) le
 * parole lunghe finivano sopra la colonna Netto e il Totale usciva dalla card. Lì la riga si
 * impila: etichetta a tutta riga (ETICHETTA_IVA), importi sotto dalla colonna 2 (INIZIO_IMPORTI).
 *   < sm: impilata   sm: affiancata (card ≥ 592px)   md: impilata   ≥ lg: affiancata (card ≥ 720px)
 * Niente overflow-x: nello stesso contenitore ci sono le righe non a griglia (lordo, netto,
 * ritenuta), che non scorrerebbero insieme alle voci.
 */
const GRIGLIA_IVA = 'grid gap-x-3 grid-cols-[minmax(0,1fr)_4.5rem_4rem_5.5rem]'
  + ' sm:grid-cols-[minmax(180px,2fr)_4.5rem_4rem_5.5rem]'
  + ' md:grid-cols-[minmax(0,1fr)_4.5rem_4rem_5.5rem]'
  + ' lg:grid-cols-[minmax(180px,2fr)_4.5rem_4rem_5.5rem]';
/** Cella etichetta: riga intera quando la griglia è impilata, prima colonna quando è affiancata. */
const ETICHETTA_IVA = 'col-span-4 sm:col-span-1 md:col-span-4 lg:col-span-1';
/** Primo importo (Netto) quando la riga è impilata: colonna 2, sotto la sua intestazione. */
const INIZIO_IMPORTI = 'col-start-2 sm:col-start-auto md:col-start-2 lg:col-start-auto';

/** Riga visualizzata nello split economico (voci di costo, totali, note). */
interface RigaSplitView {
  key?: number;
  label: string;
  value: number;
  bold?: boolean;
  note?: boolean;
  highlight?: boolean;
  /** Voce modificabile a mano con l'editor %/€ (override via PATCH /split). */
  editable?: VoceModificabile;
  /** Regola di contratto applicata, sotto la voce. */
  descrizione?: string;
  /** Percentuale sulla base di calcolo, solo per le righe da booking_split_economico. */
  pct?: string;
  /** source della riga split: 'manuale' e 'import' hanno un'indicazione sotto la voce. */
  source?: string;
  /** Voce extra inserita dal PM: modificabile ed eliminabile (matita + cestino). */
  extra?: BookingSplitRiga;
  /** Voce con IVA: imponibile e IVA mostrati sotto il lordo. */
  iva?: { imponibile: number; iva: number };
  /** Netto da precompilare nell'editor (gli override manuali sono netti). */
  nettoEditor?: number;
  /**
   * Valore letto dal file di import (riga source='import'): valore originale, natura (dai numeri
   * della riga, non dal flag attuale del canale) e % sul lordo ospite. 'non_registrato' se il
   * valore grezzo non è stato salvato (import precedenti alla migration 021).
   */
  valoreFile?: { valore: number; natura?: string; pctLordo: string; pctImponibile: string } | 'non_registrato';
  /** Riepilogo "Totale servizi PM" (imponibile / IVA / totale) al posto dell'importo. */
  riepilogoIva?: { imponibile: number; iva: number; lordo: number };
  /** Ultima voce di costo: dopo di lei si mostrano "Aggiungi voce" e il form. */
  ultimaVoceCosto?: boolean;
}

const BookingDetail = () => {
  const { id } = useParams();
  const navigate = useNavigate();
  const { lookups, getLabelByCodice } = useLookup();
  const [invoiceOpen, setInvoiceOpen] = useState(false);
  const [receiptOpen, setReceiptOpen] = useState(false);
  const [copiando, setCopiando] = useState(false);
  const [guestEditOpen, setGuestEditOpen] = useState(false);
  const [booking, setBooking] = useState<BookingDetailType | null>(null);
  // Lookup nazioni per mostrare il nome del paese dell'ospite (e di nascita) dal codice ISO
  const nazioni = useNazioni();
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [generatedReceipt, setGeneratedReceipt] = useState<DocumentGenerateResponse | null>(null);
  const [generatedInvoice, setGeneratedInvoice] = useState<DocumentGenerateResponse | null>(null);
  // Soglia e importo del bollo per l'anteprima della ricevuta (default nel dialog se non caricati)
  const [tenantSettings, setTenantSettings] = useState<TenantSettingsDTO | null>(null);
  const [savingReceipt, setSavingReceipt] = useState(false);
  const [savingInvoice, setSavingInvoice] = useState(false);
  const [isUpdatingSplit, setIsUpdatingSplit] = useState(false);
  // Voce dello split aperta nell'editor %/€ (una alla volta): OTA, pulizie o PM.
  const [editingVoce, setEditingVoce] = useState<VoceModificabile | null>(null);
  // Card "Regole Contratto": caricata alla prima apertura (regoleCaricate evita di
  // ricaricare a ogni click anche quando l'immobile non ha regole).
  const [showRegole, setShowRegole] = useState(false);
  const [regole, setRegole] = useState<ContractRule[]>([]);
  const [loadingRegole, setLoadingRegole] = useState(false);
  const [regoleCaricate, setRegoleCaricate] = useState(false);
  // Voci extra dello split: form inline di aggiunta / modifica (una alla volta)
  const [showAggiungiVoce, setShowAggiungiVoce] = useState(false);
  const [editingRigaId, setEditingRigaId] = useState<number | null>(null);
  // Il PM inserisce l'imponibile (netto): il lordo lo calcola il backend
  const [voceForm, setVoceForm] = useState({ descrizione: '', imponibile: '', includeInFatturaPm: true });
  // Box "Invia Documenti": email con fattura PM + ricevuta owner allegate
  const [showInvioEmail, setShowInvioEmail] = useState(false);
  const [emailDest, setEmailDest] = useState('');
  const [emailOggetto, setEmailOggetto] = useState('');
  // Oggetto toccato dall'utente: alla riapertura del box non si sovrascrive col predefinito
  const [emailOggettoModificato, setEmailOggettoModificato] = useState(false);
  const [emailTesto, setEmailTesto] = useState('');
  // Allegati selezionati: entrambi di default, si possono togliere e ripristinare
  const [allegaFattura, setAllegaFattura] = useState(true);
  const [allegaRicevuta, setAllegaRicevuta] = useState(true);
  const [inviando, setInviando] = useState(false);

  // Booking stornato con NDC totale: la copia riparte dai dati originali con split ricalcolato
  const handleCopia = async () => {
    if (!booking) return;
    setCopiando(true);
    try {
      const nuovoBooking = await copiaBooking(booking.id);
      navigate(`/bookings/${nuovoBooking.id}`);
      toast({ title: 'Prenotazione copiata', description: nuovoBooking.externalBookingId });
    } catch (e) {
      toast({
        title: 'Copia non riuscita',
        description: e instanceof Error ? e.message : String(e),
        variant: 'destructive',
      });
    } finally {
      setCopiando(false);
    }
  };

  const reloadBooking = async () => {
    if (!id) return;
    const refreshed = await getBookingById(Number(id));
    setBooking(refreshed);
  };

  // Gli importi non si mandano mai al server: si manda l'input (flag tassa / override
  // commissione) e si riceve indietro la prenotazione con lo split ricalcolato.
  const handleUpdateSplit = async (patch: BookingUpdateSplitRequest) => {
    if (!id) return;
    setIsUpdatingSplit(true);
    try {
      const updated = await updateBookingSplit(Number(id), patch);
      setBooking(updated);
      toast({ title: 'Split ricalcolato' });
    } catch (err) {
      toast({
        title: 'Errore',
        description: err instanceof Error ? err.message : 'Errore imprevisto',
        variant: 'destructive',
      });
    } finally {
      setIsUpdatingSplit(false);
      setEditingVoce(null);
    }
  };

  // Ricalcolo completo dalle regole di contratto correnti (body vuoto): riporta alla regola
  // anche una commissione OTA forzata dal PM o arrivata dal file.
  // Regole contratto dell'immobile: stesso endpoint della pagina Contratti
  // (GET /properties/{id}/contracts), caricate solo alla prima apertura della card.
  const handleToggleRegole = async () => {
    if (!showRegole && !regoleCaricate && booking) {
      setLoadingRegole(true);
      try {
        setRegole(await getContractRules(booking.fkPropertyId));
        setRegoleCaricate(true);
      } catch {
        // la card mostra il messaggio "nessuna regola"
      } finally {
        setLoadingRegole(false);
      }
    }
    setShowRegole(!showRegole);
  };

  const handleRicalcola = async () => {
    if (!id) return;
    setIsUpdatingSplit(true);
    try {
      const updated = await ricalcolaSplit(Number(id));
      setBooking(updated);
      toast({
        title: 'Split ricalcolato',
        description: 'Importi aggiornati dalle regole contratto correnti',
      });
    } catch (err) {
      toast({
        title: 'Errore',
        description: err instanceof Error ? err.message : 'Errore imprevisto',
        variant: 'destructive',
      });
    } finally {
      setIsUpdatingSplit(false);
      setEditingVoce(null);
    }
  };

  const chiudiFormVoce = () => {
    setShowAggiungiVoce(false);
    setEditingRigaId(null);
  };

  const handleSalvaVoce = async () => {
    if (!id) return;
    setIsUpdatingSplit(true);
    try {
      const data = {
        descrizione: voceForm.descrizione.trim(),
        imponibile: parseFloat(voceForm.imponibile),
        includeInFatturaPm: voceForm.includeInFatturaPm,
      };
      const updated = editingRigaId
        ? await aggiornaVoceExtra(Number(id), editingRigaId, data)
        : await aggiungiVoceExtra(Number(id), data);
      setBooking(updated);
      toast({ title: editingRigaId ? 'Voce aggiornata' : 'Voce aggiunta' });
      chiudiFormVoce();
    } catch (err) {
      toast({
        title: 'Errore',
        description: err instanceof Error ? err.message : 'Errore imprevisto',
        variant: 'destructive',
      });
    } finally {
      setIsUpdatingSplit(false);
    }
  };

  const handleEliminaVoce = async (rigaId: number) => {
    if (!id || !confirm('Eliminare questa voce?')) return;
    setIsUpdatingSplit(true);
    try {
      const updated = await eliminaVoceExtra(Number(id), rigaId);
      setBooking(updated);
      toast({ title: 'Voce eliminata' });
      if (editingRigaId === rigaId) chiudiFormVoce();
    } catch (err) {
      toast({
        title: 'Errore',
        description: err instanceof Error ? err.message : 'Errore imprevisto',
        variant: 'destructive',
      });
    } finally {
      setIsUpdatingSplit(false);
    }
  };

  const handleEmetti = async (
    tipoDocumento: 'ricevuta_owner' | 'fattura_pm',
    setSaving: (v: boolean) => void,
    setGenerated: (d: DocumentGenerateResponse) => void,
    dataEmissione: string,
    avvisi: AvvisoEmissione[],
  ) => {
    if (!id) return;
    setSaving(true);
    let doc: DocumentGenerateResponse;
    try {
      doc = await generateDocument({ bookingId: Number(id), tipoDocumento, dataEmissione });
    } catch (err) {
      // Errore di emissione (es. 422 della data): lo mostra il dialog sotto il campo data
      setSaving(false);
      throw err;
    }
    try {
      setGenerated(doc);
      toast({ title: 'Documento emesso', description: `Numero ${doc.documentNumber}` });
      // Avviso non bloccante (ricevuta in un periodo con F24 già pagato)
      if (doc.avviso) {
        toast({ title: 'Attenzione', description: doc.avviso, duration: 8000 });
      }

      // Esito dell'auto-invio SDI (tenant_settings.sdi_auto_send): si aggiunge al toast di
      // emissione, non lo sostituisce. I campi arrivano solo per la fattura PM con auto-invio
      // attivo; un auto-invio fallito NON invalida l'emissione, resta l'invio manuale.
      if (doc.sdiAutoGenerato) {
        toast({
          title: '📤 File SDI generato automaticamente',
          description: `Progressivo: ${doc.sdiProgressivo ?? '—'}`,
        });
      } else if (doc.sdiDatiIncompleti) {
        toast({
          title: '⚠️ SDI non generato automaticamente',
          description: 'Dati ospite incompleti. Completare l\'anagrafica e inviare manualmente.',
        });
      } else if (doc.sdiAutoSendError) {
        toast({
          title: '⚠️ SDI auto-invio fallito',
          description: `${doc.sdiAutoSendError}. Riprovare manualmente.`,
        });
      }
      // F24 del periodo non pagato: il totale non si aggiorna da solo, si propone il ricalcolo
      for (const a of avvisi.filter(x => x.codice === 'F24_NON_PAGATO' && x.f24Id != null)) {
        const f24Id = a.f24Id!;
        toast({
          title: 'F24 da ricalcolare',
          description: a.messaggio,
          duration: 15000,
          action: (
            <ToastAction altText="Ricalcola F24" onClick={() => {
              ricalcolaF24(f24Id)
                .then(r => toast({
                  title: 'F24 ricalcolato',
                  description: `${r.numeroRitenute} ritenute, totale € ${r.totaleRitenute.toLocaleString('it-IT', { minimumFractionDigits: 2 })}`,
                }))
                .catch(e => toast({ title: 'Ricalcolo F24 non riuscito', description: (e as Error).message, variant: 'destructive' }));
            }}>
              Ricalcola F24
            </ToastAction>
          ),
        });
      }
      // ricarica il booking per aggiornare i badge di stato
      const refreshed = await getBookingById(Number(id));
      setBooking(refreshed);
    } catch (err) {
      // Documento già emesso: qui può fallire solo il ricaricamento della prenotazione
      toast({
        title: 'Documento emesso, aggiornamento pagina non riuscito',
        description: err instanceof Error ? err.message : 'Errore imprevisto',
      });
    } finally {
      setSaving(false);
    }
  };

  useEffect(() => {
    getSettings().then(setTenantSettings).catch(() => { /* default del dialog */ });
  }, []);

  useEffect(() => {
    if (!id) return;
    // Navigando da una prenotazione all'altra il componente resta montato: le regole
    // caricate appartengono all'immobile precedente, si ripartisce da card chiusa e vuota.
    setShowRegole(false);
    setRegole([]);
    setRegoleCaricate(false);
    setIsLoading(true);
    getBookingById(Number(id))
      .then(setBooking)
      .catch(err => setError(err.message))
      .finally(() => setIsLoading(false));
  }, [id]);

  if (isLoading) {
    return (
      <div className="flex items-center justify-center py-20 gap-2 text-muted-foreground">
        <Loader2 className="h-5 w-5 animate-spin" />
        <span>Caricamento prenotazione…</span>
      </div>
    );
  }

  if (error) {
    return (
      <div className="flex items-center justify-center py-20 gap-2 text-destructive">
        <AlertCircle className="h-5 w-5" />
        <span>{error}</span>
      </div>
    );
  }

  if (!booking) {
    return (
      <div className="flex flex-col items-center justify-center py-20">
        <p className="text-muted-foreground">Prenotazione non trovata</p>
        <Button variant="link" onClick={() => navigate(-1)}>Torna indietro</Button>
      </div>
    );
  }

  const { splitEconomico: split } = booking;
  const aliquotaRitenuta =
    booking.splitEconomico?.aliquotaRitenuta != null
      ? Math.round(booking.splitEconomico.aliquotaRitenuta)
      : booking.splitEconomico?.ownerNetAmount &&
        booking.splitEconomico?.withholdingAmount
        ? Math.round(
            (booking.splitEconomico.withholdingAmount /
              booking.splitEconomico.ownerNetAmount)
            * 100
          )
        : 21;
  // Blocco delle modifiche allo split: stessa condizione del backend (documenti fiscali
  // presenti), perché gli importi sono già stampati su fattura/ricevuta.
  const hasDocuments = (booking.documenti?.length ?? 0) > 0;

  // Base su cui il contratto applica le percentuali: col flag attivo la tassa è già stata
  // scorporata dal lordo, quindi la % della commissione va letta su quella base o non
  // corrisponderebbe a quella del contratto.
  const baseCalcolo = split.grossAmount
    - (split.touristTaxIncludedInGross ? (split.touristTaxAmount ?? 0) : 0);
  // Due decimali come nell'editor (EditorImporto): con precisioni diverse il badge e il
  // valore precompilato nel campo sembravano due percentuali differenti.
  const pctOf = (v: number) => (baseCalcolo > 0 ? ((v / baseCalcolo) * 100).toFixed(2) : '0.00');

  // Override attivo, per mostrare il ripristino. OTA: lo segnala la descrizione ("importo
  // forzato" se diverge dalla regola, "importo impostato" senza regola OTA). Pulizie, cambio
  // biancheria e PM: la riga split è 'manuale'.
  const rigaDi = (tipo: string) => booking.righeSplit?.find(r => r.tipoVoce === tipo);
  // IVA delle voci PM, come il backend: 0 in RF19 (forfettario), 22 altrimenti
  const ivaPmPct = split.regimeFiscalePm === 'RF19' ? 0 : 22;
  // Override = NETTO (imponibile): il backend ci aggiunge l'IVA. Ripassare il lordo
  // gonfierebbe la voce di un'altra IVA a ogni PATCH.
  const importoManuale = (tipo: string) => {
    const r = rigaDi(tipo);
    return r?.source === 'manuale' ? nettoRiga(r) : null;
  };
  // Pulizie e cambio biancheria arrivati dal file ('import') si ripassano come quelli manuali:
  // altrimenti la prima PATCH li rimpiazzerebbe con la regola.
  const importoImpostato = (tipo: string) => {
    const r = rigaDi(tipo);
    return r && (r.source === 'manuale' || r.source === 'import') ? nettoRiga(r) : null;
  };
  const rigaOta = rigaDi('commissione_ota');
  const otaNetta = rigaOta
    ? nettoRiga(rigaOta)
    : Math.round(((split.otaCommissionAmount ?? 0) / (1 + ivaPmPct / 100)) * 100) / 100;
  // Tassa di soggiorno: vale anche l'importo arrivato dal file ('import'), altrimenti la prima
  // PATCH lo rimpiazzerebbe con la regola del comune.
  const rigaTassa = rigaDi('tassa_soggiorno');
  const tassaImpostata = rigaTassa && (rigaTassa.source === 'manuale' || rigaTassa.source === 'import')
    ? rigaTassa.importo : null;
  const haOverride: Record<VoceModificabile, boolean> = {
    ota: /importo (forzato|impostato)/.test(split.otaDescrizione ?? ''),
    pulizie: importoImpostato('pulizie') != null,
    cambio_biancheria: importoImpostato('cambio_biancheria') != null,
    pm: importoManuale('commissione_pm') != null,
    tassa: tassaImpostata != null,
  };

  // Per il backend un override assente (null) vuol dire "torna alla regola". A ogni PATCH
  // si ripassano quindi gli importi manuali attuali: l'OTA sempre (come già al cambio del
  // flag tassa), pulizie, cambio biancheria e PM solo se impostati a mano — altrimenti una
  // percentuale verrebbe congelata e non seguirebbe più la base. Ricalcola invece manda {}
  // (tutto dalle regole). Pulizie e cambio biancheria sono separati: cleaningOverride
  // (legacy, totale delle due) non si manda più.
  const overrideCorrenti = (): BookingUpdateSplitRequest => ({
    otaCommissionOverride: otaNetta,
    pulizieOverride: importoImpostato('pulizie'),
    cambioBiancheriaOverride: importoImpostato('cambio_biancheria'),
    pmFeeOverride: importoManuale('commissione_pm'),
    touristTaxOverride: tassaImpostata,
  });
  const impostaVoce = (voce: VoceModificabile, importo: number | null) =>
    handleUpdateSplit({ ...overrideCorrenti(), [CAMPO_OVERRIDE[voce]]: importo });

  // Voci di costo: dalle righe di booking_split_economico se presenti, altrimenti dai campi
  // flat dello split (prenotazioni pre-migrazione 018). La tassa di soggiorno ha una riga
  // split ma resta mostrata a parte, in fondo, come prima.
  // La riga OTA mantiene editable: 'ota', quindi usa lo stesso editor e le stesse icone.
  // Ordine = ordinamento delle righe (OTA 10, pulizie 20, cambio 25, extra da 50, PM 1000):
  // la provvigione PM è l'ultima voce, dopo le extra e subito prima di "Aggiungi voce".
  const pctLordoOspite = (v: number) =>
    split.grossAmount > 0 ? ((v / split.grossAmount) * 100).toFixed(2) : '0.00';
  /**
   * Valore della riga da file. Commissione OTA: importo_originale_file (solo da migration 021).
   * Pulizie / cambio biancheria: il backend non salva il grezzo, ma il file per queste voci è
   * sempre trattato come lordo, quindi coincide con l'importo della riga.
   * Natura dai numeri della riga (il flag del canale può essere cambiato dopo l'import):
   * file = imponibile → netto, file = importo → lordo. Nessuna indicazione se coincidono
   * entrambi (IVA 0, es. RF19) o nessuno dei due.
   */
  const infoFile = (r: BookingSplitRiga): RigaSplitView['valoreFile'] => {
    const valore = r.importoOriginaleFile
      ?? (r.tipoVoce === 'pulizie' || r.tipoVoce === 'cambio_biancheria' ? r.importo : null);
    if (valore == null) return 'non_registrato';
    const uguale = (a: number, b: number) => Math.abs(a - b) < 0.005;
    const comeNetto = uguale(valore, nettoRiga(r));
    const comeLordo = uguale(valore, r.importo);
    const natura = comeNetto && !comeLordo ? `netto (+IVA ${r.aliquotaIva}%)`
      : comeLordo && !comeNetto ? 'lordo (IVA inclusa)'
      : undefined;
    // pctImponibile = la "(xx%)" delle altre righe: imponibile sulla base di calcolo
    return { valore, natura, pctLordo: pctLordoOspite(valore), pctImponibile: pctOf(nettoRiga(r)) };
  };
  // Senza regola OTA il backend scrive "Commissione OTA (importo impostato)": a video non si
  // mostra (la riga "Dal file" o "importo modificato" dicono già da dove viene l'importo).
  // "importo forzato" (regola presente, valore divergente) e la regola applicata restano.
  // haOverride.ota continua a leggere split.otaDescrizione: il ripristino non cambia.
  const descrizioneOta = /importo impostato/.test(split.otaDescrizione ?? '') ? undefined : split.otaDescrizione;

  const vistaCalcolata = (r: BookingSplitRiga): RigaSplitView => ({
    key: r.id,
    label: r.descrizione,
    value: -r.importo,
    // % sul netto: è quella della regola (es. OTA 18%), il lordo comprende l'IVA
    pct: pctOf(nettoRiga(r)),
    source: r.source,
    nettoEditor: nettoRiga(r),
    ...(r.aliquotaIva > 0 ? { iva: { imponibile: nettoRiga(r), iva: r.importo - nettoRiga(r) } } : {}),
    // Riga da file: sempre il valore letto, con natura e % sul lordo ospite
    ...(r.source === 'import' ? { valoreFile: infoFile(r) } : {}),
    ...(r.tipoVoce === 'commissione_ota'
      ? { editable: 'ota' as const, descrizione: descrizioneOta }
      : r.tipoVoce === 'pulizie'
        ? { editable: 'pulizie' as const }
        : r.tipoVoce === 'cambio_biancheria'
          ? { editable: 'cambio_biancheria' as const }
        : r.tipoVoce === 'commissione_pm'
          ? { editable: 'pm' as const, descrizione: split.pmFeeDescrizione }
        : r.tipoVoce === 'bollo'
          // Bollo addebitato al proprietario: voce fuori campo, non modificabile, niente %
          ? { label: 'Marca da bollo (art. 15)', descrizione: 'Fuori campo IVA art. 15 — addebitata in fattura PM',
              pct: undefined, source: undefined }
          : {}),
  });
  const vistaExtra = (r: BookingSplitRiga): RigaSplitView => ({
    key: r.id,
    label: r.descrizione,
    value: -r.importo,
    pct: pctOf(nettoRiga(r)),
    ...(r.aliquotaIva > 0 ? { iva: { imponibile: nettoRiga(r), iva: r.importo - nettoRiga(r) } } : {}),
    // niente source: su una voce aggiunta dal PM "importo modificato" sarebbe fuorviante
    descrizione: r.includeInFatturaPm ? undefined : 'fuori fattura PM',
    extra: r,
  });
  const righeVoci = (booking.righeSplit ?? [])
    .filter(r => r.tipoVoce !== 'tassa_soggiorno')
    .sort((a, b) => a.ordinamento - b.ordinamento || a.id - b.id);
  // Il fallback sui campi flat vale solo se mancano le voci calcolate: su un booking
  // pre-migrazione una voce extra da sola non deve nascondere OTA/pulizie/PM.
  const haVociCalcolate = righeVoci.some(r => r.tipoVoce !== 'extra');
  const vociFlat: RigaSplitView[] = [
    // descrizione = regola di contratto applicata, assente sugli split storici
    // Senza righe (pre-migrazione 018) gli importi flat sono lordi: l'editor parte dal netto
    { label: 'Commissione OTA', value: -split.otaCommissionAmount, editable: 'ota', descrizione: split.otaDescrizione,
      nettoEditor: split.otaCommissionAmount / (1 + ivaPmPct / 100) },
    { label: 'Pulizie', value: -split.cleaningAmount, editable: 'pulizie',
      nettoEditor: split.cleaningAmount / (1 + ivaPmPct / 100) },
    { label: 'Provvigione PM', value: -split.pmFeeAmount, editable: 'pm', descrizione: split.pmFeeDescrizione,
      nettoEditor: split.pmFeeAmount / (1 + ivaPmPct / 100) },
  ];
  const vociCosto: RigaSplitView[] = (haVociCalcolate
    ? righeVoci.map(r => (r.tipoVoce === 'extra' ? vistaExtra(r) : vistaCalcolata(r)))
    : [...vociFlat, ...righeVoci.map(vistaExtra)]
  ).map((v, i, all) => (i === all.length - 1 ? { ...v, ultimaVoceCosto: true } : v));

  // Tassa di soggiorno modificabile: % sul lordo ospite (non sulla base di calcolo, che ne è
  // già al netto) e origine dell'importo dalla riga split.
  // Con il flag attivo lo scorporo si mostra sempre, anche a 0 (comune senza tassa)
  const tassaScorporata = !!split.touristTaxIncludedInGross;
  const pctLordo = (v: number) =>
    split.grossAmount > 0 ? ((v / split.grossAmount) * 100).toFixed(2) : '0.00';
  const editorTassa = {
    editable: 'tassa' as const,
    pct: pctLordo(split.touristTaxAmount ?? 0),
    source: rigaTassa?.source,
  };

  // Totali della fattura PM dalle righe in fattura (extra comprese); senza righe (pre-018)
  // dai totali dello split.
  const righeInFattura = (booking.righeSplit ?? []).filter(r => r.includeInFatturaPm);
  const riepilogoIva = righeInFattura.length > 0
    ? (() => {
        // Voci fuori campo art. 15 (bollo): nel totale, ma fuori da imponibile e IVA
        const soggette = righeInFattura.filter(r => !r.fuoriCampo);
        const imponibile = soggette.reduce((s, r) => s + nettoRiga(r), 0);
        const lordoSoggetto = soggette.reduce((s, r) => s + r.importo, 0);
        const lordo = righeInFattura.reduce((s, r) => s + r.importo, 0);
        return { imponibile, iva: lordoSoggetto - imponibile, lordo };
      })()
    : {
        imponibile: split.imponibileFatturaPm ?? 0,
        iva: split.ivaScorporataPm ?? 0,
        lordo: split.fatturaPmTotale ?? 0,
      };

  const splitRows: RigaSplitView[] = [
    { label: 'Lordo ospite', value: split.grossAmount },
    // Tassa già compresa nel lordo: si rende esplicito lo scorporo e la base effettiva su cui
    // il backend calcola provvigioni, netto proprietario e ritenuta (la tassa è incassata per
    // conto del Comune, non è reddito del proprietario).
    // Editor della tassa su questa riga quando c'è, altrimenti su quella "(extra)" in fondo:
    // mai su entrambe, un solo editingVoce === 'tassa' le aprirebbe insieme.
    ...(tassaScorporata
      ? [
          { label: 'Tassa soggiorno (scorporata dal lordo)', value: -(split.touristTaxAmount ?? 0), ...editorTassa,
            ...((split.touristTaxAmount ?? 0) > 0 ? {} : { descrizione: '(non applicabile per questo comune)' }) },
          { label: 'Base di calcolo', value: split.grossAmount - (split.touristTaxAmount ?? 0), bold: true },
        ]
      : []),
    ...vociCosto,
    // Totale servizi PM (voci in fattura PM): imponibile, IVA, totale lordo. Sostituisce la
    // vecchia nota "di cui IVA 22% (scorporata)": con il modello netto + IVA è ridondante.
    ...(riepilogoIva.lordo > 0
      ? [{ label: 'Totale servizi PM', value: riepilogoIva.lordo, riepilogoIva }]
      : []),
    { label: 'Netto proprietario', value: split.ownerNetAmount, bold: true },
    { label: `Ritenuta ${aliquotaRitenuta}%`, value: -split.withholdingAmount },
    { label: 'Liquidazione proprietario', value: split.liquidazioneOwner, bold: true },
    // Tassa extra (non inclusa nel lordo): riga informativa in fondo, sempre presente perché è
    // l'unico punto in cui modificarla. Con il flag attivo la sostituisce lo scorporo in alto.
    ...(tassaScorporata
      ? []
      : [{ label: 'Tassa di Soggiorno (extra)', value: split.touristTaxAmount ?? 0, highlight: true, ...editorTassa }]),
  ];

  const fmt = (v: number) => `€${Math.abs(v).toLocaleString('it-IT', { minimumFractionDigits: 2 })}`;

  // Prima voce con IVA: prima di lei l'intestazione delle colonne Netto / IVA / Totale
  const primaRigaIva = splitRows.findIndex(r => !!r.iva);

  /**
   * Colonna 1 di una riga: etichetta, regola applicata, % sulla base di calcolo (sotto la
   * label, così non occupa le colonne degli importi) e origine dell'importo.
   */
  const etichettaVoce = (row: RigaSplitView) => {
    const fileInfo = row.valoreFile != null && row.valoreFile !== 'non_registrato' ? row.valoreFile : null;
    return (
    // ETICHETTA_IVA conta solo nelle righe a griglia; nelle righe flex col-span non ha effetto
    <div className={`flex flex-col min-w-0 ${ETICHETTA_IVA}`}>
      <span className={`text-sm ${row.bold ? '' : 'text-muted-foreground'} ${'note' in row && row.note ? 'italic pl-3' : ''}`}>{row.label}</span>
      {row.descrizione && (
        <span className="text-xs text-muted-foreground/70">{row.descrizione}</span>
      )}
      {fileInfo ? (
        // Riga da file: una sola riga di origine. La % dell'imponibile (quella della regola)
        // si aggiunge solo se diversa da quella del file sul lordo ospite.
        <span className="text-xs text-muted-foreground/60">
          Dal file: {fmt(fileInfo.valore)}
          {fileInfo.natura && <> {fileInfo.natura}</>}
          {' · '}{fileInfo.pctLordo.replace('.', ',')}% del lordo ospite
          {fileInfo.pctImponibile !== fileInfo.pctLordo && (
            <>
              {' · '}
              <Tooltip>
                <TooltipTrigger asChild>
                  <span tabIndex={0} className="underline decoration-dotted cursor-help">
                    imponibile {fileInfo.pctImponibile.replace('.', ',')}%
                  </span>
                </TooltipTrigger>
                <TooltipContent className="max-w-xs">
                  Imponibile della voce (senza IVA) in percentuale della base di calcolo: il lordo
                  ospite, meno la tassa di soggiorno se inclusa. È la percentuale confrontabile con
                  la regola di contratto.
                </TooltipContent>
              </Tooltip>
            </>
          )}
        </span>
      ) : (
        /* % solo per le voci di costo e la tassa (row.pct), o per le voci modificabili */
        (row.pct || row.editable) && (
          <span className="text-xs text-muted-foreground/60">({row.pct ?? pctOf(Math.abs(row.value))}%)</span>
        )
      )}
      {/* Origine dell'importo (source della riga split); 'calcolato' = nessuna indicazione */}
      {row.source === 'manuale' && (
        <span className="text-xs text-amber-600">importo modificato</span>
      )}
      {/* "da file" solo dove manca la riga "Dal file" (valore originale non registrato) */}
      {row.source === 'import' && row.valoreFile === 'non_registrato' && (
        <Tooltip>
          <TooltipTrigger asChild>
            <span tabIndex={0} className="text-xs text-muted-foreground w-fit underline decoration-dotted cursor-help">
              da file
            </span>
          </TooltipTrigger>
          <TooltipContent>valore originale non registrato</TooltipContent>
        </Tooltip>
      )}
    </div>
    );
  };

  /**
   * Icone di una voce, fuori dal flusso (nel pr-6 del contenitore) così non spostano
   * l'importo: matita + ripristina per le voci modificabili, matita + cestino per le extra.
   */
  const iconeVoce = (row: RigaSplitView) => {
    if (hasDocuments) return null;
    if (row.editable) {
      return (
        <div className="absolute left-full top-0.5 ml-1.5 flex items-center gap-1">
          <button
            onClick={() => setEditingVoce(row.editable!)}
            disabled={isUpdatingSplit}
            title="Modifica importo"
            className="text-muted-foreground hover:text-foreground disabled:opacity-40"
          >
            <Pencil className="h-3 w-3" />
          </button>
          {/* null = nessun override: il backend ricalcola la voce dalle regole di contratto */}
          {haOverride[row.editable] && (
            <button
              onClick={() => impostaVoce(row.editable!, null)}
              disabled={isUpdatingSplit}
              title="Ripristina da regole contratto"
              className="text-muted-foreground hover:text-foreground disabled:opacity-40"
            >
              <RotateCcw className="h-3 w-3" />
            </button>
          )}
        </div>
      );
    }
    if (row.extra) {
      return (
        <div className="absolute left-full top-0.5 ml-1.5 flex items-center gap-1">
          <button
            onClick={() => {
              const r = row.extra!;
              setEditingRigaId(r.id);
              setShowAggiungiVoce(false);
              setVoceForm({
                descrizione: r.descrizione,
                imponibile: String(nettoRiga(r)),
                includeInFatturaPm: r.includeInFatturaPm,
              });
            }}
            disabled={isUpdatingSplit}
            title="Modifica voce"
            className="text-muted-foreground hover:text-foreground disabled:opacity-40"
          >
            <Pencil className="h-3 w-3" />
          </button>
          <button
            onClick={() => handleEliminaVoce(row.extra!.id)}
            disabled={isUpdatingSplit}
            title="Elimina voce"
            className="text-destructive hover:text-destructive/80 disabled:opacity-40"
          >
            <Trash2 className="h-3 w-3" />
          </button>
        </div>
      );
    }
    return null;
  };
  const dialogBooking = toDialogBooking(booking);

  // Documento già emesso per tipo (codice lookup tipo_documento: 'ricevuta' / 'fattura')
  const getDocumento = (tipo: string) =>
    booking.documenti?.find(d => d.tipoDocumento === tipo);
  const existingReceipt = getDocumento('ricevuta');
  const existingInvoice = getDocumento('fattura');
  // Nota di credito attiva sulla fattura PM (una sola ammessa dal backend)
  const ndcAttiva = existingInvoice
    ? booking.documenti?.find(d => d.tipoDocumento === 'nota_credito'
        && d.fkDocumentoCollegatoId === existingInvoice.id
        && d.statoDocumento !== 'annullata')
    : undefined;

  // Invio email: fattura PM non annullata né stornata da NDC, ricevuta non annullata,
  // prenotazione non stornata.
  const puoInviare = !!existingInvoice
    && existingInvoice.statoDocumento !== 'annullata'
    && !ndcAttiva
    && booking.statoPrenotazione !== 'stornata'
    && !!existingReceipt
    && existingReceipt.statoDocumento !== 'annullata';

  // All'apertura del box: destinatari dall'email ospite, testo e oggetto dalle impostazioni
  // (l'oggetto solo se l'utente non l'ha già modificato), entrambi gli allegati selezionati
  const toggleInvioEmail = () => {
    if (!showInvioEmail) {
      setEmailDest(booking.guestEmail ?? '');
      setEmailTesto(tenantSettings?.emailTestoPredefinito ?? '');
      if (!emailOggettoModificato) {
        setEmailOggetto(oggettoEmailIniziale(tenantSettings));
      }
      setAllegaFattura(true);
      setAllegaRicevuta(true);
    }
    setShowInvioEmail(!showInvioEmail);
  };

  const handleInviaEmail = async () => {
    if (!existingInvoice || !existingReceipt) return;
    setInviando(true);
    try {
      await inviaDocumenti(booking.id, {
        destinatari: emailDest,
        oggetto: emailOggetto,
        testo: emailTesto,
        // Allegato rimosso → null: il backend non genera quel PDF
        fatturaId: allegaFattura ? existingInvoice.id : null,
        ricevutaId: allegaRicevuta ? existingReceipt.id : null,
      });
      toast({ title: 'Email inviata', description: `Documenti inviati a ${emailDest}` });
      setShowInvioEmail(false);
    } catch (e) {
      toast({
        title: 'Errore invio email',
        description: e instanceof Error ? e.message : 'Errore imprevisto',
        variant: 'destructive',
      });
    } finally {
      setInviando(false);
    }
  };

  // Dati reali dal backend per i dialog (sostituiscono i mock hardcoded)
  const dialogOwner = {
    tax_code: booking.ownerTaxCode ?? '',
    iban: booking.ownerIban ?? '',
    email: booking.ownerEmail ?? '',
  } as unknown as OwnerProfile;
  const dialogProperty = {
    address: booking.propertyAddress ?? '',
    city: booking.propertyCity ?? '',
    internal_code: booking.propertyInternalCode ?? '',
  } as unknown as Property;
  const tenantData = {
    legal_name: booking.tenantLegalName ?? '',
    vat_number: booking.tenantVatNumber ?? '',
    tax_code: booking.tenantTaxCode ?? '',
    address: booking.tenantLegalAddress ?? '',
    pec: booking.tenantPec ?? '',
    // Regime del PM: decide lo scorporo IVA nell'anteprima della fattura (RF19 = senza IVA)
    regimeFiscalePm: split.regimeFiscalePm,
  };
  // Righe che entreranno nella fattura PM: stesse di DocumentGenerationService / PDF / XML
  // (booking_split_economico con include_in_fattura_pm e importo > 0, voci extra comprese).
  const righeFatturaPm = (booking.righeSplit ?? []).filter(r => r.includeInFatturaPm && r.importo > 0);

  const paeseMancante = stranieroSenzaPaese(booking.guestCountry, booking.guestPaeseIso, booking.guestTaxCode);
  const datiFatturazioneMancanti =
    !booking.guestTaxCode ||
    booking.guestTaxCode.trim() === '';

  return (
    <div className="space-y-6 max-w-4xl">
      <div className="flex items-center gap-3">
        <Button variant="ghost" size="icon" onClick={() => navigate(-1)}>
          <ArrowLeft className="h-4 w-4" />
        </Button>
        <div>
          <h1 className="text-xl font-bold">Prenotazione {booking.externalBookingId}</h1>
          <p className="text-sm text-muted-foreground">{[booking.channelName, booking.propertyName].filter(Boolean).join(' · ')}</p>
        </div>
        <Badge className="ml-auto">{labelStatoPrenotazione(booking.statoPrenotazione)}</Badge>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
        <Card>
          <CardHeader><CardTitle className="text-sm flex items-center gap-2"><Calendar className="h-4 w-4" /> Dettagli Soggiorno</CardTitle></CardHeader>
          <CardContent className="space-y-3 text-sm">
            {booking.fkBookingOrigineId && (
              <div className="text-xs text-muted-foreground">
                Copiata da:{' '}
                <Link to={`/bookings/${booking.fkBookingOrigineId}`} className="text-primary hover:underline font-mono">
                  {booking.bookingOrigineCodice ?? booking.fkBookingOrigineId}
                </Link>
              </div>
            )}
            <div className="flex justify-between"><span className="text-muted-foreground">Check-in</span><span className="font-medium">{booking.checkinDate}</span></div>
            <div className="flex justify-between"><span className="text-muted-foreground">Check-out</span><span className="font-medium">{booking.checkoutDate}</span></div>
            <div className="flex justify-between"><span className="text-muted-foreground">Notti</span><span className="font-medium">{booking.nights}</span></div>
            <div className="flex justify-between"><span className="text-muted-foreground">Ospiti</span><span className="font-medium">{booking.guests}</span></div>
            <Separator />
            <div className="flex justify-between">
              <span className="text-muted-foreground">Regime fiscale</span>
              {booking.regimeFiscaleCodice && (
                // Descrizione dalla lookup regimiFiscali (es. "Cedolare secca"); se il
                // codice non è in lookup getLabelByCodice ricade sul codice stesso.
                <Badge variant="outline">
                  {getLabelByCodice(lookups.regimiFiscali, booking.regimeFiscaleCodice)}
                </Badge>
              )}
            </div>
          </CardContent>
        </Card>

        <div className="space-y-4">
          <Card>
            <CardHeader className="flex flex-row items-center justify-between space-y-0">
              <CardTitle className="text-sm flex items-center gap-2"><User className="h-4 w-4" /> Ospite</CardTitle>
              <Button variant="ghost" size="sm" className="h-7 gap-1" onClick={() => setGuestEditOpen(true)}>
                <Pencil className="h-3.5 w-3.5" /> Modifica
              </Button>
            </CardHeader>
            <CardContent className="space-y-2 text-sm">
              <p className="font-medium">{booking.guestName}</p>
              {booking.guestTaxCode && (
                <div className="flex justify-between"><span className="text-muted-foreground">Codice fiscale</span><span className="font-mono">{booking.guestTaxCode}</span></div>
              )}
              {booking.guestBirthDate && (
                <div className="flex justify-between"><span className="text-muted-foreground">Data nascita</span><span>{booking.guestBirthDate}</span></div>
              )}
              {booking.guestBirthPlace && (
                <div className="flex justify-between"><span className="text-muted-foreground">Comune nascita</span><span>{booking.guestBirthPlace}</span></div>
              )}
              {(booking.guestPaeseIso || paeseMancante) && (
                <div className="flex justify-between">
                  <span className="text-muted-foreground">Paese</span>
                  {booking.guestPaeseIso
                    ? <span>{etichettaPaese(nazioni, booking.guestPaeseIso)}</span>
                    : <span className="text-warning">Non indicato: invio SDI bloccato</span>}
                </div>
              )}
              {booking.guestPaeseNascitaIso && booking.guestPaeseNascitaIso !== booking.guestPaeseIso && (
                <div className="flex justify-between"><span className="text-muted-foreground">Paese di nascita</span><span>{etichettaPaese(nazioni, booking.guestPaeseNascitaIso)}</span></div>
              )}
              {booking.guestCitta && (
                <div className="flex justify-between"><span className="text-muted-foreground">Città</span><span>{booking.guestCitta}</span></div>
              )}
              {(booking.guestDocType || booking.guestDocNumber) && (
                <div className="flex justify-between"><span className="text-muted-foreground">Documento</span><span>{[booking.guestDocType?.replace('_', ' '), booking.guestDocNumber].filter(Boolean).join(' · ')}</span></div>
              )}
              {booking.guestEmail && (
                <div className="flex items-center gap-2 text-sm">
                  <Mail className="h-3.5 w-3.5 text-muted-foreground shrink-0" />
                  <span className="text-xs break-all">{booking.guestEmail}</span>
                </div>
              )}
              {booking.guestPhone && (
                <div className="flex items-center gap-2 text-sm">
                  <Phone className="h-3.5 w-3.5 text-muted-foreground shrink-0" />
                  <span className="text-xs">{booking.guestPhone}</span>
                </div>
              )}
              {datiFatturazioneMancanti ? (
                <Badge variant="outline" className="mt-1 text-xs text-orange-600 border-orange-300">
                  Dati fatturazione: incompleti
                </Badge>
              ) : (
                <Badge variant="outline" className="mt-1 text-xs text-success border-success/40">
                  Dati completi
                </Badge>
              )}
            </CardContent>
          </Card>
          <Card>
            <CardHeader><CardTitle className="text-sm flex items-center gap-2"><Home className="h-4 w-4" /> Proprietario</CardTitle></CardHeader>
            <CardContent>
              <p className="font-medium">{booking.ownerName}</p>
              <p className="text-xs text-muted-foreground mt-1">{booking.propertyName}</p>
            </CardContent>
          </Card>
        </div>
      </div>

      {/* Regole Contratto dell'immobile: card collassata, caricata alla prima apertura */}
      <Card>
        <CardHeader className="cursor-pointer py-3 px-4" onClick={handleToggleRegole}>
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <FileText className="h-4 w-4 text-muted-foreground" />
              <CardTitle className="text-sm font-medium">Regole Contratto</CardTitle>
              {regole.length > 0 && (
                <Badge variant="outline" className="text-xs">{regole.length}</Badge>
              )}
            </div>
            {showRegole
              ? <ChevronUp className="h-4 w-4 text-muted-foreground" />
              : <ChevronDown className="h-4 w-4 text-muted-foreground" />}
          </div>
        </CardHeader>
        {showRegole && (
          <CardContent className="pt-0 px-4 pb-4">
            {loadingRegole ? (
              <div className="text-xs text-muted-foreground text-center py-2">Caricamento...</div>
            ) : regole.length === 0 ? (
              <div className="text-xs text-muted-foreground text-center py-2">
                Nessuna regola contratto configurata per questo immobile
              </div>
            ) : (
              <div className="space-y-2">
                {regole.map(r => {
                  // Regola legata a un canale diverso da quello della prenotazione: non
                  // concorre a questo split (il calcolatore usa solo canale corrente o generiche).
                  const altroCanale = !!r.canaleName && !!booking.channelName && r.canaleName !== booking.channelName;
                  return (
                    <div
                      key={r.id}
                      className={cn('flex items-start justify-between text-xs py-1 border-b last:border-0',
                        altroCanale && 'opacity-50')}
                    >
                      <div className="flex flex-col gap-0.5">
                        <span className="font-medium">{labelTipoVoce(r)}</span>
                        {r.canaleName && (
                          <span className="text-muted-foreground">
                            {r.canaleName}{altroCanale ? ' — non applicata (altro canale)' : ''}
                          </span>
                        )}
                      </div>
                      <span className="text-right font-mono">{formatRegola(r)}</span>
                    </div>
                  );
                })}
              </div>
            )}
          </CardContent>
        )}
      </Card>

      {/* Split Economico */}
      <Card>
        <CardHeader>
          <div className="flex items-center justify-between">
            <CardTitle className="text-sm flex items-center gap-2"><CreditCard className="h-4 w-4" /> Split Economico</CardTitle>
            {!hasDocuments && (
              <button
                onClick={handleRicalcola}
                disabled={isUpdatingSplit}
                className="flex items-center gap-1 text-xs font-medium text-primary hover:text-primary/80 disabled:opacity-50"
                title="Ricalcola dalle regole contratto correnti"
              >
                <RefreshCw className={cn('h-4 w-4', isUpdatingSplit && 'animate-spin')} />
                Ricalcola
              </button>
            )}
          </div>
        </CardHeader>
        <CardContent>
          {split.warnings && split.warnings.length > 0 && (
            <div className="mb-4 rounded-md border border-amber-300 bg-amber-50 dark:bg-amber-950/20 p-3 text-sm text-amber-800 dark:text-amber-300">
              <div className="flex items-center gap-2 font-medium mb-1">
                <AlertCircle className="h-4 w-4" /> Attenzione
              </div>
              <ul className="list-disc pl-5 space-y-0.5">
                {split.warnings.map((w, i) => <li key={i}>{w}</li>)}
              </ul>
            </div>
          )}
          {/* Input dello split, non una voce di costo: cambia la base su cui tutto il resto
              è calcolato, quindi sta sopra alle righe degli importi. */}
          <div className="flex items-center justify-between py-2 border-b mb-2">
            <div>
              <span className="text-sm font-medium">Tassa soggiorno inclusa nel lordo</span>
              {hasDocuments && (
                <p className="text-xs text-muted-foreground">Non modificabile: documenti fiscali emessi</p>
              )}
            </div>
            <Switch
              checked={split.touristTaxIncludedInGross ?? false}
              disabled={hasDocuments || isUpdatingSplit}
              // Si ripassano gli importi manuali attuali (overrideCorrenti): senza, il backend
              // riceverebbe null ("torna alle regole") e il cambio del flag azzererebbe OTA,
              // pulizie e PM impostate dal PM.
              onCheckedChange={(val) => handleUpdateSplit({
                ...overrideCorrenti(),
                touristTaxIncludedInGross: val,
              })}
            />
          </div>
          {/* pr-6: spazio per le icone OTA posizionate fuori dal flusso, così tutti gli
              importi restano allineati sullo stesso bordo destro */}
          <div className="space-y-2 pr-6">
            {splitRows.map((row, i) => (
              <Fragment key={row.key ?? `r${i}`}>
              {/* Intestazione Netto / IVA / Totale, prima della prima voce con IVA */}
              {i === primaRigaIva && (
                <div className={`${GRIGLIA_IVA} text-xs text-muted-foreground/60 border-b pb-1 mb-1`}>
                  <span></span>
                  <span className="text-right">Netto</span>
                  <span className="text-right">IVA</span>
                  <span className="text-right">Totale</span>
                </div>
              )}
              {row.riepilogoIva ? (
                // Totale servizi PM (fattura PM): stesse colonne delle voci
                <div className={`${GRIGLIA_IVA} items-center text-xs border-t pt-2 mt-1 text-muted-foreground`}>
                  <span className={`font-medium text-foreground ${ETICHETTA_IVA}`}>{row.label}</span>
                  <span className={`text-right ${INIZIO_IMPORTI}`}>{fmt(row.riepilogoIva.imponibile)}</span>
                  <span className="text-right">+{fmt(row.riepilogoIva.iva)}</span>
                  <span className="text-right font-medium text-foreground">-{fmt(row.riepilogoIva.lordo)}</span>
                </div>
              ) : row.iva ? (
                // Voce con IVA: Netto / IVA / Totale (schema Barbagallo)
                <div className={`${GRIGLIA_IVA} items-start text-sm py-1`}>
                  {etichettaVoce(row)}
                  {row.editable && editingVoce === row.editable ? (
                    // L'editor lavora sul netto: occupa le tre colonne degli importi
                    // sotto l'etichetta a tutta riga (griglia impilata) prende l'intera riga
                    <div className="col-span-4 sm:col-span-3 md:col-span-4 lg:col-span-3 flex justify-end">
                      <EditorImporto
                        importoIniziale={row.nettoEditor ?? Math.abs(row.value)}
                        base={baseCalcolo}
                        disabled={isUpdatingSplit}
                        onApplica={(importo) => impostaVoce(row.editable!, importo)}
                        onAnnulla={() => setEditingVoce(null)}
                      />
                    </div>
                  ) : (
                    <>
                      <span className={`text-xs text-muted-foreground text-right pt-0.5 ${INIZIO_IMPORTI}`}>{fmt(row.iva.imponibile)}</span>
                      <span className="text-xs text-muted-foreground text-right pt-0.5">+{fmt(row.iva.iva)}</span>
                      <div className="relative flex justify-end">
                        <span className="text-destructive font-medium">-{fmt(row.value)}</span>
                        {iconeVoce(row)}
                      </div>
                    </>
                  )}
                </div>
              ) : (
              <div className={`flex justify-between py-1.5 ${row.bold ? 'border-t pt-2 font-semibold' : ''} ${'highlight' in row && row.highlight ? 'bg-amber-50 dark:bg-amber-950/20 rounded px-2 -mx-2' : ''}`}>
                {etichettaVoce(row)}
                {row.editable && editingVoce === row.editable ? (
                  <EditorImporto
                    importoIniziale={row.nettoEditor ?? Math.abs(row.value)}
                    // La tassa si legge in % sul lordo ospite, le altre voci sulla base di calcolo
                    base={row.editable === 'tassa' ? split.grossAmount : baseCalcolo}
                    disabled={isUpdatingSplit}
                    onApplica={(importo) => impostaVoce(row.editable!, importo)}
                    onAnnulla={() => setEditingVoce(null)}
                    // riga "Tassa di Soggiorno" in fondo: mostrata in positivo, senza "-"
                    showMinus={!row.highlight}
                  />
                ) : (
                  <div className="relative flex items-center gap-2">
                    {/* Voci di costo in negativo; la tassa in fondo (highlight) in positivo */}
                    <span className={`text-sm ${'note' in row && row.note ? 'text-muted-foreground' : row.value < 0 ? 'text-destructive' : ''} ${row.bold ? 'text-foreground' : ''} ${'highlight' in row && row.highlight ? 'text-amber-700 dark:text-amber-400 font-medium' : ''}`}>
                      {'note' in row && row.note ? '' : row.value < 0 ? '-' : ''}{fmt(row.value)}
                    </span>
                    {iconeVoce(row)}
                  </div>
                )}
              </div>
              )}
              {/* Dopo l'ultima voce di costo: pulsante "Aggiungi voce" e form inline
                  (aggiunta o modifica di una voce extra), solo senza documenti emessi. */}
              {row.ultimaVoceCosto && !hasDocuments && (
                showAggiungiVoce || editingRigaId != null ? (
                  <div className="border rounded-md p-3 space-y-2 bg-muted/30">
                    <div className="flex gap-2">
                      <Input
                        placeholder="Descrizione voce (es. Parcheggio)"
                        value={voceForm.descrizione}
                        onChange={e => setVoceForm({ ...voceForm, descrizione: e.target.value })}
                        className="flex-1 h-7 text-xs"
                        autoFocus
                      />
                      <Input
                        type="number"
                        placeholder="€ netto"
                        title="Imponibile (€ netto IVA esclusa)"
                        value={voceForm.imponibile}
                        onChange={e => setVoceForm({ ...voceForm, imponibile: e.target.value })}
                        className="w-24 h-7 text-xs"
                        min="0.01"
                        step="0.01"
                      />
                    </div>
                    {/* Anteprima del lordo: stessa IVA del backend (22% RF01, 0 RF19) */}
                    <span className="block text-xs text-muted-foreground text-right">
                      + IVA {ivaPmPct}% = €{((parseFloat(voceForm.imponibile || '0') || 0) * ivaPmPct / 100).toFixed(2)}
                      {' '}→ totale €{((parseFloat(voceForm.imponibile || '0') || 0) * (1 + ivaPmPct / 100)).toFixed(2)}
                    </span>
                    <div className="flex items-center justify-between">
                      <label className="flex items-center gap-2 text-xs text-muted-foreground cursor-pointer">
                        <Switch
                          checked={voceForm.includeInFatturaPm}
                          onCheckedChange={v => setVoceForm({ ...voceForm, includeInFatturaPm: v })}
                          className="scale-75"
                        />
                        Includi in fattura PM
                      </label>
                      <div className="flex gap-1">
                        <button
                          onClick={handleSalvaVoce}
                          disabled={
                            isUpdatingSplit
                            || !voceForm.descrizione.trim()
                            || !(parseFloat(voceForm.imponibile) > 0)
                          }
                          className="text-xs px-2 py-1 bg-primary text-primary-foreground rounded disabled:opacity-50"
                        >
                          Salva
                        </button>
                        <button onClick={chiudiFormVoce} className="text-xs px-2 py-1 border rounded">
                          Annulla
                        </button>
                      </div>
                    </div>
                  </div>
                ) : (
                  <button
                    onClick={() => {
                      setShowAggiungiVoce(true);
                      setEditingRigaId(null);
                      setVoceForm({ descrizione: '', imponibile: '', includeInFatturaPm: true });
                    }}
                    disabled={isUpdatingSplit}
                    className="flex items-center gap-1 text-xs text-primary hover:text-primary/80 disabled:opacity-50"
                  >
                    <Plus className="h-3 w-3" />
                    Aggiungi voce
                  </button>
                )
              )}
              </Fragment>
            ))}
            {/* Righe delle note di credito attive, in coda allo split con segno +: solo
                visualizzate, non ricalcolano costi PM né netto proprietario */}
            {(booking.righeNdc ?? []).length > 0 && (
              <div className="border-t pt-2 mt-1 space-y-1">
                {booking.righeNdc!.map(r => (
                  <div key={r.id} className={`${GRIGLIA_IVA} items-start text-sm py-1 text-green-600 dark:text-green-400`}>
                    <div className={`flex flex-col min-w-0 ${ETICHETTA_IVA}`}>
                      <span className="truncate" title={r.descrizione}>{r.descrizione}</span>
                      <span className="text-xs text-muted-foreground">Storno NDC{r.documentNumber ? ` ${r.documentNumber}` : ''}</span>
                    </div>
                    <span className={`text-xs text-right pt-0.5 ${INIZIO_IMPORTI}`}>{fmt(r.imponibileStornato ?? r.importoStornato)}</span>
                    <span className="text-xs text-right pt-0.5">+{fmt(r.importoStornato - (r.imponibileStornato ?? r.importoStornato))}</span>
                    <span className="text-right font-medium">+{fmt(r.importoStornato)}</span>
                  </div>
                ))}
              </div>
            )}
          </div>
        </CardContent>
      </Card>

      {/* Status */}
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
        {/* Un riquadro per documento fiscale: cliccabile se il documento è stato emesso.
            Stesso pattern della card Liquidazione. */}
        {[
          { label: 'Fattura PM', doc: existingInvoice, icon: FileText, sdi: true,
            vuoto: 'Nessuna fattura emessa', emetti: 'Emetti Fattura PM', onEmetti: () => setInvoiceOpen(true) },
          { label: 'Ricevuta Owner', doc: existingReceipt, icon: ReceiptText, sdi: false,
            vuoto: 'Nessuna ricevuta emessa', emetti: 'Emetti Ricevuta', onEmetti: () => setReceiptOpen(true) },
        ].map(({ label, doc, icon: Icon, sdi, vuoto, emetti, onEmetti }) => {
          // Fattura stornata da una NDC attiva: niente navigazione al dettaglio dalla card
          const navigabile = !!doc && !(sdi && ndcAttiva);
          return (
          <Card
            key={label}
            className={navigabile ? 'cursor-pointer transition-colors hover:bg-accent' : undefined}
            onClick={navigabile ? () => navigate(`/documents/${doc.id}`) : undefined}
          >
            <CardContent className="p-4 text-center">
              <Icon className="h-5 w-5 mx-auto text-muted-foreground mb-2" />
              <p className="text-xs text-muted-foreground">{label}</p>
              <Badge variant="outline" className="mt-1">
                {!doc
                  ? 'Da emettere'
                  : sdi
                    ? getLabelByCodice(lookups?.statiDocumento ?? [], doc.statoDocumento)
                    : statoRicevutaLabels[doc.statoDocumento]
                      ?? getLabelByCodice(lookups?.statiDocumento ?? [], doc.statoDocumento)}
              </Badge>
              {doc ? (
                <div className="mt-2 space-y-1">
                  <p className="text-sm font-medium text-center truncate">{doc.documentNumber}</p>
                  <div className="flex items-center justify-center gap-2">
                    {/* Fattura: totale servizi PM. Ricevuta: netto a pagare al proprietario
                        (canone − ritenuta; il bollo è solo informativo, come nel PDF) */}
                    <span className="text-sm text-muted-foreground">
                      {fmt(sdi ? (doc.importoTotale ?? 0) : (doc.importoTotale ?? 0) - (doc.ritenutaAmount ?? 0))}
                    </span>
                    {/* Card cliccabile (dettaglio documento): il download non deve navigare */}
                    <button
                      onClick={e => {
                        e.stopPropagation();
                        downloadDocumentPdf(doc.id, doc.documentNumber).catch(err => toast({
                          title: 'Errore download PDF',
                          description: err instanceof Error ? err.message : 'Errore imprevisto',
                          variant: 'destructive',
                        }));
                      }}
                      className="flex-shrink-0 text-muted-foreground hover:text-foreground"
                      title={`Scarica PDF ${label}`}
                    >
                      <FileDown className="h-4 w-4" />
                    </button>
                  </div>
                  {doc.emailInviataAt && (
                    <p className="text-xs text-muted-foreground" title={testoEmailInviata(doc.emailInviataAt, doc.emailInviataA)}>
                      Email inviata il {dataInvioEmail(doc.emailInviataAt)}
                    </p>
                  )}
                </div>
              ) : (
                <>
                  <div className="mt-2 text-sm text-muted-foreground">{vuoto}</div>
                  {/* Apre l'anteprima: l'emissione (irreversibile) si conferma nel dialog */}
                  <Button onClick={onEmetti} size="sm" className="mt-2">{emetti}</Button>
                </>
              )}
              {sdi && ndcAttiva && (
                <p className="mt-0.5 text-[11px] text-green-600 dark:text-green-400">Stornata da {ndcAttiva.documentNumber}</p>
              )}
            </CardContent>
          </Card>
          );
        })}
        <Card>
          <CardContent className="p-4 text-center">
            <CreditCard className="h-5 w-5 mx-auto text-muted-foreground mb-2" />
            <p className="text-xs text-muted-foreground">Pagamento</p>
            <Badge variant="outline" className="mt-1">{paymentLabels[booking.paymentStatus] ?? booking.paymentStatus}</Badge>
          </CardContent>
        </Card>
        <Card
          className={booking.settlementId != null ? 'cursor-pointer transition-colors hover:bg-accent' : undefined}
          onClick={booking.settlementId != null ? () => navigate(`/settlements/${booking.settlementId}`) : undefined}
        >
          <CardContent className="p-4 text-center">
            <Receipt className="h-5 w-5 mx-auto text-muted-foreground mb-2" />
            <p className="text-xs text-muted-foreground">Liquidazione</p>
            <Badge className={`mt-1 ${settlementBadgeColors[booking.settlementStato ?? 'pending'] ?? settlementBadgeColors.pending}`}>
              {settlementLabels[booking.settlementStato ?? 'pending'] ?? 'In attesa'}
            </Badge>
          </CardContent>
        </Card>
      </div>

      {puoInviare && existingInvoice && existingReceipt && (
        <Card>
          <CardHeader className="pb-2 cursor-pointer" onClick={toggleInvioEmail}>
            <CardTitle className="text-sm flex items-center gap-2">
              <Send className="h-4 w-4" />
              Invia Documenti
              <ChevronDown className={cn('h-4 w-4 ml-auto transition-transform', showInvioEmail && 'rotate-180')} />
            </CardTitle>
          </CardHeader>
          {showInvioEmail && (
            <CardContent className="space-y-3">
              <div className="space-y-1">
                <Label className="text-xs">Destinatario *</Label>
                <Input
                  value={emailDest}
                  onChange={e => setEmailDest(e.target.value)}
                  placeholder="email@example.com"
                  className="text-sm"
                />
                <p className="text-xs text-muted-foreground">Più indirizzi separati da ;</p>
              </div>
              <div className="space-y-1">
                <Label className="text-xs">Oggetto *</Label>
                <Input
                  value={emailOggetto}
                  onChange={e => { setEmailOggetto(e.target.value); setEmailOggettoModificato(true); }}
                  placeholder={`Documenti prenotazione ${booking.externalBookingId}`}
                  className="text-sm"
                />
              </div>
              <div className="space-y-1">
                <Label className="text-xs">Testo</Label>
                <Textarea
                  value={emailTesto}
                  onChange={e => setEmailTesto(e.target.value)}
                  rows={6}
                  className="text-sm"
                />
              </div>
              <div className="space-y-1">
                <Label className="text-xs">Allegati</Label>
                {[
                  { key: 'fattura', icon: FileText, label: `Fattura ${existingInvoice.documentNumber}`, nome: 'Fattura',
                    doc: existingInvoice, attivo: allegaFattura, set: setAllegaFattura },
                  { key: 'ricevuta', icon: ReceiptText, label: `Ricevuta ${existingReceipt.documentNumber}`, nome: 'Ricevuta',
                    doc: existingReceipt, attivo: allegaRicevuta, set: setAllegaRicevuta },
                ].map(({ key, icon: Icon, label, nome, doc, attivo, set }) => (
                  <div key={key} className="space-y-0.5">
                    <div className="flex items-center gap-2 rounded-md border px-2 py-1 text-sm">
                      <Icon className={cn('h-4 w-4 shrink-0', !attivo && 'text-muted-foreground')} />
                      <span className={cn('flex-1', !attivo && 'line-through text-muted-foreground')}>{label}</span>
                      {attivo ? (
                        <Button type="button" variant="ghost" size="icon" className="h-6 w-6"
                          onClick={() => set(false)} title="Rimuovi allegato">
                          <X className="h-3.5 w-3.5" />
                        </Button>
                      ) : (
                        <Button type="button" variant="ghost" size="sm" className="h-6 px-2 text-xs gap-1"
                          onClick={() => set(true)}>
                          <RotateCcw className="h-3 w-3" /> Ripristina
                        </Button>
                      )}
                    </div>
                    {/* Avviso non bloccante: l'allegato selezionato risulta già inviato */}
                    {attivo && doc.emailInviataAt && (
                      <p className="text-xs text-warning">
                        {nome} già inviata il {dataInvioEmail(doc.emailInviataAt)} a {doc.emailInviataA ?? '—'}
                      </p>
                    )}
                  </div>
                ))}
                {!allegaFattura && !allegaRicevuta && (
                  <p className="text-xs text-destructive">Seleziona almeno un allegato</p>
                )}
              </div>
              <Button
                onClick={handleInviaEmail}
                disabled={inviando || !emailDest.trim() || !emailOggetto.trim() || (!allegaFattura && !allegaRicevuta)}
                className="w-full"
                size="sm"
              >
                {inviando ? 'Invio in corso...' : 'Invia Email'}
              </Button>
            </CardContent>
          )}
        </Card>
      )}

      {/* Action Buttons */}
      <div className="flex flex-wrap gap-3">
        <InvoicePMDialog
          open={invoiceOpen}
          onOpenChange={setInvoiceOpen}
          booking={dialogBooking}
          owner={dialogOwner}
          property={dialogProperty}
          tenantData={tenantData}
          righeFattura={righeFatturaPm}
          generatedDoc={generatedInvoice}
          existingDoc={existingInvoice}
          isSaving={savingInvoice}
          bookingId={booking.id}
          onEmetti={(data, avvisi) => handleEmetti('fattura_pm', setSavingInvoice, setGeneratedInvoice, data, avvisi)}
          onSent={reloadBooking}
        />
        {booking.statoPrenotazione === 'stornata' && (
          booking.fkBookingCopiaId ? (
            <p className="text-xs text-muted-foreground self-center">
              Copiata in:{' '}
              <Link to={`/bookings/${booking.fkBookingCopiaId}`} className="text-primary hover:underline font-mono">
                {booking.bookingCopiaCodice ?? booking.fkBookingCopiaId}
              </Link>
            </p>
          ) : (
            <Button onClick={handleCopia} variant="outline" size="sm" className="self-center" disabled={copiando}>
              {copiando ? <Loader2 className="h-4 w-4 mr-1 animate-spin" /> : <Copy className="h-4 w-4 mr-1" />}
              Copia prenotazione
            </Button>
          )
        )}
        {/* Nota di credito: si emette dal dettaglio della fattura PM (DocumentDetail) */}
        <ReceiptOwnerDialog
          open={receiptOpen}
          onOpenChange={setReceiptOpen}
          booking={dialogBooking}
          owner={dialogOwner}
          property={dialogProperty}
          tenantData={tenantData}
          generatedDoc={generatedReceipt}
          existingDoc={existingReceipt}
          isSaving={savingReceipt}
          bookingId={booking.id}
          onEmetti={(data, avvisi) => handleEmetti('ricevuta_owner', setSavingReceipt, setGeneratedReceipt, data, avvisi)}
          sogliaBollo={tenantSettings?.bolloSoglia ?? 77.47}
          importoBollo={tenantSettings?.bolloImporto ?? 2.00}
        />

        <GuestEditDialog
          bookingId={booking.id}
          open={guestEditOpen}
          onClose={() => setGuestEditOpen(false)}
          guest={{
            guestName: booking.guestName,
            guestTaxCode: booking.guestTaxCode,
            guestBirthDate: booking.guestBirthDate,
            guestSesso: booking.guestSesso,
            guestBirthPlace: booking.guestBirthPlace,
            guestBirthBelfiore: booking.guestBirthBelfiore,
            guestDocType: booking.guestDocType,
            guestDocNumber: booking.guestDocNumber,
            guestCountry: booking.guestCountry,
            guestPaeseIso: booking.guestPaeseIso,
            guestCitta: booking.guestCitta,
            guestAddress: booking.guestAddress,
            guestPhone: booking.guestPhone,
            guestEmail: booking.guestEmail,
          }}
          onSaved={(updated) => setBooking(updated)}
        />
      </div>
    </div>
  );
};

export default BookingDetail;
