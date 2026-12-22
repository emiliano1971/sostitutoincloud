import { useState, useEffect, useCallback, useRef } from 'react';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import {
  Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle,
} from '@/components/ui/dialog';
import { Checkbox } from '@/components/ui/checkbox';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Card, CardContent } from '@/components/ui/card';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { Search, Filter, Eye, Upload, Plus, AlertTriangle, Trash2, X, ChevronDown, FileText, Receipt, FileX, Send, Globe } from 'lucide-react';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip';
import { downloadDocumentPdf } from '@/api/documentApi';
import { getBookings, deleteBooking, generaDocumentiBatch, inviaEmailBatch, type BookingListItem, type BatchRisultato } from '@/api/bookingApi';
import { getSettings, type TenantSettingsDTO } from '@/api/settingsApi';
import Paginazione from '@/components/Paginazione';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { useLookup } from '@/contexts/LookupContext';
import { useToast } from '@/hooks/use-toast';
import { STATI_PRENOTAZIONE } from '@/lib/statiLabels';
import { oggettoEmailIniziale } from '@/lib/emailDocumenti';
import StranieriSenzaPaeseDialog from '@/components/StranieriSenzaPaeseDialog';

// Stati scartati dalla generazione massiva: stessi codici di
// DocumentGenerationService.generaBatch() (STATO_STORNATA, STATO_CANCELLED)
const STATI_NON_ELABORABILI = ['stornata', 'cancelled'];

// Filtri speciali del menu stati (valori di "stati" gestiti dal backend, esclusivi). "da_fatturare"
// usa la stessa regola del conteggio "Prenotazioni da fatturare" della dashboard.
const FILTRI_SPECIALI: Record<string, string> = {
  da_completare: 'Da completare',
  da_fatturare: 'Da fatturare',
};

/** Etichetta del chip ?documenti= (senza_ricevuta, senza_fattura o entrambi). */
function etichettaDocumenti(valore: string): string {
  const v = new Set(valore.split(',').map(s => s.trim()));
  const ric = v.has('senza_ricevuta');
  const fat = v.has('senza_fattura');
  if (ric && fat) return 'Senza ricevuta o fattura';
  if (ric) return 'Senza ricevuta';
  if (fat) return 'Senza fattura PM';
  return 'Filtro documenti';
}

// Data locale in formato yyyy-MM-dd. NON usare .toISOString(): converte in UTC e
// nelle ore notturne (Europe/Rome = UTC+1/+2) restituirebbe il giorno precedente.
const toLocalISO = (d: Date): string => {
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const g = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${g}`;
};

const statusColors: Record<string, string> = {
  imported: 'bg-muted text-muted-foreground',                                        // grigio
  enriched: 'bg-blue-100 text-blue-700 dark:bg-blue-950/30 dark:text-blue-300',      // blu
  ready: 'bg-sky-100 text-sky-700 dark:bg-sky-950/30 dark:text-sky-300',             // azzurro
  doc_issued: 'bg-success/10 text-success',                                          // verde
  settled: 'bg-emerald-600/20 text-emerald-800 dark:text-emerald-300',               // verde scuro
  cancelled: 'bg-destructive/10 text-destructive',                                   // rosso
  stornata: 'bg-green-100 text-green-700 dark:bg-green-950/30 dark:text-green-300',  // fattura PM stornata (NDC)
};

// Label brevi per il badge stato (fallback alla descrizione lookup se codice ignoto)
// Stati singoli selezionabili nel dropdown multi-check (ordine di visualizzazione)
const STATO_OPTIONS: { codice: string; label: string }[] = [
  { codice: 'imported', label: 'Importata' },
  { codice: 'enriched', label: 'Arricchita' },
  { codice: 'ready', label: 'Pronta' },
  { codice: 'doc_issued', label: 'Doc. emesso' },
  { codice: 'settled', label: 'Liquidata' },
  { codice: 'cancelled', label: 'Annullata' },
  { codice: 'stornata', label: 'Stornata' },
];

const channelColors: Record<string, string> = {
  airbnb: 'bg-[#FF5A5F]/10 text-[#FF5A5F]',
  booking: 'bg-[#003580]/10 text-[#003580]',
  vrbo: 'bg-[#3B5998]/10 text-[#3B5998]',
};

const fmtEur = (v: number) => `€${v.toLocaleString('it-IT', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;

// Nazione ospite (stessi codici dell'import): 100000100 = Italia, qualsiasi altro valore = estero
const isItaliano = (country?: string) => country === '100000100';
const isEstero = (country?: string) => country != null && country !== '' && country !== '100000100';

const isFinalStatus = (status: string) =>
  ['doc_issued', 'settled', 'cancelled', 'stornata'].includes(status);

const BookingsList = () => {
  const navigate = useNavigate();
  const { toast } = useToast();
  const { lookups, getLabelByCodice } = useLookup();

  const getStatusLabel = (codice: string) =>
    STATI_PRENOTAZIONE[codice] ?? getLabelByCodice(lookups?.statiPrenotazione ?? [], codice);
  const [searchParams, setSearchParams] = useSearchParams();
  // Tutti i filtri sono derivati dall'URL (persistono a refresh e back/forward).
  const search = searchParams.get('q') ?? '';
  const channelFilter = searchParams.get('channel') ?? 'all';
  const statiSelezionati = new Set<string>(searchParams.get('stati')?.split(',').filter(Boolean) ?? []);
  const dateFrom = searchParams.get('dateFrom') ?? '';
  const dateTo = searchParams.get('dateTo') ?? '';
  const datePreset = searchParams.get('preset') ?? '';
  // Prenotazioni senza ricevuta / fattura (?documenti=, dalla tabella del grafico ricavi della
  // dashboard): stornate e cancellate escluse, stessa regola del conteggio lato server
  const documentiFilter = searchParams.get('documenti') ?? '';
  const [qInput, setQInput] = useState(searchParams.get('q') ?? '');
  // Input date locali: scrivere l'URL a ogni keystroke rimonterebbe il valore
  // mentre l'utente digita l'anno a mano, azzerando il campo. L'URL si aggiorna onBlur.
  const [dateFromInput, setDateFromInput] = useState(dateFrom);
  const [dateToInput, setDateToInput] = useState(dateTo);
  const [bookings, setBookings] = useState<BookingListItem[]>([]);
  // Paginazione lato server (dimensione pagina dalle impostazioni del tenant)
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [totalElements, setTotalElements] = useState(0);
  const [reloadKey, setReloadKey] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [settings, setSettings] = useState<TenantSettingsDTO | null>(null);
  const [selectedIds, setSelectedIds] = useState<Set<number>>(new Set());
  // Azioni massive sulle prenotazioni selezionate
  const [showGeneraDialog, setShowGeneraDialog] = useState(false);
  // Una data per tipo documento: il backend la verifica contro l'ultimo documento dello stesso tipo e anno
  const [dataFattura, setDataFattura] = useState(() => toLocalISO(new Date()));
  const [dataRicevuta, setDataRicevuta] = useState(() => toLocalISO(new Date()));
  // Righe già caricate (la selezione sopravvive al cambio pagina): servono al conteggio delle
  // fatture che avrebbero data anteriore al check-out, mostrato nel dialog "Genera documenti"
  const righeViste = useRef(new Map<number, { checkoutDate: string; fatturaId?: number; statoPrenotazione?: string }>());
  const [generando, setGenerando] = useState(false);
  const [showEmailDialog, setShowEmailDialog] = useState(false);
  const [showPaeseMancante, setShowPaeseMancante] = useState(false);
  const [emailOggetto, setEmailOggetto] = useState('');
  const [emailTesto, setEmailTesto] = useState('');
  const [inviandoEmail, setInviandoEmail] = useState(false);

  // Aggiorna un singolo parametro URL (replace:true → non riempie la history).
  const updateFilter = useCallback((key: string, value: string | null) => {
    setSearchParams(prev => {
      const next = new URLSearchParams(prev);
      if (value === null || value === '') next.delete(key);
      else next.set(key, value);
      return next;
    }, { replace: true });
  }, [setSearchParams]);

  // Ricerca testuale: input locale fluido + debounce 300ms verso l'URL (e quindi il backend).
  useEffect(() => {
    const t = setTimeout(() => updateFilter('q', qInput.trim() || null), 300);
    return () => clearTimeout(t);
  }, [qInput, updateFilter]);

  // Riallinea l'input al valore URL (refresh / back-forward).
  useEffect(() => { setQInput(search); }, [search]);

  // Riallinea gli input date quando l'URL cambia dall'esterno (preset, X, back/forward).
  useEffect(() => { setDateFromInput(dateFrom); }, [dateFrom]);
  useEffect(() => { setDateToInput(dateTo); }, [dateTo]);

  const today = toLocalISO(new Date());

  useEffect(() => {
    getSettings().then(setSettings).catch(() => { /* soglia di fallback se i settings non caricano */ });
  }, []);

  const penaltyThreshold = settings?.documentWindowDays ?? 12;

  // Filtri, ordinamento (check-in decrescente) e paginazione sono tutti lato server. Al cambio
  // di un filtro si riparte da pagina 0: se si è su un'altra pagina si azzera e il caricamento
  // parte dal render successivo, senza una richiesta inutile sulla pagina vecchia.
  const statiParam = [...statiSelezionati].sort().join(',');
  const filterKey = JSON.stringify([search, channelFilter, statiParam, dateFrom, dateTo, documentiFilter]);
  const prevFilterKey = useRef(filterKey);
  useEffect(() => {
    if (prevFilterKey.current !== filterKey) {
      prevFilterKey.current = filterKey;
      if (page !== 0) { setPage(0); return; }
    }
    let annullato = false;   // risposta superata da una richiesta più recente
    setLoading(true);
    setError(null);
    getBookings({
      stato: statiParam || undefined,
      channel: channelFilter !== 'all' ? channelFilter : undefined,
      search: search || undefined,
      dataFrom: dateFrom || undefined,
      dataTo: dateTo || undefined,
      documenti: documentiFilter || undefined,
      page,
      size: 0,   // dimensione pagina del tenant
    })
      .then(r => {
        if (annullato) return;
        setBookings(r.content);
        r.content.forEach(b => righeViste.current.set(b.id, {
          checkoutDate: b.checkoutDate, fatturaId: b.fatturaId, statoPrenotazione: b.statoPrenotazione,
        }));
        setTotalPages(r.totalPages);
        setTotalElements(r.totalElements);
      })
      .catch(err => { if (!annullato) setError(err.message ?? 'Errore nel caricamento'); })
      .finally(() => { if (!annullato) setLoading(false); });
    return () => { annullato = true; };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- i filtri sono tutti in filterKey
  }, [filterKey, page, reloadKey]);

  const visible = bookings;
  const allSelected = visible.length > 0 && visible.every(b => selectedIds.has(b.id));
  // Selezionate elaborabili da generaBatch() (stato noto e non stornata/cancelled), senza fattura
  // non annullata, con check-out successivo alla data fattura scelta: stessa condizione
  // dell'avviso DATA_PRECEDE_CHECKOUT (date ISO confrontabili come stringhe). Riga o stato non
  // noti → non contata, per non sovrastimare.
  const fattureAnteCheckout = Array.from(selectedIds).filter(id => {
    const r = righeViste.current.get(id);
    return !!r && !!r.statoPrenotazione && !STATI_NON_ELABORABILI.includes(r.statoPrenotazione)
      && r.fatturaId == null && !!r.checkoutDate && dataFattura < r.checkoutDate;
  }).length;

  const toggleId = (id: number) => {
    setSelectedIds(prev => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id); else next.add(id);
      return next;
    });
  };

  const toggleAll = () => {
    setSelectedIds(allSelected ? new Set() : new Set(visible.map(b => b.id)));
  };

  // Preset all'indietro: il filtro agisce sulla data di check-in nel periodo appena trascorso.
  const applyPreset = (preset: string) => {
    const oggi = new Date();
    let from = '', to = '';
    switch (preset) {
      case 'oggi': { from = toLocalISO(oggi); to = toLocalISO(oggi); break; }
      case '-7gg': { const d = new Date(oggi); d.setDate(oggi.getDate() - 7); from = toLocalISO(d); to = toLocalISO(oggi); break; }
      case '-14gg': { const d = new Date(oggi); d.setDate(oggi.getDate() - 14); from = toLocalISO(d); to = toLocalISO(oggi); break; }
      case '-30gg': { const d = new Date(oggi); d.setDate(oggi.getDate() - 30); from = toLocalISO(d); to = toLocalISO(oggi); break; }
      default: preset = '';
    }
    setSearchParams(prev => {
      const next = new URLSearchParams(prev);
      if (preset) next.set('preset', preset); else next.delete('preset');
      if (from) next.set('dateFrom', from); else next.delete('dateFrom');
      if (to) next.set('dateTo', to); else next.delete('dateTo');
      return next;
    }, { replace: true });
  };

  const clearDateFilter = () => {
    setSearchParams(prev => {
      const next = new URLSearchParams(prev);
      next.delete('dateFrom'); next.delete('dateTo'); next.delete('preset');
      return next;
    }, { replace: true });
  };

  // Toggle stato nel multi-check. I filtri speciali ("da completare", "da fatturare") sono
  // esclusivi tra loro e con gli stati singoli.
  const toggleStato = (codice: string) => {
    let arr: string[];
    if (codice in FILTRI_SPECIALI) {
      arr = statiSelezionati.has(codice) ? [] : [codice]; // esclusivo
    } else {
      const next = new Set(statiSelezionati);
      Object.keys(FILTRI_SPECIALI).forEach(k => next.delete(k)); // non si combinano con gli stati singoli
      if (next.has(codice)) next.delete(codice); else next.add(codice);
      arr = [...next];
    }
    updateFilter('stati', arr.length ? arr.join(',') : null);
  };

  const statoTriggerLabel = statiSelezionati.size === 0
    ? 'Tutti gli stati'
    : statiSelezionati.size === 1
      ? (FILTRI_SPECIALI[[...statiSelezionati][0]] ?? getStatusLabel([...statiSelezionati][0]))
      : `${statiSelezionati.size} stati`;

  // Riepilogo di un'azione massiva: conteggi nel titolo, primi 5 scarti nel testo
  const mostraRisultato = (titolo: string, res: BatchRisultato) => {
    const avvisi = res.avvisi ?? [];
    toast({
      title: titolo,
      description: res.dettagliScartati.length > 0 || avvisi.length > 0
        ? <div className="whitespace-pre-line text-xs">
            {avvisi.map(a => `⚠ ${a}`).join('\n')}
            {avvisi.length > 0 && res.dettagliScartati.length > 0 ? '\n' : ''}
            {res.dettagliScartati.slice(0, 5).join('\n')}
            {res.dettagliScartati.length > 5 ? `\n… e altri ${res.dettagliScartati.length - 5}` : ''}
          </div>
        : undefined,
      variant: res.scartati > 0 && res.elaborati === 0 ? 'destructive' : 'default',
    });
  };

  const handleGeneraBatch = async () => {
    setGenerando(true);
    try {
      const res = await generaDocumentiBatch(Array.from(selectedIds), dataFattura, dataRicevuta);
      mostraRisultato(`Elaborati: ${res.elaborati} — Scartati: ${res.scartati}`, res);
      setShowGeneraDialog(false);
      setSelectedIds(new Set());
      setReloadKey(k => k + 1);
    } catch (err) {
      toast({ title: 'Errore', description: (err as Error).message, variant: 'destructive' });
    } finally {
      setGenerando(false);
    }
  };

  // All'apertura oggetto e testo partono da quelli predefiniti del tenant
  const apriEmailDialog = () => {
    setEmailOggetto(oggettoEmailIniziale(settings));
    setEmailTesto(settings?.emailTestoPredefinito ?? '');
    setShowEmailDialog(true);
  };

  const handleInviaEmailBatch = async () => {
    setInviandoEmail(true);
    try {
      const res = await inviaEmailBatch(Array.from(selectedIds), emailOggetto, emailTesto);
      mostraRisultato(`Inviate: ${res.elaborati} — Non inviate: ${res.scartati}`, res);
      setShowEmailDialog(false);
      setSelectedIds(new Set());
    } catch (err) {
      toast({ title: 'Errore', description: (err as Error).message, variant: 'destructive' });
    } finally {
      setInviandoEmail(false);
    }
  };

  const handleDeleteSelected = async () => {
    const ids = Array.from(selectedIds);
    const msg = `Eliminare ${ids.length} booking e tutti i dati collegati (documenti, ritenute, liquidazioni)? Operazione irreversibile.`;
    if (!window.confirm(msg)) return;
    let ok = 0;
    for (const id of ids) {
      try {
        await deleteBooking(id);
        ok++;
      } catch (err) {
        toast({ title: 'Errore eliminazione', description: `Booking #${id}: ${(err as Error).message}`, variant: 'destructive' });
      }
    }
    if (ok > 0) toast({ title: 'Eliminazione completata', description: `${ok} booking eliminati` });
    setSelectedIds(new Set());
    setReloadKey(k => k + 1);
  };

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold">Prenotazioni</h1>
          <p className="text-sm text-muted-foreground">{loading ? 'Caricamento…' : `${totalElements} prenotazioni trovate`}</p>
        </div>
        <div className="flex items-center gap-2">
          {searchParams.toString() !== '' && (
            <Button size="sm" variant="outline" className="gap-2"
              onClick={() => { setSearchParams(new URLSearchParams(), { replace: true }); setQInput(''); }}>
              <X className="h-4 w-4" /> Reset filtri
            </Button>
          )}
          <Button size="sm" variant="outline" className="gap-2" onClick={() => setShowPaeseMancante(true)}>
            <Globe className="h-4 w-4" /> Stranieri senza paese
          </Button>
          <Button size="sm" variant="outline" className="gap-2" onClick={() => navigate('/bookings/new')}>
            <Plus className="h-4 w-4" /> Nuova prenotazione
          </Button>
          <Button size="sm" className="gap-2" onClick={() => navigate('/import/bookings')}>
            <Upload className="h-4 w-4" /> Import
          </Button>
        </div>
      </div>

      {/* Filters */}
      <Card>
        <CardContent className="p-4">
          <div className="flex flex-wrap gap-3">
            <div className="relative flex-1 min-w-[200px]">
              <Search className="absolute left-3 top-1/2 -translate-y-1/2 h-4 w-4 text-muted-foreground" />
              <Input placeholder="Cerca ospite, immobile, ID..." value={qInput} onChange={e => setQInput(e.target.value)} className="pl-9" />
            </div>
            <Popover>
              <PopoverTrigger asChild>
                <Button variant="outline" className="w-[200px] justify-between font-normal">
                  <span className="flex items-center gap-2 truncate">
                    <Filter className="h-3.5 w-3.5 shrink-0" />
                    {statoTriggerLabel}
                  </span>
                  <ChevronDown className="h-4 w-4 opacity-50 shrink-0" />
                </Button>
              </PopoverTrigger>
              <PopoverContent className="w-[240px] p-2" align="start">
                <div
                  role="button"
                  tabIndex={0}
                  className="flex w-full items-center gap-2 rounded px-2 py-1.5 text-sm hover:bg-accent cursor-pointer"
                  onClick={() => toggleStato('da_completare')}
                  onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); toggleStato('da_completare'); } }}
                >
                  <Checkbox checked={statiSelezionati.has('da_completare')} className="pointer-events-none" />
                  <span className="flex-1 text-left">Da completare</span>
                  <span className="h-2.5 w-2.5 rounded-full bg-muted-foreground" />
                </div>
                <div
                  role="button"
                  tabIndex={0}
                  className="flex w-full items-center gap-2 rounded px-2 py-1.5 text-sm hover:bg-accent cursor-pointer"
                  title="Check-out passato, senza fattura PM (anche con ricevuta già emessa)"
                  onClick={() => toggleStato('da_fatturare')}
                  onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); toggleStato('da_fatturare'); } }}
                >
                  <Checkbox checked={statiSelezionati.has('da_fatturare')} className="pointer-events-none" />
                  <span className="flex-1 text-left">Da fatturare</span>
                  <span className="h-2.5 w-2.5 rounded-full bg-warning" />
                </div>
                <div className="my-1 h-px bg-border" />
                {STATO_OPTIONS.map(opt => (
                  <div
                    key={opt.codice}
                    role="button"
                    tabIndex={0}
                    className="flex w-full items-center gap-2 rounded px-2 py-1.5 text-sm hover:bg-accent cursor-pointer"
                    onClick={() => toggleStato(opt.codice)}
                    onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); toggleStato(opt.codice); } }}
                  >
                    <Checkbox checked={statiSelezionati.has(opt.codice)} className="pointer-events-none" />
                    <span className="flex-1 text-left">{opt.label}</span>
                    <Badge variant="outline" className={`${statusColors[opt.codice]} text-[10px] px-1.5`}>&nbsp;</Badge>
                  </div>
                ))}
                {statiSelezionati.size > 0 && (
                  <>
                    <div className="my-1 h-px bg-border" />
                    <button
                      type="button"
                      className="w-full rounded px-2 py-1.5 text-sm text-muted-foreground hover:bg-accent text-left"
                      onClick={() => updateFilter('stati', null)}
                    >
                      Deseleziona tutto
                    </button>
                  </>
                )}
              </PopoverContent>
            </Popover>
            <Select value={channelFilter} onValueChange={(value) => updateFilter('channel', value === 'all' ? null : value)}>
              <SelectTrigger className="w-[140px]">
                <SelectValue placeholder="Canale" />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value="all">Tutti i canali</SelectItem>
                {lookups?.canaliOta.filter(c => c.attivo).map(c => (
                  <SelectItem key={c.codice} value={c.codice}>{c.descrizione}</SelectItem>
                ))}
              </SelectContent>
            </Select>
          </div>

          {/* Seconda riga: filtro per data check-in/check-out */}
          <div className="flex flex-wrap items-center gap-3 mt-3 pt-3 border-t">
            <div className="flex items-center gap-2">
              <span className="text-sm text-muted-foreground">Dal</span>
              <Input
                type="date"
                value={dateFromInput}
                onChange={e => setDateFromInput(e.target.value)}
                onBlur={e => {
                  if (e.target.value !== dateFrom) {
                    // Una sola setSearchParams: due updateFilter consecutivi si annullerebbero
                    // (react-router passa allo updater il searchParams del render corrente).
                    setSearchParams(prev => {
                      const next = new URLSearchParams(prev);
                      if (e.target.value) next.set('dateFrom', e.target.value);
                      else next.delete('dateFrom');
                      next.delete('preset');
                      return next;
                    }, { replace: true });
                  }
                }}
                className="w-[150px]"
              />
              <span className="text-sm text-muted-foreground">Al</span>
              <Input
                type="date"
                value={dateToInput}
                onChange={e => setDateToInput(e.target.value)}
                onBlur={e => {
                  if (e.target.value !== dateTo) {
                    setSearchParams(prev => {
                      const next = new URLSearchParams(prev);
                      if (e.target.value) next.set('dateTo', e.target.value);
                      else next.delete('dateTo');
                      next.delete('preset');
                      return next;
                    }, { replace: true });
                  }
                }}
                className="w-[150px]"
              />
              {(dateFrom || dateTo) && (
                <Button variant="ghost" size="icon" className="h-8 w-8" title="Azzera filtro date" onClick={clearDateFilter}>
                  <X className="h-4 w-4" />
                </Button>
              )}
            </div>
            <div className="flex items-center gap-2">
              {[
                { key: 'oggi', label: 'Oggi' },
                { key: '-7gg', label: '-7gg' },
                { key: '-14gg', label: '-14gg' },
                { key: '-30gg', label: '-30gg' },
              ].map(p => (
                <Button
                  key={p.key}
                  variant={datePreset === p.key ? 'default' : 'outline'}
                  size="sm"
                  className="h-7 text-xs"
                  onClick={() => applyPreset(p.key)}
                >
                  {p.label}
                </Button>
              ))}
            </div>
          </div>

          {/* Badge degli stati selezionati con X per rimozione singola; chip del filtro documenti */}
          {(statiSelezionati.size > 0 || documentiFilter) && (
            <div className="flex flex-wrap items-center gap-2 mt-3 pt-3 border-t">
              {documentiFilter && (
                <Badge variant="outline" className="bg-warning/10 text-warning gap-1">
                  {etichettaDocumenti(documentiFilter)}
                  <button type="button" aria-label="Rimuovi filtro documenti"
                    onClick={() => updateFilter('documenti', null)} className="ml-0.5 hover:opacity-70">
                    <X className="h-3 w-3" />
                  </button>
                </Badge>
              )}
              {[...statiSelezionati].map(codice => {
                const label = FILTRI_SPECIALI[codice] ?? getStatusLabel(codice);
                const cls = codice === 'da_completare' ? 'bg-muted text-muted-foreground'
                  : codice === 'da_fatturare' ? 'bg-warning/10 text-warning' : statusColors[codice];
                return (
                  <Badge key={codice} variant="outline" className={`${cls} gap-1`}>
                    {label}
                    <button type="button" onClick={() => toggleStato(codice)} className="ml-0.5 hover:opacity-70">
                      <X className="h-3 w-3" />
                    </button>
                  </Badge>
                );
              })}
            </div>
          )}
        </CardContent>
      </Card>

      {/* Barra azioni selezione: azioni massive + eliminazione */}
      {selectedIds.size > 0 && (
        <div className="flex flex-wrap items-center gap-3 rounded-md border bg-muted/40 p-3">
          <span className="text-sm font-medium">{selectedIds.size} selezionati</span>
          <Button variant="outline" size="sm" className="gap-1" onClick={() => setShowGeneraDialog(true)}>
            <FileText className="h-4 w-4" /> Genera documenti
          </Button>
          <Button variant="outline" size="sm" className="gap-1" onClick={apriEmailDialog}>
            <Send className="h-4 w-4" /> Invia email ospiti
          </Button>
          <Button variant="destructive" size="sm" className="gap-2" onClick={handleDeleteSelected}>
            <Trash2 className="h-4 w-4" /> Elimina selezionati
          </Button>
          <Button variant="ghost" size="sm" onClick={() => setSelectedIds(new Set())}>
            Annulla selezione
          </Button>
        </div>
      )}

      <StranieriSenzaPaeseDialog
        open={showPaeseMancante}
        onClose={() => setShowPaeseMancante(false)}
        onApplicato={() => setReloadKey(k => k + 1)}
      />

      <Dialog open={showGeneraDialog} onOpenChange={open => { if (!generando) setShowGeneraDialog(open); }}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Genera documenti</DialogTitle>
            <DialogDescription>
              Verranno generati i documenti mancanti (fattura PM e ricevuta) per le {selectedIds.size} prenotazioni
              selezionate. Quelle non idonee verranno scartate.
            </DialogDescription>
          </DialogHeader>
          <div className="grid grid-cols-2 gap-3">
            <div className="space-y-2">
              <Label>Data fattura</Label>
              <Input type="date" value={dataFattura} max={toLocalISO(new Date())} onChange={e => setDataFattura(e.target.value)} />
            </div>
            <div className="space-y-2">
              <Label>Data ricevuta</Label>
              <Input type="date" value={dataRicevuta} max={toLocalISO(new Date())} onChange={e => setDataRicevuta(e.target.value)} />
            </div>
          </div>
          <p className="text-xs text-muted-foreground">
            Una data anteriore all'ultimo documento dello stesso tipo scarta la prenotazione (motivo nel riepilogo).
          </p>
          {fattureAnteCheckout > 0 && (
            <p className="flex items-center gap-1 text-xs text-warning">
              <AlertTriangle className="h-3.5 w-3.5 shrink-0" />
              {fattureAnteCheckout} {fattureAnteCheckout === 1 ? 'fattura avrà' : 'fatture avranno'} data anteriore al check-out
            </p>
          )}
          <DialogFooter>
            <Button variant="outline" onClick={() => setShowGeneraDialog(false)} disabled={generando}>Annulla</Button>
            <Button onClick={handleGeneraBatch} disabled={generando || !dataFattura || !dataRicevuta}>
              {generando ? 'Generazione...' : 'Genera documenti'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <Dialog open={showEmailDialog} onOpenChange={open => { if (!inviandoEmail) setShowEmailDialog(open); }}>
        <DialogContent className="max-w-lg">
          <DialogHeader>
            <DialogTitle>Invia email documenti</DialogTitle>
            <DialogDescription>
              Verranno inviate le email agli ospiti delle {selectedIds.size} prenotazioni selezionate
              che hanno fattura, ricevuta e email ospite.
            </DialogDescription>
          </DialogHeader>
          <div className="space-y-3">
            <div className="space-y-1">
              <Label>Oggetto *</Label>
              <Input value={emailOggetto} onChange={e => setEmailOggetto(e.target.value)}
                placeholder="Documenti del suo soggiorno" />
            </div>
            <div className="space-y-1">
              <Label>Testo</Label>
              <Textarea value={emailTesto} onChange={e => setEmailTesto(e.target.value)} rows={6} />
            </div>
          </div>
          <DialogFooter>
            <Button variant="outline" onClick={() => setShowEmailDialog(false)} disabled={inviandoEmail}>Annulla</Button>
            <Button onClick={handleInviaEmailBatch} disabled={inviandoEmail || !emailOggetto.trim()}>
              {inviandoEmail ? 'Invio in corso...' : 'Invia email'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {/* Table */}
      <Card>
        <CardContent className="p-0">
          {loading && (
            <div className="p-6 text-center text-sm text-muted-foreground">Caricamento...</div>
          )}
          {error && (
            <div className="p-6 text-center text-sm text-destructive">{error}</div>
          )}
          {!loading && !error && (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead className="w-10">
                    <Checkbox checked={allSelected} onCheckedChange={toggleAll} aria-label="Seleziona tutti" />
                  </TableHead>
                  <TableHead>ID / Canale</TableHead>
                  <TableHead>Ospite</TableHead>
                  <TableHead>Immobile</TableHead>
                  <TableHead>Proprietario</TableHead>
                  <TableHead>Check-in</TableHead>
                  <TableHead>Check-out</TableHead>
                  <TableHead className="text-right">Notti</TableHead>
                  <TableHead className="text-right">Lordo €</TableHead>
                  <TableHead className="text-right text-xs text-muted-foreground font-normal whitespace-nowrap">Netto OW €</TableHead>
                  <TableHead className="text-right text-xs text-muted-foreground font-normal whitespace-nowrap">Netto PM €</TableHead>
                  <TableHead className="text-center text-xs text-muted-foreground font-normal">Italiano</TableHead>
                  <TableHead>Stato</TableHead>
                  <TableHead className="w-10"></TableHead>
                  <TableHead className="text-xs text-muted-foreground font-normal">PDF</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {visible.map(b => {
                  const checkoutDate = new Date(b.checkoutDate);
                  const todayDate = new Date(today);
                  const daysSinceCheckout = Math.floor((todayDate.getTime() - checkoutDate.getTime()) / (1000 * 60 * 60 * 24));
                  const isOverdue = daysSinceCheckout > 0 && !isFinalStatus(b.statoPrenotazione);
                  const isPenalty = daysSinceCheckout > penaltyThreshold && isOverdue;
                  const channelKey = (b.channelName ?? '').toLowerCase();

                  return (
                    <TableRow key={b.id} className={`cursor-pointer ${isPenalty ? 'bg-destructive/8 hover:bg-destructive/12' : isOverdue ? 'bg-warning/6 hover:bg-warning/10' : ''}`} onClick={() => navigate(`/bookings/${b.id}`)}>
                      <TableCell onClick={(e) => e.stopPropagation()}>
                        <Checkbox
                          checked={selectedIds.has(b.id)}
                          onCheckedChange={() => toggleId(b.id)}
                          aria-label={`Seleziona booking ${b.id}`}
                        />
                      </TableCell>
                      <TableCell>
                        <div>
                          <p className="text-xs font-mono text-muted-foreground">{b.externalBookingId}</p>
                          {b.channelName && (
                            <Badge variant="outline" className={`text-[10px] mt-0.5 ${channelColors[channelKey] || ''}`}>
                              {b.channelName}
                            </Badge>
                          )}
                        </div>
                      </TableCell>
                      <TableCell className="font-medium text-sm">{b.guestName}</TableCell>
                      <TableCell className="text-sm">{b.propertyName}</TableCell>
                      <TableCell className="text-sm">
                        {b.ownerName && b.fkOwnerId ? (
                          <button
                            type="button"
                            className="text-primary hover:underline"
                            title="Vedi i documenti di questo proprietario"
                            onClick={(e) => { e.stopPropagation(); navigate(`/documents?ownerId=${b.fkOwnerId}`); }}
                          >
                            {b.ownerName}
                          </button>
                        ) : (
                          '—'
                        )}
                      </TableCell>
                      <TableCell className="text-sm">{b.checkinDate}</TableCell>
                      <TableCell className="text-sm">{b.checkoutDate}</TableCell>
                      <TableCell className="text-right text-sm">{b.nights}</TableCell>
                      <TableCell className="text-right text-sm font-medium">
                        <div className="flex flex-col">
                          <span>€{b.grossAmount.toLocaleString('it-IT')}</span>
                          {/* Tassa già dentro il lordo: la si segnala perché non è reddito
                              del proprietario e viene scorporata dalla base dello split. */}
                          {b.touristTaxIncludedInGross && (b.touristTaxAmount ?? 0) > 0 && (
                            <span className="text-xs font-normal text-muted-foreground">
                              di cui €{b.touristTaxAmount!.toLocaleString('it-IT')} tassa sogg.
                            </span>
                          )}
                        </div>
                      </TableCell>
                      <TableCell className="text-right text-sm tabular-nums">
                        {b.ownerNetAmount != null ? fmtEur(b.ownerNetAmount) : '—'}
                      </TableCell>
                      <TableCell className="text-right text-sm tabular-nums">
                        {b.pmNetAmount != null && b.pmNetAmount > 0 ? fmtEur(b.pmNetAmount) : '—'}
                      </TableCell>
                      <TableCell className="text-center text-sm whitespace-nowrap">
                        {b.paeseMancante ? (
                          <Tooltip>
                            <TooltipTrigger asChild>
                              <span className="text-warning">No 🌍 ?</span>
                            </TooltipTrigger>
                            <TooltipContent>Paese non indicato: invio SDI bloccato</TooltipContent>
                          </Tooltip>
                        ) : isItaliano(b.guestCountry) ? 'Sì 🇮🇹'
                          : isEstero(b.guestCountry) ? `No 🌍${b.guestPaeseIso ? ` ${b.guestPaeseIso}` : ''}` : '—'}
                      </TableCell>
                      <TableCell>
                        <div className="flex items-center gap-1.5">
                          {isPenalty && <AlertTriangle className="h-3.5 w-3.5 text-destructive flex-shrink-0" />}
                          <Badge variant="outline" className={
                            isPenalty ? 'bg-destructive/15 text-destructive border-destructive/30' :
                            isOverdue ? statusColors[b.statoPrenotazione] :
                            statusColors[b.statoPrenotazione]
                          }>
                            {isPenalty ? `${daysSinceCheckout}gg - PENALE` : isOverdue ? `${daysSinceCheckout}gg - Scaduta` : getStatusLabel(b.statoPrenotazione)}
                          </Badge>
                        </div>
                      </TableCell>
                      <TableCell>
                        <Button variant="ghost" size="icon" className="h-7 w-7">
                          <Eye className="h-3.5 w-3.5" />
                        </Button>
                      </TableCell>
                      {/* Download PDF dei documenti emessi (non annullati); il clic non apre il booking */}
                      <TableCell onClick={e => e.stopPropagation()}>
                        <div className="flex items-center gap-1">
                          {([
                            { id: b.fatturaId, numero: b.fatturaNumber, Icon: FileText, cls: 'text-muted-foreground hover:text-foreground' },
                            { id: b.ricevutaId, numero: b.ricevutaNumber, Icon: Receipt, cls: 'text-muted-foreground hover:text-foreground' },
                            { id: b.ndcId, numero: b.ndcNumber, Icon: FileX, cls: 'text-destructive hover:text-destructive/80' },
                          ]).filter(d => d.id != null).map(({ id, numero, Icon, cls }) => (
                            <Tooltip key={id}>
                              <TooltipTrigger asChild>
                                <button
                                  type="button"
                                  aria-label={`Scarica PDF ${numero ?? ''}`}
                                  onClick={() => {
                                    downloadDocumentPdf(id!, numero ?? String(id)).catch(err => toast({
                                      title: 'Errore download PDF',
                                      description: err instanceof Error ? err.message : 'Errore imprevisto',
                                      variant: 'destructive',
                                    }));
                                  }}
                                  className={cls}
                                >
                                  <Icon className="h-3.5 w-3.5" />
                                </button>
                              </TooltipTrigger>
                              <TooltipContent>{numero}</TooltipContent>
                            </Tooltip>
                          ))}
                        </div>
                      </TableCell>
                    </TableRow>
                  );
                })}
              </TableBody>
            </Table>
          )}
          {!loading && !error && (
            <Paginazione page={page} totalPages={totalPages} totalElements={totalElements}
              etichetta="prenotazioni" onPageChange={setPage} />
          )}
        </CardContent>
      </Card>
    </div>
  );
};

export default BookingsList;
