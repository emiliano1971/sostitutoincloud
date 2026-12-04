package it.gavia.sostitutoincloud.dto.settings;

import it.gavia.sostitutoincloud.model.SdiRisposteEsecuzione;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** Ultima verifica delle risposte SDI del tenant (sdi_risposte_esecuzione, migration 046). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SdiRisposteEsecuzioneDTO {

    /** job | manuale */
    private String origine;
    private LocalDateTime avviataAt;
    private Integer durataMs;
    private Integer elaborati;
    private Integer accettati;
    private Integer scartati;
    private Integer nonAbbinati;
    private Integer errori;
    /** Errore che ha impedito l'esecuzione; assente se eseguita. */
    private String errore;
    /** Ultima esecuzione senza errore bloccante. */
    private LocalDateTime ultimaOkAt;

    public static SdiRisposteEsecuzioneDTO da(SdiRisposteEsecuzione e) {
        return SdiRisposteEsecuzioneDTO.builder()
                .origine(e.getOrigine())
                .avviataAt(e.getAvviataAt())
                .durataMs(e.getDurataMs())
                .elaborati(e.getElaborati())
                .accettati(e.getAccettati())
                .scartati(e.getScartati())
                .nonAbbinati(e.getNonAbbinati())
                .errori(e.getErrori())
                .errore(e.getErrore())
                .ultimaOkAt(e.getUltimaOkAt())
                .build();
    }
}
