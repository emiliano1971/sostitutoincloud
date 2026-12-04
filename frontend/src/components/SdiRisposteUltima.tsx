import { AlertCircle, CheckCircle2 } from 'lucide-react';
import type { SdiRisposteEsecuzione } from '@/api/settingsApi';

const dataOra = (iso?: string) =>
  iso ? new Date(iso).toLocaleString('it-IT', { dateStyle: 'short', timeStyle: 'short' }) : '—';

const plurale = (n: number, uno: string, molti: string) => `${n} ${n === 1 ? uno : molti}`;

/**
 * Riga "Ultima verifica" della verifica delle risposte SDI (job automatico o pulsante), usata
 * nelle impostazioni del tenant (sola lettura) e nel dettaglio tenant del super_admin.
 */
const SdiRisposteUltima = ({ ultima }: { ultima?: SdiRisposteEsecuzione }) => {
  if (!ultima) {
    return <p className="text-xs text-muted-foreground">Ultima verifica: mai eseguita</p>;
  }
  const quando = `${dataOra(ultima.avviataAt)} (${ultima.origine === 'job' ? 'automatica' : 'manuale'})`;
  if (ultima.errore) {
    return (
      <div className="space-y-0.5 text-xs">
        <p className="flex items-start gap-1 text-destructive">
          <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" />
          <span>Ultima verifica {quando}: non eseguita — {ultima.errore}</span>
        </p>
        <p className="text-muted-foreground">
          Ultima verifica riuscita: {ultima.ultimaOkAt ? dataOra(ultima.ultimaOkAt) : 'nessuna'}
        </p>
      </div>
    );
  }
  const durata = ultima.durataMs < 1000 ? `${ultima.durataMs} ms` : `${(ultima.durataMs / 1000).toLocaleString('it-IT', { maximumFractionDigits: 1 })} s`;
  const conteggi = [
    plurale(ultima.elaborati, 'esito elaborato', 'esiti elaborati'),
    ultima.scartati > 0 ? plurale(ultima.scartati, 'scarto', 'scarti') : null,
    ultima.nonAbbinati > 0 ? plurale(ultima.nonAbbinati, 'non abbinato', 'non abbinati') : null,
  ].filter(Boolean).join(', ');
  return (
    <p className="flex items-start gap-1 text-xs text-muted-foreground">
      <CheckCircle2 className="mt-0.5 h-3.5 w-3.5 shrink-0 text-success" />
      <span>Ultima verifica {quando}, {durata}: {conteggi}</span>
    </p>
  );
};

export default SdiRisposteUltima;
