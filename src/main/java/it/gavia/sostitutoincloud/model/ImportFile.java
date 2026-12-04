package it.gavia.sostitutoincloud.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * File originale di un import prenotazioni/ospiti archiviato alla conferma (tabella import_file,
 * migration 043). Solo uso interno: non esiste un DTO né un endpoint che lo esponga.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ImportFile {
    private Integer id;
    private Integer fkTenantId;
    private Integer fkUtenteId;
    private UUID importId;
    /** prenotazioni | ospiti */
    private String tipo;
    private String nomeOriginale;
    /** Relativo a app.storage.import-path: {tenantId}/{anno}/{file} */
    private String pathRelativo;
    private Long dimensioneBytes;
    private String sha256;
    private LocalDateTime createdAt;
    private LocalDateTime deleteAfter;
}
