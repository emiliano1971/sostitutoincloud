package it.gavia.sostitutoincloud.dto.settings;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TenantSettingsDTO {

    // Dati aziendali tenant
    private String legalName;
    private String displayName;
    private String taxCode;
    private String vatNumber;
    private String administrativeEmail;
    private String pec;
    private String phone;
    private String legalAddress;   // solo via e civico
    private String cap;
    private String comune;
    private String provincia;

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
    private java.time.LocalDate dataNascita;
    private String sesso;
    private String comuneNascita;
    private String provinciaNascita;

    // Policy documentali
    private Boolean sdiAutoSend;
    /** false = invii SDI disabilitati (migration 039); sdiAutoSend viene ignorato. Non blocca la lettura delle risposte. */
    private Boolean sdiAbilitato;
    /** Verifica automatica delle risposte SDI (migration 046): solo lettura, la modifica il super_admin. */
    private Boolean sdiRisposteAuto;
    private Integer sdiRisposteIntervalloMin;
    /** Ultima verifica delle risposte (job o pulsante); assente se mai eseguita. */
    private SdiRisposteEsecuzioneDTO sdiRisposteUltima;
    private Boolean derogaRicevutaEnabled;
    private Boolean numerazioneAutomatica;

    // Notifiche
    private Boolean alertScadenzeDocumenti;
    private Boolean alertScadenzeF24;
    private Boolean notificheEmail;

    // Import massivo proprietari
    private Integer fkCanaleOtaDefaultId;

    // Codice tributo dei crediti d'imposta da NDC nel modello F24 (default 6782)
    private String codiceTributoCreditoImposta;

    // Dimensione pagina delle liste paginate (documenti, ...)
    private Integer pageSize;

    // Testo predefinito dell'email di invio documenti (fattura PM + ricevuta)
    private String emailTestoPredefinito;

    // Oggetto predefinito dell'email di invio documenti; null = "Documenti fiscali soggiorno"
    private String emailOggettoPredefinito;
}
