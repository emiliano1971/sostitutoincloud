package it.gavia.sostitutoincloud.dao.mapper;

import it.gavia.sostitutoincloud.model.Booking;
import lombok.extern.log4j.Log4j2;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Log4j2
public class BookingRowMapper implements RowMapper<Booking> {

    @Override
    public Booking mapRow(ResultSet rs, int rowNum) throws SQLException {
        return Booking.builder()
                .id(rs.getInt("id"))
                .fkTenantId(rs.getInt("fk_tenant_id"))
                .fkPropertyId(rs.getInt("fk_property_id"))
                .fkOwnerId(rs.getObject("fk_owner_id", Integer.class))
                .fkCanaleOtaId(rs.getObject("fk_canale_ota_id", Integer.class))
                .fkRegimeFiscaleId(rs.getObject("fk_regime_fiscale_id", Integer.class))
                .fkBookingOrigineId(rs.getObject("fk_booking_origine_id", Integer.class))
                .externalBookingId(rs.getString("external_booking_id"))
                .guestName(rs.getString("guest_name"))
                .guestTaxCode(rs.getString("guest_tax_code"))
                .guestBirthDate(rs.getObject("guest_birth_date", LocalDate.class))
                .guestSesso(rs.getString("guest_sesso"))
                .guestBirthPlace(rs.getString("guest_birth_place"))
                .guestBirthBelfiore(rs.getString("guest_birth_belfiore"))
                .guestDocType(rs.getString("guest_doc_type"))
                .guestDocNumber(rs.getString("guest_doc_number"))
                .guestCountry(rs.getString("guest_country"))
                .guestPaeseIso(rs.getString("guest_paese_iso"))
                .guestPaeseNascitaIso(rs.getString("guest_paese_nascita_iso"))
                .guestCitta(rs.getString("guest_citta"))
                .guestAddress(rs.getString("guest_address"))
                .guestPhone(rs.getString("guest_phone"))
                .guestEmail(rs.getString("guest_email"))
                .bolloAddebitato(rs.getBoolean("bollo_addebitato"))
                .bolloImporto(rs.getBigDecimal("bollo_importo"))
                .checkinDate(rs.getObject("checkin_date", LocalDate.class))
                .checkoutDate(rs.getObject("checkout_date", LocalDate.class))
                .nights(rs.getInt("nights"))
                .guests(rs.getInt("guests"))
                .grossAmount(rs.getBigDecimal("gross_amount"))
                .otaCommissionAmount(rs.getObject("ota_commission_amount", BigDecimal.class))
                .cleaningAmount(rs.getObject("cleaning_amount", BigDecimal.class))
                .pmFeeAmount(rs.getObject("pm_fee_amount", BigDecimal.class))
                .ownerNetAmount(rs.getObject("owner_net_amount", BigDecimal.class))
                .withholdingAmount(rs.getObject("withholding_amount", BigDecimal.class))
                .aliquotaRitenuta(rs.getObject("aliquota_ritenuta", BigDecimal.class))
                .touristTaxAmount(rs.getObject("tourist_tax_amount", BigDecimal.class))
                .totalCostiPm(rs.getObject("total_costi_pm", BigDecimal.class))
                .touristTaxIncludedInGross(rs.getBoolean("tourist_tax_included_in_gross"))
                .touristTaxCollection(rs.getString("tourist_tax_collection"))
                .fkStatoPrenotazioneId(rs.getInt("fk_stato_prenotazione_id"))
                .paymentStatus(rs.getString("payment_status"))
                .settlementStatus(rs.getString("settlement_status"))
                .createdAt(rs.getObject("created_at", LocalDateTime.class))
                .updatedAt(rs.getObject("updated_at", LocalDateTime.class))
                .build();
    }
}
