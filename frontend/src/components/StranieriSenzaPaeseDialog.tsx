import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button } from '@/components/ui/button';
import {
  Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle,
} from '@/components/ui/dialog';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { getPaeseMancante, updateBookingGuest, type PaeseMancante } from '@/api/bookingApi';
import { useToast } from '@/hooks/use-toast';

interface Props {
  open: boolean;
  onClose: () => void;
  /** Chiamata dopo ogni paese applicato: la lista prenotazioni si ricarica. */
  onApplicato: () => void;
}

const fmtData = (d: string) => new Date(d).toLocaleDateString('it-IT');

/**
 * Elenco "Stranieri senza paese": ospiti esteri senza paese ISO, per i quali l'invio SDI è
 * bloccato. Il paese suggerito viene dal vecchio campo nazione e si applica riga per riga, su
 * conferma esplicita: nulla viene aggiornato in automatico.
 */
const StranieriSenzaPaeseDialog = ({ open, onClose, onApplicato }: Props) => {
  const { toast } = useToast();
  const [righe, setRighe] = useState<PaeseMancante[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [inCorso, setInCorso] = useState<number | null>(null);

  useEffect(() => {
    if (!open) return;
    let annullato = false;
    setLoading(true);
    setError(null);
    getPaeseMancante()
      .then(r => { if (!annullato) setRighe(r); })
      .catch(err => { if (!annullato) setError((err as Error).message); })
      .finally(() => { if (!annullato) setLoading(false); });
    return () => { annullato = true; };
  }, [open]);

  const applica = async (r: PaeseMancante) => {
    if (!r.suggerimentoIso) return;
    setInCorso(r.bookingId);
    try {
      // PATCH parziale: solo il paese (il nome è quello già salvato, gli altri campi restano)
      await updateBookingGuest(r.bookingId, { guestName: r.guestName, guestPaeseIso: r.suggerimentoIso });
      setRighe(prev => prev.filter(x => x.bookingId !== r.bookingId));
      toast({ title: 'Paese applicato', description: `${r.guestName}: ${r.suggerimentoNome} (${r.suggerimentoIso})` });
      onApplicato();
    } catch (err) {
      toast({ title: 'Errore', description: (err as Error).message, variant: 'destructive' });
    } finally {
      setInCorso(null);
    }
  };

  return (
    <Dialog open={open} onOpenChange={o => { if (!o && inCorso == null) onClose(); }}>
      <DialogContent className="max-w-3xl">
        <DialogHeader>
          <DialogTitle>Stranieri senza paese</DialogTitle>
          <DialogDescription>
            Ospiti esteri senza paese: la fattura non può essere inviata allo SDI. Il suggerimento
            viene dal vecchio campo nazione e si applica solo riga per riga; senza suggerimento il
            paese va indicato dalla prenotazione.
          </DialogDescription>
        </DialogHeader>

        {loading && <p className="text-sm text-muted-foreground">Caricamento…</p>}
        {error && <p className="text-sm text-destructive">{error}</p>}
        {!loading && !error && righe.length === 0 && (
          <p className="text-sm text-muted-foreground">Nessun ospite straniero senza paese.</p>
        )}
        {!loading && !error && righe.length > 0 && (
          <div className="max-h-[60vh] overflow-y-auto">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Prenotazione</TableHead>
                  <TableHead>Ospite</TableHead>
                  <TableHead>Check-in</TableHead>
                  <TableHead>Vecchio campo</TableHead>
                  <TableHead>Suggerimento</TableHead>
                  <TableHead className="w-28"></TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {righe.map(r => (
                  <TableRow key={r.bookingId}>
                    <TableCell className="text-sm">
                      <Link to={`/bookings/${r.bookingId}`} className="text-primary hover:underline">
                        {r.externalBookingId || `#${r.bookingId}`}
                      </Link>
                    </TableCell>
                    <TableCell className="text-sm">{r.guestName}</TableCell>
                    <TableCell className="text-sm whitespace-nowrap">{fmtData(r.checkinDate)}</TableCell>
                    <TableCell className="text-xs font-mono text-muted-foreground">{r.guestCountry ?? '—'}</TableCell>
                    <TableCell className="text-sm">
                      {r.suggerimentoIso ? (
                        <div>
                          <span>{r.suggerimentoNome} ({r.suggerimentoIso})</span>
                          <p className="text-xs text-muted-foreground">{r.origineSuggerimento}</p>
                        </div>
                      ) : <span className="text-xs text-muted-foreground">Nessuno: da indicare a mano</span>}
                    </TableCell>
                    <TableCell className="text-right">
                      {r.suggerimentoIso ? (
                        <Button size="sm" variant="outline" disabled={inCorso != null} onClick={() => applica(r)}>
                          {inCorso === r.bookingId ? 'Applico…' : 'Applica'}
                        </Button>
                      ) : (
                        <Button size="sm" variant="ghost" asChild>
                          <Link to={`/bookings/${r.bookingId}`}>Apri</Link>
                        </Button>
                      )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </DialogContent>
    </Dialog>
  );
};

export default StranieriSenzaPaeseDialog;
