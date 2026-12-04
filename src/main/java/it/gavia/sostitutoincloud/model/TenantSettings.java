package it.gavia.sostitutoincloud.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.log4j.Log4j2;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Log4j2
public class TenantSettings {

    private Integer id;
    private Integer fkTenantId;

    // Parametri fiscali
    private BigDecimal withholdingRatePrimary;
    private BigDecimal withholdingRateSecondary;
    private String codiceTributoF24;
    private Integer documentWindowDays;
    private Boolean cedolareSeccaEnabled;

    // Parametri bollo e regime PM
    private BigDecimal bolloImporto;
    private BigDecimal bolloSoglia;
    private Boolean bolloAddebitatoCliente;
    private String regimeFiscalePm;
    private String naturaIvaEsente;

    // Dati anagrafici di nascita PM (per F24)
    private LocalDate dataNascita;
    private String sesso;
    private String comuneNascita;
    private String provinciaNascita;

    // Policy documentali
    private Boolean sdiAutoSend;
    // false = trasmissione SDI disabilitata, sdiAutoSend ignorato (migration 039, default false)
    private Boolean sdiAbilitato;
    private Boolean derogaRicevutaEnabled;
    private Boolean numerazioneAutomatica;

    // Notifiche
    private Boolean alertScadenzeDocumenti;
    private Boolean alertScadenzeF24;
    private Boolean notificheEmail;

    // Import massivo proprietari: canale per le regole commissione_ota (null = nessuno)
    private Integer fkCanaleOtaDefaultId;

    // Codice tributo dei crediti d'imposta da NDC nel modello F24 (migration 027, default 6782)
    private String codiceTributoCreditoImposta;

    // Dimensione pagina delle liste paginate (migration 028, default 50)
    private Integer pageSize;

    // Testo predefinito dell'email di invio documenti (migration 031)
    private String emailTestoPredefinito;

    // Oggetto predefinito dell'email di invio documenti (migration 036); null = default frontend
    private String emailOggettoPredefinito;

    // Verifica automatica delle risposte SDI (migration 046): solo lettura qui, si scrivono
    // con TenantSettingsDAO.updateSdiRisposte (super_admin), mai con l'upsert save()
    private Boolean sdiRisposteAuto;
    private Integer sdiRisposteIntervalloMin;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
