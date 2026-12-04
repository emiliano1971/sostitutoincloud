package it.gavia.sostitutoincloud.dto.document;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocumentDetailDTO {

    private Integer id;
    private Integer fkTenantId;
    private Integer fkTipoDocumentoId;
    private Integer fkStatoDocumentoId;
    private String documentNumber;
    private String documentType;
    private Boolean richiedeIva;
    private LocalDate issueDate;
    private String recipientName;
    private String recipientTaxCode;
    private BigDecimal totalAmount;
    private BigDecimal vatAmount;
    private BigDecimal aliquotaIva;
    private BigDecimal imponibile;
    private BigDecimal ritenutaAmount;
    private BigDecimal bolloAmount;
    private BigDecimal canoneLocazione;
    private Integer fkDocumentoCollegatoId;
    private String statoDocumento;
    private String sdiIdentifier;
    private String sdiEsito;
    // Invio SDI (migration 010)
    private String sdiProgressivo;
    private String sdiFilePath;
    private LocalDateTime sdiSentAt;
    private String sdiErrorMsg;
    /**
     * Fattura/NDC non ancora trasmessa: motivo per cui l'invio SDI è bloccato (dati ospite che
     * lo SDI scarterebbe, es. paese mancante), null se inviabile. Mostrato nella card SDI.
     */
    private String sdiBloccoMotivo;
    /**
     * Fattura/NDC non ancora trasmessa: testi dell'XML adattati ai caratteri ammessi dallo SDI
     * (traslitterazioni, alfabeti non latini, tagli). Solo avviso, l'invio resta possibile; null se nulla.
     */
    private String sdiAvvisoTesto;
    // Ultimo invio email (migration 037)
    private LocalDateTime emailInviataAt;
    private String emailInviataA;
    /** Ultimo annullo di un invio manuale allo SDI (migration 038). */
    private LocalDateTime sdiManualeAnnullatoAt;
    private String propertyName;
    private String channelName;
    private Integer fkBookingId;
    private String externalBookingId;
    private LocalDate checkinDate;
    private LocalDate checkoutDate;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private List<DocumentRowDTO> righe;

    // Versamento F24 della ritenuta (valorizzati solo per la ricevuta owner)
    private Integer f24RecordId;    // null se la ritenuta non è ancora in un F24
    private String f24Periodo;      // es. "06/2026"
    private String f24Stato;
    private Boolean f24Pagato;

    // Certificazione Unica (valorizzati solo per la ricevuta owner)
    private Integer cuRecordId;     // null se la CU dell'anno non è stata generata
    private Integer cuTaxYear;
    private String cuStato;
    private Boolean cuConsegnata;

    // Liquidazione che include la prenotazione del documento. A differenza di F24 e CU
    // è valorizzata per qualsiasi tipo di documento: è il frontend a mostrare la card
    // solo sulla ricevuta owner.
    private Integer settlementId;   // null se la prenotazione non è ancora liquidata
    private String settlementStato;

    // Emittente (tenant)
    private String tenantLegalName;
    private String tenantVatNumber;
    private String tenantTaxCode;
    private String tenantLegalAddress;
    private String tenantPec;

    // Note di credito (migration 025)
    private String documentoCollegatoNumber;          // NDC: numero della fattura stornata
    private List<FiscalDocumentSummaryDTO> noteCredito; // fattura: NDC collegate (annullate comprese)
    private String statoStorno;                       // fattura: 'parziale' / 'totale' / null
}
