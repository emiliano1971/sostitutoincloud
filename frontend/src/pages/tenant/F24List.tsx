import { useState, useEffect, useMemo, type MouseEvent } from 'react';
import { Badge } from '@/components/ui/badge';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Card, CardContent } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Dialog, DialogContent, DialogHeader, DialogTitle, DialogFooter, DialogDescription } from '@/components/ui/dialog';
import {
  AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent,
  AlertDialogDescription, AlertDialogFooter, AlertDialogHeader, AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { Eye, CheckCircle2, Loader2, AlertCircle, Plus, Info, X, RefreshCw, Filter, Download, Printer } from 'lucide-react';
import { useSearchParams, Link } from 'react-router-dom';
import { useToast } from '@/hooks/use-toast';
import {
  getF24List, generaF24, getF24Detail, marcaF24Pagato, ricalcolaF24, downloadF24Pdf, applicaCrediti,
  type F24Record, type F24GenerazioneResult,
} from '@/api/f24Api';

const statusColors: Record<string, string> = {
  draft: 'bg-muted text-muted-foreground',
  ready: 'bg-primary/10 text-primary',
  sent: 'bg-warning/10 text-warning',
  paid: 'bg-success/10 text-success',
  error: 'bg-destructive/10 text-destructive',
};

const statusLabels: Record<string, string> = {
  draft: 'Bozza',
  ready: 'Pronto',
  sent: 'Inviato',
  paid: 'Pagato',
  error: 'Errore',
};

const MESI = [
  'Gennaio', 'Febbraio', 'Marzo', 'Aprile', 'Maggio', 'Giugno',
  'Luglio', 'Agosto', 'Settembre', 'Ottobre', 'Novembre', 'Dicembre',
];

const fmtEuro = (v: number) => `€${v.toLocaleString('it-IT', { minimumFractionDigits: 2 })}`;
const fmtPeriodo = (mese: number, anno: number) => `${String(mese).padStart(2, '0')}/${anno}`;

const F24List = () => {
  const { toast } = useToast();
  const [searchParams, setSearchParams] = useSearchParams();
  // Arrivo da un documento fiscale: l'owner è passato come query param.
  // I modelli F24 aggregano le ritenute di TUTTI i proprietari del periodo,
  // quindi non sono filtrabili per singolo owner: mostriamo solo un avviso
  // contestuale e rimandiamo al dettaglio per vedere le ritenute del proprietario.
  const ownerIdParam = searchParams.get('ownerId');
  const [f24List, setF24List] = useState<F24Record[]>([]);
  const [statoFilter, setStatoFilter] = useState<string>('tutti');
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  // Filtro periodo persistito nell'URL. L'F24 ha periodo_mese + periodo_anno,
  // non una data singola: quindi due select invece dei preset a giorni.
  const annoFilter = searchParams.get('anno') ?? '';
  const meseFilter = searchParams.get('mese') ?? '';

  // Filtri in memoria, applicati dopo il caricamento e prima della render.
  const filtered = useMemo(
    () => (statoFilter === 'tutti' ? f24List : f24List.filter(f => f.stato === statoFilter))
      .filter(f => {
        if (!annoFilter && !meseFilter) return true;
        const annoOk = !annoFilter || String(f.periodoAnno) === annoFilter;
        const meseOk = !meseFilter || String(f.periodoMese) === meseFilter;
        return annoOk && meseOk;
      }),
    [f24List, statoFilter, annoFilter, meseFilter],
  );

  // Solo gli anni effettivamente presenti nei dati, dal più recente.
  const anniDisponibili = useMemo(
    () => [...new Set(f24List.map(f => f.periodoAnno))].sort((a, b) => b - a),
    [f24List],
  );

  const updateFilter = (key: string, value: string | null) => {
    setSearchParams(prev => {
      const next = new URLSearchParams(prev);
      if (value === null || value === '') next.delete(key);
      else next.set(key, value);
      return next;
    }, { replace: true });
  };

  const clearPeriodoFilter = () => {
    setSearchParams(prev => {
      const next = new URLSearchParams(prev);
      next.delete('anno'); next.delete('mese');
      return next;
    }, { replace: true });
  };

  // Dialog genera
  const [generaOpen, setGeneraOpen] = useState(false);
  const [mese, setMese] = useState<number>(new Date().getMonth() + 1);
  const [anno, setAnno] = useState<number>(new Date().getFullYear());
  const [generating, setGenerating] = useState(false);
  const [risultato, setRisultato] = useState<F24GenerazioneResult | null>(null);
  // Crediti d'imposta da compensare nell'F24 appena generato: ledgerId → importo digitato
  const [compensazioni, setCompensazioni] = useState<Record<number, string>>({});
  const [applicandoCrediti, setApplicandoCrediti] = useState(false);

  // Dialog dettaglio
  const [dettaglio, setDettaglio] = useState<F24GenerazioneResult | null>(null);
  const [dettaglioOpen, setDettaglioOpen] = useState(false);
  // Crediti da compensare dal dettaglio (F24 non pagato né inviato): ledgerId → importo
  const [compensazioniDettaglio, setCompensazioniDettaglio] = useState<Record<number, string>>({});

  // Conferma pagamento
  const [pagatoTarget, setPagatoTarget] = useState<F24Record | null>(null);

  // Download PDF
  const [downloadingPdf, setDownloadingPdf] = useState<number | null>(null);

  const handleDownloadPdf = async (id: number) => {
    setDownloadingPdf(id);
    try {
      await downloadF24Pdf(id);
    } catch (err) {
      toast({ title: 'Errore generazione PDF', description: (err as Error).message, variant: 'destructive' });
    } finally {
      setDownloadingPdf(null);
    }
  };

  const reload = () => {
    setIsLoading(true);
    getF24List()
      .then(setF24List)
      .catch(err => setError(err.message))
      .finally(() => setIsLoading(false));
  };

  useEffect(reload, []);

  const handleGenera = async () => {
    setGenerating(true);
    try {
      const result = await generaF24(anno, mese);
      setRisultato(result);
      if (result.integrativo) {
        toast({
          title: 'F24 integrativo creato',
          description: `Sono state incluse le ritenute orfane del periodo ${fmtPeriodo(mese, anno)}. `
            + "Stesso periodo del principale, l'AdE somma i versamenti.",
          duration: 6000,
        });
        setCompensazioni(proponiCreditiPeriodo(result));
      } else {
        toast({ title: 'F24 generato', description: `Periodo ${fmtPeriodo(mese, anno)} — ${fmtEuro(result.totaleRitenute)}` });
      }
      reload();
    } catch (err) {
      toast({ title: 'Errore', description: (err as Error).message, variant: 'destructive' });
    } finally {
      setGenerating(false);
    }
  };

  const openDettaglio = async (id: number) => {
    try {
      const d = await getF24Detail(id);
      setDettaglio(d);
      // Integrativo modificabile: crediti dello stesso periodo già proposti, come in generazione
      setCompensazioniDettaglio(d.integrativo && creditiModificabili(d) ? proponiCreditiPeriodo(d) : {});
      setDettaglioOpen(true);
    } catch (err) {
      toast({ title: 'Errore', description: (err as Error).message, variant: 'destructive' });
    }
  };

  const handlePagato = async () => {
    if (!pagatoTarget) return;
    try {
      await marcaF24Pagato(pagatoTarget.id);
      toast({ title: 'F24 segnato come pagato' });
      reload();
    } catch (err) {
      toast({ title: 'Errore', description: (err as Error).message, variant: 'destructive' });
    } finally {
      setPagatoTarget(null);
    }
  };

  const handleRicalcola = async (id: number) => {
    try {
      await ricalcolaF24(id);
      toast({ title: 'F24 aggiornato' });
      reload();
    } catch (err) {
      // 400 (nessuna ritenuta nuova) e 422 (già pagato) arrivano con il messaggio del backend
      toast({ title: 'Errore', description: (err as Error).message, variant: 'destructive' });
    }
  };

  const closeGenera = (open: boolean) => {
    setGeneraOpen(open);
    if (!open) {
      setRisultato(null);
      setCompensazioni({});
    }
  };

  const totaleCompensato = sommaCompensazioni(compensazioni);
  const totaleCompensatoDettaglio = sommaCompensazioni(compensazioniDettaglio);

  // L'F24 è già salvato dalla generazione: i crediti si applicano con una seconda chiamata,
  // che sostituisce le eventuali compensazioni precedenti dello stesso F24.
  const handleApplicaCrediti = async (
    f24: F24GenerazioneResult | null,
    valori: Record<number, string>,
    onAggiornato: (r: F24GenerazioneResult) => void,
    azzera: () => void,
  ) => {
    if (!f24) return;
    const comp = Object.entries(valori)
      .filter(([, v]) => parseFloat(v) > 0)
      .map(([id, v]) => ({ ledgerId: parseInt(id), importoUsato: Math.round(parseFloat(v) * 100) / 100 }));
    setApplicandoCrediti(true);
    try {
      const aggiornato = await applicaCrediti(f24.f24RecordId, comp);
      onAggiornato(aggiornato);
      azzera();
      toast({
        title: comp.length > 0 ? 'Crediti compensati' : 'Compensazioni rimosse',
        description: `Saldo da versare ${fmtEuro(aggiornato.saldoNetto ?? aggiornato.totaleRitenute)}`,
      });
      reload();
    } catch (err) {
      toast({ title: 'Errore', description: (err as Error).message, variant: 'destructive' });
    } finally {
      setApplicandoCrediti(false);
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold">Modelli F24</h1>
          <p className="text-sm text-muted-foreground">
            {isLoading ? 'Caricamento…' : `${filtered.length} modelli F24`} — codice tributo 1919
          </p>
        </div>
        <div className="flex items-center gap-3">
          <Select value={statoFilter} onValueChange={setStatoFilter}>
            <SelectTrigger className="w-[160px]"><Filter className="h-3.5 w-3.5 mr-2" /><SelectValue /></SelectTrigger>
            <SelectContent>
              <SelectItem value="tutti">Tutti gli stati</SelectItem>
              <SelectItem value="draft">Bozza</SelectItem>
              <SelectItem value="ready">Pronto</SelectItem>
              <SelectItem value="sent">Inviato</SelectItem>
              <SelectItem value="paid">Pagato</SelectItem>
              <SelectItem value="error">Errore</SelectItem>
            </SelectContent>
          </Select>

          {/* Filtro periodo: anni ricavati dai dati, mesi 1-12.
              'tutti' è la sentinella per "nessun filtro": Radix non ammette value="". */}
          <Select
            value={annoFilter || 'tutti'}
            onValueChange={v => updateFilter('anno', v === 'tutti' ? null : v)}
          >
            <SelectTrigger className="w-[140px]"><SelectValue placeholder="Anno" /></SelectTrigger>
            <SelectContent>
              <SelectItem value="tutti">Tutti gli anni</SelectItem>
              {anniDisponibili.map(a => (
                <SelectItem key={a} value={String(a)}>{a}</SelectItem>
              ))}
            </SelectContent>
          </Select>
          <Select
            value={meseFilter || 'tutti'}
            onValueChange={v => updateFilter('mese', v === 'tutti' ? null : v)}
          >
            <SelectTrigger className="w-[150px]"><SelectValue placeholder="Mese" /></SelectTrigger>
            <SelectContent>
              <SelectItem value="tutti">Tutti i mesi</SelectItem>
              {MESI.map((nome, i) => (
                <SelectItem key={i + 1} value={String(i + 1)}>{nome}</SelectItem>
              ))}
            </SelectContent>
          </Select>
          {(annoFilter || meseFilter) && (
            <Button variant="ghost" size="icon" className="h-8 w-8" title="Azzera filtro periodo" onClick={clearPeriodoFilter}>
              <X className="h-4 w-4" />
            </Button>
          )}

          <Button onClick={() => setGeneraOpen(true)}>
            <Plus className="h-4 w-4 mr-2" />
            Genera F24
          </Button>
        </div>
      </div>

      {ownerIdParam && (
        <div className="flex items-start gap-2 rounded-md border border-primary/20 bg-primary/5 p-3 text-sm">
          <Info className="h-4 w-4 mt-0.5 text-primary shrink-0" />
          <span className="flex-1 text-muted-foreground">
            Sei arrivato dal documento di un proprietario. I modelli F24 aggregano le ritenute
            di tutti i proprietari del periodo: apri il <strong>dettaglio</strong> di un F24
            per individuare le ritenute del proprietario selezionato.
          </span>
          <button
            type="button"
            className="text-muted-foreground hover:text-foreground"
            title="Chiudi avviso"
            onClick={() => {
              searchParams.delete('ownerId');
              setSearchParams(searchParams, { replace: true });
            }}
          >
            <X className="h-4 w-4" />
          </button>
        </div>
      )}

      <Card>
        <CardContent className="p-0">
          {isLoading ? (
            <div className="flex items-center justify-center py-16 text-muted-foreground gap-2">
              <Loader2 className="h-5 w-5 animate-spin" />
              <span>Caricamento F24…</span>
            </div>
          ) : error ? (
            <div className="flex items-center justify-center py-16 text-destructive gap-2">
              <AlertCircle className="h-5 w-5" />
              <span>{error}</span>
            </div>
          ) : filtered.length === 0 ? (
            <div className="flex items-center justify-center py-16 text-muted-foreground">
              Nessun F24
            </div>
          ) : (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Periodo</TableHead>
                  <TableHead>Codice Tributo</TableHead>
                  <TableHead className="text-right">Importo €</TableHead>
                  <TableHead className="text-right">N° Ritenute</TableHead>
                  <TableHead>Scadenza</TableHead>
                  <TableHead>Stato</TableHead>
                  <TableHead>Pagato il</TableHead>
                  <TableHead className="w-24">Azioni</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {filtered.map(f => (
                  <TableRow key={f.id}>
                    <TableCell className="font-medium">
                      {fmtPeriodo(f.periodoMese, f.periodoAnno)}
                      {f.integrativo && (
                        <Badge variant="outline" className="text-amber-600 border-amber-600 text-xs ml-1"
                          title="F24 integrativo: stesso periodo del principale già pagato">
                          Integrativo
                        </Badge>
                      )}
                    </TableCell>
                    <TableCell className="font-mono text-sm">{f.codiceTributo}</TableCell>
                    <TableCell className="text-right font-medium">
                      {fmtEuro(f.saldoNetto ?? f.totalAmount)}
                      {(f.importoCredito ?? 0) > 0 && (
                        <span className="block text-xs font-normal text-green-700" title="Credito d'imposta compensato">
                          ritenute {fmtEuro(f.totalAmount)} − credito {fmtEuro(f.importoCredito ?? 0)}
                        </span>
                      )}
                    </TableCell>
                    <TableCell className="text-right">{f.withholdingsCount}</TableCell>
                    <TableCell className="text-sm">{f.deadlineDate}</TableCell>
                    <TableCell><Badge variant="outline" className={statusColors[f.stato]}>{statusLabels[f.stato] || f.stato}</Badge></TableCell>
                    <TableCell className="text-sm">{f.paymentDate ?? '—'}</TableCell>
                    <TableCell>
                      <div className="flex gap-1">
                        <Button variant="ghost" size="icon" className="h-7 w-7" title="Dettaglio" onClick={() => openDettaglio(f.id)}>
                          <Eye className="h-3.5 w-3.5" />
                        </Button>
                        {f.stato !== 'draft' && (
                          <Button variant="ghost" size="icon" className="h-7 w-7" title="Scarica PDF"
                                  disabled={downloadingPdf === f.id} onClick={() => handleDownloadPdf(f.id)}>
                            {downloadingPdf === f.id
                              ? <Loader2 className="h-3.5 w-3.5 animate-spin" />
                              : <Download className="h-3.5 w-3.5" />}
                          </Button>
                        )}
                        {f.stato !== 'paid' && (
                          <Button variant="ghost" size="icon" className="h-7 w-7" title="Aggiungi ritenute non incluse" onClick={() => handleRicalcola(f.id)}>
                            <RefreshCw className="h-3.5 w-3.5" />
                          </Button>
                        )}
                        {(f.stato === 'ready' || f.stato === 'sent') && (
                          <Button variant="ghost" size="icon" className="h-7 w-7 text-success" title="Marca pagato" onClick={() => setPagatoTarget(f)}>
                            <CheckCircle2 className="h-3.5 w-3.5" />
                          </Button>
                        )}
                      </div>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>

      {/* Dialog: Genera F24 */}
      {/* max-w-6xl: la tabella delle ritenute ha 11 colonne e min-w-[1000px]; con i 24px
          di padding per lato servono ~1048px perché entri senza scroll orizzontale. */}
      <Dialog open={generaOpen} onOpenChange={closeGenera}>
        <DialogContent className="max-w-6xl">
          <DialogHeader>
            <DialogTitle>Genera F24</DialogTitle>
            <DialogDescription>Aggrega le ritenute da versare del periodo selezionato.</DialogDescription>
          </DialogHeader>

          {!risultato ? (
            <div className="space-y-4">
              <div className="space-y-2">
                <Label>Mese</Label>
                <Select value={String(mese)} onValueChange={v => setMese(Number(v))}>
                  <SelectTrigger><SelectValue /></SelectTrigger>
                  <SelectContent>
                    {MESI.map((nome, i) => (
                      <SelectItem key={i + 1} value={String(i + 1)}>{nome}</SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </div>
              <div className="space-y-2">
                <Label>Anno</Label>
                <Input type="number" value={anno} onChange={e => setAnno(Number(e.target.value))} />
              </div>
            </div>
          ) : (
            // min-w-0: DialogContent è un grid e i suoi figli hanno min-width:auto. Senza, questo
            // wrapper prenderebbe la larghezza minima della tabella (min-w-[1000px]) e sforerebbe
            // il dialog (riepilogo fuori dal riquadro, tabella tagliata). Con min-w-0 si restringe
            // e lo scroll orizzontale lo fa RitenuteTable, come nel dialog Dettaglio, dove la
            // tabella è figlia diretta del grid e il problema non c'è.
            <div className="min-w-0 space-y-3">
              <div className="rounded-md bg-muted/50 p-3 text-sm">
                <div className="flex justify-between"><span className="text-muted-foreground">Periodo</span><span className="font-medium">{fmtPeriodo(risultato.periodoMese, risultato.periodoAnno)}</span></div>
                <div className="flex justify-between"><span className="text-muted-foreground">Totale ritenute</span><span className="font-medium">{fmtEuro(risultato.totaleRitenute)}</span></div>
                <div className="flex justify-between"><span className="text-muted-foreground">N° ritenute</span><span className="font-medium">{risultato.numeroRitenute}</span></div>
                <div className="flex justify-between"><span className="text-muted-foreground">Scadenza</span><span className="font-medium">{risultato.scadenza}</span></div>
                {(risultato.importoCredito ?? 0) > 0 && (
                  <>
                    <div className="flex justify-between text-green-700">
                      <span>Credito compensato (cod. {risultato.codiceTributoCreditoImposta}, anno {risultato.annoCredito})</span>
                      <span className="font-medium">-{fmtEuro(risultato.importoCredito ?? 0)}</span>
                    </div>
                    <div className="flex justify-between"><span className="text-muted-foreground">Saldo da versare</span><span className="font-medium">{fmtEuro(risultato.saldoNetto ?? risultato.totaleRitenute)}</span></div>
                  </>
                )}
              </div>
              <RitenuteTable
                ritenute={risultato.ritenute}
                periodoF24={{ mese: risultato.periodoMese, anno: risultato.periodoAnno }}
                onApriLink={() => closeGenera(false)}
              />

              {(risultato.crediti?.length ?? 0) > 0 && (
                <SezioneCrediti f24={risultato} compensazioni={compensazioni} onChange={setCompensazioni} />
              )}
            </div>
          )}

          <DialogFooter>
            {!risultato ? (
              <>
                <Button variant="outline" onClick={() => closeGenera(false)}>Annulla</Button>
                <Button onClick={handleGenera} disabled={generating}>
                  {generating && <Loader2 className="h-4 w-4 mr-2 animate-spin" />}
                  Genera
                </Button>
              </>
            ) : (
              <>
                {(risultato.crediti?.length ?? 0) > 0 && (
                  <Button
                    variant="outline"
                    onClick={() => handleApplicaCrediti(risultato, compensazioni, setRisultato, () => setCompensazioni({}))}
                    disabled={applicandoCrediti || totaleCompensato <= 0 || totaleCompensato > risultato.totaleRitenute}
                  >
                    {applicandoCrediti && <Loader2 className="h-4 w-4 mr-2 animate-spin" />}
                    Applica crediti
                  </Button>
                )}
                <Button onClick={() => closeGenera(false)}>Chiudi</Button>
              </>
            )}
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {/* Dialog: dettaglio ritenute collegate.
          max-w-6xl come il dialog "Genera F24": stessa RitenuteTable, stessa larghezza. */}
      <Dialog open={dettaglioOpen} onOpenChange={setDettaglioOpen}>
        <DialogContent className="max-w-6xl">
          <DialogHeader>
            <DialogTitle>
              Dettaglio F24 {dettaglio && fmtPeriodo(dettaglio.periodoMese, dettaglio.periodoAnno)}
            </DialogTitle>
            <DialogDescription>
              {dettaglio && `${dettaglio.numeroRitenute} ritenute — ${fmtEuro(dettaglio.totaleRitenute)}`}
              {dettaglio && (dettaglio.importoCredito ?? 0) > 0 &&
                ` — credito compensato ${fmtEuro(dettaglio.importoCredito ?? 0)} (cod. ${dettaglio.codiceTributoCreditoImposta}) — saldo ${fmtEuro(dettaglio.saldoNetto ?? dettaglio.totaleRitenute)}`}
            </DialogDescription>
          </DialogHeader>
          {dettaglio && (
            <RitenuteTable
              ritenute={dettaglio.ritenute}
              periodoF24={{ mese: dettaglio.periodoMese, anno: dettaglio.periodoAnno }}
              onApriLink={() => setDettaglioOpen(false)}
            />
          )}
          {dettaglio && creditiModificabili(dettaglio) && (dettaglio.crediti?.length ?? 0) > 0 && (
            <SezioneCrediti f24={dettaglio} compensazioni={compensazioniDettaglio} onChange={setCompensazioniDettaglio} />
          )}
          <DialogFooter>
            {dettaglio && creditiModificabili(dettaglio) && (dettaglio.crediti?.length ?? 0) > 0 && (
              <Button
                variant="outline"
                onClick={() => handleApplicaCrediti(dettaglio, compensazioniDettaglio, setDettaglio,
                  () => setCompensazioniDettaglio({}))}
                disabled={applicandoCrediti || totaleCompensatoDettaglio <= 0
                  || totaleCompensatoDettaglio > dettaglio.totaleRitenute}
              >
                {applicandoCrediti && <Loader2 className="h-4 w-4 mr-2 animate-spin" />}
                Applica crediti
              </Button>
            )}
            <Button variant="outline" onClick={() => setDettaglioOpen(false)}>Chiudi</Button>
            <Button onClick={() => dettaglio && stampaDettaglioF24(dettaglio)} className="gap-2">
              <Printer className="h-4 w-4" /> Stampa dettaglio
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {/* Conferma marca pagato (operazione irreversibile) */}
      <AlertDialog open={!!pagatoTarget} onOpenChange={(open) => !open && setPagatoTarget(null)}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Conferma pagamento F24</AlertDialogTitle>
            <AlertDialogDescription>
              {pagatoTarget && `Stai per segnare come pagato il modello F24 del periodo ${fmtPeriodo(pagatoTarget.periodoMese, pagatoTarget.periodoAnno)} per un importo di ${fmtEuro(pagatoTarget.saldoNetto ?? pagatoTarget.totalAmount)}. Questa operazione non può essere annullata.`}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Annulla</AlertDialogCancel>
            <AlertDialogAction onClick={handlePagato} className="bg-destructive text-destructive-foreground hover:bg-destructive/90">
              Confermo il pagamento
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
};

/** Ritenuta di un periodo diverso da quello dell'F24: è un arretrato recuperato. */
/** Somma degli importi digitati nei campi di compensazione. */
const sommaCompensazioni = (valori: Record<number, string>) =>
  Object.values(valori).reduce((s, v) => s + (parseFloat(v) || 0), 0);

/** Crediti compensabili solo su un F24 non pagato e non inviato (stessa regola del backend). */
const creditiModificabili = (f24: F24GenerazioneResult) => f24.stato !== 'paid' && f24.stato !== 'sent';

/**
 * Crediti dello stesso periodo dell'F24 proposti fino a coprire le ritenute, nell'ordine
 * (la somma compensata non può superare il totale, il backend lo rifiuterebbe).
 */
const proponiCreditiPeriodo = (f24: F24GenerazioneResult): Record<number, string> => {
  let residuo = f24.totaleRitenute;
  const proposte: Record<number, string> = {};
  for (const c of f24.crediti ?? []) {
    if (c.periodoMese !== f24.periodoMese || c.periodoAnno !== f24.periodoAnno) continue;
    const importo = Math.min(c.importoCredito, residuo);
    if (importo <= 0) break;
    proposte[c.ledgerId] = importo.toFixed(2);
    residuo = Math.round((residuo - importo) * 100) / 100;
  }
  return proposte;
};

/**
 * Crediti d'imposta disponibili (da NDC) con i campi importo da compensare e il riepilogo
 * del saldo. Usata dal dialog di generazione e dal dettaglio F24.
 */
const SezioneCrediti = ({ f24, compensazioni, onChange }: {
  f24: F24GenerazioneResult;
  compensazioni: Record<number, string>;
  onChange: (valori: Record<number, string>) => void;
}) => {
  const totaleCompensato = sommaCompensazioni(compensazioni);
  const saldoNetto = Math.max(0, f24.totaleRitenute - totaleCompensato);
  return (
    <div className="mt-4 border rounded-md p-3 space-y-3 bg-green-50/30 dark:bg-green-950/10">
      <h4 className="text-sm font-medium flex items-center gap-2 text-green-800 dark:text-green-300">
        Crediti d'imposta disponibili
        <span className="text-xs text-muted-foreground font-normal">(da note di credito)</span>
      </h4>
      {(f24.importoCredito ?? 0) > 0 && (
        <p className="text-xs text-muted-foreground">
          Questo F24 ha già {fmtEuro(f24.importoCredito ?? 0)} di crediti compensati:
          applicando nuovi importi la compensazione viene sostituita.
        </p>
      )}
      {f24.crediti!.map(c => {
        const max = Math.min(c.importoCredito, f24.totaleRitenute);
        return (
          <div key={c.ledgerId} className="flex flex-wrap items-center gap-3 text-sm">
            <div className="flex-1 min-w-[12rem]">
              <span className="font-medium">{c.ndcDocumentNumber}</span>
              <span className="text-xs text-muted-foreground ml-2">
                {c.ndcDataEmissione} — anno {c.annoRiferimento}
              </span>
            </div>
            <span className="text-xs text-muted-foreground w-24 text-right">
              max {fmtEuro(c.importoCredito)}
            </span>
            <Input
              type="number"
              placeholder="€"
              value={compensazioni[c.ledgerId] ?? ''}
              onChange={e => {
                const val = parseFloat(e.target.value) || 0;
                onChange({
                  ...compensazioni,
                  [c.ledgerId]: val > max ? String(max) : e.target.value,
                });
              }}
              className="w-28 h-7 text-xs"
              min={0}
              max={max}
              step={0.01}
            />
          </div>
        );
      })}
      {totaleCompensato > 0 && (
        <div className="border-t pt-2 space-y-1 text-sm mt-2">
          <div className="flex justify-between text-muted-foreground">
            <span>Totale ritenute</span>
            <span>{fmtEuro(f24.totaleRitenute)}</span>
          </div>
          <div className="flex justify-between text-green-700">
            <span>Credito compensato</span>
            <span>-{fmtEuro(totaleCompensato)}</span>
          </div>
          <div className="flex justify-between font-medium border-t pt-1">
            <span>Saldo da versare</span>
            <span className={saldoNetto === 0 ? 'text-green-600' : ''}>{fmtEuro(saldoNetto)}</span>
          </div>
          {totaleCompensato > f24.totaleRitenute && (
            <p className="text-xs text-destructive">
              ⚠ Il credito supera le ritenute del periodo ({fmtEuro(f24.totaleRitenute)}).
            </p>
          )}
        </div>
      )}
    </div>
  );
};

const isArretrato = (
  r: F24GenerazioneResult['ritenute'][number],
  periodoF24: { mese: number; anno: number },
) => r.periodoMese != null && r.periodoAnno != null
  && (r.periodoMese !== periodoF24.mese || r.periodoAnno !== periodoF24.anno);

/** Stesso stile dei link della colonna "Ricevuta" di SettlementDetail (copia locale). */
const LINK_CLASS = 'hover:underline rounded-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';

/**
 * Click su un link della tabella: non risale alla riga e, se apre nella stessa scheda, chiude
 * prima il dialog (altrimenti Radix può lasciare il body bloccato). Ctrl/Cmd/Shift o tasto
 * centrale aprono altrove: il dialog resta aperto.
 */
const clickLink = (e: MouseEvent, onApriLink: () => void) => {
  e.stopPropagation();
  if (e.button === 0 && !e.ctrlKey && !e.metaKey && !e.shiftKey && !e.altKey) onApriLink();
};

const RitenuteTable = ({
  ritenute, periodoF24, onApriLink,
}: {
  ritenute: F24GenerazioneResult['ritenute'];
  periodoF24: { mese: number; anno: number };
  /** Chiamata prima di navigare nella stessa scheda (chiude il dialog). */
  onApriLink: () => void;
}) => (
  <div className="max-h-96 overflow-x-auto overflow-y-auto">
    <Table className="min-w-[1000px]">
      <TableHeader>
        <TableRow>
          <TableHead className="whitespace-nowrap">Ricevuta</TableHead>
          <TableHead className="whitespace-nowrap">Ospite</TableHead>
          <TableHead className="whitespace-nowrap">Immobile</TableHead>
          <TableHead className="whitespace-nowrap">Proprietario</TableHead>
          <TableHead className="whitespace-nowrap">Check-in</TableHead>
          <TableHead className="whitespace-nowrap">Check-out</TableHead>
          <TableHead className="whitespace-nowrap">Periodo</TableHead>
          <TableHead className="text-right whitespace-nowrap">Canone €</TableHead>
          <TableHead className="text-right whitespace-nowrap">Aliq. %</TableHead>
          <TableHead className="text-right whitespace-nowrap">Ritenuta €</TableHead>
        </TableRow>
      </TableHeader>
      <TableBody>
        {ritenute.map(r => (
          <TableRow key={r.id}>
            <TableCell className="whitespace-nowrap">
              {/* Numero ricevuta (link al documento), eventuale NDC collegata e sotto il codice
                  prenotazione (link al booking). Link veri: focus con Tab e apertura con Invio. */}
              {r.ricevutaId && r.ricevutaNumber ? (
                <span className="flex items-center gap-1.5">
                  <Link
                    to={`/documents/${r.ricevutaId}`}
                    className={LINK_CLASS + ' font-mono text-sm'}
                    onClick={e => clickLink(e, onApriLink)}
                  >
                    {r.ricevutaNumber}
                  </Link>
                  {r.ricevutaAnnullata && (
                    <Badge variant="outline" className="text-xs font-normal text-destructive border-destructive/40">
                      annullata
                    </Badge>
                  )}
                </span>
              ) : (
                <span className="flex items-center gap-2">
                  <span className="text-muted-foreground">—</span>
                  <Badge variant="outline" className="text-xs font-normal text-warning border-warning/40">
                    Senza ricevuta
                  </Badge>
                </span>
              )}
              {r.ndcId && r.ndcNumber && (
                <span className="block text-xs text-muted-foreground">
                  NDC{' '}
                  <Link
                    to={`/documents/${r.ndcId}`}
                    className={LINK_CLASS + ' font-mono'}
                    onClick={e => clickLink(e, onApriLink)}
                  >
                    {r.ndcNumber}
                  </Link>
                </span>
              )}
              {r.bookingId ? (
                <Link
                  to={`/bookings/${r.bookingId}`}
                  className={LINK_CLASS + ' block w-fit font-mono text-xs text-muted-foreground'}
                  onClick={e => clickLink(e, onApriLink)}
                >
                  {r.bookingExternalId ?? `#${r.bookingId}`}
                </Link>
              ) : (
                <span className="block font-mono text-xs text-muted-foreground">{r.bookingExternalId ?? '—'}</span>
              )}
            </TableCell>
            <TableCell className="text-sm">{r.guestName ?? '—'}</TableCell>
            <TableCell className="text-sm">{r.propertyName ?? '—'}</TableCell>
            <TableCell className="text-sm">{r.ownerName ?? '—'}</TableCell>
            <TableCell className="text-sm">{r.checkinDate ?? '—'}</TableCell>
            <TableCell className="text-sm">{r.checkoutDate ?? '—'}</TableCell>
            <TableCell className="whitespace-nowrap text-sm">
              {r.periodoMese != null && r.periodoAnno != null
                ? fmtPeriodo(r.periodoMese, r.periodoAnno) : '—'}
              {isArretrato(r, periodoF24) && (
                <Badge className="ml-1.5 bg-warning/10 text-warning">arretrato</Badge>
              )}
            </TableCell>
            <TableCell className="text-right">{fmtEuro(r.canoneLocazione)}</TableCell>
            <TableCell className="text-right">{r.aliquotaRitenuta}</TableCell>
            <TableCell className="text-right font-medium">{fmtEuro(r.ritenutaAmount)}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  </div>
);

/**
 * Stampa del dettaglio in una finestra dedicata: il contenuto del dialog vive in un
 * portal di Radix, quindi nasconderlo via @media print sulla pagina non funziona.
 * Stesso approccio già usato per l'anteprima del modello F24.
 */
/** Escape HTML per i valori inseriti nelle stringhe di stampa; null/undefined → "—". */
const escHtml = (v: unknown) => String(v ?? '—')
  .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
  .replace(/"/g, '&quot;').replace(/'/g, '&#39;');

/**
 * Cella "Ricevuta" della stampa, allineata a RitenuteTable ma senza link: numero ricevuta
 * (+ "(annullata)") e NDC su una riga ciascuno senza a capo, sotto il codice prenotazione.
 */
const cellaRicevutaStampa = (r: F24GenerazioneResult['ritenute'][number]) => `
      <td class="ric">
        <div class="nowrap mono">${r.ricevutaNumber ? escHtml(r.ricevutaNumber) : '—'}${
          r.ricevutaNumber && r.ricevutaAnnullata ? ' <span class="ann">(annullata)</span>' : ''}</div>${
        r.ndcNumber ? `
        <div class="nowrap small">NDC <span class="mono">${escHtml(r.ndcNumber)}</span></div>` : ''}
        <div class="small grey mono codice">${escHtml(r.bookingExternalId)}</div>
      </td>`;

const stampaDettaglioF24 = (d: F24GenerazioneResult) => {
  const periodo = escHtml(fmtPeriodo(d.periodoMese, d.periodoAnno));
  const righe = d.ritenute.map(r => `
    <tr>${cellaRicevutaStampa(r)}
      <td>${escHtml(r.guestName)}</td>
      <td>${escHtml(r.propertyName)}</td>
      <td>${escHtml(r.ownerName)}</td>
      <td>${escHtml(r.checkinDate)}</td>
      <td>${escHtml(r.checkoutDate)}</td>
      <td>${escHtml(r.periodoMese != null && r.periodoAnno != null ? fmtPeriodo(r.periodoMese, r.periodoAnno) : null)}${
        isArretrato(r, { mese: d.periodoMese, anno: d.periodoAnno }) ? ' <span class="arr">arretrato</span>' : ''}</td>
      <td class="num">${escHtml(fmtEuro(r.canoneLocazione))}</td>
      <td class="num">${escHtml(r.aliquotaRitenuta)}</td>
      <td class="num bold">${escHtml(fmtEuro(r.ritenutaAmount))}</td>
    </tr>`).join('');

  const win = window.open('', '_blank');
  if (!win) return;
  win.document.write(`<html><head><title>Dettaglio F24 ${periodo}</title><style>
    * { box-sizing: border-box; }
    body { font-family: system-ui, sans-serif; margin: 24px; color: #1a1a1a; }
    h1 { font-size: 16px; margin: 0 0 4px; }
    .sub { font-size: 12px; color: #555; margin-bottom: 16px; }
    table { width: 100%; border-collapse: collapse; font-size: 10px; }
    th { background: #f0f2f5; border: 1px solid #b0bec5; padding: 5px 6px; text-align: left;
         font-size: 9px; text-transform: uppercase; color: #546e7a; }
    td { border: 1px solid #b0bec5; padding: 5px 6px; }
    .mono { font-family: 'Courier New', monospace; }
    .num { text-align: right; }
    .bold { font-weight: bold; }
    .arr { background: #fef3c7; color: #92400e; padding: 1px 5px; border-radius: 3px; font-size: 9px; }
    tfoot td { background: #e8edf3; font-weight: bold; }
    .nowrap { white-space: nowrap; }
    .small { font-size: 9px; }
    .grey { color: #666; }
    .ann { color: #b91c1c; }
    .ric .codice { word-break: break-all; }
    @media print { body { margin: 0; } }
  </style></head><body>
    <h1>Dettaglio F24 — periodo ${periodo}</h1>
    <div class="sub">${escHtml(d.numeroRitenute)} ritenute — totale ${escHtml(fmtEuro(d.totaleRitenute))} — stato ${escHtml(statusLabels[d.stato] ?? d.stato)}</div>
    <table>
      <thead><tr>
        <th>Ricevuta</th><th>Ospite</th><th>Immobile</th><th>Proprietario</th>
        <th>Check-in</th><th>Check-out</th><th>Periodo</th>
        <th class="num">Canone €</th><th class="num">Aliq. %</th><th class="num">Ritenuta €</th>
      </tr></thead>
      <tbody>${righe}</tbody>
      <tfoot><tr><td colspan="9">TOTALE</td><td class="num">${escHtml(fmtEuro(d.totaleRitenute))}</td></tr></tfoot>
    </table>
  </body></html>`);
  win.document.close();
  win.focus();
  win.print();
};

export default F24List;
