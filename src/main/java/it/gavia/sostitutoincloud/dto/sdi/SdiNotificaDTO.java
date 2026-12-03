package it.gavia.sostitutoincloud.dto.sdi;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Notifica SDI trovata per un documento (GET /api/documents/{id}/sdi-esito). Sola lettura:
 * {@code applicabile} dice se "Applica esito" la può usare, altrimenti {@code motivo} spiega
 * perché; {@code avviso} segnala i casi da verificare (es. possibile doppio invio).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SdiNotificaDTO {

    private String nomeFile;
    /** incoming | non_abbinati | elaborati */
    private String cartella;
    /** RC | NS | MC | MT */
    private String tipo;
    /** Progressivo del nome file della notifica. */
    private String progressivo;
    /** true se è il progressivo attuale del documento, false se di un invio precedente. */
    private boolean progressivoAttuale;
    private String dataRicezione;
    /** Solo RC. */
    private String dataConsegna;
    private String identificativoSdi;
    /** Solo NS: errori di ListaErrori. */
    private List<Errore> errori;
    /** File illeggibile o non conforme: il motivo; null se letto correttamente. */
    private String erroreLettura;
    private boolean applicabile;
    private String motivo;
    private String avviso;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Errore {
        private String codice;
        private String descrizione;
    }
}
