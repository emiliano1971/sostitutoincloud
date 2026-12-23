package it.gavia.sostitutoincloud.dao.mapper;

import it.gavia.sostitutoincloud.model.FiscalDocument;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.ResultSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * fk_booking_id NULL deve restare null nel modello: con getInt diventava 0, e i controlli
 * "getFkBookingId() != null" passavano su un documento senza prenotazione (es. autofattura),
 * con ricerche sulla prenotazione 0 e "0" mostrato nel frontend.
 */
class FiscalDocumentRowMapperTest {

    private final FiscalDocumentRowMapper mapper = new FiscalDocumentRowMapper();

    @Test
    @DisplayName("fk_booking_id NULL → null (non 0)")
    void prenotazioneNulla() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("fk_booking_id")).thenReturn(0);
        when(rs.getObject("fk_booking_id", Integer.class)).thenReturn(null);
        FiscalDocument doc = mapper.mapRow(rs, 0);
        assertNull(doc.getFkBookingId());
    }

    @Test
    @DisplayName("fk_booking_id valorizzato → stesso valore")
    void prenotazionePresente() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("fk_booking_id")).thenReturn(42);
        when(rs.getObject("fk_booking_id", Integer.class)).thenReturn(42);
        assertEquals(42, mapper.mapRow(rs, 0).getFkBookingId());
    }
}
