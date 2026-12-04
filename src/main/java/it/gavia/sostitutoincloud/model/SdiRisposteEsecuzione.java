package it.gavia.sostitutoincloud.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Ultima verifica delle risposte SDI di un tenant (tabella sdi_risposte_esecuzione, migration
 * 046): una riga per tenant, aggiornata dal job e dal pulsante del tenant_admin.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SdiRisposteEsecuzione {

    public static final String ORIGINE_JOB = "job";
    public static final String ORIGINE_MANUALE = "manuale";

    private Integer id;
    private Integer fkTenantId;
    /** job | manuale */
    private String origine;
    private LocalDateTime avviataAt;
    private Integer durataMs;
    private Integer elaborati;
    private Integer accettati;
    private Integer scartati;
    private Integer nonAbbinati;
    private Integer errori;
    /** Errore che ha impedito l'esecuzione; null = eseguita. */
    private String errore;
    /** Inizio dell'ultima esecuzione senza errore bloccante. */
    private LocalDateTime ultimaOkAt;
}
