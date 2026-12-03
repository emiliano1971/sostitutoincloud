package it.gavia.sostitutoincloud.dto.importing;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BookingImportPreviewRowDTO {

    private Integer rowNumber;
    private String externalBookingId;
    private String guestName;
    private String guestTaxCode;   // CF ospite (calcolato o fornito), esposto in anteprima
    // Anagrafica ospite dal file ospiti: serve a confirm() per persisterla sul booking
    private String guestBirthDate;      // come nel file (ISO o dd/MM/yyyy), convertita in confirm()
    private String guestSesso;          // normalizzato a M/F
    private String guestBirthPlace;
    private String guestBirthBelfiore;
    private String guestDocType;
    private String guestDocNumber;
    private String guestCountry;
    // Paesi risolti sulla lookup nazione: cittadinanza (fattura) e nascita (informativo)
    private String guestPaeseIso;
    private String guestPaeseNome;
    private String guestPaeseNascitaIso;
    private String guestPaeseNascitaNome;
    private String guestCitta;
    // Ospite destinatario scelto tra quelli del file ospiti e criterio usato
    private String ospiteDestinatario;
    private String criterioDestinatario;
    private Integer numeroOspitiFile;
    private String propertyCode;
    private String propertyName;
    private Integer fkPropertyId;   // id immobile risolto (per dialog contratto inline in preview)
    private String channelCode;
    private String channelName;
    private LocalDate checkinDate;
    private LocalDate checkoutDate;
    private BigDecimal grossAmount;
    private String status;       // "nuova" | "duplicata" | "errore"
    private String errorMessage;
    private List<String> splitWarnings;  // avvisi calcolo split economico
    private BookingImportRowDTO rawData;
}
