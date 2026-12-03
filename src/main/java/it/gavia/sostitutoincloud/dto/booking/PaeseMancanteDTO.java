package it.gavia.sostitutoincloud.dto.booking;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * Riga dell'elenco "Stranieri senza paese" (GET /api/bookings/paese-mancante): prenotazione
 * con ospite estero e senza paese ISO, con l'eventuale suggerimento ricavato dal vecchio campo
 * guest_country. Nulla viene applicato in automatico: il suggerimento si conferma riga per riga.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaeseMancanteDTO {
    private Integer bookingId;
    private String externalBookingId;
    private String guestName;
    private LocalDate checkinDate;
    /** Valore del vecchio campo guest_country (es. 100000209, 999999999). */
    private String guestCountry;
    /** Paese ISO suggerito dal vecchio campo, null se non ricavabile. */
    private String suggerimentoIso;
    private String suggerimentoNome;
    /** Da dove viene il suggerimento (testo per l'interfaccia), null senza suggerimento. */
    private String origineSuggerimento;
}
