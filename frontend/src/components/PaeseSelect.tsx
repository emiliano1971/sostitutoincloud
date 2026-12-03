import { useEffect, useMemo, useState } from 'react';
import { Check, ChevronsUpDown } from 'lucide-react';
import { Button } from '@/components/ui/button';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { Command, CommandEmpty, CommandGroup, CommandInput, CommandItem, CommandList } from '@/components/ui/command';
import { getNazioni, type Nazione } from '@/api/lookupApi';
import { cn } from '@/lib/utils';

/**
 * Valore del campo Paese: codice ISO alpha-2 ("FR"), oppure "istat:272" per un paese attivo
 * senza codice ISO (Kosovo, Sark), oppure "" se non indicato.
 */
export type PaeseValore = string;

/** Prefisso del valore per i paesi senza ISO: si salva il nome in guest_country, non l'ISO. */
export const PREFISSO_SENZA_ISO = 'istat:';

export const MSG_PAESE_SENZA_ISO =
  'Paese senza codice ISO: la fattura non potrà essere inviata allo SDI.';
export const MSG_PAESE_MANCANTE =
  'Senza paese la fattura non potrà essere inviata allo SDI.';

/** Nazioni attive, Italia compresa. Una sola richiesta, in cache. */
export function useNazioni(): Nazione[] {
  const [nazioni, setNazioni] = useState<Nazione[]>([]);
  useEffect(() => {
    let attivo = true;
    getNazioni()
      .then(n => { if (attivo) setNazioni(n); })
      .catch(() => { if (attivo) setNazioni([]); });
    return () => { attivo = false; };
  }, []);
  return nazioni;
}

/** Nazioni attive escluse l'Italia (il campo serve con "Straniero"). */
export function useNazioniEstere(): Nazione[] {
  const nazioni = useNazioni();
  return useMemo(() => nazioni.filter(x => x.iso2 !== 'IT'), [nazioni]);
}

/** "Francia (FR)" dal codice ISO; il solo codice se la lookup non è (ancora) caricata. */
export function etichettaPaese(nazioni: Nazione[], iso?: string): string | undefined {
  if (!iso) return undefined;
  const n = nazioni.find(x => x.iso2 === iso.toUpperCase());
  return n ? `${n.nomeIt} (${n.iso2})` : iso.toUpperCase();
}

const NAZIONI_ITALIA = ['100000100', 'italia', 'it', 'ita', 'italy'];

/**
 * Ospite straniero senza paese ISO, con le stesse regole del backend (invio SDI bloccato):
 * estero se la nazione non è italiana o se il CF è il fittizio EST.
 */
export function stranieroSenzaPaese(guestCountry?: string, guestPaeseIso?: string, guestTaxCode?: string): boolean {
  if (guestPaeseIso) return false;
  const c = guestCountry?.trim().toLowerCase();
  return (!!c && !NAZIONI_ITALIA.includes(c)) || !!guestTaxCode?.trim().toUpperCase().startsWith('EST');
}

export const valoreDiNazione = (n: Nazione): PaeseValore =>
  n.iso2 ?? `${PREFISSO_SENZA_ISO}${n.codiceIstat}`;

/**
 * Valore iniziale del campo dai dati salvati: l'ISO se c'è, altrimenti il paese senza ISO
 * riconosciuto da guest_country: codice a 9 cifre ('100000' + codice ISTAT, come salvano il
 * backend e l'import) oppure il nome dei dati salvati in precedenza.
 */
export function valoreIniziale(nazioni: Nazione[], paeseIso?: string, guestCountry?: string): PaeseValore {
  if (paeseIso) return paeseIso.toUpperCase();
  const c = guestCountry?.trim().toLowerCase();
  const senzaIso = c ? nazioni.find(n => !n.iso2 && (`100000${n.codiceIstat}` === c
    || n.nomeIt.toLowerCase() === c || n.nomeEn.toLowerCase() === c)) : undefined;
  return senzaIso ? valoreDiNazione(senzaIso) : '';
}

/**
 * Campi da inviare al backend per il paese scelto: ISO in guestPaeseIso; per un paese senza
 * ISO guestPaeseIso vuoto e il nome in guestCountry (il blocco SDI lo riconosce dal nome).
 */
export function campiPaese(nazioni: Nazione[], valore: PaeseValore): { guestPaeseIso: string; nomeSenzaIso?: string } {
  if (valore.startsWith(PREFISSO_SENZA_ISO)) {
    const n = nazioni.find(x => `${PREFISSO_SENZA_ISO}${x.codiceIstat}` === valore);
    return { guestPaeseIso: '', nomeSenzaIso: n?.nomeIt };
  }
  return { guestPaeseIso: valore };
}

interface PaeseSelectProps {
  nazioni: Nazione[];
  value: PaeseValore;
  onChange: (v: PaeseValore) => void;
}

/** Select con ricerca del paese dell'ospite straniero, con l'avviso SDI sotto il campo. */
const PaeseSelect = ({ nazioni, value, onChange }: PaeseSelectProps) => {
  const [open, setOpen] = useState(false);
  const selezionata = nazioni.find(n => valoreDiNazione(n) === value);
  return (
    <div className="space-y-1">
      <Popover open={open} onOpenChange={setOpen}>
        <PopoverTrigger asChild>
          <Button variant="outline" role="combobox" aria-expanded={open} className="w-full justify-between font-normal">
            {selezionata
              ? `${selezionata.nomeIt}${selezionata.iso2 ? ` (${selezionata.iso2})` : ''}`
              : <span className="text-muted-foreground">Seleziona il paese</span>}
            <ChevronsUpDown className="ml-2 h-4 w-4 shrink-0 opacity-50" />
          </Button>
        </PopoverTrigger>
        <PopoverContent className="w-[--radix-popover-trigger-width] p-0" align="start">
          <Command>
            <CommandInput placeholder="Cerca paese…" />
            <CommandList>
              <CommandEmpty>Nessun paese trovato.</CommandEmpty>
              <CommandGroup>
                {nazioni.map(n => {
                  const v = valoreDiNazione(n);
                  return (
                    <CommandItem
                      key={n.codiceIstat}
                      value={`${n.nomeIt} ${n.nomeEn} ${n.iso2 ?? ''}`}
                      onSelect={() => { onChange(v); setOpen(false); }}
                    >
                      <Check className={cn('mr-2 h-4 w-4', v === value ? 'opacity-100' : 'opacity-0')} />
                      {n.nomeIt}
                      <span className="ml-auto text-xs text-muted-foreground">{n.iso2 ?? 'senza ISO'}</span>
                    </CommandItem>
                  );
                })}
              </CommandGroup>
            </CommandList>
          </Command>
        </PopoverContent>
      </Popover>
      {!value && <p className="text-xs text-warning">{MSG_PAESE_MANCANTE}</p>}
      {value.startsWith(PREFISSO_SENZA_ISO) && <p className="text-xs text-destructive">{MSG_PAESE_SENZA_ISO}</p>}
    </div>
  );
};

export default PaeseSelect;
