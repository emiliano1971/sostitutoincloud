import { useState, useEffect } from 'react';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import {
  CalendarDays, FileText, Receipt, AlertTriangle, TrendingUp,
  CreditCard, Upload, ArrowRight, AlertCircle, Info, Loader2, Send,
  Hourglass, CheckCircle2, XCircle, AlarmClock, type LucideIcon,
} from 'lucide-react';
import { getDashboard, type DashboardDTO, type SdiKoDTO, type SdiRiepilogoDTO } from '@/api/dashboardApi';
import { cn } from '@/lib/utils';
import { BarChart, Bar, XAxis, YAxis, CartesianGrid, Tooltip, ResponsiveContainer, Legend } from 'recharts';
import { useNavigate } from 'react-router-dom';

/** Card KPI della dashboard. */
interface Kpi {
  label: string;
  value: number | string;
  icon: LucideIcon;
  color: string;
  valueColor?: string;
  hint?: string;
  href?: string;
}

/** Data locale dd/mm/yyyy da yyyy-MM-dd o da un timestamp ISO. */
const dataIt = (iso?: string) =>
  iso ? new Date(iso.length === 10 ? `${iso}T00:00:00` : iso).toLocaleDateString('it-IT') : '—';

/** "1 giorno lav." / "3 giorni lav." con l'unità decisa dal server (TermineReinvioSdi). */
const giorni = (n: number, unita: string) => `${n} ${n === 1 ? unita.replace('giorni', 'giorno') : unita}`;

/** Testo del termine di reinvio di una riga KO (solo scarti con data). */
const testoTermine = (k: SdiKoDTO, unita: string): string | null => {
  if (k.giorniRimanenti == null) return null;
  if (k.giorniRimanenti < 0) return 'Termine superato';
  if (k.giorniRimanenti === 0) return 'Scade oggi';
  return `scade tra ${giorni(k.giorniRimanenti, unita)}`;
};

/** Descrizione breve di una riga KO: codice di scarto o errore di generazione. */
const motivoKo = (k: SdiKoDTO) => (k.stato === 'error' ? 'errore di generazione' : (k.codiceErrore ?? 'scarto'));

/**
 * Card "Esito KO": rifiutati SDI + errori di invio, in forma sintetica (l'elenco è nella
 * fascia ElencoKo sotto la riga). Con zero scarti è neutra; con scarti pulsa in modo lieve;
 * con un termine vicino o superato pulsa in modo marcato, con sveglia e testo urgente.
 * Animazioni solo con motion-safe: con prefers-reduced-motion restano bordo, icona e testo.
 */
const CardEsitoKo = ({ sdi, onApriLista }: {
  sdi: SdiRiepilogoDTO;
  onApriLista: () => void;
}) => {
  const zero = sdi.ko === 0;
  const urgente = sdi.koUrgenti > 0;
  // Il server ordina koElenco per urgenza: il primo è il più urgente
  const primo = sdi.koElenco[0];
  const termine = primo ? testoTermine(primo, sdi.unitaGiorni) : null;
  return (
    <Card
      className={cn(
        'cursor-pointer transition-colors hover:bg-muted/50',
        !zero && !urgente && 'border-destructive/60 motion-safe:animate-pulse-lieve',
        urgente && 'border-destructive border-2 motion-safe:animate-pulse-marcato',
      )}
      onClick={onApriLista}
      role="link"
      aria-label={`Esito KO: ${sdi.ko} documenti${urgente ? `, ${sdi.koUrgenti} con termine di reinvio vicino o superato` : ''}`}
    >
      <CardContent className="p-4">
        <div className="flex items-center justify-between mb-2">
          <XCircle className={cn('h-5 w-5', zero ? 'text-muted-foreground' : 'text-destructive')} />
          {urgente && (
            <span className="flex items-center gap-1 rounded-full bg-destructive px-2 py-0.5 text-xs font-medium text-destructive-foreground">
              <AlarmClock className="h-3.5 w-3.5" />
              {sdi.koUrgenti} in scadenza
            </span>
          )}
        </div>
        <p className={cn('text-2xl font-bold', zero ? 'text-foreground' : 'text-destructive')}>{sdi.ko}</p>
        <p className="text-xs text-muted-foreground">Esito KO</p>
        {zero ? (
          <p className="text-xs text-muted-foreground/70 mt-1">Nessuno scarto né errore di invio</p>
        ) : (
          <>
            <p className="mt-1 flex items-center gap-1 text-xs font-medium text-destructive">
              <AlertCircle className="h-3.5 w-3.5 shrink-0" /> Da correggere e reinviare
            </p>
            {primo && (
              <p className={cn('mt-1 text-xs', primo.urgente ? 'font-semibold text-destructive' : 'text-muted-foreground')}>
                {primo.urgente && <AlarmClock className="mr-0.5 inline h-3 w-3 align-[-2px]" />}
                <span className="font-mono">{primo.documentNumber}</span>
                {' · '}
                {termine
                  ? <>{termine}{primo.scadenza && ` (${dataIt(primo.scadenza).slice(0, 5)})`}</>
                  : motivoKo(primo)}
              </p>
            )}
          </>
        )}
      </CardContent>
    </Card>
  );
};

/**
 * Fascia a tutta larghezza sotto la riga "Fatturazione elettronica", solo con scarti:
 * al massimo 5 righe (prima le più urgenti) con link al dettaglio, "e altri N" verso la lista.
 */
const ElencoKo = ({ sdi, onApriLista, onApriDocumento }: {
  sdi: SdiRiepilogoDTO;
  onApriLista: () => void;
  onApriDocumento: (id: number) => void;
}) => {
  const altri = sdi.ko - sdi.koElenco.length;
  return (
    <Card className="border-destructive/40">
      <CardContent className="p-4">
        <p className="mb-2 flex items-center gap-1.5 text-sm font-medium text-destructive">
          <XCircle className="h-4 w-4 shrink-0" /> Documenti da correggere e reinviare
        </p>
        <ul className="divide-y">
          {sdi.koElenco.map(k => {
            const termine = testoTermine(k, sdi.unitaGiorni);
            return (
              <li key={k.documentId}>
                <button
                  type="button"
                  className="flex w-full flex-wrap items-baseline gap-x-2 gap-y-0.5 rounded px-1 py-1.5 text-left text-xs hover:bg-destructive/10"
                  onClick={() => onApriDocumento(k.documentId)}
                  title="Apri il dettaglio del documento"
                >
                  <span>
                    <span className="font-mono font-medium">{k.documentNumber}</span>
                    {k.tipoDocumento === 'nota_credito' && <span className="text-muted-foreground"> (NC)</span>}
                  </span>
                  <span>{motivoKo(k)}</span>
                  <span className="text-muted-foreground">
                    {dataIt(k.dataScarto)}
                    {k.giorniTrascorsi != null && ` (${giorni(k.giorniTrascorsi, sdi.unitaGiorni)} fa)`}
                  </span>
                  {termine && (
                    <span className={cn(k.urgente ? 'font-semibold text-destructive' : 'text-muted-foreground')}>
                      {k.urgente && <AlarmClock className="mr-0.5 inline h-3 w-3 align-[-2px]" />}
                      {termine}
                      {k.scadenza && ` (${dataIt(k.scadenza)})`}
                    </span>
                  )}
                </button>
              </li>
            );
          })}
        </ul>
        <div className="mt-2 flex flex-wrap items-center justify-between gap-2">
          <p className="text-xs text-muted-foreground/70">
            Termine di reinvio: {giorni(sdi.giorniTermine, sdi.unitaGiorni)} dallo scarto
          </p>
          {altri > 0 && (
            <Button variant="ghost" size="sm" className="h-7 gap-1 text-xs" onClick={onApriLista}>
              e altri {altri} <ArrowRight className="h-3 w-3" />
            </Button>
          )}
        </div>
      </CardContent>
    </Card>
  );
};

const TenantDashboard = () => {
  const navigate = useNavigate();
  const [dashboard, setDashboard] = useState<DashboardDTO | null>(null);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    getDashboard()
      .then(setDashboard)
      .catch(err => setError(err.message))
      .finally(() => setIsLoading(false));
  }, []);

  const fmt = (v: number) => `€${v.toLocaleString('it-IT', { minimumFractionDigits: 0 })}`;

  // Card "Da inviare SDI": nella riga "Fatturazione elettronica" per il tenant_admin, altrimenti
  // nella riga principale. Fatture PM e NDC: il link filtra entrambi i tipi (non le ricevute).
  const cardDaInviare: Kpi | null = !dashboard ? null : dashboard.sdiAbilitato === false
    ? { label: 'Fatture da inviare SDI', value: 0, icon: Send, color: 'text-muted-foreground',
        valueColor: 'text-muted-foreground', hint: 'SDI disabilitato' }
    : { label: 'Fatture da inviare SDI', value: dashboard.fattureDaInviareSDI, icon: Send, color: 'text-amber-500',
        valueColor: 'text-amber-600', hint: 'Fatture PM e NDC pronte per la trasmissione',
        href: '/documents?stato=ready&tipo=fattura,nota_credito' };
  const sdi = dashboard?.sdi;

  const kpis: Kpi[] = dashboard ? [
    { label: 'Prenotazioni da Completare', value: dashboard.bookingsDaCompletare, icon: CalendarDays, color: 'text-primary' },
    { label: 'Ricavi Mese Corrente', value: fmt(dashboard.ricaviMeseCorrente), icon: TrendingUp, color: 'text-success' },
    { label: 'Prenotazioni da fatturare', value: dashboard.prenotazioniDaFatturare, icon: FileText, color: 'text-warning',
      hint: 'Check-out passato, senza fattura PM (anche con ricevuta già emessa)', href: '/bookings?stati=da_fatturare' },
    // SDI disabilitato per il tenant: card a 0, senza link, con il motivo al posto del suggerimento
    ...(!sdi && cardDaInviare ? [cardDaInviare] : []),
    { label: 'F24 da Generare', value: dashboard.f24DaGenerare, icon: CreditCard, color: 'text-destructive', href: '/f24' },
  ] : [];

  const alerts = dashboard ? [
    ...(dashboard.bookingsInPenale > 0 ? [{
      id: 'penale',
      type: 'error' as const,
      message: `${dashboard.bookingsInPenale} prenotazioni in penale (checkout scaduto da oltre 12 giorni)`,
      action: 'Vedi prenotazioni',
      url: '/bookings',
    }] : []),
    ...(dashboard.bookingsDaCompletare > 0 ? [{
      id: 'daCompletare',
      type: 'warning' as const,
      message: `${dashboard.bookingsDaCompletare} prenotazioni con checkout passato da completare`,
      action: 'Vedi prenotazioni',
      url: '/bookings',
    }] : []),
    // Esiti SDI fermi in non_abbinati (solo tenant_admin): nessuna pagina dedicata, si
    // applicano dal dettaglio del documento
    ...(sdi && sdi.nonAbbinati > 0 ? [{
      id: 'sdiNonAbbinati',
      type: 'warning' as const,
      message: `${sdi.nonAbbinati} ${sdi.nonAbbinati === 1 ? 'esito SDI non abbinato' : 'esiti SDI non abbinati'}`
        + ` (il più recente del ${dataIt(sdi.nonAbbinatiUltimo)}): si applicano dal dettaglio del documento,`
        + ' sezione Esito SDI.',
      action: undefined,
      url: '',
    }] : []),
    ...(dashboard.f24DaGenerare > 0 ? [{
      id: 'f24',
      type: 'info' as const,
      message: `${dashboard.f24DaGenerare} F24 da generare`,
      action: 'Vedi F24',
      url: '/f24',
    }] : []),
  ] : [];

  const alertIcons = { warning: AlertTriangle, error: AlertCircle, info: Info };
  const alertColors = {
    warning: 'bg-warning/10 border-warning/20 text-warning',
    error: 'bg-destructive/10 border-destructive/20 text-destructive',
    info: 'bg-primary/10 border-primary/20 text-primary',
  };

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold text-foreground">Dashboard</h1>
          <p className="text-sm text-muted-foreground">Riepilogo attività</p>
        </div>
        <Button size="sm" className="gap-2" onClick={() => navigate('/import/bookings')}>
          <Upload className="h-4 w-4" /> Import
        </Button>
      </div>

      {isLoading ? (
        <div className="flex items-center justify-center py-20 gap-2 text-muted-foreground">
          <Loader2 className="h-5 w-5 animate-spin" />
          <span>Caricamento dashboard…</span>
        </div>
      ) : error ? (
        <div className="flex items-center justify-center py-20 gap-2 text-destructive">
          <AlertCircle className="h-5 w-5" />
          <span>{error}</span>
        </div>
      ) : (
        <>
          {/* KPIs */}
          <div className={cn('grid grid-cols-1 sm:grid-cols-2 gap-4', kpis.length >= 5 ? 'lg:grid-cols-5' : 'lg:grid-cols-4')}>
            {kpis.map(kpi => (
              <Card
                key={kpi.label}
                className={kpi.href ? 'cursor-pointer transition-colors hover:bg-muted/50' : undefined}
                onClick={kpi.href ? () => navigate(kpi.href!) : undefined}
              >
                <CardContent className="p-4">
                  <div className="flex items-center justify-between mb-2">
                    <kpi.icon className={`h-5 w-5 ${kpi.color}`} />
                  </div>
                  <p className={`text-2xl font-bold ${kpi.valueColor ?? 'text-foreground'}`}>{kpi.value}</p>
                  <p className="text-xs text-muted-foreground">{kpi.label}</p>
                  {kpi.hint && <p className="text-xs text-muted-foreground/70 mt-1">{kpi.hint}</p>}
                </CardContent>
              </Card>
            ))}
          </div>

          {/* Fatturazione elettronica (solo tenant_admin: il backend manda "sdi" solo a lui).
              Visibile anche con SDI disabilitato: ci sono documenti inviati a mano. */}
          {sdi && cardDaInviare && (
            <div className="space-y-2">
              <h2 className="text-sm font-semibold text-muted-foreground">Fatturazione elettronica</h2>
              <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
                {([
                  cardDaInviare,
                  { label: 'In attesa di esito', value: sdi.inAttesa, icon: Hourglass, color: 'text-primary',
                    hint: [
                      sdi.inAttesaPiuVecchioGiorni != null
                        ? `Il più vecchio da ${sdi.inAttesaPiuVecchioGiorni} ${sdi.inAttesaPiuVecchioGiorni === 1 ? 'giorno' : 'giorni'}` : null,
                      sdi.inAttesaManuali > 0
                        ? `di cui ${sdi.inAttesaManuali} ${sdi.inAttesaManuali === 1 ? 'inviato' : 'inviati'} fuori dall'app: l'esito va caricato a mano` : null,
                    ].filter(Boolean).join('; ') || 'Fatture PM e NDC trasmesse allo SDI',
                    href: '/documents?stato=sent_sdi&anno=all' },
                  { label: `Esito OK ${sdi.anno}`, value: sdi.accettatiAnno, icon: CheckCircle2, color: 'text-success',
                    hint: `di cui ${sdi.mancataConsegnaAnno} in mancata consegna (MC)`,
                    href: '/documents?stato=accepted' },
                ] as Kpi[]).map(kpi => (
                  <Card
                    key={kpi.label}
                    className={kpi.href ? 'cursor-pointer transition-colors hover:bg-muted/50' : undefined}
                    onClick={kpi.href ? () => navigate(kpi.href!) : undefined}
                  >
                    <CardContent className="p-4">
                      <div className="flex items-center justify-between mb-2">
                        <kpi.icon className={`h-5 w-5 ${kpi.color}`} />
                      </div>
                      <p className={`text-2xl font-bold ${kpi.valueColor ?? 'text-foreground'}`}>{kpi.value}</p>
                      <p className="text-xs text-muted-foreground">{kpi.label}</p>
                      {kpi.hint && <p className="text-xs text-muted-foreground/70 mt-1">{kpi.hint}</p>}
                    </CardContent>
                  </Card>
                ))}
                <CardEsitoKo sdi={sdi} onApriLista={() => navigate('/documents?stato=rejected,error&anno=all')} />
              </div>
              {/* pt-2: stessa distanza (gap-4) tra la riga e la fascia; l'alone marcato non la tocca */}
              {sdi.ko > 0 && (
                <div className="pt-2">
                  <ElencoKo
                    sdi={sdi}
                    onApriLista={() => navigate('/documents?stato=rejected,error&anno=all')}
                    onApriDocumento={id => navigate(`/documents/${id}`)}
                  />
                </div>
              )}
            </div>
          )}

          {/* Alerts */}
          {alerts.length > 0 && (
            <div className="space-y-2">
              {alerts.map(alert => {
                const Icon = alertIcons[alert.type];
                return (
                  <div key={alert.id} className={`flex items-center gap-3 p-3 rounded-lg border ${alertColors[alert.type]}`}>
                    <Icon className="h-4 w-4 shrink-0" />
                    <span className="text-sm flex-1">{alert.message}</span>
                    {alert.action && (
                      <Button variant="ghost" size="sm" className="text-xs gap-1 shrink-0" onClick={() => navigate(alert.url)}>
                        {alert.action} <ArrowRight className="h-3 w-3" />
                      </Button>
                    )}
                  </div>
                );
              })}
            </div>
          )}

          {/* Revenue Chart */}
          <Card>
            <CardHeader>
              <CardTitle className="text-base">Ricavi ultimi 12 mesi</CardTitle>
              <p className="text-xs text-muted-foreground">
                Per mese di check-in. Provvigione PM netta (imponibile, escluse prenotazioni stornate).
              </p>
            </CardHeader>
            <CardContent>
              <div className="h-[300px]">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={dashboard?.ricaviUltimi12Mesi ?? []}>
                    <CartesianGrid strokeDasharray="3 3" className="stroke-border" />
                    <XAxis dataKey="mese" className="text-xs" tick={{ fill: 'hsl(var(--muted-foreground))' }} />
                    <YAxis className="text-xs" tick={{ fill: 'hsl(var(--muted-foreground))' }} tickFormatter={v => `€${(v / 1000).toFixed(0)}k`} />
                    <Tooltip formatter={(v: number) => `€${v.toLocaleString('it-IT')}`} />
                    <Legend />
                    <Bar dataKey="ricaviPm" name="Provvigione PM" fill="hsl(var(--primary))" radius={[4, 4, 0, 0]} />
                    <Bar dataKey="ricaviOw" name="Ricavi OW" fill="hsl(var(--success))" radius={[4, 4, 0, 0]} />
                    <Bar dataKey="commissioni" name="Commissioni" fill="hsl(var(--warning))" radius={[4, 4, 0, 0]} />
                    <Bar dataKey="ritenute" name="Ritenute" fill="hsl(var(--destructive))" radius={[4, 4, 0, 0]} />
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </CardContent>
          </Card>

          {/* Quick actions */}
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
            {[
              { label: 'Import Prenotazioni', desc: 'Carica file CSV/XLSX dal channel manager', icon: Upload, url: '/import/bookings' },
              { label: 'Emetti Documenti', desc: 'Genera fatture e ricevute per checkout recenti', icon: FileText, url: '/documents' },
              { label: 'Liquidazioni', desc: 'Gestisci pagamenti ai proprietari', icon: Receipt, url: '/settlements' },
            ].map(action => (
              <Card key={action.label} className="hover:border-primary/30 transition-colors cursor-pointer" onClick={() => navigate(action.url)}>
                <CardContent className="p-4 flex items-start gap-3">
                  <div className="h-9 w-9 rounded-lg bg-primary/10 flex items-center justify-center shrink-0">
                    <action.icon className="h-4 w-4 text-primary" />
                  </div>
                  <div>
                    <p className="text-sm font-medium">{action.label}</p>
                    <p className="text-xs text-muted-foreground">{action.desc}</p>
                  </div>
                </CardContent>
              </Card>
            ))}
          </div>
        </>
      )}
    </div>
  );
};

export default TenantDashboard;
