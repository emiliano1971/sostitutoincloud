package it.gavia.sostitutoincloud.dto.booking;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BookingListDTO {

    private Integer id;
    private String externalBookingId;
    private String guestName;
    private String propertyName;
    private Integer fkOwnerId;
    private String ownerName;
    private String channelName;
    private LocalDate checkinDate;
    private LocalDate checkoutDate;
    private Integer nights;
    private Integer guests;
    private BigDecimal grossAmount;
    private BigDecimal ownerNetAmount;
    // Provvigione PM imponibile (voce commissione_pm dello split); valorizzata solo dalla
    // lista paginata del back-office, null altrove (es. portale proprietario)
    private BigDecimal pmNetAmount;
    // Nazione ospite (100000100 = Italia, altro = estero)
    private String guestCountry;
    // Paese ISO dell'ospite (migration 040) e flag "straniero senza paese ISO" (invio SDI bloccato)
    private String guestPaeseIso;
    private Boolean paeseMancante;
    // Bollo addebitato al proprietario (voce 'bollo' dello split)
    private Boolean bolloAddebitato;
    // Tassa di soggiorno: servono in lista per segnalare quando è già dentro il lordo
    // (il lordo mostrato comprende un importo che non è reddito del proprietario).
    private Boolean touristTaxIncludedInGross;
    private BigDecimal touristTaxAmount;
    private String statoPrenotazione;
    private String paymentStatus;
    private String documentStatus;
    private String settlementStatus;
    private LocalDateTime createdAt;

    // Documenti non annullati della prenotazione, per il download PDF dalla lista
    private Integer fatturaId;
    private String fatturaNumber;
    private Integer ricevutaId;
    private String ricevutaNumber;
    private Integer ndcId;          // nota di credito attiva
    private String ndcNumber;
}
