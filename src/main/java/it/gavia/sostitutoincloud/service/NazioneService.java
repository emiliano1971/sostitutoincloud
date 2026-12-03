package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.dao.NazioneDAO;
import it.gavia.sostitutoincloud.dto.lookup.NazioneDTO;
import it.gavia.sostitutoincloud.model.Nazione;
import lombok.extern.log4j.Log4j2;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/** Lookup nazione (migration 040): elenco per i select e validazione del paese ISO dell'ospite. */
@Service
@Log4j2
public class NazioneService {

    private final NazioneDAO nazioneDAO;

    public NazioneService(NazioneDAO nazioneDAO) {
        this.nazioneDAO = nazioneDAO;
    }

    /** Nazioni attive, comprese quelle senza ISO (Kosovo, Sark), per nome italiano. */
    public List<NazioneDTO> findAttive() {
        return nazioneDAO.findAttive().stream()
                .map(n -> NazioneDTO.builder()
                        .codiceIstat(n.getCodiceIstat())
                        .iso2(n.getIso2())
                        .nomeIt(n.getNomeIt())
                        .nomeEn(n.getNomeEn())
                        .build())
                .toList();
    }

    /**
     * Paese ISO dell'ospite normalizzato (maiuscolo) e validato sulla lookup.
     *
     * @return null se il valore è null o vuoto
     * @throws IllegalArgumentException codice non presente tra le nazioni attive
     */
    public String normalizzaIso(String iso2) {
        if (iso2 == null || iso2.isBlank()) return null;
        return nazioneDAO.findAttivaByIso2(iso2)
                .map(Nazione::getIso2)
                .orElseThrow(() -> new IllegalArgumentException("Paese non valido: " + iso2.trim()));
    }

    /** Nazione attiva da un valore libero (codice a 9 cifre, ISO, nome, alias). */
    public Optional<Nazione> risolvi(String valore) {
        return nazioneDAO.risolvi(valore);
    }

    /** Nazione da un valore libero, compresi gli storici (attivo = false) dopo le attive. */
    public Optional<Nazione> risolviAncheStorici(String valore) {
        return nazioneDAO.risolviAncheStorici(valore);
    }

    /** codice_9 della nazione attiva con quel codice ISO (CA → 100000509), null se non trovata. */
    public String codice9DaIso(String iso2) {
        return nazioneDAO.findAttivaByIso2(iso2).map(Nazione::getCodice9).orElse(null);
    }

    /** Nome italiano della nazione attiva con quel codice ISO, null se non trovata. */
    public String nomeDaIso(String iso2) {
        return nazioneDAO.findAttivaByIso2(iso2).map(Nazione::getNomeIt).orElse(null);
    }
}
