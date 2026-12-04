import { isPIVA, isValidCFOrPIVA, normalizzaCF } from '@/lib/fiscalCodeValidator';
import { useEffect, useState } from 'react';
import { Card, CardContent } from '@/components/ui/card';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { Button } from '@/components/ui/button';
import { Switch } from '@/components/ui/switch';
import ComuneAutocomplete from '../../components/ComuneAutocomplete';
import SdiRisposteUltima from '@/components/SdiRisposteUltima';
import { getSettings, updateSettings, type TenantSettingsDTO } from '@/api/settingsApi';
import { EMAIL_OGGETTO_DEFAULT } from '@/lib/emailDocumenti';
import { useLookup } from '@/contexts/LookupContext';

type SaveStatus = { type: 'success' | 'error'; message: string } | null;

const TenantSettings = () => {
  const { lookups, isLoading } = useLookup();
  const [settings, setSettings] = useState<TenantSettingsDTO | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [saveStatus, setSaveStatus] = useState<SaveStatus>(null);
  const [saving, setSaving] = useState(false);
  // Interruttore controllato: da spento disabilita il selettore dell'invio automatico
  const [sdiAbilitato, setSdiAbilitato] = useState(false);
  useEffect(() => {
    if (settings) setSdiAbilitato(settings.sdiAbilitato === true);
  }, [settings]);
  const [companyForm, setCompanyForm] = useState({
    legalName: '', displayName: '', taxCode: '', vatNumber: '',
    administrativeEmail: '', pec: '', phone: '', legalAddress: '',
    cap: '', comune: '', provincia: '',
  });

  useEffect(() => {
    getSettings()
      .then(s => { setSettings(s); })
      .catch(() => setError('Errore nel caricamento delle impostazioni'))
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => {
    if (settings) {
      setCompanyForm({
        legalName: settings.legalName ?? '',
        displayName: settings.displayName ?? '',
        taxCode: settings.taxCode ?? '',
        vatNumber: settings.vatNumber ?? '',
        administrativeEmail: settings.administrativeEmail ?? '',
        pec: settings.pec ?? '',
        phone: settings.phone ?? '',
        legalAddress: settings.legalAddress ?? '',
        cap: settings.cap ?? '',
        comune: settings.comune ?? '',
        provincia: settings.provincia ?? '',
      });
    }
  }, [settings]);

  const showStatus = (status: SaveStatus) => {
    setSaveStatus(status);
    setTimeout(() => setSaveStatus(null), 4000);
  };

  const handleSave = async (data: Partial<TenantSettingsDTO>) => {
    setSaving(true);
    try {
      const updated = await updateSettings(data);
      setSettings(updated);
      showStatus({ type: 'success', message: 'Impostazioni salvate con successo' });
    } catch {
      showStatus({ type: 'error', message: 'Errore durante il salvataggio' });
    } finally {
      setSaving(false);
    }
  };

  // Salvataggio della sezione dati aziendali: il comune è obbligatorio perché
  // alimenta la Sede del CedentePrestatore nell'XML SDI.
  const handleSaveCompany = () => {
    // Stesse regole del backend: P.IVA obbligatoria, CF facoltativo (16 caratteri o 11 cifre, vuoto = P.IVA)
    if (!isPIVA(companyForm.vatNumber)) {
      showStatus({ type: 'error', message: 'Partita IVA: 11 cifre numeriche obbligatorie' });
      return;
    }
    if (companyForm.taxCode.trim() && !isValidCFOrPIVA(companyForm.taxCode)) {
      showStatus({ type: 'error', message: 'Codice fiscale non valido: 16 caratteri alfanumerici o 11 cifre' });
      return;
    }
    if (!companyForm.legalAddress.trim()) {
      showStatus({ type: 'error', message: 'Indirizzo obbligatorio' });
      return;
    }
    if (!companyForm.cap.trim()) {
      showStatus({ type: 'error', message: 'CAP obbligatorio' });
      return;
    }
    if (!companyForm.comune.trim()) {
      showStatus({ type: 'error', message: 'Comune obbligatorio' });
      return;
    }
    handleSave(companyForm);
  };

  if (loading) return <div className="p-6 text-muted-foreground">Caricamento...</div>;
  if (error || !settings) return <div className="p-6 text-destructive">{error ?? 'Errore'}</div>;

  return (
    <div className="space-y-6 max-w-4xl">
      <div>
        <h1 className="text-2xl font-bold">Configurazione Tenant</h1>
        <p className="text-sm text-muted-foreground">Gestisci i parametri del tuo tenant</p>
      </div>

      {saveStatus && (
        <div className={`px-4 py-3 rounded-lg text-sm font-medium border ${
          saveStatus.type === 'success'
            ? 'bg-success/10 text-success border-success/20'
            : 'bg-destructive/10 text-destructive border-destructive/20'
        }`}>
          {saveStatus.message}
        </div>
      )}

      <Tabs defaultValue="company">
        <TabsList>
          <TabsTrigger value="company">Dati Aziendali</TabsTrigger>
          <TabsTrigger value="fiscal">Parametri Fiscali</TabsTrigger>
          <TabsTrigger value="documents">Policy Documentali</TabsTrigger>
          <TabsTrigger value="notifications">Notifiche</TabsTrigger>
          <TabsTrigger value="config">Configurazione</TabsTrigger>
        </TabsList>

        {/* Tab Dati Aziendali */}
        <TabsContent value="company" className="space-y-4 mt-4">
          <Card>
            <CardContent className="p-6 space-y-4">
              <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                <div className="space-y-2">
                  <Label>Ragione Sociale</Label>
                  <Input value={companyForm.legalName} onChange={e => setCompanyForm(f => ({ ...f, legalName: e.target.value }))} />
                </div>
                <div className="space-y-2">
                  <Label>Nome Display</Label>
                  <Input value={companyForm.displayName} onChange={e => setCompanyForm(f => ({ ...f, displayName: e.target.value }))} />
                </div>
                <div className="space-y-2">
                  <Label>Codice Fiscale (16 caratteri o 11 cifre)</Label>
                  <Input value={companyForm.taxCode} onChange={e => setCompanyForm(f => ({ ...f, taxCode: normalizzaCF(e.target.value) }))}
                    placeholder="RSSMRA80A01H501Z (opzionale)" className="font-mono uppercase" maxLength={16} />
                </div>
                <div className="space-y-2">
                  <Label>Partita IVA *</Label>
                  <Input value={companyForm.vatNumber} onChange={e => setCompanyForm(f => ({ ...f, vatNumber: e.target.value.trim() }))}
                    placeholder="12345678901" className="font-mono" maxLength={11} />
                </div>
                <div className="space-y-2">
                  <Label>Email Amministrativa</Label>
                  <Input type="email" value={companyForm.administrativeEmail} onChange={e => setCompanyForm(f => ({ ...f, administrativeEmail: e.target.value }))} />
                </div>
                <div className="space-y-2">
                  <Label>PEC</Label>
                  <Input type="email" value={companyForm.pec} onChange={e => setCompanyForm(f => ({ ...f, pec: e.target.value }))} />
                </div>
                <div className="space-y-2">
                  <Label>Telefono</Label>
                  <Input value={companyForm.phone} onChange={e => setCompanyForm(f => ({ ...f, phone: e.target.value }))} />
                </div>
              </div>
              <div className="space-y-2">
                <Label>Indirizzo *</Label>
                <Input
                  value={companyForm.legalAddress}
                  onChange={e => setCompanyForm(f => ({ ...f, legalAddress: e.target.value }))}
                  placeholder="Via Roma 1"
                />
                <p className="text-xs text-muted-foreground">Solo via e numero civico</p>
              </div>
              {/* CAP / Comune / Provincia: valorizzano la Sede del CedentePrestatore nell'XML SDI */}
              <div className="flex gap-4">
                <div className="w-1/4 space-y-2">
                  <Label>CAP *</Label>
                  <Input
                    value={companyForm.cap}
                    onChange={e => setCompanyForm(f => ({ ...f, cap: e.target.value }))}
                    placeholder="00100"
                    className="font-mono"
                    maxLength={10}
                  />
                </div>
                <div className="w-2/4 space-y-2">
                  <Label>Comune *</Label>
                  <ComuneAutocomplete
                    value={companyForm.comune}
                    initialValue={companyForm.comune}
                    placeholder="es. Roma"
                    requireValidComune
                    // Comune svuotato (testo non valido): anche la provincia derivata va azzerata.
                    onChange={nome => setCompanyForm(f => ({ ...f, comune: nome, provincia: nome ? f.provincia : '' }))}
                    onSelect={c => setCompanyForm(f => ({ ...f, comune: c.nome, provincia: c.siglaProvincia }))}
                  />
                </div>
                <div className="w-1/4 space-y-2">
                  <Label>Provincia</Label>
                  <Input
                    value={companyForm.provincia}
                    readOnly
                    tabIndex={-1}
                    placeholder="dal comune"
                    className="bg-muted text-muted-foreground cursor-not-allowed font-mono uppercase"
                  />
                </div>
              </div>
              <div className="flex justify-end">
                <Button disabled={saving} onClick={handleSaveCompany}>
                  {saving ? 'Salvataggio...' : 'Salva Modifiche'}
                </Button>
              </div>
            </CardContent>
          </Card>
        </TabsContent>

        {/* Tab Parametri Fiscali */}
        <TabsContent value="fiscal" className="space-y-4 mt-4">
          <Card>
            <CardContent className="p-6 space-y-4">
              <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                <div className="space-y-2">
                  <Label>Aliquota Ritenuta Primario (%)</Label>
                  <Input type="number" defaultValue={settings.withholdingRatePrimary}
                    id="withholdingRatePrimary" />
                </div>
                <div className="space-y-2">
                  <Label>Aliquota Ritenuta Secondario (%)</Label>
                  <Input type="number" defaultValue={settings.withholdingRateSecondary}
                    id="withholdingRateSecondary" />
                </div>
                <div className="space-y-2">
                  <Label>Codice Tributo F24</Label>
                  <Input defaultValue={settings.codiceTributoF24} id="codiceTributoF24" />
                </div>
                <div className="space-y-2">
                  <Label>Codice tributo credito d'imposta</Label>
                  <Input defaultValue={settings.codiceTributoCreditoImposta ?? '6782'} id="codiceTributoCreditoImposta"
                    maxLength={10} className="w-32" />
                  <p className="text-xs text-muted-foreground">
                    Codice tributo per i crediti da note di credito nel modello F24.
                    Default: 6782 (recupero eccedenze locazioni brevi)
                  </p>
                </div>
                <div className="space-y-2">
                  <Label>Finestra Emissione Documenti (gg)</Label>
                  <Input type="number" defaultValue={settings.documentWindowDays}
                    id="documentWindowDays" />
                </div>
              </div>
              <div className="flex items-center justify-between py-2">
                <div>
                  <Label>Cedolare Secca Abilitata</Label>
                  <p className="text-xs text-muted-foreground">Abilita cedolare secca per proprietari persona fisica</p>
                </div>
                <Switch id="cedolareSeccaEnabled" defaultChecked={settings.cedolareSeccaEnabled} />
              </div>

              {/* Sezione Bollo */}
              <div className="border-t pt-4">
                <h3 className="text-sm font-semibold mb-3">Bollo</h3>
                <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                  <div className="space-y-2">
                    <Label>Importo bollo (€)</Label>
                    <Input type="number" step="0.01" defaultValue={settings.bolloImporto} id="bolloImporto" />
                  </div>
                  <div className="space-y-2">
                    <Label>Soglia applicazione bollo (€)</Label>
                    <Input type="number" step="0.01" defaultValue={settings.bolloSoglia} id="bolloSoglia" />
                  </div>
                </div>
                {/* Flag non più usato nel calcolo, nascosto dall'interfaccia.
                    Il bollo si gestisce nelle regole di contratto (addebitaBollo). */}
              </div>

              {/* Sezione Regime PM */}
              <div className="border-t pt-4">
                <h3 className="text-sm font-semibold mb-3">Regime PM</h3>
                <div className="space-y-2">
                  <Label>Regime fiscale PM</Label>
                  <select id="regimeFiscalePm" defaultValue={settings.regimeFiscalePm}
                    className="flex h-10 w-full rounded-md border border-input bg-background px-3 py-2 text-sm ring-offset-background focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2">
                    {isLoading ? (
                      <option disabled>Caricamento...</option>
                    ) : (
                      lookups?.regimiFiscaliPm.map(r => (
                        <option key={r.codice} value={r.codice}>{r.descrizione}</option>
                      ))
                    )}
                  </select>
                </div>
              </div>

              {/* Sezione IVA e Ritenuta */}
              <div className="border-t pt-4">
                <h3 className="text-sm font-semibold mb-3">IVA e Ritenuta</h3>
                <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                  <div className="space-y-2">
                    <Label>Natura IVA esente</Label>
                    <select id="naturaIvaEsente" defaultValue={settings.naturaIvaEsente}
                      className="flex h-10 w-full rounded-md border border-input bg-background px-3 py-2 text-sm ring-offset-background focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2">
                      {isLoading ? (
                        <option disabled>Caricamento...</option>
                      ) : (
                        lookups?.naturaIva.map(r => (
                          <option key={r.codice} value={r.codice}>{r.descrizione}</option>
                        ))
                      )}
                    </select>
                  </div>
                </div>
              </div>

              {/* Sezione Dati anagrafici PM (per F24) */}
              <div className="border-t pt-4">
                <h3 className="text-sm font-semibold mb-3">Dati anagrafici PM (per F24)</h3>
                <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                  <div className="space-y-2">
                    <Label>Data di nascita</Label>
                    <Input type="date" defaultValue={settings.dataNascita ?? ''} id="pmDataNascita" />
                  </div>
                  <div className="space-y-2">
                    <Label>Sesso</Label>
                    <select id="pmSesso" defaultValue={settings.sesso ?? ''}
                      className="flex h-10 w-full rounded-md border border-input bg-background px-3 py-2 text-sm ring-offset-background focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2">
                      <option value=""></option>
                      <option value="M">M</option>
                      <option value="F">F</option>
                    </select>
                  </div>
                  <div className="space-y-2">
                    <Label>Comune di nascita</Label>
                    <Input defaultValue={settings.comuneNascita ?? ''} id="pmComuneNascita" />
                  </div>
                  <div className="space-y-2">
                    <Label>Provincia di nascita (sigla)</Label>
                    <Input defaultValue={settings.provinciaNascita ?? ''} id="pmProvinciaNascita" maxLength={2} className="uppercase" />
                  </div>
                </div>
              </div>

              <div className="flex justify-end">
                <Button disabled={saving} onClick={() => {
                  handleSave({
                    withholdingRatePrimary: parseFloat((document.getElementById('withholdingRatePrimary') as HTMLInputElement).value),
                    withholdingRateSecondary: parseFloat((document.getElementById('withholdingRateSecondary') as HTMLInputElement).value),
                    codiceTributoF24: (document.getElementById('codiceTributoF24') as HTMLInputElement).value,
                    codiceTributoCreditoImposta: (document.getElementById('codiceTributoCreditoImposta') as HTMLInputElement).value.trim() || undefined,
                    documentWindowDays: parseInt((document.getElementById('documentWindowDays') as HTMLInputElement).value),
                    cedolareSeccaEnabled: (document.getElementById('cedolareSeccaEnabled') as HTMLButtonElement).getAttribute('data-state') === 'checked',
                    bolloImporto: parseFloat((document.getElementById('bolloImporto') as HTMLInputElement).value),
                    bolloSoglia: parseFloat((document.getElementById('bolloSoglia') as HTMLInputElement).value),
                    // Flag nascosto dall'interfaccia: si rimanda invariato il valore caricato
                    bolloAddebitatoCliente: settings.bolloAddebitatoCliente,
                    regimeFiscalePm: (document.getElementById('regimeFiscalePm') as HTMLSelectElement).value,
                    naturaIvaEsente: (document.getElementById('naturaIvaEsente') as HTMLSelectElement).value,
                    dataNascita: (document.getElementById('pmDataNascita') as HTMLInputElement).value || undefined,
                    sesso: (document.getElementById('pmSesso') as HTMLSelectElement).value || undefined,
                    comuneNascita: (document.getElementById('pmComuneNascita') as HTMLInputElement).value || undefined,
                    provinciaNascita: ((document.getElementById('pmProvinciaNascita') as HTMLInputElement).value || '').toUpperCase() || undefined,
                  });
                }}>
                  {saving ? 'Salvataggio...' : 'Salva Parametri'}
                </Button>
              </div>
            </CardContent>
          </Card>
        </TabsContent>

        {/* Tab Policy Documentali */}
        <TabsContent value="documents" className="space-y-4 mt-4">
          <Card>
            <CardContent className="p-6 space-y-4">
              <div className="flex items-center justify-between py-2">
                <div>
                  <Label htmlFor="sdiAbilitato">Invio SDI abilitato</Label>
                  <p className="text-xs text-muted-foreground">
                    Riguarda solo gli invii: se spento l'applicazione non trasmette allo SDI (invio singolo, riprova,
                    massivo e automatico) e gli XML in uscita restano bloccati. Restano disponibili download XML/ZIP e
                    "Inviata manualmente". La lettura delle risposte ("Verifica risposte SDI", verifica automatica,
                    "Applica esito" e "Carica notifica" dal dettaglio documento) funziona comunque, anche per i
                    documenti inviati fuori dall'applicazione.
                  </p>
                </div>
                <Switch id="sdiAbilitato" checked={sdiAbilitato} onCheckedChange={setSdiAbilitato} />
              </div>
              {/* Verifica automatica delle risposte SDI: sola lettura, la modifica il super_admin */}
              <div className="space-y-1 rounded-md border bg-muted/30 p-3">
                <div className="flex items-center justify-between gap-2">
                  <Label>Verifica automatica risposte SDI</Label>
                  <span className={settings.sdiRisposteAuto ? 'text-sm font-medium text-success' : 'text-sm text-muted-foreground'}>
                    {settings.sdiRisposteAuto ? `Attiva, ogni ${settings.sdiRisposteIntervalloMin ?? 15} min` : 'Spenta'}
                  </span>
                </div>
                <SdiRisposteUltima ultima={settings.sdiRisposteUltima} />
                <p className="text-xs text-muted-foreground/70">
                  Attivazione e intervallo sono gestiti dall'amministratore di sistema.
                </p>
              </div>
              <div className="flex items-center justify-between py-2">
                <div>
                  <Label className={sdiAbilitato ? undefined : 'text-muted-foreground'}>Invio Automatico SDI</Label>
                  <p className="text-xs text-muted-foreground">
                    {sdiAbilitato
                      ? 'Invia automaticamente i documenti al Sistema di Interscambio'
                      : "L'invio allo SDI è disabilitato: l'invio automatico viene ignorato"}
                  </p>
                </div>
                <Switch id="sdiAutoSend" defaultChecked={settings.sdiAutoSend} disabled={!sdiAbilitato} />
              </div>
              <div className="flex items-center justify-between py-2">
                <div>
                  <Label>Deroga Ricevuta Abilitata</Label>
                  <p className="text-xs text-muted-foreground">Consenti ai PM di emettere ricevuta semplice con motivazione</p>
                </div>
                <Switch id="derogaRicevutaEnabled" defaultChecked={settings.derogaRicevutaEnabled} />
              </div>
              <div className="flex items-center justify-between py-2">
                <div>
                  <Label>Numerazione Automatica</Label>
                  <p className="text-xs text-muted-foreground">Genera automaticamente la numerazione progressiva documenti</p>
                </div>
                <Switch id="numerazioneAutomatica" defaultChecked={settings.numerazioneAutomatica} />
              </div>
              <div className="flex justify-end">
                <Button disabled={saving} onClick={() => {
                  handleSave({
                    sdiAbilitato,
                    sdiAutoSend: (document.getElementById('sdiAutoSend') as HTMLButtonElement).getAttribute('data-state') === 'checked',
                    derogaRicevutaEnabled: (document.getElementById('derogaRicevutaEnabled') as HTMLButtonElement).getAttribute('data-state') === 'checked',
                    numerazioneAutomatica: (document.getElementById('numerazioneAutomatica') as HTMLButtonElement).getAttribute('data-state') === 'checked',
                  });
                }}>
                  {saving ? 'Salvataggio...' : 'Salva Policy'}
                </Button>
              </div>
            </CardContent>
          </Card>
        </TabsContent>

        {/* Tab Notifiche */}
        <TabsContent value="notifications" className="space-y-4 mt-4">
          <Card>
            <CardContent className="p-6 space-y-4">
              <div className="flex items-center justify-between py-2">
                <div>
                  <Label>Alert Scadenze Documenti</Label>
                  <p className="text-xs text-muted-foreground">Notifica quando documenti sono in scadenza</p>
                </div>
                <Switch id="alertScadenzeDocumenti" defaultChecked={settings.alertScadenzeDocumenti} />
              </div>
              <div className="flex items-center justify-between py-2">
                <div>
                  <Label>Alert Scadenze F24</Label>
                  <p className="text-xs text-muted-foreground">Notifica prima della scadenza F24</p>
                </div>
                <Switch id="alertScadenzeF24" defaultChecked={settings.alertScadenzeF24} />
              </div>
              <div className="flex items-center justify-between py-2">
                <div>
                  <Label>Notifiche Email</Label>
                  <p className="text-xs text-muted-foreground">Invia notifiche via email</p>
                </div>
                <Switch id="notificheEmail" defaultChecked={settings.notificheEmail} />
              </div>
              <div className="flex justify-end">
                <Button disabled={saving} onClick={() => {
                  handleSave({
                    alertScadenzeDocumenti: (document.getElementById('alertScadenzeDocumenti') as HTMLButtonElement).getAttribute('data-state') === 'checked',
                    alertScadenzeF24: (document.getElementById('alertScadenzeF24') as HTMLButtonElement).getAttribute('data-state') === 'checked',
                    notificheEmail: (document.getElementById('notificheEmail') as HTMLButtonElement).getAttribute('data-state') === 'checked',
                  });
                }}>
                  {saving ? 'Salvataggio...' : 'Salva Notifiche'}
                </Button>
              </div>
            </CardContent>
          </Card>
        </TabsContent>

        {/* Tab Configurazione: impostazioni applicative (liste, import) */}
        <TabsContent value="config" className="space-y-4 mt-4">
          <Card>
            <CardContent className="p-6 space-y-4">
              <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                <div className="space-y-2">
                  <Label htmlFor="pageSize">Dimensione pagina liste</Label>
                  <p className="text-xs text-muted-foreground">
                    Numero di elementi per pagina nelle liste (documenti, booking...). Default: 50
                  </p>
                  <Input id="pageSize" type="number" defaultValue={settings.pageSize ?? 50}
                    min={10} max={200} step={10} className="w-32" />
                </div>
                <div className="space-y-2">
                  <Label>Canale OTA default per import</Label>
                  <p className="text-xs text-muted-foreground">
                    Usato per la regola commissione OTA nell'importazione massiva proprietari.
                  </p>
                  {/* key: rimonta quando arrivano le lookup, altrimenti il defaultValue non trova l'option */}
                  <select key={lookups ? 'lookups' : 'loading'} id="fkCanaleOtaDefaultId" defaultValue={settings.fkCanaleOtaDefaultId?.toString() ?? ''}
                    className="flex h-10 w-full rounded-md border border-input bg-background px-3 py-2 text-sm ring-offset-background focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2">
                    <option value="">Nessun canale default</option>
                    {lookups?.canaliOta
                      .filter(c => c.attivo || c.id === settings.fkCanaleOtaDefaultId)
                      .map(c => (
                        <option key={c.id} value={c.id.toString()}>{c.descrizione}</option>
                      ))}
                  </select>
                </div>
              </div>
              <div className="space-y-2">
                <Label htmlFor="emailOggettoPredefinito">Oggetto email documenti</Label>
                <p className="text-xs text-muted-foreground">
                  Oggetto predefinito dell'email con fattura e ricevuta. Se vuoto: {EMAIL_OGGETTO_DEFAULT}. Modificabile prima di ogni invio.
                </p>
                <Input
                  id="emailOggettoPredefinito"
                  defaultValue={settings.emailOggettoPredefinito ?? ''}
                  maxLength={200}
                  placeholder={EMAIL_OGGETTO_DEFAULT}
                />
              </div>
              <div className="space-y-2">
                <Label htmlFor="emailTestoPredefinito">Testo email documenti</Label>
                <p className="text-xs text-muted-foreground">
                  Testo predefinito per l'invio della fattura PM e della ricevuta all'ospite. Editabile prima di ogni invio.
                </p>
                <Textarea
                  id="emailTestoPredefinito"
                  defaultValue={settings.emailTestoPredefinito ?? ''}
                  rows={8}
                  placeholder={"Gentile ospite,\nin allegato trova i documenti relativi al suo soggiorno..."}
                />
              </div>
              <div className="flex justify-end">
                <Button disabled={saving} onClick={() => {
                  const pageSize = parseInt((document.getElementById('pageSize') as HTMLInputElement).value);
                  // Stessi limiti del backend (TenantSettingsService): fuori range risponderebbe 400
                  if (isNaN(pageSize) || pageSize < 10 || pageSize > 200) {
                    showStatus({ type: 'error', message: 'Dimensione pagina: inserire un valore tra 10 e 200' });
                    return;
                  }
                  handleSave({
                    pageSize,
                    // 0 = nessun canale default (null nel DTO significherebbe "non modificare")
                    fkCanaleOtaDefaultId: parseInt((document.getElementById('fkCanaleOtaDefaultId') as HTMLSelectElement).value) || 0,
                    // Stringa vuota = rimuovi il testo (null nel DTO significherebbe "non modificare")
                    emailTestoPredefinito: (document.getElementById('emailTestoPredefinito') as HTMLTextAreaElement).value,
                    // Come il testo: stringa vuota = rimuovi (si torna al default)
                    emailOggettoPredefinito: (document.getElementById('emailOggettoPredefinito') as HTMLInputElement).value,
                  });
                }}>
                  {saving ? 'Salvataggio...' : 'Salva Configurazione'}
                </Button>
              </div>
            </CardContent>
          </Card>
        </TabsContent>
      </Tabs>
    </div>
  );
};

export default TenantSettings;
