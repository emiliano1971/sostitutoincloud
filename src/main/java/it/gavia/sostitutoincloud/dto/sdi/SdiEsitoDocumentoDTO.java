package it.gavia.sostitutoincloud.dto.sdi;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Notifiche SDI di un documento per tutti i suoi progressivi (attuale e storici da audit
 * sdi.genera), cercate in incoming/, elaborati/non_abbinati/ ed elaborati/{piva}/.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SdiEsitoDocumentoDTO {

    private Integer documentId;
    private String documentNumber;
    private String statoDocumento;
    private String progressivoAttuale;
    /** Progressivi degli invii precedenti (prima di un "Riprova"), dal più vecchio. */
    private List<String> progressiviStorici;
    private List<SdiNotificaDTO> notifiche;
}
