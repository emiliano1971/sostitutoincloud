package it.gavia.sostitutoincloud.dto.sdi;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Esito di un giro di elaborazione delle risposte SDI presenti in incoming/.
 *
 * `dettagli` contiene solo le voci che l'utente deve leggere (scarti, mancate consegne,
 * file ignorati, documenti non trovati): le consegne andate a buon fine non generano
 * righe, così il frontend può mostrare il dialog solo quando c'è davvero qualcosa.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SdiElaborazioneResultDTO {

    private int elaborati;
    private int accettati;
    private int scartati;
    private int metadati;
    /** File non elaborati o con errore (i non abbinati sono compresi). */
    private int errori;
    /** Di cui spostati in elaborati/non_abbinati/ (migration 046: registrati nell'ultima esecuzione). */
    private int nonAbbinati;
    /** Errore che ha impedito l'elaborazione (cartella incoming assente o illeggibile); null = eseguita. */
    private String errore;
    private List<String> dettagli;
}
