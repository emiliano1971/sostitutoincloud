import { useState, useEffect, useRef } from 'react';
import { useParams, useNavigate, useLocation, Link } from 'react-router-dom';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Separator } from '@/components/ui/separator';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { ArrowLeft, Building2, User, Home, Calendar, Receipt, Download, Loader2, AlertCircle, ExternalLink, Send, CheckCircle2, XCircle, AlertTriangle, Landmark, FileCheck, Ban, RotateCcw } from 'lucide-react';
import { dataInvioEmail } from '@/lib/emailDocumenti';
import { getDocumentById, downloadDocumentPdf, downloadNdcPdf, inviaSdi, downloadSdiXml, downloadXmlRuntime, segnaInviataManualmente, type DocumentDetail as DocumentDetailType, type EliminazioneEsito } from '@/api/documentApi';
import {
  AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent,
  AlertDialogDescription, AlertDialogFooter, AlertDialogHeader, AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { annullaNdc, getBookingById, type BookingDetail, type FiscalDocumentSummary } from '@/api/bookingApi';
import NdcDialog from '@/components/booking/NdcDialog';
import EliminaDocumento from '@/components/document/EliminaDocumento';
import AnnullaInvioManuale from '@/components/document/AnnullaInvioManuale';
import CambiaDataDocumento from '@/components/document/CambiaDataDocumento';
import SdiDisabilitatoTooltip from '@/components/document/SdiDisabilitatoTooltip';
import EsitoSdiDocumento from '@/components/document/EsitoSdiDocumento';
import { useSdiAbilitato } from '@/hooks/useSdiAbilitato';
import { useAuth } from '@/contexts/AuthContext';
import { ToastAction } from '@/components/ui/toast';
import { useToast } from '@/hooks/use-toast';
import { labelTipoDocumento } from '@/lib/statiLabels';

const statusColors: Record<string, string> = {
  draft: 'bg-muted text-muted-foreground',
  ready: 'bg-primary/10 text-primary',
  sent_sdi: 'bg-warning/10 text-warning',
  accepted: 'bg-success/10 text-success',
  rejected: 'bg-destructive/10 text-destructive',
  annullata: 'bg-muted text-muted-foreground line-through',
};

const statoDocLabels: Record<string, string> = {
  draft: 'Bozza',
  ready: 'Pronto',
  sent_sdi: 'Inviato SDI',
  accepted: 'Accettato',
  rejected: 'Rifiutato',
  error: 'Errore',
  annullata: 'Annullato',
};

const fmt = (v?: number) => `€${Math.abs(v ?? 0).toLocaleString('it-IT', { minimumFractionDigits: 2 })}`;

const f24BadgeLabels: Record<string, string> = {
  draft: 'Bozza', ready: 'In attesa', sent: 'Inviato', paid: 'Pagato ✓', error: 'Errore',
};
const f24BadgeColors: Record<string, string> = {
  draft: 'bg-muted text-muted-foreground',
  ready: 'bg-muted text-muted-foreground',
  sent: 'bg-primary/10 text-primary',
  paid: 'bg-success/10 text-success border-success/20',
  error: 'bg-destructive/10 text-destructive',
};

const cuBadgeLabels: Record<string, string> = {
  draft: 'Bozza', generated: 'Generata', delivered: 'Consegnata', sent: 'Inviata AdE ✓',
};
const cuBadgeColors: Record<string, string> = {
  draft: 'bg-muted text-muted-foreground',
  generated: 'bg-primary/10 text-primary',
  delivered: 'bg-warning/10 text-warning border-warning/20',
  sent: 'bg-success/10 text-success border-success/20',
};

// Stato liquidazione — stesse etichette e colori di BookingDetail e DocumentsList
const settlementLabels: Record<string, string> = {
  pending: 'In attesa',
  calculated: 'Calcolata',
  approved: 'Approvata',
  paid: 'Pagata',
};

const settlementBadgeColors: Record<string, string> = {
  pending: 'bg-muted text-muted-foreground',
  calculated: 'bg-blue-100 text-blue-700 dark:bg-blue-950/30 dark:text-blue-300',
  approved: 'bg-warning/10 text-warning',
  paid: 'bg-success/10 text-success',
};

const DocumentDetail = () => {
  const { id } = useParams();
  const navigate = useNavigate();
  const location = useLocation();
  // Query della lista documenti da cui si è arrivati (filtri, ordinamento, pagina):
  // "Torna ai Documenti" la ripristina; passata anche tra dettagli collegati (fattura ↔ NDC).
  const listaQuery = (location.state as { listaQuery?: string } | null)?.listaQuery ?? '';
  const tornaAllaLista = () => navigate(`/documents${listaQuery}`);
  const apriDocumento = (docId: number) => navigate(`/documents/${docId}`, { state: { listaQuery } });
  const { toast } = useToast();
  const [doc, setDoc] = useState<DocumentDetailType | null>(null);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [isDownloading, setIsDownloading] = useState(false);
  const [isSendingSdi, setIsSendingSdi] = useState(false);
  // Blocca un secondo POST partito prima che il pulsante risulti disabilitato a schermo
  const invioSdiInCorso = useRef(false);
  // Dialog di conferma dell'invio SDI: aperto da "Invia SDI" o da "Riprova"
  const [confermaSdi, setConfermaSdi] = useState<null | 'invia' | 'riprova'>(null);
  // Trasmissione SDI del tenant: se false "Invia SDI" e "Riprova" restano disabilitati con il
  // tooltip; finché il flag non è noto (null) sono disabilitati senza tooltip. Se la lettura
  // fallisce il hook restituisce true e decide il backend.
  const sdiAbilitato = useSdiAbilitato();
  // Applica / carica esito SDI: solo tenant_admin, come l'elaborazione globale delle risposte
  const { user } = useAuth();
  const isTenantAdmin = user?.role === 'tenant_admin';
  const sdiDisabilitato = sdiAbilitato === false;
  const sdiNonPronto = sdiAbilitato !== true;
  const [isScaricandoXml, setIsScaricandoXml] = useState(false);
  // Conferma "Inviata manualmente" (documento marcato come inviato fuori dall'applicazione)
  const [confermaManuale, setConfermaManuale] = useState(false);
  const [isMarcandoManuale, setIsMarcandoManuale] = useState(false);
  const [isAnnullando, setIsAnnullando] = useState(false);
  // Emissione NDC: il dialog mostra le voci dello split, servono prenotazione e fattura
  // nel formato del dettaglio prenotazione (caricati all'apertura).
  const [ndcBooking, setNdcBooking] = useState<BookingDetail | null>(null);
  const [ndcFattura, setNdcFattura] = useState<FiscalDocumentSummary | null>(null);
  const [isAprendoNdc, setIsAprendoNdc] = useState(false);
  // NDC: stato della fattura collegata (il dettaglio NDC espone solo id e numero). Il TD04 va
  // allo SDI solo dopo la fattura, stessa regola del backend (SdiXmlService).
  const [statoFatturaCollegata, setStatoFatturaCollegata] = useState<string | null>(null);

  useEffect(() => {
    if (!id) return;
    setIsLoading(true);
    setError(null);
    getDocumentById(Number(id))
      .then(setDoc)
      .catch(err => setError(err.message))
      .finally(() => setIsLoading(false));
  }, [id]);

  // Eliminazione fisica riuscita: toast con gli avvisi da seguire, poi ritorno alla lista
  // con i filtri (il documento non esiste più).
  const handleEliminato = (esito: EliminazioneEsito) => {
    const f24 = esito.avvisi.find(a => a.codice === 'F24_AGGIORNATO');
    const daRicordare = esito.avvisi
      .filter(a => a.codice === 'F24_AGGIORNATO' || a.codice === 'LIQUIDAZIONE_DA_RICALCOLARE' || a.codice === 'CU_DA_RIGENERARE' || a.codice === 'CU_VERRA_ELIMINATA')
      .map(a => a.messaggio);
    toast({
      title: `Eliminat${esito.eliminati.length > 1 ? 'i' : 'o'} ${esito.eliminati.map(d => d.numero).join(' e ')}`,
      description: [
        esito.ricevutaLasciata ? `La ricevuta ${esito.ricevutaLasciata} resta: ricorda di riemettere la fattura.` : null,
        ...daRicordare,
      ].filter(Boolean).join(' ') || 'Il numero è di nuovo disponibile.',
      action: f24?.f24Anno && f24?.f24Mese ? (
        <ToastAction altText="Apri F24" onClick={() => navigate(`/f24?anno=${f24.f24Anno}&mese=${f24.f24Mese}`)}>
          Apri F24
        </ToastAction>
      ) : undefined,
    });
    tornaAllaLista();
  };

  const handleErroreEliminazione = (messaggio: string) => {
    toast({ title: 'Eliminazione non riuscita', description: messaggio, variant: 'destructive' });
  };

  useEffect(() => {
    setStatoFatturaCollegata(null);
    if (doc?.documentType !== 'nota_credito' || !doc.fkDocumentoCollegatoId) return;
    getDocumentById(doc.fkDocumentoCollegatoId)
      .then(f => setStatoFatturaCollegata(f.statoDocumento))
      .catch(() => setStatoFatturaCollegata(null));
  }, [doc?.documentType, doc?.fkDocumentoCollegatoId]);

  // PDF generato server-side (GET /api/documents/{id}/pdf), non più window.print()
  const handleDownloadPdf = async () => {
    if (!doc) return;
    setIsDownloading(true);
    try {
      // Nota di credito: PDF da /api/ndc/{id}/pdf (stesso layout della fattura)
      if (doc.documentType === 'nota_credito') {
        await downloadNdcPdf(doc.id, doc.documentNumber);
      } else {
        await downloadDocumentPdf(doc.id, doc.documentNumber);
      }
    } catch (err) {
      toast({
        title: 'Errore download PDF',
        description: err instanceof Error ? err.message : 'Errore imprevisto',
        variant: 'destructive',
      });
    } finally {
      setIsDownloading(false);
    }
  };

  const handleDownloadSdiXml = async () => {
    if (!doc?.sdiProgressivo) return;
    try {
      await downloadSdiXml(doc.sdiProgressivo);
    } catch (err) {
      toast({
        title: 'Errore download XML SDI',
        description: err instanceof Error ? err.message : 'Errore imprevisto',
        variant: 'destructive',
      });
    }
  };

  const handleApriNdc = async () => {
    if (doc?.fkBookingId == null) return;
    setIsAprendoNdc(true);
    try {
      const booking = await getBookingById(doc.fkBookingId);
      const fattura = booking.documenti?.find(d => d.id === doc.id);
      if (!fattura) throw new Error('Fattura non trovata tra i documenti della prenotazione');
      setNdcBooking(booking);
      setNdcFattura(fattura);
    } catch (err) {
      toast({
        title: 'Errore apertura nota di credito',
        description: err instanceof Error ? err.message : 'Errore imprevisto',
        variant: 'destructive',
      });
    } finally {
      setIsAprendoNdc(false);
    }
  };

  const chiudiNdc = () => { setNdcBooking(null); setNdcFattura(null); };

  // "Invia SDI" / "Riprova": apre solo la conferma, l'invio parte da "Invia" nel dialog
  const apriConfermaSdi = (modo: 'invia' | 'riprova') => {
    if (sdiNonPronto || isSendingSdi || doc?.sdiBloccoMotivo) return;
    setConfermaSdi(modo);
  };

  // Invio SDI (fattura PM / NDC): assegna un nuovo progressivo e copia l'XML in outgoing/.
  // Il backend rifiuta con 422 (già inviata, SDI disabilitato, dati mancanti).
  const handleInviaSdi = async () => {
    if (!doc || invioSdiInCorso.current) return;
    invioSdiInCorso.current = true;
    setIsSendingSdi(true);
    try {
      const res = await inviaSdi(doc.id);
      toast({ title: 'File SDI generato con progressivo:', description: res.progressivo });
    } catch (err) {
      toast({
        title: 'Errore invio SDI',
        description: err instanceof Error ? err.message : 'Errore imprevisto',
        variant: 'destructive',
      });
    } finally {
      // Ricarica sempre, anche dopo un errore (422 o di rete): il backend può aver portato il
      // documento in 'error' o averlo inviato prima che la risposta andasse persa
      try {
        setDoc(await getDocumentById(doc.id));
      } catch {
        // dettaglio non ricaricabile: resta quello mostrato
      }
      invioSdiInCorso.current = false;
      setIsSendingSdi(false);
      setConfermaSdi(null);
    }
  };

  // XML SDI generato al momento: nessun file scritto, nessun progressivo, qualsiasi stato
  const handleScaricaXml = async () => {
    if (!doc) return;
    setIsScaricandoXml(true);
    try {
      const avviso = await downloadXmlRuntime(doc.id);
      if (avviso) {
        toast({ title: 'XML scaricato, ma lo SDI lo scarterebbe', description: avviso, variant: 'destructive' });
      }
    } catch (err) {
      toast({
        title: 'Errore download XML',
        description: err instanceof Error ? err.message : 'Errore imprevisto',
        variant: 'destructive',
      });
    } finally {
      setIsScaricandoXml(false);
    }
  };

  // Invio fatto fuori dall'applicazione: stato sent_sdi senza file né progressivo
  const handleInviataManualmente = async () => {
    if (!doc) return;
    setIsMarcandoManuale(true);
    try {
      await segnaInviataManualmente(doc.id);
      setDoc(await getDocumentById(doc.id));
      toast({ title: 'Documento marcato come inviato manualmente' });
    } catch (err) {
      toast({
        title: 'Errore',
        description: err instanceof Error ? err.message : 'Errore imprevisto',
        variant: 'destructive',
      });
    } finally {
      setIsMarcandoManuale(false);
      setConfermaManuale(false);
    }
  };

  // Annullamento NDC: ammesso solo prima dell'invio SDI (il backend risponde 400 altrimenti)
  const handleAnnullaNdc = async () => {
    if (!doc || !window.confirm(`Annullare la nota di credito ${doc.documentNumber}?`)) return;
    setIsAnnullando(true);
    try {
      await annullaNdc(doc.id);
      toast({ title: 'Nota di credito annullata', description: doc.documentNumber });
      setDoc(await getDocumentById(doc.id));
    } catch (err) {
      toast({
        title: 'Annullamento non riuscito',
        description: err instanceof Error ? err.message : 'Errore imprevisto',
        variant: 'destructive',
      });
    } finally {
      setIsAnnullando(false);
    }
  };

  if (isLoading) {
    return (
      <div className="flex items-center justify-center py-20 gap-2 text-muted-foreground">
        <Loader2 className="h-5 w-5 animate-spin" />
        <span>Caricamento documento…</span>
      </div>
    );
  }

  if (error) {
    return (
      <div className="flex items-center justify-center py-20 gap-2 text-destructive">
        <AlertCircle className="h-5 w-5" />
        <span>{error}</span>
      </div>
    );
  }

  if (!doc) {
    return (
      <div className="flex flex-col items-center justify-center py-20">
        <p className="text-muted-foreground">Documento non trovato</p>
        <Button variant="link" onClick={tornaAllaLista}>Torna ai Documenti</Button>
      </div>
    );
  }

  // Importi letti dal DTO, mai ricalcolati: imponibile, IVA e totale sono persistiti su
  // fiscal_document al momento dell'emissione ed è quello il valore fiscalmente valido.
  const imponibile = doc.imponibile ?? 0;
  // Math.abs: la nota di credito ha importi negativi (mostrati in valore assoluto da fmt)
  const showIva = Math.abs(doc.vatAmount ?? 0) > 0;
  const showBollo = (doc.bolloAmount ?? 0) > 0;

  // Ricevuta owner (lookup tipo_documento.codice = 'ricevuta'): gli importi seguono
  // le stesse voci del PDF — canone lordo, ritenuta, bollo, netto a pagare.
  const isRicevutaOwner = doc.documentType === 'ricevuta';
  // Solo le fatture PM vanno allo SDI. Stati che implicano un file già trasmesso.
  const isFatturaPm = doc.documentType === 'fattura';
  // Nota di credito: va allo SDI come la fattura (TD04), annullabile finché non è trasmessa
  const isNotaCredito = doc.documentType === 'nota_credito';
  const isTrasmissibile = isFatturaPm || isNotaCredito;
  const ndcAnnullata = isNotaCredito && doc.statoDocumento === 'annullata';
  const puoAnnullareNdc = isNotaCredito && !['sent_sdi', 'accepted', 'annullata'].includes(doc.statoDocumento);
  const ndcAttive = (doc.noteCredito ?? []).filter(n => n.statoDocumento !== 'annullata');
  // Eliminazione fisica (fattura PM con la sua ricevuta, o ricevuta senza fattura): solo
  // documenti in bozza/pronti; gli altri vincoli li decide il controllo del backend.
  const puoEliminare = (isFatturaPm || isRicevutaOwner) && ['draft', 'ready'].includes(doc.statoDocumento);
  const sdiRifiutato = doc.statoDocumento === 'rejected';
  const sdiErrore = doc.statoDocumento === 'error';
  // La card mostra i dati di trasmissione appena esiste un progressivo, qualunque
  // sia l'esito. 'error' può precedere l'invio (generazione fallita): in quel caso
  // non c'è progressivo e resta il messaggio "non ancora trasmessa".
  // Un invio manuale (sent_sdi/accepted senza progressivo) conta come trasmesso.
  const sdiInviatoManualmente = !doc.sdiProgressivo && ['sent_sdi', 'accepted'].includes(doc.statoDocumento);
  const sdiTrasmesso = Boolean(doc.sdiProgressivo) || sdiInviatoManualmente;
  // Periodo F24 nel formato "MM/yyyy": lo scompongo per il link con i filtri della lista.
  const [meseF24, annoF24] = (doc.f24Periodo ?? '').split('/');
  const annoDocumento = doc.issueDate ? doc.issueDate.slice(0, 4) : null;
  // Nuovo invio ammesso finché lo SDI non ha confermato: dopo uno scarto o un
  // errore la fattura va corretta e ritrasmessa.
  // Esclusi anche i documenti annullati e le fatture stornate da una NDC attiva
  // (stesse regole di SdiXmlService.verificaInviabile, che risponde 422).
  const inviabileSdi = isTrasmissibile
    && !['sent_sdi', 'accepted', 'annullata'].includes(doc.statoDocumento)
    && !(isFatturaPm && ndcAttive.length > 0);
  // NDC: invio solo con la fattura collegata già trasmessa (finché lo stato non è caricato, nascosto)
  const fatturaCollegataInviata = statoFatturaCollegata != null
    && ['sent_sdi', 'accepted'].includes(statoFatturaCollegata);
  const puoInviareSdi = inviabileSdi && (!isNotaCredito || fatturaCollegataInviata);
  const ndcAttendeFattura = inviabileSdi && isNotaCredito && statoFatturaCollegata != null && !fatturaCollegataInviata;
  // Non dipende da inviabileSdi: stessa esclusione della fattura con NDC attiva
  const puoRiprovareSdi = isTrasmissibile && (sdiRifiutato || sdiErrore) && !(isFatturaPm && ndcAttive.length > 0);
  // "Inviata manualmente": da bozza o pronto, stesse regole dell'invio (fattura senza NDC
  // attiva, NDC con fattura già trasmessa). Il backend le ricontrolla (422).
  // "Annulla invio manuale": sent_sdi senza progressivo né file; il resto lo decide il controllo
  // del backend (il componente compare solo se l'annullo è consentito).
  // "Cambia data": fattura PM / NDC mai inviata e ricevuta; intervallo e altri vincoli dal controllo del backend
  const puoCambiareData = (isFatturaPm || isNotaCredito || isRicevutaOwner) && ['draft', 'ready'].includes(doc.statoDocumento);
  const puoAnnullareInvioManuale = isTrasmissibile && doc.statoDocumento === 'sent_sdi'
    && !doc.sdiProgressivo && !doc.sdiFilePath;
  const puoMarcareManuale = isTrasmissibile && ['ready', 'draft'].includes(doc.statoDocumento)
    && (isNotaCredito ? fatturaCollegataInviata : ndcAttive.length === 0);
  const ritenuta = doc.ritenutaAmount ?? 0;
  // Netto = canone - ritenuta. Il bollo NON è scalato: coerente con il PDF
  // (ricevuta-owner.html) e con SettlementService (net = total - withholding).
  const nettoPagare = imponibile - ritenuta;
  // L'aliquota ritenuta non è esposta dal DTO: la ricavo dagli importi memorizzati
  // (es. 21% primo immobile, 26% dal secondo), così l'etichetta non è hardcodata.
  const aliquotaRitenuta = imponibile > 0
    ? Number((ritenuta / imponibile * 100).toFixed(1)).toLocaleString('it-IT')
    : '';
  const labelRitenuta = aliquotaRitenuta ? `Ritenuta ${aliquotaRitenuta}%` : 'Ritenuta';

  return (
    <div className="print-document space-y-6 max-w-4xl print:max-w-none">
      {/* Stili stampa: nascondono il chrome dell'app (sidebar/nav/header) che vive
          fuori da questo componente, dove le classi Tailwind print: non arrivano. */}
      <style>{`
        @media print {
          /* 1. Nascondi sidebar, nav e header dell'app */
          aside, nav, [data-sidebar], .sidebar, header { display: none !important; }

          /* 2. Sfondo bianco, niente margini/padding esterni, font leggibile */
          html, body {
            background: #fff !important;
            margin: 0 !important;
            padding: 0 !important;
            color: #000 !important;
            font-size: 12pt !important;
          }
          main { margin: 0 !important; padding: 0 !important; }
          @page { margin: 1.2cm; }

          /* La pagina documento occupa tutta la larghezza */
          .print-document {
            max-width: none !important;
            margin: 0 !important;
            padding: 0 !important;
          }

          /* 3. Card: bordo sottile invece dello shadow, sfondo bianco */
          .print-document [class*="shadow"] {
            box-shadow: none !important;
            border: 1px solid #ccc !important;
            background: #fff !important;
          }
        }
      `}</style>

      {/* Back */}
      <div className="flex items-center gap-3 print:hidden">
        <Button variant="ghost" size="icon" onClick={tornaAllaLista}>
          <ArrowLeft className="h-4 w-4" />
        </Button>
        <div>
          <h1 className="text-xl font-bold">{isNotaCredito ? 'Nota di Credito' : 'Documento Fiscale'}</h1>
          <p className="text-sm text-muted-foreground">{doc.recipientName}</p>
        </div>
      </div>

      {/* Card 1 — Header documento */}
      <Card>
        <CardContent className="p-6 flex flex-wrap items-start justify-between gap-4">
          <div className="space-y-2">
            <p className="font-mono text-2xl font-bold tracking-tight">{doc.documentNumber}</p>
            <div className="flex flex-wrap items-center gap-2">
              <Badge variant="outline" className="text-xs uppercase">{labelTipoDocumento(doc.documentType)}</Badge>
              <Badge variant="outline" className={`text-xs ${statusColors[doc.statoDocumento] ?? ''}`}>
                {statoDocLabels[doc.statoDocumento] ?? doc.statoDocumento}
              </Badge>
              {/* Fattura con NDC attiva: storno parziale o totale, con link alle NDC */}
              {isFatturaPm && doc.statoStorno && (
                <Badge variant="outline" className="text-xs bg-green-100 text-green-700 border-green-200 dark:bg-green-950/30 dark:text-green-300">
                  {doc.statoStorno === 'totale' ? 'Stornata totalmente' : 'Stornata parzialmente'}
                </Badge>
              )}
            </div>
            {isNotaCredito && doc.fkDocumentoCollegatoId && (
              <p className="text-sm text-muted-foreground">
                A storno della fattura{' '}
                <button
                  type="button"
                  onClick={() => apriDocumento(doc.fkDocumentoCollegatoId!)}
                  className="text-primary hover:underline font-mono"
                >
                  {doc.documentoCollegatoNumber ?? doc.fkDocumentoCollegatoId}
                </button>
              </p>
            )}
            {isFatturaPm && ndcAttive.length > 0 && (
              <p className="text-sm text-muted-foreground">
                Nota di credito:{' '}
                {ndcAttive.map(n => (
                  <button
                    key={n.id}
                    type="button"
                    onClick={() => apriDocumento(n.id)}
                    className="text-primary hover:underline font-mono mr-2"
                  >
                    {n.documentNumber}
                  </button>
                ))}
              </p>
            )}
          </div>
          <div className="text-right">
            <p className="text-xs text-muted-foreground">Data emissione</p>
            <p className="font-medium">{doc.issueDate}</p>
          </div>
        </CardContent>
      </Card>

      <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
        {/* Card 2 — Emittente (tenant) */}
        <Card>
          <CardHeader><CardTitle className="text-sm flex items-center gap-2"><Building2 className="h-4 w-4" /> Emittente</CardTitle></CardHeader>
          <CardContent className="space-y-1 text-sm">
            <p className="font-medium">{doc.tenantLegalName ?? 'N/D'}</p>
            {doc.tenantVatNumber && <p className="text-xs text-muted-foreground">P.IVA: {doc.tenantVatNumber}</p>}
            {doc.tenantTaxCode && <p className="text-xs text-muted-foreground">C.F.: {doc.tenantTaxCode}</p>}
            {doc.tenantLegalAddress && <p className="text-xs text-muted-foreground">{doc.tenantLegalAddress}</p>}
            {doc.tenantPec && <p className="text-xs text-muted-foreground">PEC: {doc.tenantPec}</p>}
          </CardContent>
        </Card>

        {/* Card 3 — Destinatario */}
        <Card>
          <CardHeader><CardTitle className="text-sm flex items-center gap-2"><User className="h-4 w-4" /> Destinatario</CardTitle></CardHeader>
          <CardContent className="space-y-1 text-sm">
            <p className="font-medium">{doc.recipientName ?? 'N/D'}</p>
            {doc.recipientTaxCode && <p className="text-xs text-muted-foreground">C.F.: {doc.recipientTaxCode}</p>}
            {doc.emailInviataAt && (
              <p className="text-xs text-muted-foreground">
                Email inviata il {dataInvioEmail(doc.emailInviataAt)} a {doc.emailInviataA ?? '—'}
              </p>
            )}
          </CardContent>
        </Card>
      </div>

      {/* Card 4 — Riferimento prenotazione */}
      <Card>
        <CardHeader><CardTitle className="text-sm flex items-center gap-2"><Home className="h-4 w-4" /> Riferimento Prenotazione</CardTitle></CardHeader>
        <CardContent className="space-y-3 text-sm">
          <div className="flex justify-between">
            <span className="text-muted-foreground">Prenotazione</span>
            {doc.fkBookingId != null ? (
              <button
                type="button"
                onClick={() => navigate(`/bookings/${doc.fkBookingId}`)}
                className="text-primary hover:underline font-mono text-sm"
              >
                {doc.externalBookingId ?? doc.fkBookingId}
              </button>
            ) : (
              <span className="font-medium">{doc.externalBookingId ?? 'N/D'}</span>
            )}
          </div>
          <div className="flex justify-between"><span className="text-muted-foreground">Immobile</span><span className="font-medium">{doc.propertyName ?? 'N/D'}</span></div>
          <div className="flex justify-between"><span className="text-muted-foreground">Canale</span><span className="font-medium">{doc.channelName ?? 'N/D'}</span></div>
          <Separator />
          <div className="flex justify-between"><span className="text-muted-foreground flex items-center gap-1"><Calendar className="h-3.5 w-3.5" /> Check-in</span><span className="font-medium">{doc.checkinDate ?? 'N/D'}</span></div>
          <div className="flex justify-between"><span className="text-muted-foreground flex items-center gap-1"><Calendar className="h-3.5 w-3.5" /> Check-out</span><span className="font-medium">{doc.checkoutDate ?? 'N/D'}</span></div>
          {doc.fkBookingId != null && (
            <Button variant="outline" size="sm" className="gap-2 print:hidden" onClick={() => navigate(`/bookings/${doc.fkBookingId}`)}>
              <ExternalLink className="h-3.5 w-3.5" />
              Vai alla prenotazione
            </Button>
          )}
        </CardContent>
      </Card>

      {/* Card 5 — Importi fiscali */}
      <Card>
        <CardHeader><CardTitle className="text-sm flex items-center gap-2"><Receipt className="h-4 w-4" /> Importi Fiscali</CardTitle></CardHeader>
        <CardContent>
          {isRicevutaOwner ? (
            /* Ricevuta owner: stesse voci del PDF */
            <div className="space-y-2">
              <div className="flex justify-between py-1.5">
                <span className="text-sm text-muted-foreground">Canone lordo</span>
                <span className="text-sm">{fmt(imponibile)}</span>
              </div>
              <div className="flex justify-between py-1.5">
                <span className="text-sm text-muted-foreground">{labelRitenuta}</span>
                <span className="text-sm text-destructive">-{fmt(ritenuta)}</span>
              </div>
              {showBollo && (
                <>
                  <div className="flex justify-between py-1.5">
                    <span className="text-sm text-muted-foreground">Marca da bollo</span>
                    <span className="text-sm">{fmt(doc.bolloAmount)}</span>
                  </div>
                  <p className="text-xs text-muted-foreground">
                    La marca da bollo è indicata a fini informativi e non è scalata dal netto a pagare
                  </p>
                </>
              )}
              <div className="flex justify-between border-t pt-2">
                <span className="text-sm font-semibold">Netto a pagare</span>
                <span className="text-sm font-bold text-success">{fmt(nettoPagare)}</span>
              </div>
            </div>
          ) : (
            /* Fattura PM e nota di credito (importi della NDC mostrati in valore assoluto) */
            <div className="space-y-2">
              <div className="flex justify-between py-1.5">
                <span className="text-sm text-muted-foreground">Imponibile</span>
                <span className="text-sm">{fmt(imponibile)}</span>
              </div>
              {showIva && (
                <div className="flex justify-between py-1.5">
                  <span className="text-sm text-muted-foreground">IVA</span>
                  <span className="text-sm">{fmt(doc.vatAmount)}</span>
                </div>
              )}
              {/* Nessuna riga ritenuta: la ritenuta d'acconto riguarda il canone
                  del proprietario, quindi è pertinente solo alla ricevuta owner. */}
              {showBollo && (
                <div className="flex justify-between py-1.5">
                  <span className="text-sm text-muted-foreground">Marca da bollo</span>
                  <span className="text-sm">{fmt(doc.bolloAmount)}</span>
                </div>
              )}
              <div className="flex justify-between border-t pt-2 font-semibold">
                <span className="text-sm">{isNotaCredito ? 'Totale nota di credito' : 'Totale documento'}</span>
                <span className="text-sm">{fmt(doc.totalAmount)}</span>
              </div>
            </div>
          )}
        </CardContent>
      </Card>

      {/* Ricevuta owner: dove è finita la ritenuta (F24), la CU dell'anno e la liquidazione */}
      {isRicevutaOwner && (
        <div className="grid grid-cols-1 md:grid-cols-3 gap-6">
          <Card
            className={doc.f24RecordId ? 'cursor-pointer transition-colors hover:bg-accent' : undefined}
            onClick={doc.f24RecordId ? () => navigate(`/f24?anno=${annoF24}&mese=${meseF24}`) : undefined}
          >
            <CardHeader><CardTitle className="text-sm flex items-center gap-2"><Landmark className="h-4 w-4" /> Versamento F24</CardTitle></CardHeader>
            <CardContent className="space-y-2 text-sm">
              {doc.f24RecordId ? (
                <>
                  <Badge variant="outline" className={f24BadgeColors[doc.f24Stato ?? ''] ?? f24BadgeColors.ready}>
                    {f24BadgeLabels[doc.f24Stato ?? ''] ?? doc.f24Stato}
                  </Badge>
                  <div className="flex justify-between">
                    <span className="text-muted-foreground">Periodo</span>
                    <span className="font-mono text-xs">{doc.f24Periodo}</span>
                  </div>
                </>
              ) : (
                <>
                  <Badge variant="outline" className="bg-muted text-muted-foreground">Non ancora in F24</Badge>
                  <p className="text-xs text-muted-foreground">
                    La ritenuta non è ancora stata inclusa in nessun versamento F24
                  </p>
                </>
              )}
            </CardContent>
          </Card>

          <Card
            className={doc.cuRecordId ? 'cursor-pointer transition-colors hover:bg-accent' : undefined}
            onClick={doc.cuRecordId ? () => navigate('/cu') : undefined}
          >
            <CardHeader><CardTitle className="text-sm flex items-center gap-2"><FileCheck className="h-4 w-4" /> Certificazione Unica</CardTitle></CardHeader>
            <CardContent className="space-y-2 text-sm">
              {doc.cuRecordId ? (
                <>
                  <Badge variant="outline" className={cuBadgeColors[doc.cuStato ?? ''] ?? cuBadgeColors.draft}>
                    {cuBadgeLabels[doc.cuStato ?? ''] ?? doc.cuStato}
                  </Badge>
                  <div className="flex justify-between">
                    <span className="text-muted-foreground">Anno fiscale</span>
                    <span className="font-mono text-xs">{doc.cuTaxYear}</span>
                  </div>
                </>
              ) : (
                <>
                  <Badge variant="outline" className="bg-muted text-muted-foreground">Non in CU</Badge>
                  <p className="text-xs text-muted-foreground">
                    Nessuna CU generata per l'anno {annoDocumento ?? '—'}
                  </p>
                </>
              )}
            </CardContent>
          </Card>

          <Card
            className={doc.settlementId ? 'cursor-pointer transition-colors hover:bg-accent' : undefined}
            onClick={doc.settlementId ? () => navigate(`/settlements/${doc.settlementId}`) : undefined}
          >
            <CardHeader><CardTitle className="text-sm flex items-center gap-2"><Receipt className="h-4 w-4" /> Liquidazione</CardTitle></CardHeader>
            <CardContent className="space-y-2 text-sm">
              {doc.settlementId ? (
                <>
                  <Badge className={settlementBadgeColors[doc.settlementStato ?? 'pending'] ?? settlementBadgeColors.pending}>
                    {settlementLabels[doc.settlementStato ?? 'pending'] ?? doc.settlementStato}
                  </Badge>
                  <div className="flex justify-between">
                    <span className="text-muted-foreground">Liquidazione</span>
                    <span className="font-mono text-xs">#{doc.settlementId}</span>
                  </div>
                </>
              ) : (
                <>
                  <Badge variant="outline" className="bg-muted text-muted-foreground">Non ancora liquidata</Badge>
                  <p className="text-xs text-muted-foreground">
                    La prenotazione non è ancora inclusa in nessuna liquidazione
                  </p>
                </>
              )}
            </CardContent>
          </Card>
        </div>
      )}

      {/* Card 6 — Righe documento */}
      {doc.righe && doc.righe.length > 0 && (
        <Card>
          <CardHeader><CardTitle className="text-sm flex items-center gap-2"><Receipt className="h-4 w-4" /> Righe Documento</CardTitle></CardHeader>
          <CardContent className="p-0">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Descrizione</TableHead>
                  <TableHead className="text-right">Imponibile</TableHead>
                  <TableHead className="text-right">IVA</TableHead>
                  <TableHead className="text-right">Totale</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {doc.righe.map((r, i) => (
                  <TableRow key={i}>
                    <TableCell className="text-sm">{r.descrizione}</TableCell>
                    <TableCell className="text-right text-sm">{r.fuoriCampo ? '—' : fmt(r.importoNetto)}</TableCell>
                    <TableCell className="text-right text-sm">{r.fuoriCampo ? 'Escl. art. 15' : fmt(r.importoIva)}</TableCell>
                    <TableCell className="text-right text-sm font-medium">{fmt(r.importoLordo)}</TableCell>
                  </TableRow>
                ))}
                {/* Totali letti dal documento (imponibile / vat_amount / total_amount),
                    non sommati dalle righe: il documento emesso è la fonte autorevole. */}
                <TableRow className="border-t-2 font-semibold hover:bg-transparent">
                  <TableCell className="text-sm">Totale documento</TableCell>
                  <TableCell className="text-right text-sm">{fmt(doc.imponibile)}</TableCell>
                  <TableCell className="text-right text-sm">{fmt(doc.vatAmount)}</TableCell>
                  <TableCell className="text-right text-sm">{fmt(doc.totalAmount)}</TableCell>
                </TableRow>
              </TableBody>
            </Table>
          </CardContent>
        </Card>
      )}

      {/* Card — Trasmissione SDI (fatture PM e note di credito) */}
      {isTrasmissibile && !ndcAnnullata && (
        <Card>
          <CardHeader><CardTitle className="text-sm flex items-center gap-2"><Send className="h-4 w-4" /> Trasmissione SDI</CardTitle></CardHeader>
          <CardContent className="space-y-3 text-sm">
            {/* Dati dell'ospite che lo SDI scarterebbe (paese, codice fiscale): invio bloccato */}
            {doc.sdiBloccoMotivo && (
              <div className="rounded-md border border-destructive/20 bg-destructive/5 px-3 py-2 text-xs text-destructive space-y-1">
                <div className="flex items-start gap-1.5">
                  <AlertTriangle className="h-3.5 w-3.5 shrink-0 mt-0.5" />
                  <span><span className="font-medium">Invio bloccato:</span> {doc.sdiBloccoMotivo}</span>
                </div>
                {doc.fkBookingId != null && (
                  <Link to={`/bookings/${doc.fkBookingId}`} className="inline-block underline hover:no-underline">
                    Apri la prenotazione {doc.externalBookingId ?? ''}
                  </Link>
                )}
              </div>
            )}
            {/* Testi dell'XML adattati ai caratteri ammessi dallo SDI (errore 00200): solo avviso, invio possibile */}
            {doc.sdiAvvisoTesto && (
              <div className="flex items-start gap-1.5 rounded-md border border-yellow-200 bg-yellow-50 px-3 py-2 text-xs text-yellow-800">
                <AlertTriangle className="h-3.5 w-3.5 shrink-0 mt-0.5" />
                <span>{doc.sdiAvvisoTesto}</span>
              </div>
            )}
            {sdiTrasmesso ? (
              <>
                <div className="flex flex-wrap items-center gap-2">
                  {doc.statoDocumento === 'accepted' ? (
                    <Badge variant="outline" className="bg-success/10 text-success border-success/20 gap-1">
                      <CheckCircle2 className="h-3.5 w-3.5" /> Accettato AdE
                    </Badge>
                  ) : sdiRifiutato ? (
                    <Badge variant="outline" className="bg-destructive/10 text-destructive border-destructive/20 gap-1">
                      <XCircle className="h-3.5 w-3.5" /> Rifiutato SDI
                    </Badge>
                  ) : sdiErrore ? (
                    <Badge variant="outline" className="bg-warning/10 text-warning border-warning/20 gap-1">
                      <AlertTriangle className="h-3.5 w-3.5" /> Errore SDI
                    </Badge>
                  ) : (
                    <>
                      <Badge variant="outline" className="bg-success/10 text-success border-success/20 gap-1">
                        <CheckCircle2 className="h-3.5 w-3.5" /> {sdiInviatoManualmente ? 'Inviato manualmente' : 'Inviato SDI'}
                      </Badge>
                      <span className="text-xs text-muted-foreground">
                        {sdiInviatoManualmente ? 'marcato come inviato fuori dall\'applicazione' : 'in attesa di risposta AdE'}
                      </span>
                    </>
                  )}
                </div>

                {sdiRifiutato && doc.sdiErrorMsg && (
                  <div className="rounded-md border border-destructive/20 bg-destructive/5 px-3 py-2 text-xs text-destructive">
                    <span className="font-medium">Motivo:</span> {doc.sdiErrorMsg}
                  </div>
                )}
                {sdiErrore && doc.sdiErrorMsg && (
                  <div className="rounded-md border border-warning/20 bg-warning/5 px-3 py-2 text-xs text-warning">
                    <span className="font-medium">Dettaglio:</span> {doc.sdiErrorMsg}
                  </div>
                )}

                <div className="flex justify-between">
                  <span className="text-muted-foreground">Progressivo</span>
                  <span className="font-mono text-xs">{doc.sdiProgressivo ?? '—'}</span>
                </div>
                {/* IdentificativoSdI assegnato dallo SDI, letto dalle ricevute di esito */}
                {doc.sdiIdentifier && (
                  <div className="flex justify-between">
                    <span className="text-muted-foreground">Identificativo SDI</span>
                    <span className="font-mono text-xs">{doc.sdiIdentifier}</span>
                  </div>
                )}
                <div className="flex justify-between">
                  <span className="text-muted-foreground">Data invio</span>
                  <span>{doc.sdiSentAt ? new Date(doc.sdiSentAt).toLocaleString('it-IT') : '—'}</span>
                </div>
                <div className="flex justify-between gap-4">
                  <span className="text-muted-foreground shrink-0">File XML</span>
                  {doc.sdiFilePath ? (
                    <button
                      type="button"
                      onClick={handleDownloadSdiXml}
                      title="Scarica il file XML inviato allo SDI"
                      className="font-mono text-xs text-right break-all text-primary underline cursor-pointer"
                    >
                      {doc.sdiFilePath}
                    </button>
                  ) : (
                    <span className="font-mono text-xs text-right">—</span>
                  )}
                </div>

                {/* Esito SDI del solo documento: notifiche trovate, applica, carica */}
                {doc.sdiProgressivo && (
                  <EsitoSdiDocumento
                    documentId={doc.id}
                    puoModificare={isTenantAdmin}
                    onApplicato={async () => setDoc(await getDocumentById(doc.id))}
                  />
                )}

                {puoRiprovareSdi && (
                  <SdiDisabilitatoTooltip disabilitato={sdiDisabilitato || !!doc.sdiBloccoMotivo}
                    messaggio={sdiDisabilitato ? undefined : doc.sdiBloccoMotivo}>
                    <Button variant="outline" size="sm" className="gap-2" onClick={() => apriConfermaSdi('riprova')} disabled={isSendingSdi || sdiNonPronto || !!doc.sdiBloccoMotivo}>
                      {isSendingSdi ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Send className="h-3.5 w-3.5" />}
                      Riprova
                    </Button>
                  </SdiDisabilitatoTooltip>
                )}
              </>
            ) : (
              <>
                <p className="text-muted-foreground">{isNotaCredito ? 'Nota di credito' : 'Fattura'} non ancora inviata allo SDI.</p>
                {doc.sdiManualeAnnullatoAt && ['ready', 'draft'].includes(doc.statoDocumento) && (
                  <p className="text-xs text-muted-foreground">
                    Invio manuale annullato il {new Date(doc.sdiManualeAnnullatoAt).toLocaleString('it-IT', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' })}
                  </p>
                )}
                {sdiErrore && doc.sdiErrorMsg && (
                  <div className="rounded-md border border-warning/20 bg-warning/5 px-3 py-2 text-xs text-warning">
                    <span className="font-medium">Dettaglio:</span> {doc.sdiErrorMsg}
                  </div>
                )}
              </>
            )}
          </CardContent>
        </Card>
      )}

      {/* Azioni */}
      <div className="flex flex-wrap gap-3 justify-end print:hidden">
        <Button variant="outline" className="gap-2" onClick={tornaAllaLista}>
          <ArrowLeft className="h-4 w-4" />
          Torna ai Documenti
        </Button>
        <Button className="gap-2" onClick={handleDownloadPdf} disabled={isDownloading}>
          {isDownloading
            ? <Loader2 className="h-4 w-4 animate-spin" />
            : <Download className="h-4 w-4" />}
          {isDownloading ? 'Generazione…' : 'Scarica PDF'}
        </Button>
        {puoAnnullareNdc && (
          <Button variant="outline" className="gap-2 text-destructive" onClick={handleAnnullaNdc} disabled={isAnnullando}>
            {isAnnullando ? <Loader2 className="h-4 w-4 animate-spin" /> : <Ban className="h-4 w-4" />}
            Annulla NDC
          </Button>
        )}
        {puoCambiareData && (
          <CambiaDataDocumento
            key={`${doc.id}-${doc.issueDate}`}
            documentId={doc.id}
            onCambiata={(aggiornato, precedente) => {
              setDoc(aggiornato);
              const fmt = (iso?: string) => (iso ? new Date(`${iso}T00:00:00`).toLocaleDateString('it-IT') : '—');
              toast({
                title: 'Data del documento cambiata',
                description: `${aggiornato.documentNumber}: dal ${fmt(precedente)} al ${fmt(aggiornato.issueDate)}`,
              });
            }}
            onErrore={messaggio => toast({ title: 'Cambio data non riuscito', description: messaggio, variant: 'destructive' })}
          />
        )}
        {puoEliminare && (
          <EliminaDocumento documentId={doc.id} onEliminato={handleEliminato} onErrore={handleErroreEliminazione} />
        )}
        {isFatturaPm && doc.fkBookingId != null && !doc.statoStorno && !['rejected', 'error', 'draft'].includes(doc.statoDocumento) && (
          <Button variant="outline" className="gap-2" onClick={handleApriNdc} disabled={isAprendoNdc}>
            {isAprendoNdc ? <Loader2 className="h-4 w-4 animate-spin" /> : <RotateCcw className="h-4 w-4" />}
            Emetti nota di credito
          </Button>
        )}
        {ndcBooking && ndcFattura && (
          <NdcDialog
            booking={ndcBooking}
            fattura={ndcFattura}
            open
            onClose={chiudiNdc}
            onSuccess={async () => {
              chiudiNdc();
              setDoc(await getDocumentById(doc.id));
            }}
          />
        )}
        {ndcAttendeFattura && (
          <p className="text-xs text-muted-foreground self-center">
            La fattura originale non è ancora stata inviata allo SDI. Inviare prima la fattura.
          </p>
        )}
        {isTrasmissibile && (
          <Button variant="outline" size="sm" className="gap-1 self-center" onClick={handleScaricaXml} disabled={isScaricandoXml}>
            {isScaricandoXml ? <Loader2 className="h-4 w-4 animate-spin" /> : <Download className="h-4 w-4" />}
            Scarica XML
          </Button>
        )}
        {puoMarcareManuale && (
          // Con un blocco SDI (dati ospite) la marcatura è rifiutata anche dal backend
          <SdiDisabilitatoTooltip disabilitato={!!doc.sdiBloccoMotivo} messaggio={doc.sdiBloccoMotivo}>
            <Button variant="outline" size="sm" className="gap-1 self-center" onClick={() => setConfermaManuale(true)}
              disabled={isMarcandoManuale || !!doc.sdiBloccoMotivo}>
              {isMarcandoManuale ? <Loader2 className="h-4 w-4 animate-spin" /> : <CheckCircle2 className="h-4 w-4" />}
              Inviata manualmente
            </Button>
          </SdiDisabilitatoTooltip>
        )}
        {puoAnnullareInvioManuale && (
          <AnnullaInvioManuale
            documentId={doc.id}
            isNotaCredito={isNotaCredito}
            onAnnullato={aggiornato => {
              setDoc(aggiornato);
              toast({ title: 'Invio manuale annullato', description: `${aggiornato.documentNumber} è di nuovo pronto.` });
            }}
            onErrore={messaggio => toast({ title: 'Annullo non riuscito', description: messaggio, variant: 'destructive' })}
          />
        )}
        <AlertDialog open={confermaManuale} onOpenChange={open => { if (!open && !isMarcandoManuale) setConfermaManuale(false); }}>
          <AlertDialogContent>
            <AlertDialogHeader>
              <AlertDialogTitle>Segnare come inviata manualmente?</AlertDialogTitle>
              <AlertDialogDescription>
                Sei sicuro? Il documento verrà marcato come inviato allo SDI senza trasmissione automatica.
              </AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
              <AlertDialogCancel disabled={isMarcandoManuale}>Annulla</AlertDialogCancel>
              <AlertDialogAction
                onClick={e => { e.preventDefault(); void handleInviataManualmente(); }}
                disabled={isMarcandoManuale}
              >
                {isMarcandoManuale ? 'Salvataggio…' : 'Conferma'}
              </AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
        <AlertDialog open={confermaSdi !== null} onOpenChange={open => { if (!open && !isSendingSdi) setConfermaSdi(null); }}>
          <AlertDialogContent className="max-w-lg">
            <AlertDialogHeader>
              <AlertDialogTitle>Invia allo SDI</AlertDialogTitle>
              <AlertDialogDescription asChild>
                <div className="space-y-2">
                  <p>
                    <span className="font-mono font-medium text-foreground">{doc.documentNumber}</span>
                    {' — '}{isNotaCredito ? 'Nota di credito' : 'Fattura'}
                  </p>
                  <p>
                    Verrà assegnato un progressivo SDI e il file XML sarà copiato nella cartella di uscita,
                    da cui lo prende il tunnel SDI.
                  </p>
                  <p>
                    L'operazione non si può annullare. Per correggere un documento inviato servirà una nota di credito.
                  </p>
                  {confermaSdi === 'riprova' && (sdiRifiutato || sdiErrore) && (
                    <p className="text-warning">
                      Il documento era in stato {sdiRifiutato ? 'rifiutato' : 'errore'}: verrà assegnato un nuovo progressivo.
                    </p>
                  )}
                </div>
              </AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
              <AlertDialogCancel disabled={isSendingSdi}>Annulla</AlertDialogCancel>
              <AlertDialogAction
                onClick={e => { e.preventDefault(); void handleInviaSdi(); }}
                disabled={isSendingSdi}
              >
                {isSendingSdi ? 'Invio…' : 'Invia'}
              </AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
        {puoInviareSdi && (
          <SdiDisabilitatoTooltip disabilitato={sdiDisabilitato || !!doc.sdiBloccoMotivo}
            messaggio={sdiDisabilitato ? undefined : doc.sdiBloccoMotivo}>
            <Button variant="outline" className="gap-2" onClick={() => apriConfermaSdi('invia')} disabled={isSendingSdi || sdiNonPronto || !!doc.sdiBloccoMotivo}>
              {isSendingSdi
                ? <Loader2 className="h-4 w-4 animate-spin" />
                : <Send className="h-4 w-4" />}
              {isSendingSdi ? 'Invio…' : 'Invia SDI'}
            </Button>
          </SdiDisabilitatoTooltip>
        )}
      </div>
    </div>
  );
};

export default DocumentDetail;
