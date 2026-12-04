package it.gavia.sostitutoincloud.dto.document;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/** Filtri e ordinamento della lista documenti fiscali (GET /api/documents). Campi null = nessun filtro. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocumentFilterDTO {

    private String stato;           // codice stato_documento; più codici separati da virgola (es. rejected,error)
    private String tipo;            // codice tipo_documento: fattura | ricevuta | nota_credito; più codici separati da virgola
    private String search;          // numero, destinatario, proprietario, prenotazione, NDC/fattura collegata
    private String filtroFiscale;   // da_liquidare | f24_non_pagato | senza_cu (solo ricevute attive)
    private LocalDate dataFrom;     // data emissione, estremi inclusi
    private LocalDate dataTo;
    private Integer mese;           // mese di emissione 1..12
    private Integer anno;           // anno di emissione
    private Integer ownerId;
    private String liquidazione;    // stato settlement (pending/calculated/approved/paid) | none = non liquidato
    private String sort;            // campo di DocumentListDTO; default issueDate
    private String dir;             // asc | desc (default desc)
}
