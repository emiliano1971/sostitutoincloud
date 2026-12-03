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
public class Booking {

    private Integer id;
    private Integer fkTenantId;
    private Integer fkPropertyId;
    private Integer fkOwnerId;
    private Integer fkCanaleOtaId;
    // Regime fiscale del proprietario al momento della prenotazione (lookup regime_fiscale
    // con metadata='REGIME_FISCALE'): fotografato qui perché l'owner può cambiarlo nel tempo.
    private Integer fkRegimeFiscaleId;
    /** Booking 'stornata' da cui questa prenotazione è stata copiata (migration 026). */
    private Integer fkBookingOrigineId;
    private String externalBookingId;
    private String guestName;
    private String guestTaxCode;
    private LocalDate guestBirthDate;
    private String guestSesso;
    private String guestBirthPlace;
    private String guestBirthBelfiore;
    private String guestDocType;
    private String guestDocNumber;
    private String guestCountry;
    /** Paese ISO 3166-1 alpha-2 dell'ospite (migration 040, lookup nazione.iso2). */
    private String guestPaeseIso;
    /** Paese di nascita ISO alpha-2 (migration 041): solo informativo. */
    private String guestPaeseNascitaIso;
    /** Città dell'ospite (migration 041): Comune della Sede dello straniero nell'XML SDI. */
    private String guestCitta;
    private String guestAddress;
    private String guestPhone;
    /** Email ospite, più indirizzi separati da ; (migration 031). */
    private String guestEmail;
    // Bollo addebitato al proprietario (voce 'bollo' dello split, migration 035)
    private Boolean bolloAddebitato;
    private BigDecimal bolloImporto;
    // Somma delle righe booking_split_economico in fattura PM (migration 018)
    private BigDecimal totalCostiPm;
    private LocalDate checkinDate;
    private LocalDate checkoutDate;
    private Integer nights;
    private Integer guests;
    private BigDecimal grossAmount;
    private BigDecimal otaCommissionAmount;
    private BigDecimal cleaningAmount;
    private BigDecimal pmFeeAmount;
    private BigDecimal ownerNetAmount;
    private BigDecimal withholdingAmount;
    private BigDecimal aliquotaRitenuta;
    private BigDecimal touristTaxAmount;
    private Boolean touristTaxIncludedInGross;
    private String touristTaxCollection;
    private Integer fkStatoPrenotazioneId;
    private String paymentStatus;
    private String settlementStatus;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
