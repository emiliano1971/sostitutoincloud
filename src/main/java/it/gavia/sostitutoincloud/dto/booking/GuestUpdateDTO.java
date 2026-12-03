package it.gavia.sostitutoincloud.dto.booking;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class GuestUpdateDTO {
    private String guestName;
    private String guestTaxCode;
    private String guestBirthDate;      // ISO yyyy-MM-dd
    private String guestSesso;          // M/F
    private String guestBirthPlace;     // nome comune
    private String guestBirthBelfiore;  // codice Belfiore
    private String guestDocType;
    private String guestDocNumber;
    private String guestCountry;
    /** Paese ISO 3166-1 alpha-2: null = invariato, "" = rimuove il paese. */
    private String guestPaeseIso;
    private String guestAddress;
    /** Città: null = invariata, "" o valore senza lettere (es. ".") = rimossa. */
    private String guestCitta;
    private String guestPhone;
    /** Più indirizzi separati da ; — stringa vuota = rimuovi. */
    private String guestEmail;
}
