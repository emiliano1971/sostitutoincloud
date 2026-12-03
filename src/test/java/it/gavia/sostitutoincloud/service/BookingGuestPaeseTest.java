package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.config.DatabaseUserDetailsService.CustomUserDetails;
import it.gavia.sostitutoincloud.dao.BookingDAO;
import it.gavia.sostitutoincloud.dto.booking.BookingCreateDTO;
import it.gavia.sostitutoincloud.dto.booking.GuestUpdateDTO;
import it.gavia.sostitutoincloud.model.Booking;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regola unica guest_country ↔ guest_paese_iso di createManuale() e updateBookingGuest(), con i
 * payload che inviano BookingNew e GuestEditDialog: con ISO guest_country = codice_9 della
 * nazione, IT → 100000100, ISO rimosso su estero → 999999999, paesi senza ISO → codice_9.
 * Il paese di nascita non cambia mai.
 *
 * <p>@Transactional: tutto viene annullato a fine test. Il paese di nascita e il caso storico si
 * preparano con JdbcTemplate (solo nel test): né l'inserimento manuale né il dialog li scrivono.
 */
@SpringBootTest
@ActiveProfiles("local")
@Transactional
class BookingGuestPaeseTest {

    private static final Integer TENANT_ID = 1;
    /** Ca' Serenella, tenant 1 (solo locale). */
    private static final Integer PROPERTY_ID = 4;
    private static final Integer CANALE_ID = 1;

    @Autowired BookingService bookingService;
    @Autowired BookingDAO bookingDAO;
    @Autowired JdbcTemplate jdbcTemplate;

    @BeforeEach
    void utenteCollegato() {
        CustomUserDetails utente = new CustomUserDetails("admin@casavacanze.it", "",
                List.of(new SimpleGrantedAuthority("ROLE_tenant_admin")), TENANT_ID, 1, null, true, false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(utente, null, utente.getAuthorities()));
    }

    @AfterEach
    void esci() {
        SecurityContextHolder.clearContext();
    }

    /** Prenotazione manuale come la invia BookingNew con "Straniero" e il paese scelto. */
    private Integer crea(String guestCountry, String guestPaeseIso) {
        BookingCreateDTO dto = new BookingCreateDTO();
        dto.setFkPropertyId(PROPERTY_ID);
        dto.setFkCanaleOtaId(CANALE_ID);
        dto.setExternalBookingId("TESTPAESE-MAN-" + System.nanoTime());
        dto.setCheckinDate(LocalDate.of(2027, 3, 1));
        dto.setCheckoutDate(LocalDate.of(2027, 3, 4));
        dto.setGuests(2);
        dto.setGrossAmount(new BigDecimal("300.00"));
        dto.setGuestName("Swift Taylor");
        dto.setGuestCountry(guestCountry);
        dto.setGuestPaeseIso(guestPaeseIso);
        return bookingService.createManuale(TENANT_ID, dto).getId();
    }

    /** PATCH come GuestEditDialog: nazione del select (o valore salvato) e paese ISO. */
    private Booking dialog(Integer id, String guestCountry, String guestPaeseIso) {
        GuestUpdateDTO dto = new GuestUpdateDTO();
        dto.setGuestName("Swift Taylor");
        dto.setGuestCountry(guestCountry);
        dto.setGuestPaeseIso(guestPaeseIso);
        bookingService.updateBookingGuest(TENANT_ID, id, dto);
        return salvata(id);
    }

    private Booking salvata(Integer id) {
        return bookingDAO.findById(id).orElseThrow();
    }

    @Test
    @DisplayName("Dialog: CA, cambio paese, rimozione, Italia/Straniero, Kosovo; nascita invariata")
    void sequenzaDialog() {
        // Inserimento manuale: Straniero (999999999) con CA → codice_9 del Canada, CF EST
        Integer id = crea("999999999", "CA");
        Booking b = salvata(id);
        assertEquals("100000509", b.getGuestCountry());
        assertEquals("CA", b.getGuestPaeseIso());
        assertTrue(b.getGuestTaxCode().startsWith("EST"), b.getGuestTaxCode());
        String cfEst = b.getGuestTaxCode();
        jdbcTemplate.update("UPDATE booking SET guest_paese_nascita_iso = 'FR' WHERE id = ?", id);

        // Cambio paese: il dialog rimanda il valore salvato (estero → estero) con il nuovo ISO
        b = dialog(id, "100000509", "DE");
        assertEquals("100000216", b.getGuestCountry());
        assertEquals("DE", b.getGuestPaeseIso());

        // Rimozione del paese: ISO "" con il valore salvato → straniero generico, CF EST invariato
        b = dialog(id, "100000216", "");
        assertEquals("999999999", b.getGuestCountry());
        assertNull(b.getGuestPaeseIso());
        assertEquals(cfEst, b.getGuestTaxCode());

        // Passaggio a Italia
        b = dialog(id, "100000100", "IT");
        assertEquals("100000100", b.getGuestCountry());
        assertEquals("IT", b.getGuestPaeseIso());

        // Ritorno a Straniero con un paese
        b = dialog(id, "999999999", "CA");
        assertEquals("100000509", b.getGuestCountry());
        assertEquals("CA", b.getGuestPaeseIso());

        // Kosovo (senza ISO): il dialog invia il nome e ISO "" → codice_9 del Kosovo
        b = dialog(id, "Kosovo", "");
        assertEquals("100000272", b.getGuestCountry());
        assertNull(b.getGuestPaeseIso());

        // Riaprendo il dialog sul Kosovo salvato come codice: resta Kosovo
        b = dialog(id, "100000272", "");
        assertEquals("100000272", b.getGuestCountry());

        assertEquals("FR", b.getGuestPaeseNascitaIso(), "il paese di nascita non cambia mai");
    }

    @Test
    @DisplayName("Inserimento manuale: Italia, Straniero senza paese, Sark dal nome")
    void inserimentoManuale() {
        Booking it = salvata(crea("100000100", "IT"));
        assertEquals("100000100", it.getGuestCountry());
        assertEquals("IT", it.getGuestPaeseIso());

        Booking senza = salvata(crea("999999999", null));
        assertEquals("999999999", senza.getGuestCountry());
        assertNull(senza.getGuestPaeseIso());

        Booking sark = salvata(crea("Sark", null));
        assertEquals("100000939", sark.getGuestCountry());
        assertNull(sark.getGuestPaeseIso());
    }

    @Test
    @DisplayName("PATCH senza paese: riallinea 999999999 con ISO, non tocca un valore storico senza ISO")
    void patchSenzaPaese() {
        Integer id = crea("999999999", "BG");
        // Situazione delle righe 318/409: ISO valorizzato ma guest_country rimasto 999999999
        jdbcTemplate.update("UPDATE booking SET guest_country = '999999999' WHERE id = ?", id);
        GuestUpdateDTO soloEmail = new GuestUpdateDTO();
        soloEmail.setGuestEmail("a@test.it");
        bookingService.updateBookingGuest(TENANT_ID, id, soloEmail);
        Booking b = salvata(id);
        assertEquals("100000209", b.getGuestCountry(), "riallineata dal PATCH");
        assertEquals("BG", b.getGuestPaeseIso());

        // Valore storico (URSS) senza ISO: un PATCH che non tocca il paese lo lascia com'è
        jdbcTemplate.update("UPDATE booking SET guest_country = '100000802', guest_paese_iso = NULL WHERE id = ?", id);
        bookingService.updateBookingGuest(TENANT_ID, id, soloEmail);
        b = salvata(id);
        assertEquals("100000802", b.getGuestCountry());
        assertNull(b.getGuestPaeseIso());
    }
}
