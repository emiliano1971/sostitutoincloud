package it.gavia.sostitutoincloud.controller;

import it.gavia.sostitutoincloud.dto.dashboard.DashboardDTO;
import it.gavia.sostitutoincloud.dto.dashboard.RicaviDTO;
import it.gavia.sostitutoincloud.service.DashboardRicaviService;
import it.gavia.sostitutoincloud.service.DashboardService;
import it.gavia.sostitutoincloud.util.SecurityUtils;
import lombok.extern.log4j.Log4j2;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/dashboard")
@Log4j2
public class DashboardController {

    private final DashboardService dashboardService;
    private final DashboardRicaviService dashboardRicaviService;

    public DashboardController(DashboardService dashboardService, DashboardRicaviService dashboardRicaviService) {
        this.dashboardService = dashboardService;
        this.dashboardRicaviService = dashboardRicaviService;
    }

    @GetMapping
    public ResponseEntity<DashboardDTO> getDashboard() {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.debug("DashboardController.getDashboard() - tenantId={}", tenantId);
        // Card di fatturazione elettronica solo per il tenant_admin: per PM_USER e SUPER_ADMIN
        // il blocco "sdi" resta null e non compare nel JSON
        DashboardDTO dto = dashboardService.getDashboard(tenantId, SecurityUtils.hasRole("TENANT_ADMIN"));
        return ResponseEntity.ok(dto);
    }

    /**
     * Grafico ricavi con le due viste (documenti emessi / prenotazioni per check-in) e la tabella
     * di confronto. Stessa visibilità di GET /api/dashboard.
     *
     * @param periodo "12m" (default, ultimi 12 mesi) oppure un anno, es. "2026"; altro → 400
     */
    @GetMapping("/ricavi")
    public ResponseEntity<?> getRicavi(@RequestParam(required = false) String periodo) {
        Integer tenantId = SecurityUtils.getCurrentTenantId();
        log.debug("DashboardController.getRicavi() - tenantId={} periodo={}", tenantId, periodo);
        try {
            RicaviDTO dto = dashboardRicaviService.getRicavi(tenantId, periodo);
            return ResponseEntity.ok(dto);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
