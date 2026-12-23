package it.gavia.sostitutoincloud.dao.mapper;

import it.gavia.sostitutoincloud.model.FiscalDocument;
import lombok.extern.log4j.Log4j2;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Log4j2
public class FiscalDocumentRowMapper implements RowMapper<FiscalDocument> {

    @Override
    public FiscalDocument mapRow(ResultSet rs, int rowNum) throws SQLException {
        return FiscalDocument.builder()
                .id(rs.getInt("id"))
                .fkTenantId(rs.getInt("fk_tenant_id"))
                // getObject e non getInt: un documento senza prenotazione (es. autofattura) deve
                // restare null; getInt darebbe 0 e farebbe passare i controlli "!= null"
                .fkBookingId(rs.getObject("fk_booking_id", Integer.class))
                .fkOwnerId(rs.getObject("fk_owner_id", Integer.class))
                .fkTipoDocumentoId(rs.getInt("fk_tipo_documento_id"))
                .fkSdiEsitoId(rs.getObject("fk_sdi_esito_id", Integer.class))
                .documentNumber(rs.getString("document_number"))
                .issueDate(rs.getObject("issue_date", LocalDate.class))
                .recipientName(rs.getString("recipient_name"))
                .recipientTaxCode(rs.getString("recipient_tax_code"))
                .totalAmount(rs.getBigDecimal("total_amount"))
                .vatAmount(rs.getBigDecimal("vat_amount"))
                .aliquotaIva(rs.getBigDecimal("aliquota_iva"))
                .imponibile(rs.getBigDecimal("imponibile"))
                .ritenutaAmount(rs.getBigDecimal("ritenuta_amount"))
                .bolloAmount(rs.getBigDecimal("bollo_amount"))
                .canoneLocazione(rs.getBigDecimal("canone_locazione"))
                .fkDocumentoCollegatoId(rs.getObject("fk_documento_collegato_id", Integer.class))
                .fkStatoDocumentoId(rs.getInt("fk_stato_documento_id"))
                .sdiIdentifier(rs.getString("sdi_identifier"))
                .sdiProgressivo(rs.getString("sdi_progressivo"))
                .sdiFilePath(rs.getString("sdi_file_path"))
                .sdiSentAt(rs.getObject("sdi_sent_at", LocalDateTime.class))
                .sdiErrorMsg(rs.getString("sdi_error_msg"))
                .emailInviataAt(rs.getObject("email_inviata_at", LocalDateTime.class))
                .emailInviataA(rs.getString("email_inviata_a"))
                .sdiManualeAnnullatoAt(rs.getObject("sdi_manuale_annullato_at", LocalDateTime.class))
                .sdiEsitoAt(rs.getObject("sdi_esito_at", LocalDateTime.class))
                .createdAt(rs.getObject("created_at", LocalDateTime.class))
                .updatedAt(rs.getObject("updated_at", LocalDateTime.class))
                .build();
    }
}
