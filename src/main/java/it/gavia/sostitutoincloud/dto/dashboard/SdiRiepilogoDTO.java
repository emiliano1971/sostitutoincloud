package it.gavia.sostitutoincloud.dto.dashboard;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Riepilogo fatturazione elettronica della dashboard (solo TENANT_ADMIN). Conta fatture PM e
 * note di credito (le ricevute non vanno allo SDI), un documento una volta.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SdiRiepilogoDTO {

    /** Documenti sent_sdi, di qualsiasi anno. */
    private Integer inAttesa;
    /** Di cui inviati fuori dall'applicazione (senza progressivo): l'esito va caricato a mano. */
    private Integer inAttesaManuali;
    /** Giorni di calendario dall'invio del più vecchio in attesa; null se nessuno. */
    private Integer inAttesaPiuVecchioGiorni;

    /** Anno di emissione delle card "Esito OK" (corrente). */
    private Integer anno;
    /** accepted (RC e MC) con data di emissione nell'anno. */
    private Integer accettatiAnno;
    /** Di cui con esito MC (mancata consegna: fattura nel cassetto fiscale del destinatario). */
    private Integer mancataConsegnaAnno;

    /** rejected + error, di qualsiasi anno. */
    private Integer ko;
    /** Scarti (rejected) con termine di reinvio vicino o superato. */
    private Integer koUrgenti;
    /** Al massimo 5 righe, prima le più urgenti. */
    private List<KoDTO> koElenco;

    /** Parametri del termine (TermineReinvioSdi), per i testi della card. */
    private Integer giorniTermine;
    private Integer sogliaUrgenza;
    /** "giorni lav." oppure "giorni". */
    private String unitaGiorni;

    /** Esiti fermi in non_abbinati con prefisso IT{piva}_ del tenant. */
    private Integer nonAbbinati;
    private LocalDateTime nonAbbinatiUltimo;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class KoDTO {
        private Integer documentId;
        private String documentNumber;
        /** fattura | nota_credito */
        private String tipoDocumento;
        /** rejected | error */
        private String stato;
        /** Primo [codice] di sdi_error_msg; null per error o senza codice. */
        private String codiceErrore;
        /** Data dello scarto/errore (sdi_esito_at); null se non nota. */
        private LocalDate dataScarto;
        /** Giorni contati dallo scarto (stessa unità del termine); null senza data. */
        private Integer giorniTrascorsi;
        /** Solo rejected con data: giorni al termine (0 = oggi, negativo = superato). */
        private Integer giorniRimanenti;
        private LocalDate scadenza;
        private boolean urgente;
    }
}
