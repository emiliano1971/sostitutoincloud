package it.gavia.sostitutoincloud.util;

import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import lombok.extern.log4j.Log4j2;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TTFSubsetter;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.fontbox.ttf.CmapLookup;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDVariableText;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Font Unicode dei PDF, incorporati in sottoinsieme e caricati dal classpath (/fonts, anche nel WAR
 * del container): Liberation Sans (SIL OFL 1.1), metricamente compatibile con Arial, come font
 * principale; DejaVu Sans (licenza Bitstream Vera) come riserva per i caratteri che Liberation non ha.
 *
 * <ul>
 *   <li>PDF da HTML (fattura, nota di credito, ricevuta, liquidazione): {@link #registra} associa
 *       Liberation alla famiglia "Arial" e DejaVu a "FallbackSans", entrambe nel font-family dei template;</li>
 *   <li>moduli AcroForm (F24, CU): {@link #applicaAModulo} passa a un sottoinsieme di Liberation solo i campi\n *       con caratteri che il font del modello non ha.</li>
 * </ul>
 * I caratteri senza glifo (es. cinese) e le scritture da destra a sinistra (arabo, ebraico), che il
 * renderer stamperebbe invertite, diventano □ (U+25A1) con un log WARN che riporta solo i codici
 * Unicode e il documento, mai il testo. Il vincolo dei caratteri dell'XML SDI non vale qui.
 */
@Log4j2
public final class PdfFont {

    /** Famiglia del font principale nei template (font-family: Arial, FallbackSans, sans-serif). */
    public static final String FAMIGLIA = "Arial";
    /** Famiglia del font di riserva nei template. */
    public static final String FAMIGLIA_RISERVA = "FallbackSans";
    /** Segnaposto dei caratteri non stampabili. */
    public static final String SEGNAPOSTO = "□";

    private static final String LIBERATION_REGULAR = "/fonts/LiberationSans-Regular.ttf";
    private static final String LIBERATION_BOLD = "/fonts/LiberationSans-Bold.ttf";
    private static final String DEJAVU_REGULAR = "/fonts/DejaVuSans.ttf";
    private static final String DEJAVU_BOLD = "/fonts/DejaVuSans-Bold.ttf";

    /**
     * Tabelle del sottoinsieme per i moduli: quelle che PDFBox incorpora per i propri sottoinsiemi,
     * più cmap/name/post/OS/2 richieste per caricarlo. Senza elenco TTFSubsetter copierebbe intere
     * GPOS, GSUB e kern (circa 85 KB in più per PDF), inutili per il testo dei campi.
     */
    private static final List<String> TABELLE_SOTTOINSIEME = List.of("head", "hhea", "loca", "maxp", "cvt ",
            "prep", "glyf", "hmtx", "fpgm", "gasp", "cmap", "name", "post", "OS/2");

    private static final Pattern FONT_DA = Pattern.compile("/\\S+\\s+([\\d.]+\\s+Tf)");
    private static final Pattern NOME_FONT_DA = Pattern.compile("/(\\S+)\\s+[\\d.]+\\s+Tf");

    private PdfFont() {
    }

    // ── PDF da HTML (OpenHTMLToPDF) ──

    /** Registra i font sul builder: Liberation Sans come "Arial", DejaVu Sans come "FallbackSans". */
    public static void registra(PdfRendererBuilder builder) {
        builder.useFont(() -> apri(LIBERATION_REGULAR), FAMIGLIA, 400, FontStyle.NORMAL, true);
        builder.useFont(() -> apri(LIBERATION_BOLD), FAMIGLIA, 700, FontStyle.NORMAL, true);
        builder.useFont(() -> apri(DEJAVU_REGULAR), FAMIGLIA_RISERVA, 400, FontStyle.NORMAL, true);
        builder.useFont(() -> apri(DEJAVU_BOLD), FAMIGLIA_RISERVA, 700, FontStyle.NORMAL, true);
    }

    /**
     * HTML pronto per il renderer: caratteri senza glifo in Liberation e DejaVu, e scritture da
     * destra a sinistra, sostituiti da □ (vedi {@link #filtra}).
     *
     * @param documento riferimento per il log (es. "fattura FT-2026-0008"), mai dati personali
     */
    public static String perHtml(String html, String documento) {
        return filtra(html, documento, true);
    }

    // ── moduli AcroForm (PDFBox) ──

    /**
     * Valori pronti per setValue() e font Unicode per i campi che ne hanno bisogno.
     *
     * <p>I valori sono filtrati come {@link #perModulo}. Un campo resta con il font del modello
     * (Helvetica, Courier…) se il suo valore vi è codificabile, e quindi il PDF resta com'era; solo i
     * campi con caratteri fuori da quel font (č, ū, cirillico…, che farebbero fallire setValue)
     * passano a Liberation Sans, con dimensione e colore del /DA invariati.
     *
     * <p>Il font è un sottoinsieme TTF costruito qui (TTFSubsetter) e incorporato per intero: il
     * sottoinsieme automatico di PDFBox non funziona sui campi, perché l'aspetto viene generato con
     * un'altra istanza del font letta dalle risorse del modulo e al save() il font resterebbe senza
     * file incorporato. CapHeight e XHeight vengono dal font originale (il sottoinsieme non li
     * conserva): servono a PDFBox per la dimensione automatica dei campi ("0 Tf").
     *
     * @param campi     nome campo → valore (null ammesso)
     * @param documento riferimento per il log (es. "F24 id=35"), mai dati personali
     * @return stessi campi, nello stesso ordine, con i valori filtrati
     */
    public static Map<String, String> applicaAModulo(PDDocument doc, PDAcroForm acroForm,
                                                     Map<String, String> campi, String documento) throws IOException {
        PDResources dr = acroForm.getDefaultResources();
        Map<String, String> valori = new LinkedHashMap<>();
        List<PDVariableText> daConvertire = new ArrayList<>();
        Set<Integer> caratteri = new TreeSet<>();
        caratteri.add((int) ' ');
        for (Map.Entry<String, String> e : campi.entrySet()) {
            String v = perModulo(e.getValue(), documento);
            valori.put(e.getKey(), v);
            if (v != null && !v.isEmpty()
                    && acroForm.getField(e.getKey()) instanceof PDVariableText campo
                    && !codificabile(dr, campo.getDefaultAppearance(), v)) {
                daConvertire.add(campo);
                v.codePoints().forEach(caratteri::add);
            }
        }
        if (daConvertire.isEmpty()) {
            return valori;
        }

        if (dr == null) {
            dr = new PDResources();
            acroForm.setDefaultResources(dr);
        }
        COSName nome = dr.add(caricaSottoinsieme(doc, caratteri));
        String sostituto = "/" + nome.getName() + " $1";
        for (PDVariableText campo : daConvertire) {
            String da = campo.getDefaultAppearance() != null ? campo.getDefaultAppearance() : "/Helv 0 Tf 0 g";
            campo.setDefaultAppearance(FONT_DA.matcher(da).replaceFirst(sostituto));
        }
        log.debug("PdfFont - {}: {} campi con font Unicode", documento, daConvertire.size());
        return valori;
    }

    /**
     * Valore di un campo del modulo: caratteri senza glifo in Liberation (il modulo non ha font di
     * riserva) e scritture da destra a sinistra sostituiti da □. Senza questo filtro PDFBox va in errore.
     */
    public static String perModulo(String valore, String documento) {
        return filtra(valore, documento, false);
    }

    /** Il valore è scrivibile con il font del /DA del campo (es. Helvetica WinAnsi)? */
    private static boolean codificabile(PDResources dr, String da, String valore) {
        if (dr == null || da == null) {
            return false;
        }
        Matcher m = NOME_FONT_DA.matcher(da);
        if (!m.find()) {
            return false;
        }
        try {
            PDFont font = dr.getFont(COSName.getPDFName(m.group(1)));
            if (font == null) {
                return false;
            }
            font.encode(valore);
            return true;
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
    }

    /** Liberation Sans Regular ridotto ai caratteri indicati, incorporato per intero nel documento. */
    private static PDType0Font caricaSottoinsieme(PDDocument doc, Set<Integer> caratteri) throws IOException {
        try (InputStream in = apri(LIBERATION_REGULAR)) {
            TrueTypeFont ttf = new TTFParser().parse(new RandomAccessReadBuffer(in));
            try {
                TTFSubsetter subsetter = new TTFSubsetter(ttf, TABELLE_SOTTOINSIEME);
                caratteri.forEach(subsetter::add);
                subsetter.setPrefix(prefisso(caratteri));
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                subsetter.writeToStream(out);
                PDType0Font font = PDType0Font.load(doc, new ByteArrayInputStream(out.toByteArray()), false);
                float scala = 1000f / ttf.getUnitsPerEm();
                font.getFontDescriptor().setCapHeight(ttf.getOS2Windows().getCapHeight() * scala);
                font.getFontDescriptor().setXHeight(ttf.getOS2Windows().getHeight() * scala);
                return font;
            } finally {
                ttf.close();
            }
        }
    }

    /** Sei lettere maiuscole ricavate dai caratteri (convenzione PDF "ABCDEF+NomeFont"). */
    private static String prefisso(Set<Integer> caratteri) {
        int h = caratteri.hashCode();
        StringBuilder sb = new StringBuilder(7);
        for (int i = 0; i < 6; i++) {
            sb.append((char) ('A' + Math.floorMod(h, 26)));
            h /= 26;
        }
        return sb.append('+').toString();
    }

    // ── supporto ──

    /**
     * NFC, poi ogni carattere stampabile resta e gli altri diventano □; log WARN con i soli codici.
     *
     * @param conRiserva true se il carattere può venire anche da DejaVu (PDF da HTML)
     */
    static String filtra(String testo, String documento, boolean conRiserva) {
        if (testo == null || testo.isEmpty()) {
            return testo;
        }
        String nfc = Normalizer.normalize(testo, Normalizer.Form.NFC);
        StringBuilder out = null;
        Set<String> mancanti = null;
        for (int i = 0; i < nfc.length(); ) {
            int c = nfc.codePointAt(i);
            int n = Character.charCount(c);
            if (!stampabile(c, conRiserva)) {
                if (out == null) {
                    out = new StringBuilder(nfc.length());
                    out.append(nfc, 0, i);
                    mancanti = new TreeSet<>();
                }
                out.append(SEGNAPOSTO);
                mancanti.add(String.format("U+%04X", c));
            } else if (out != null) {
                out.appendCodePoint(c);
            }
            i += n;
        }
        if (out == null) {
            return nfc;
        }
        log.warn("PdfFont - {}: caratteri senza glifo stampati come □: {}", documento, String.join(", ", mancanti));
        return out.toString();
    }

    private static boolean stampabile(int c, boolean conRiserva) {
        if (c < 0x20 || Character.isWhitespace(c)) {
            return true;    // a capo, tab, spazi: gestiti dal renderer o dal modulo
        }
        if (isDaDestraASinistra(c)) {
            return false;
        }
        return Cmap.LIBERATION.getGlyphId(c) > 0 || (conRiserva && Cmap.DEJAVU.getGlyphId(c) > 0);
    }

    /** Arabo, ebraico e altre scritture da destra a sinistra: il renderer le stamperebbe invertite. */
    private static boolean isDaDestraASinistra(int c) {
        byte d = Character.getDirectionality(c);
        return d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
                || d == Character.DIRECTIONALITY_ARABIC_NUMBER;
    }

    private static InputStream apri(String risorsa) {
        InputStream in = PdfFont.class.getResourceAsStream(risorsa);
        if (in == null) {
            throw new IllegalStateException("Font non trovato nel classpath: " + risorsa);
        }
        return in;
    }

    /** Tabelle dei caratteri dei due font regular, lette una volta dal classpath. */
    private static final class Cmap {
        static final CmapLookup LIBERATION = carica(LIBERATION_REGULAR);
        static final CmapLookup DEJAVU = carica(DEJAVU_REGULAR);

        private static CmapLookup carica(String risorsa) {
            try (InputStream in = apri(risorsa)) {
                TrueTypeFont ttf = new TTFParser().parse(new RandomAccessReadBuffer(in));
                return ttf.getUnicodeCmapLookup();
            } catch (IOException e) {
                throw new UncheckedIOException("Lettura font " + risorsa + " non riuscita", e);
            }
        }
    }
}
