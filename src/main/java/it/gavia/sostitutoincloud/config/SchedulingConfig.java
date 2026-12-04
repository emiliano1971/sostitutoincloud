package it.gavia.sostitutoincloud.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Abilita i job @Scheduled (es. retention dell'archivio import). Presuppone una sola istanza
 * dell'applicazione: con più istanze servirebbe un lock condiviso.
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
