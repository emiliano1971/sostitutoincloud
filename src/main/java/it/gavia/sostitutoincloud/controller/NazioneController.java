package it.gavia.sostitutoincloud.controller;

import it.gavia.sostitutoincloud.dto.lookup.NazioneDTO;
import it.gavia.sostitutoincloud.service.NazioneService;
import lombok.extern.log4j.Log4j2;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** GET /api/public/lookup/nazioni: nazioni attive per il campo "Paese" dell'ospite. */
@RestController
@RequestMapping("/api/public/lookup/nazioni")
@Log4j2
public class NazioneController {

    private final NazioneService nazioneService;

    public NazioneController(NazioneService nazioneService) {
        this.nazioneService = nazioneService;
    }

    @GetMapping
    public ResponseEntity<List<NazioneDTO>> findAttive() {
        return ResponseEntity.ok(nazioneService.findAttive());
    }
}
