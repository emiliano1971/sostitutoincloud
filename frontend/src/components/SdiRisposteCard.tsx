import { useEffect, useState } from 'react';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { Loader2, RefreshCw } from 'lucide-react';
import { getSdiRisposte, updateSdiRisposte } from '@/api/tenantApi';
import type { SdiRisposteConfig } from '@/api/settingsApi';
import SdiRisposteUltima from '@/components/SdiRisposteUltima';
import { useToast } from '@/hooks/use-toast';

/** Minimo di tenant_settings.sdi_risposte_intervallo_min (CHECK della migration 046). */
const INTERVALLO_MIN = 5;

/**
 * Card del dettaglio tenant (solo super_admin, area /admin): verifica automatica delle risposte
 * SDI, indipendente da "Invio SDI abilitato". Il tenant_admin la vede in sola lettura nelle
 * proprie impostazioni.
 */
const SdiRisposteCard = ({ tenantId }: { tenantId: number }) => {
  const { toast } = useToast();
  const [config, setConfig] = useState<SdiRisposteConfig | null>(null);
  const [auto, setAuto] = useState(false);
  const [intervallo, setIntervallo] = useState('15');
  const [errore, setErrore] = useState<string | null>(null);
  const [salvataggio, setSalvataggio] = useState(false);

  const applica = (c: SdiRisposteConfig) => {
    setConfig(c);
    setAuto(c.auto);
    setIntervallo(String(c.intervalloMin));
  };

  useEffect(() => {
    getSdiRisposte(tenantId).then(applica).catch(err => setErrore(err.message));
  }, [tenantId]);

  const minuti = Number(intervallo);
  const intervalloValido = Number.isInteger(minuti) && minuti >= INTERVALLO_MIN;
  const modificato = config != null && (auto !== config.auto || minuti !== config.intervalloMin);

  const salva = async () => {
    if (!intervalloValido) return;
    setSalvataggio(true);
    try {
      const c = await updateSdiRisposte(tenantId, { auto, intervalloMin: minuti });
      applica(c);
      toast({
        title: 'Verifica automatica risposte SDI',
        description: c.auto ? `Attiva, ogni ${c.intervalloMin} minuti` : 'Spenta',
      });
    } catch (err) {
      toast({ title: 'Errore', description: (err as Error).message, variant: 'destructive' });
    } finally {
      setSalvataggio(false);
    }
  };

  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2 text-base">
          <RefreshCw className="h-4 w-4" /> Risposte SDI automatiche
        </CardTitle>
      </CardHeader>
      <CardContent className="space-y-4 text-sm">
        {errore ? (
          <p className="text-destructive">{errore}</p>
        ) : !config ? (
          <div className="flex items-center gap-2 text-muted-foreground">
            <Loader2 className="h-4 w-4 animate-spin" /> Caricamento…
          </div>
        ) : (
          <>
            <div className="flex items-center justify-between gap-2">
              <div>
                <Label htmlFor="sdiRisposteAuto">Verifica automatica</Label>
                <p className="text-xs text-muted-foreground">
                  Legge le risposte SDI del tenant come "Verifica risposte SDI". Non trasmette nulla:
                  funziona anche con l'invio SDI disabilitato.
                </p>
              </div>
              <Switch id="sdiRisposteAuto" checked={auto} onCheckedChange={setAuto} />
            </div>
            <div className="space-y-1">
              <Label htmlFor="sdiRisposteIntervallo">Ogni (minuti)</Label>
              <Input
                id="sdiRisposteIntervallo"
                type="number"
                min={INTERVALLO_MIN}
                step={1}
                value={intervallo}
                onChange={e => setIntervallo(e.target.value)}
                className="w-28"
              />
              {!intervalloValido && (
                <p className="text-xs text-destructive">Minimo {INTERVALLO_MIN} minuti</p>
              )}
            </div>
            <SdiRisposteUltima ultima={config.ultima} />
            <Button size="sm" className="w-full" disabled={!modificato || !intervalloValido || salvataggio} onClick={salva}>
              {salvataggio ? <Loader2 className="h-4 w-4 animate-spin" /> : 'Salva'}
            </Button>
          </>
        )}
      </CardContent>
    </Card>
  );
};

export default SdiRisposteCard;
