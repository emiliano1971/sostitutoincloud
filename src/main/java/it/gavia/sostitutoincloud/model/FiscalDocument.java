package it.gavia.sostitutoincloud.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.log4j.Log4j2;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Log4j2
public class FiscalDocument {

    private Integer id;
    private Integer fkTenantId;
    private Integer fkBookingId;
    private Integer fkOwnerId;
    private Integer fkTipoDocumentoId;
    private Integer fkSdiEsitoId;
    private String documentNumber;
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
    private Integer fkStatoDocumentoId;
    private String sdiIdentifier;
    // Invio SDI (migration 010)
    private String sdiProgressivo;
    private String sdiFilePath;
    private LocalDateTime sdiSentAt;
    private String sdiErrorMsg;
    // Ultimo invio email accettato dal server SMTP (migration 037), non la consegna
    private LocalDateTime emailInviataAt;
    private String emailInviataA;
    /** Migration 038: ultimo annullo di un invio manuale allo SDI (resta dopo un nuovo invio). */
    private LocalDateTime sdiManualeAnnullatoAt;
    /** Migration 045: ultimo esito SDI (RC/MC/NS) o errore di invio; null finché in attesa. */
    private LocalDateTime sdiEsitoAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
