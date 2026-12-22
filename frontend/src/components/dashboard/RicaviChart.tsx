import { Fragment, useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { BarChart, Bar, XAxis, YAxis, CartesianGrid, Tooltip, ResponsiveContainer, Legend, ReferenceLine } from 'recharts';
import { AlertCircle, AlertTriangle, Loader2 } from 'lucide-react';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { ToggleGroup, ToggleGroupItem } from '@/components/ui/toggle-group';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { getRicavi, type Ricavi, type RicaviMese, type SerieRicavi } from '@/api/dashboardApi';
import { cn } from '@/lib/utils';

type Vista = 'documenti' | 'prenotazioni';

/** Etichetta fissa del criterio, sempre visibile sotto il titolo. */
const CRITERIO: Record<Vista, string> = {
  documenti: 'Per mese di emissione del documento, come F24 e liquidazioni: Ricavi OW dalle ricevute, '
    + 'ritenute dal registro ritenute (crediti d\'imposta da note di credito nel mese della nota, anche se già '
    + 'compensati in un F24), servizi PM dalle fatture PM al netto delle note di credito.',
  prenotazioni: 'Per mese di check-in della prenotazione, escluse stornate e cancellate: '
    + 'servizi PM dallo split, con le stesse regole della fattura PM.',
};

/** Serie del grafico: ordine e colori invariati rispetto al grafico precedente. */
const SERIE: { key: keyof SerieRicavi; nome: string; colore: string }[] = [
  { key: 'provvigionePmImponibile', nome: 'Provvigione PM (imponibile)', colore: 'hsl(var(--primary))' },
  { key: 'ricaviOw', nome: 'Ricavi OW (canone)', colore: 'hsl(var(--success))' },
  { key: 'commissioniOta', nome: 'Commissioni OTA (imponibile)', colore: 'hsl(var(--warning))' },
  { key: 'ritenute', nome: 'Ritenute', colore: 'hsl(var(--destructive))' },
];

const euro = (v: number) =>
  `${v < 0 ? '−' : ''}€${Math.abs(v).toLocaleString('it-IT', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
const euroAsse = (v: number) => {
  const segno = v < 0 ? '−' : '';
  const a = Math.abs(v);
  return a >= 1000 ? `${segno}€${(a / 1000).toLocaleString('it-IT', { maximumFractionDigits: 1 })}k` : `${segno}€${a}`;
};

/** Lista documenti del mese (emissione), annullati esclusi passando gli stati validi. */
function linkDocumenti(meseKey: string): string {
  const [anno, mese] = meseKey.split('-');
  return `/documents?anno=${anno}&mese=${Number(mese)}&stato=draft,ready,sent_sdi,accepted,rejected,error`;
}

/** Lista prenotazioni con check-in nel mese, eventualmente solo quelle senza documenti. */
function linkPrenotazioni(meseKey: string, senzaDocumenti = false): string {
  const [anno, mese] = meseKey.split('-').map(Number);
  const ultimo = new Date(anno, mese, 0).getDate();
  const mm = String(mese).padStart(2, '0');
  return `/bookings?dateFrom=${anno}-${mm}-01&dateTo=${anno}-${mm}-${ultimo}`
    + (senzaDocumenti ? '&documenti=senza_ricevuta,senza_fattura' : '');
}

interface PuntoGrafico extends SerieRicavi {
  mese: string;
  meseKey: string;
}

function TooltipRicavi({ active, payload, vista }: {
  active?: boolean;
  payload?: { payload: PuntoGrafico }[];
  vista: Vista;
}) {
  if (!active || !payload?.length) return null;
  const p = payload[0].payload;
  return (
    <div className="rounded-md border bg-popover px-3 py-2 text-xs text-popover-foreground shadow-md space-y-1 min-w-[240px]">
      <p className="font-semibold">{p.mese}</p>
      {SERIE.map(s => (
        <div key={s.key} className="flex items-center justify-between gap-4">
          <span className="flex items-center gap-1.5">
            <span className="h-2.5 w-2.5 rounded-sm" style={{ background: s.colore }} />
            {s.nome}
          </span>
          <span className="tabular-nums">{euro(p[s.key])}</span>
        </div>
      ))}
      <div className="border-t pt-1 text-muted-foreground space-y-0.5">
        <p>
          Provvigione PM: imponibile {euro(p.provvigionePmImponibile)} · IVA {euro(p.provvigionePmIva)}
          {' '}· Totale {euro(p.provvigionePmImponibile + p.provvigionePmIva)}
        </p>
        <p>Pulizie {euro(p.pulizie)} · Altri riaddebiti {euro(p.altriRiaddebiti)}</p>
      </div>
      <p className="text-muted-foreground italic">
        Clic per aprire {vista === 'documenti' ? 'i documenti emessi nel mese' : 'le prenotazioni con check-in nel mese'}
      </p>
    </div>
  );
}

/** Tre celle (documenti, prenotazioni, differenza) di una serie; la differenza diversa da zero è evidenziata. */
function CelleSerie({ m, campo, iva }: { m: RicaviMese; campo: keyof SerieRicavi; iva?: boolean }) {
  const diff = m.differenza[campo];
  return (
    <>
      <td className="px-2 py-1.5 text-right tabular-nums border-l">
        {euro(m.documenti[campo])}
        {iva && m.documenti.provvigionePmIva !== 0 && <div className="text-[10px] text-muted-foreground">IVA {euro(m.documenti.provvigionePmIva)}</div>}
      </td>
      <td className="px-2 py-1.5 text-right tabular-nums">
        {euro(m.prenotazioni[campo])}
        {iva && m.prenotazioni.provvigionePmIva !== 0 && <div className="text-[10px] text-muted-foreground">IVA {euro(m.prenotazioni.provvigionePmIva)}</div>}
      </td>
      <td className={cn('px-2 py-1.5 text-right tabular-nums', diff !== 0 ? 'bg-warning/10 font-semibold' : 'text-muted-foreground')}>
        {diff === 0 ? '—' : `${diff > 0 ? '+' : ''}${euro(diff)}`}
      </td>
    </>
  );
}

function TabellaConfronto({ mesi, vista, onApri }: {
  mesi: RicaviMese[];
  vista: Vista;
  onApri: (url: string) => void;
}) {
  const colonne: { campo: keyof SerieRicavi; titolo: string; iva?: boolean }[] = [
    { campo: 'ricaviOw', titolo: 'Ricavi OW (canone)' },
    { campo: 'ritenute', titolo: 'Ritenute' },
    { campo: 'provvigionePmImponibile', titolo: 'Provvigione PM (imponibile)', iva: true },
    { campo: 'commissioniOta', titolo: 'Commissioni OTA (imponibile)' },
  ];
  return (
    <div className="overflow-x-auto rounded-md border">
      <table className="w-full text-xs">
        <caption className="sr-only">Confronto mese per mese tra documenti emessi e prenotazioni per check-in</caption>
        <thead className="bg-muted/50 text-muted-foreground">
          <tr>
            <th rowSpan={2} className="px-2 py-1.5 text-left font-medium">Mese</th>
            {colonne.map(c => (
              <th key={c.campo} colSpan={3} className="px-2 py-1.5 text-center font-medium border-l">{c.titolo}</th>
            ))}
          </tr>
          <tr>
            {colonne.map(c => (
              <FragmentIntestazione key={c.campo} />
            ))}
          </tr>
        </thead>
        <tbody>
          {mesi.map(m => {
            const note: { testo: string; url?: string; avviso?: boolean }[] = [];
            if (m.prenotazioniSenzaDocumento > 0) {
              note.push({
                testo: `${m.prenotazioniSenzaDocumento} ${m.prenotazioniSenzaDocumento === 1 ? 'prenotazione' : 'prenotazioni'} `
                  + `senza ricevuta o fattura (senza ricevuta: ${m.prenotazioniSenzaRicevuta} · senza fattura: ${m.prenotazioniSenzaFattura})`,
                url: linkPrenotazioni(m.meseKey, true),
              });
            }
            if (m.ricevuteAnnullateConRitenuta > 0) {
              note.push({
                testo: `Ricevuta annullata con ritenuta nel registro: ${euro(m.ritenuteRicevuteAnnullate)} `
                  + `(${m.ricevuteAnnullateConRitenuta}), inclusa nelle ritenute come nell'F24`,
                url: linkDocumenti(m.meseKey).replace(/&stato=[^&]*/, '&stato=annullata&tipo=ricevuta'),
                avviso: true,
              });
            }
            if (m.rettificheNdc !== 0) {
              note.push({ testo: `Rettifiche da nota di credito senza voce: ${euro(m.rettificheNdc)} (imponibile, fuori dalle serie)` });
            }
            if (m.documentiNonQuadrati > 0) {
              note.push({
                testo: `${m.documentiNonQuadrati} ${m.documentiNonQuadrati === 1 ? 'documento' : 'documenti'} con voci che non `
                  + `quadrano con l'imponibile (differenza ${euro(m.differenzaQuadratura)})`,
                avviso: true,
              });
            }
            return (
              <Fragment key={m.meseKey}>
              <tr className="border-t hover:bg-muted/30">
                <td className="px-2 py-1.5 whitespace-nowrap">
                  <button
                    type="button"
                    className="font-medium text-primary hover:underline"
                    title={vista === 'documenti' ? 'Apri i documenti emessi nel mese' : 'Apri le prenotazioni con check-in nel mese'}
                    onClick={() => onApri(vista === 'documenti' ? linkDocumenti(m.meseKey) : linkPrenotazioni(m.meseKey))}
                  >
                    {m.mese}
                  </button>
                </td>
                {colonne.map(c => <CelleSerie key={c.campo} m={m} campo={c.campo} iva={c.iva} />)}
              </tr>
              {/* Note del mese su una riga a tutta larghezza, sotto i valori */}
              {note.length > 0 && (
                <tr className="bg-muted/20">
                  <td />
                  <td colSpan={colonne.length * 3} className="px-2 pb-1.5 pt-0">
                    <ul className="flex flex-wrap gap-x-4 gap-y-0.5 text-muted-foreground">
                      {note.map(n => (
                        <li key={n.testo} className="flex items-start gap-1">
                          {n.avviso && <AlertTriangle className="h-3 w-3 mt-0.5 shrink-0 text-warning" aria-label="Avviso" />}
                          {n.url
                            ? <button type="button" className="text-left text-primary hover:underline" onClick={() => onApri(n.url!)}>{n.testo}</button>
                            : <span>{n.testo}</span>}
                        </li>
                      ))}
                    </ul>
                  </td>
                </tr>
              )}
              </Fragment>
            );
          })}
          <RigaTotali mesi={mesi} colonne={colonne} />
        </tbody>
      </table>
    </div>
  );
}

function FragmentIntestazione() {
  return (
    <>
      <th className="px-2 py-1 text-right font-normal border-l">Documenti</th>
      <th className="px-2 py-1 text-right font-normal">Prenotazioni</th>
      <th className="px-2 py-1 text-right font-normal">Differenza</th>
    </>
  );
}

function RigaTotali({ mesi, colonne }: { mesi: RicaviMese[]; colonne: { campo: keyof SerieRicavi; iva?: boolean }[] }) {
  const somma = (vista: 'documenti' | 'prenotazioni' | 'differenza', campo: keyof SerieRicavi) =>
    Math.round(mesi.reduce((acc, m) => acc + m[vista][campo], 0) * 100) / 100;
  const totale: RicaviMese = {
    meseKey: 'totale', mese: 'Totale',
    documenti: Object.fromEntries((Object.keys(mesi[0]?.documenti ?? {}) as (keyof SerieRicavi)[])
      .map(k => [k, somma('documenti', k)])) as unknown as SerieRicavi,
    prenotazioni: Object.fromEntries((Object.keys(mesi[0]?.prenotazioni ?? {}) as (keyof SerieRicavi)[])
      .map(k => [k, somma('prenotazioni', k)])) as unknown as SerieRicavi,
    differenza: Object.fromEntries((Object.keys(mesi[0]?.differenza ?? {}) as (keyof SerieRicavi)[])
      .map(k => [k, somma('differenza', k)])) as unknown as SerieRicavi,
    prenotazioniSenzaRicevuta: 0, prenotazioniSenzaFattura: 0, prenotazioniSenzaDocumento: 0,
    rettificheNdc: 0, ritenuteRicevuteAnnullate: 0, ricevuteAnnullateConRitenuta: 0,
    documentiNonQuadrati: 0, differenzaQuadratura: 0,
  };
  if (mesi.length === 0) return null;
  return (
    <tr className="border-t-2 bg-muted/30 font-semibold">
      <td className="px-2 py-1.5">Totale periodo</td>
      {colonne.map(c => <CelleSerie key={c.campo} m={totale} campo={c.campo} iva={c.iva} />)}
    </tr>
  );
}

/**
 * Grafico "Ricavi" della dashboard del tenant: due viste confrontabili (documenti emessi,
 * default; prenotazioni per check-in), periodo ultimi 12 mesi o anno, tabella di confronto.
 */
export default function RicaviChart() {
  const navigate = useNavigate();
  const [vista, setVista] = useState<Vista>('documenti');
  const [periodo, setPeriodo] = useState('12m');
  const [dati, setDati] = useState<Ricavi | null>(null);
  const [loading, setLoading] = useState(true);
  const [errore, setErrore] = useState<string | null>(null);

  useEffect(() => {
    let annullato = false;
    setLoading(true);
    setErrore(null);
    getRicavi(periodo)
      .then(r => { if (!annullato) setDati(r); })
      .catch(e => { if (!annullato) setErrore(e.message ?? 'Errore nel caricamento dei ricavi'); })
      .finally(() => { if (!annullato) setLoading(false); });
    return () => { annullato = true; };
  }, [periodo]);

  const punti: PuntoGrafico[] = useMemo(
    () => (dati?.mesi ?? []).map(m => ({ mese: m.mese, meseKey: m.meseKey, ...m[vista] })),
    [dati, vista]);

  // L'anno corrente resta selezionabile anche se non ha ancora documenti
  const anni = useMemo(() => {
    const set = new Set(dati?.anniDisponibili ?? []);
    set.add(new Date().getFullYear());
    return [...set].sort((a, b) => b - a);
  }, [dati]);

  const apriMese = (meseKey: string) =>
    navigate(vista === 'documenti' ? linkDocumenti(meseKey) : linkPrenotazioni(meseKey));

  return (
    <Card>
      <CardHeader className="space-y-3">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <CardTitle className="text-base">
              Ricavi {periodo === '12m' ? 'ultimi 12 mesi' : `anno ${periodo}`}
            </CardTitle>
            <p className="text-xs text-muted-foreground mt-1">
              Criterio: <span className="font-medium text-foreground">
                {vista === 'documenti' ? 'Documenti emessi' : 'Prenotazioni (check-in)'}
              </span>. {CRITERIO[vista]} Importi imponibili, IVA della provvigione a parte
              {dati?.forfettario ? ' (regime forfettario: IVA 0)' : ''}.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <ToggleGroup
              type="single"
              variant="outline"
              size="sm"
              value={vista}
              onValueChange={v => { if (v) setVista(v as Vista); }}
              aria-label="Criterio del grafico"
            >
              <ToggleGroupItem value="documenti" className="text-xs px-3 whitespace-nowrap">Documenti emessi</ToggleGroupItem>
              <ToggleGroupItem value="prenotazioni" className="text-xs px-3 whitespace-nowrap">Prenotazioni (check-in)</ToggleGroupItem>
            </ToggleGroup>
            <Select value={periodo} onValueChange={setPeriodo}>
              <SelectTrigger className="h-9 w-[150px] text-xs" aria-label="Periodo">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value="12m">Ultimi 12 mesi</SelectItem>
                {anni.map(a => <SelectItem key={a} value={String(a)}>Anno {a}</SelectItem>)}
              </SelectContent>
            </Select>
          </div>
        </div>
      </CardHeader>
      <CardContent className="space-y-4">
        {loading && !dati ? (
          <div className="flex items-center justify-center h-[300px] gap-2 text-muted-foreground">
            <Loader2 className="h-5 w-5 animate-spin" /> <span>Caricamento ricavi…</span>
          </div>
        ) : errore ? (
          <div className="flex items-center justify-center h-[300px] gap-2 text-destructive">
            <AlertCircle className="h-5 w-5" /> <span>{errore}</span>
          </div>
        ) : (
          <>
            <div className={cn('h-[300px]', loading && 'opacity-60')}>
              <ResponsiveContainer width="100%" height="100%">
                <BarChart
                  data={punti}
                  onClick={(e: { activeLabel?: string | number } | null) => {
                    const p = punti.find(x => x.mese === e?.activeLabel);
                    if (p) apriMese(p.meseKey);
                  }}
                  className="cursor-pointer"
                >
                  <CartesianGrid strokeDasharray="3 3" className="stroke-border" vertical={false} />
                  <XAxis dataKey="mese" className="text-xs" tick={{ fill: 'hsl(var(--muted-foreground))' }} />
                  <YAxis className="text-xs" tick={{ fill: 'hsl(var(--muted-foreground))' }} tickFormatter={euroAsse} width={56} />
                  <ReferenceLine y={0} stroke="hsl(var(--border))" />
                  <Tooltip content={<TooltipRicavi vista={vista} />} cursor={{ fill: 'hsl(var(--muted))', opacity: 0.4 }} />
                  <Legend wrapperStyle={{ fontSize: 12 }} />
                  {SERIE.map(s => (
                    <Bar key={s.key} dataKey={s.key} name={s.nome} fill={s.colore} radius={[4, 4, 0, 0]} />
                  ))}
                </BarChart>
              </ResponsiveContainer>
            </div>
            <div className="space-y-2">
              <h3 className="text-sm font-semibold">Confronto per mese: documenti emessi e prenotazioni (check-in)</h3>
              <p className="text-xs text-muted-foreground">
                Differenza = documenti − prenotazioni. Un soggiorno a cavallo di mese o documentato in un mese diverso
                dal check-in compare in due mesi con differenze opposte. Clic sul mese per aprire l&apos;elenco della vista scelta.
              </p>
              {dati && <TabellaConfronto mesi={dati.mesi} vista={vista} onApri={url => navigate(url)} />}
            </div>
          </>
        )}
      </CardContent>
    </Card>
  );
}
