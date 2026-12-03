import { useRef, useState } from 'react';
import { AlertTriangle, Loader2, SearchCheck, Upload } from 'lucide-react';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import {
  AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent,
  AlertDialogDescription, AlertDialogFooter, AlertDialogHeader, AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import SdiDisabilitatoTooltip from '@/components/document/SdiDisabilitatoTooltip';
import {
  applicaSdiEsito, caricaSdiNotifica, getSdiEsito, type SdiEsitoDocumento, type SdiNotifica,
} from '@/api/documentApi';
import { useToast } from '@/hooks/use-toast';

const TIPI: Record<string, { label: string; className: string; effetto: string }> = {
  RC: { label: 'Consegnata (RC)', className: 'bg-success/10 text-success border-success/20', effetto: 'Accettato AdE' },
  MC: { label: 'Mancata consegna (MC)', className: 'bg-success/10 text-success border-success/20', effetto: 'Accettato AdE (fattura nel cassetto fiscale del destinatario)' },
  NS: { label: 'Scartata (NS)', className: 'bg-destructive/10 text-destructive border-destructive/20', effetto: 'Rifiutato SDI' },
  MT: { label: 'Metadati (MT)', className: 'bg-muted text-muted-foreground', effetto: 'nessun cambio di stato, la notifica viene solo archiviata' },
};

const CARTELLE: Record<string, string> = {
  incoming: 'da elaborare',
  non_abbinati: 'non abbinata',
  elaborati: 'archiviata',
};

const fmtData = (d?: string) => {
  if (!d) return undefined;
  const t = new Date(d);
  return Number.isNaN(t.getTime()) ? d : t.toLocaleString('it-IT');
};

interface Props {
  documentId: number;
  /** Solo tenant_admin applica e carica: gli altri vedono solo l'elenco. */
  puoModificare: boolean;
  sdiDisabilitato: boolean;
  /** Dopo un esito applicato: il dettaglio documento si ricarica. */
  onApplicato: () => void;
}

/**
 * Controllo dell'esito SDI del singolo documento: elenco delle notifiche trovate (attuale e
 * invii precedenti) con gli errori di scarto, "Applica esito" con conferma e caricamento a
 * mano di una notifica, che va in incoming/ e si applica poi dall'elenco.
 */
const EsitoSdiDocumento = ({ documentId, puoModificare, sdiDisabilitato, onApplicato }: Props) => {
  const { toast } = useToast();
  const [esito, setEsito] = useState<SdiEsitoDocumento | null>(null);
  const [loading, setLoading] = useState(false);
  const [daApplicare, setDaApplicare] = useState<SdiNotifica | null>(null);
  const [applicando, setApplicando] = useState(false);
  const [caricando, setCaricando] = useState(false);
  const inputFile = useRef<HTMLInputElement>(null);

  const controlla = async () => {
    setLoading(true);
    try {
      setEsito(await getSdiEsito(documentId));
    } catch (err) {
      toast({ title: 'Controllo esito non riuscito', description: (err as Error).message, variant: 'destructive' });
    } finally {
      setLoading(false);
    }
  };

  const applica = async () => {
    if (!daApplicare) return;
    setApplicando(true);
    try {
      const r = await applicaSdiEsito(documentId, daApplicare.nomeFile);
      toast({ title: 'Esito applicato', description: r.message });
      setDaApplicare(null);
      onApplicato();
      setEsito(await getSdiEsito(documentId));
    } catch (err) {
      toast({ title: 'Esito non applicato', description: (err as Error).message, variant: 'destructive' });
    } finally {
      setApplicando(false);
    }
  };

  const carica = async (file?: File) => {
    if (!file) return;
    setCaricando(true);
    try {
      const n = await caricaSdiNotifica(documentId, file);
      toast({
        title: 'Notifica caricata',
        description: n.applicabile ? `${n.nomeFile}: ora si può applicare dall'elenco` : `${n.nomeFile}: ${n.motivo ?? ''}`,
      });
      setEsito(await getSdiEsito(documentId));
    } catch (err) {
      toast({ title: 'Notifica non caricata', description: (err as Error).message, variant: 'destructive' });
    } finally {
      setCaricando(false);
      if (inputFile.current) inputFile.current.value = '';
    }
  };

  const bloccoModifica = sdiDisabilitato;

  return (
    <div className="space-y-2">
      <div className="flex flex-wrap gap-2">
        <Button variant="outline" size="sm" className="gap-2" onClick={controlla} disabled={loading}>
          {loading ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <SearchCheck className="h-3.5 w-3.5" />}
          Controlla esito SDI
        </Button>
        {puoModificare && (
          <SdiDisabilitatoTooltip disabilitato={bloccoModifica}>
            <Button variant="ghost" size="sm" className="gap-2" disabled={caricando || bloccoModifica}
              onClick={() => inputFile.current?.click()}
              title={bloccoModifica ? undefined : 'Carica a mano una notifica SDI (RC, NS, MC, MT) del progressivo attuale'}>
              {caricando ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Upload className="h-3.5 w-3.5" />}
              Carica notifica
            </Button>
          </SdiDisabilitatoTooltip>
        )}
        <input ref={inputFile} type="file" accept=".xml,application/xml,text/xml" className="hidden"
          onChange={e => carica(e.target.files?.[0])} />
      </div>

      {esito && (
        esito.notifiche.length === 0 ? (
          <p className="text-xs text-muted-foreground">
            Nessuna notifica trovata per il progressivo {esito.progressivoAttuale ?? '—'}
            {esito.progressiviStorici.length > 0 && ` né per gli invii precedenti (${esito.progressiviStorici.join(', ')})`}.
          </p>
        ) : (
          <ul className="space-y-2">
            {esito.notifiche.map(n => {
              const tipo = n.tipo ? TIPI[n.tipo] : undefined;
              return (
                <li key={`${n.cartella}/${n.nomeFile}`} className="rounded-md border px-3 py-2 text-xs space-y-1">
                  <div className="flex flex-wrap items-center gap-2">
                    {tipo
                      ? <Badge variant="outline" className={tipo.className}>{tipo.label}</Badge>
                      : <Badge variant="outline">Non riconosciuta</Badge>}
                    <span className="text-muted-foreground">{CARTELLE[n.cartella] ?? n.cartella}</span>
                    {!n.progressivoAttuale && <Badge variant="outline" className="text-muted-foreground">invio precedente</Badge>}
                    <span className="font-mono break-all ml-auto">{n.nomeFile}</span>
                  </div>
                  <div className="flex flex-wrap gap-x-4 gap-y-0.5 text-muted-foreground">
                    {n.progressivo && <span>Progressivo <span className="font-mono">{n.progressivo}</span></span>}
                    {n.dataRicezione && <span>Ricevuta il {fmtData(n.dataRicezione)}</span>}
                    {n.dataConsegna && <span>Consegnata il {fmtData(n.dataConsegna)}</span>}
                    {n.identificativoSdi && <span>Id SDI <span className="font-mono">{n.identificativoSdi}</span></span>}
                  </div>
                  {n.errori && n.errori.length > 0 && (
                    <ul className="rounded border border-destructive/20 bg-destructive/5 px-2 py-1 text-destructive space-y-0.5">
                      {n.errori.map((e, i) => (
                        <li key={i}><span className="font-mono font-medium">{e.codice}</span> {e.descrizione}</li>
                      ))}
                    </ul>
                  )}
                  {n.erroreLettura && <p className="text-destructive">{n.erroreLettura}</p>}
                  {n.avviso && (
                    <p className="flex items-start gap-1 text-warning">
                      <AlertTriangle className="h-3.5 w-3.5 shrink-0 mt-0.5" /> {n.avviso}
                    </p>
                  )}
                  {n.applicabile ? (
                    puoModificare && (
                      <SdiDisabilitatoTooltip disabilitato={bloccoModifica}>
                        <Button size="sm" variant="outline" disabled={bloccoModifica || applicando}
                          onClick={() => setDaApplicare(n)}>
                          Applica esito
                        </Button>
                      </SdiDisabilitatoTooltip>
                    )
                  ) : (
                    n.motivo && !n.erroreLettura && <p className="text-muted-foreground">{n.motivo}</p>
                  )}
                </li>
              );
            })}
          </ul>
        )
      )}

      <AlertDialog open={daApplicare != null} onOpenChange={o => { if (!o && !applicando) setDaApplicare(null); }}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Applicare l'esito SDI?</AlertDialogTitle>
            <AlertDialogDescription>
              {daApplicare && (
                <>
                  Notifica <span className="font-mono">{daApplicare.nomeFile}</span>:{' '}
                  {daApplicare.tipo === 'MT'
                    ? 'metadati, lo stato del documento non cambia.'
                    : <>il documento passerà a <strong>{daApplicare.tipo ? TIPI[daApplicare.tipo]?.effetto : '—'}</strong>.</>}
                  {' '}La notifica verrà archiviata e l'operazione registrata nell'audit, come nell'elaborazione delle risposte SDI.
                </>
              )}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel disabled={applicando}>Annulla</AlertDialogCancel>
            <AlertDialogAction disabled={applicando} onClick={e => { e.preventDefault(); applica(); }}>
              {applicando ? 'Applico…' : 'Applica esito'}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
};

export default EsitoSdiDocumento;
