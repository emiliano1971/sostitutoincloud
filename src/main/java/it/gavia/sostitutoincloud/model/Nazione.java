package it.gavia.sostitutoincloud.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Paese ISTAT (tabella nazione, migration 040). iso2 può mancare (Kosovo, Sark, storici). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Nazione {
    private Integer id;
    private String codiceIstat;
    private String codice9;
    private String iso2;
    private String nomeIt;
    private String nomeEn;
    private String belfiore;
    private String tipo;
    private Boolean attivo;
    private List<String> alias;
}
