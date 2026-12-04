package it.gavia.sostitutoincloud.util;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Regole condivise tra XML SDI e PDF dei documenti fiscali: regime forfettario (RF19),
 * codice fiscale fittizio degli stranieri (EST…, CodiceFiscaleService.generaCfEstero) e
 * testi conformi al tracciato FatturaPA (solo Basic Latin e Latin-1 Supplement, errore SDI 00200).
 */
public final class DocumentoFiscaleUtils {

    /** Regime forfettario art. 1, commi 54-89, L. 190/2014. */
    public static final String REGIME_FORFETTARIO = "RF19";

    /** Natura SDI delle operazioni del forfettario: fuori campo IVA "altri casi". */
    public static final String NATURA_FORFETTARIO = "N2.2";

    /** Dicitura obbligatoria del forfettario: Causale e RiferimentoNormativo nell'XML, nota nel PDF. */
    public static final String DICITURA_FORFETTARIO =
            "Operazione senza applicazione dell'IVA ai sensi dell'art. 1, commi 54-89, L. 190/2014";

    /** Valore di un campo di testo dell'XML SDI che resta vuoto (o era vuoto). */
    public static final String TESTO_ASSENTE = "N.D.";

    private static final String PREFISSO_CF_ESTERO = "EST";

    private DocumentoFiscaleUtils() {
    }

    public static boolean isForfettario(String regimeFiscale) {
        return regimeFiscale != null && REGIME_FORFETTARIO.equalsIgnoreCase(regimeFiscale.trim());
    }

    /** CF fittizio interno generato per gli stranieri: non va stampato su nessun documento. */
    public static boolean isCfFittizioEstero(String cf) {
        return cf != null && cf.trim().toUpperCase(Locale.ROOT).startsWith(PREFISSO_CF_ESTERO);
    }

    // ───────────────────────── testi conformi al tracciato SDI ─────────────────────────

    /**
     * Testo di un campo dell'XML SDI.
     *
     * @param testo             valore conforme (solo caratteri ≤ U+00FF, senza controlli, mai vuoto)
     * @param modificato        true se il valore differisce dall'originale per traslitterazione,
     *                          rimozione di caratteri o taglio alla lunghezza massima (non per
     *                          i soli spazi o caratteri invisibili)
     * @param alfabetoNonLatino true se sono state rimosse lettere di un alfabeto non traslitterabile
     *                          (cinese, giapponese, coreano, arabo, ebraico…)
     */
    public record TestoSdi(String testo, boolean modificato, boolean alfabetoNonLatino) {}

    /**
     * Rende un testo conforme al tracciato FatturaPA, che accetta solo Basic Latin e Latin-1
     * Supplement. Usato solo per l'XML: database, PDF ed email restano invariati.
     * <ol>
     *   <li>NFC: un carattere composto resta tale (e se è ≤ U+00FF si conserva);</li>
     *   <li>via i caratteri di controllo e invisibili (C0, C1, zero-width, BOM, U+00AD);</li>
     *   <li>i caratteri ≤ U+00FF restano invariati (é, ö, ü, ñ, ç, ß, ø, æ, þ…);</li>
     *   <li>tabella per ciò che NFD non scompone (ł, đ, ı, œ…) e per la punteggiatura tipografica;</li>
     *   <li>altri caratteri latini: NFD e rimozione dei diacritici (č→c, ő→o…);</li>
     *   <li>cirillico (BGN semplificata) e greco (ELOT 743), solo sulle lettere di quell'alfabeto;</li>
     *   <li>altri alfabeti: caratteri rimossi;</li>
     *   <li>spazi compressi, taglio a {@code max} caratteri, "N.D." se vuoto.</li>
     * </ol>
     *
     * @param max lunghezza massima del campo nel tracciato
     */
    public static TestoSdi testoSdi(String valore, int max) {
        if (valore == null || valore.isBlank()) {
            return new TestoSdi(TESTO_ASSENTE, false, false);
        }
        int[] cp = Normalizer.normalize(valore, Normalizer.Form.NFC).codePoints().toArray();
        StringBuilder out = new StringBuilder(cp.length + 8);
        boolean nonLatino = false;
        for (int i = 0; i < cp.length; i++) {
            int c = cp[i];
            if (isSpazio(c)) {
                out.append(' ');
            } else if (isInvisibile(c)) {
                // eliminato
            } else if (c <= 0xFF) {
                out.append((char) c);
            } else if (TABELLA.containsKey(c)) {
                out.append(TABELLA.get(c));
            } else {
                Character.UnicodeScript script = Character.UnicodeScript.of(c);
                if (script == Character.UnicodeScript.CYRILLIC) {
                    String lat = cirillico(c);
                    if (lat != null) {
                        out.append(conMaiuscole(lat, cp, i, i + 1));
                    } else if (Character.isLetter(c)) {
                        nonLatino = true;
                    }
                } else if (script == Character.UnicodeScript.GREEK) {
                    int consumati = greco(cp, i, out);
                    if (consumati == 0) {
                        nonLatino |= Character.isLetter(c);
                    } else {
                        i += consumati - 1;
                    }
                } else if (script == Character.UnicodeScript.LATIN
                        || script == Character.UnicodeScript.COMMON
                        || script == Character.UnicodeScript.INHERITED) {
                    out.append(senzaDiacritici(c));
                } else if (Character.isLetter(c)) {
                    // Alfabeto non traslitterabile: lettera rimossa
                    nonLatino = true;
                }
            }
        }
        String testo = taglia(comprimiSpazi(out.toString()), max);
        if (testo.isEmpty()) {
            testo = TESTO_ASSENTE;
        }
        boolean modificato = !testo.equals(riferimento(valore));
        return new TestoSdi(testo, modificato, nonLatino);
    }

    /**
     * Primo carattere non ammesso dal tracciato SDI: ammessi tab, LF, CR, U+0020–U+007E e
     * U+00A0–U+00FF (esclusi i C1 e tutto oltre U+00FF).
     *
     * @return descrizione del carattere e della posizione, null se il testo è conforme
     */
    public static String carattereNonAmmessoSdi(String xml) {
        if (xml == null) {
            return null;
        }
        int pos = 0;
        for (int i = 0; i < xml.length(); ) {
            int c = xml.codePointAt(i);
            boolean ammesso = c == '\t' || c == '\n' || c == '\r'
                    || (c >= 0x20 && c <= 0x7E) || (c >= 0xA0 && c <= 0xFF);
            if (!ammesso) {
                String visibile = Character.isISOControl(c) ? "" : "'" + new String(Character.toChars(c)) + "' ";
                return String.format("carattere %s(U+%04X) alla posizione %d", visibile, c, pos);
            }
            i += Character.charCount(c);
            pos++;
        }
        return null;
    }

    // ── supporto ──

    /** Spazi di ogni tipo (anche tab, a capo, spazio non separabile): diventano uno spazio. */
    private static boolean isSpazio(int c) {
        if (c == '\t' || c == '\n' || c == '\r' || c == 0x0B || c == 0x0C) {
            return true;
        }
        int t = Character.getType(c);
        return t == Character.SPACE_SEPARATOR || t == Character.LINE_SEPARATOR
                || t == Character.PARAGRAPH_SEPARATOR;
    }

    /** Controlli (C0, C1, DEL) e formato (zero-width, BOM, trattino morbido U+00AD, marcatori di direzione). */
    private static boolean isInvisibile(int c) {
        int t = Character.getType(c);
        return t == Character.CONTROL || t == Character.FORMAT;
    }

    /** Il valore come apparirebbe senza adattamenti: serve a capire se il testo è cambiato davvero. */
    private static String riferimento(String valore) {
        StringBuilder sb = new StringBuilder(valore.length());
        Normalizer.normalize(valore, Normalizer.Form.NFC).codePoints().forEach(c -> {
            if (isSpazio(c)) sb.append(' ');
            else if (!isInvisibile(c)) sb.appendCodePoint(c);
        });
        return comprimiSpazi(sb.toString());
    }

    private static String comprimiSpazi(String v) {
        return v.replaceAll(" {2,}", " ").trim();
    }

    /** Taglio a max caratteri contati come code point, senza spezzare coppie surrogate. */
    private static String taglia(String v, int max) {
        if (v.codePointCount(0, v.length()) <= max) {
            return v;
        }
        return v.substring(0, v.offsetByCodePoints(0, max)).trim();
    }

    /** Lettera latina (o simbolo) oltre U+00FF: NFD senza segni diacritici; vuoto se non riducibile. */
    private static String senzaDiacritici(int c) {
        String base = Normalizer.normalize(new String(Character.toChars(c)), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        return base.chars().allMatch(ch -> ch <= 0xFF && !isInvisibile(ch)) ? base : "";
    }

    /**
     * Maiuscole della traslitterazione di una lettera (o digramma) in posizione [da, a):
     * minuscola → invariata; maiuscola → iniziale maiuscola ("Zh"), tutta maiuscola se il
     * contesto è maiuscolo ("ZHUKOV").
     */
    private static String conMaiuscole(String lat, int[] cp, int da, int a) {
        if (lat.isEmpty() || !Character.isUpperCase(cp[da])) {
            return lat;
        }
        boolean successivaMaiuscola = a < cp.length && Character.isUpperCase(cp[a]);
        boolean successivaLettera = a < cp.length && Character.isLetter(cp[a]);
        boolean precedenteMaiuscola = da > 0 && Character.isUpperCase(cp[da - 1]);
        if (successivaMaiuscola || (!successivaLettera && precedenteMaiuscola)) {
            return lat.toUpperCase(Locale.ROOT);
        }
        return Character.toUpperCase(lat.charAt(0)) + lat.substring(1);
    }

    /** Cirillico, BGN semplificata (russo, ucraino, bielorusso, serbo, macedone); null se ignota. */
    private static String cirillico(int c) {
        int min = Character.toLowerCase(c);
        String lat = CIRILLICO.get(min);
        if (lat == null) {
            // Lettere con diacritico non in tabella (es. ӣ): base senza segni
            String base = Normalizer.normalize(new String(Character.toChars(min)), Normalizer.Form.NFD)
                    .replaceAll("\\p{M}", "");
            if (base.codePointCount(0, base.length()) == 1) {
                lat = CIRILLICO.get(base.codePointAt(0));
            }
        }
        return lat;
    }

    /**
     * Greco, ELOT 743 (digrammi ου, αυ, ευ, ηυ, γγ, γκ, γξ, γχ, μπ, ντ). Accenti rimossi;
     * la dieresi sulla seconda vocale annulla il digramma (αϋ → ai).
     *
     * @return code point consumati (0 = lettera non traslitterabile)
     */
    private static int greco(int[] cp, int i, StringBuilder out) {
        int base = baseGreca(cp[i]);
        if (i + 1 < cp.length && Character.UnicodeScript.of(cp[i + 1]) == Character.UnicodeScript.GREEK
                && !conDieresi(cp[i + 1])) {
            String digramma = DIGRAMMI_GRECI.get(new String(Character.toChars(base))
                    + new String(Character.toChars(baseGreca(cp[i + 1]))));
            if (digramma != null) {
                out.append(conMaiuscole(digramma, cp, i, i + 2));
                return 2;
            }
        }
        String lat = GRECO.get(base);
        if (lat == null) {
            return 0;
        }
        out.append(conMaiuscole(lat, cp, i, i + 1));
        return 1;
    }

    /** Lettera greca minuscola senza accenti né dieresi. */
    private static int baseGreca(int c) {
        String s = Normalizer.normalize(new String(Character.toChars(Character.toLowerCase(c))), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        return s.isEmpty() ? c : s.codePointAt(0);
    }

    private static boolean conDieresi(int c) {
        return Normalizer.normalize(new String(Character.toChars(c)), Normalizer.Form.NFD).indexOf('̈') >= 0;
    }

    /** Caratteri che NFD non scompone e punteggiatura tipografica. */
    private static final Map<Integer, String> TABELLA = new HashMap<>();
    static {
        String[][] t = {
                {"ł", "l"}, {"Ł", "L"}, {"đ", "d"}, {"Đ", "D"}, {"ı", "i"},
                {"œ", "oe"}, {"Œ", "OE"}, {"ħ", "h"}, {"Ħ", "H"}, {"ŧ", "t"}, {"Ŧ", "T"},
                {"ŋ", "n"}, {"Ŋ", "N"}, {"ŀ", "l"}, {"Ŀ", "L"}, {"ſ", "s"}, {"ƒ", "f"},
                {"ĳ", "ij"}, {"Ĳ", "IJ"}, {"ẞ", "SS"},
                {"‘", "'"}, {"’", "'"}, {"‚", "'"}, {"‛", "'"}, {"′", "'"},
                {"“", "\""}, {"”", "\""}, {"„", "\""}, {"‟", "\""}, {"″", "\""},
                {"‐", "-"}, {"‑", "-"}, {"‒", "-"}, {"–", "-"}, {"—", "-"},
                {"―", "-"}, {"−", "-"},
                {"…", "..."}, {"€", "EUR"},
        };
        for (String[] r : t) {
            TABELLA.put(r[0].codePointAt(0), r[1]);
        }
    }

    /** Cirillico minuscolo → latino (BGN semplificata; ъ e ь senza resa). */
    private static final Map<Integer, String> CIRILLICO = new HashMap<>();
    static {
        String[][] t = {
                {"а", "a"}, {"б", "b"}, {"в", "v"}, {"г", "g"}, {"д", "d"}, {"е", "e"}, {"ё", "e"},
                {"ж", "zh"}, {"з", "z"}, {"и", "i"}, {"й", "y"}, {"к", "k"}, {"л", "l"}, {"м", "m"},
                {"н", "n"}, {"о", "o"}, {"п", "p"}, {"р", "r"}, {"с", "s"}, {"т", "t"}, {"у", "u"},
                {"ф", "f"}, {"х", "kh"}, {"ц", "ts"}, {"ч", "ch"}, {"ш", "sh"}, {"щ", "shch"},
                {"ъ", ""}, {"ы", "y"}, {"ь", ""}, {"э", "e"}, {"ю", "yu"}, {"я", "ya"},
                // ucraino e bielorusso
                {"є", "ye"}, {"і", "i"}, {"ї", "yi"}, {"ґ", "g"}, {"ў", "u"},
                // serbo e macedone
                {"ђ", "dj"}, {"ј", "j"}, {"љ", "lj"}, {"њ", "nj"}, {"ћ", "c"}, {"џ", "dz"},
                {"ѓ", "gj"}, {"ќ", "kj"}, {"ѕ", "dz"},
        };
        for (String[] r : t) {
            CIRILLICO.put(r[0].codePointAt(0), r[1]);
        }
    }

    /** Greco minuscolo senza accenti → latino (ELOT 743). */
    private static final Map<Integer, String> GRECO = new HashMap<>();
    private static final Map<String, String> DIGRAMMI_GRECI = new HashMap<>();
    static {
        String[][] t = {
                {"α", "a"}, {"β", "v"}, {"γ", "g"}, {"δ", "d"}, {"ε", "e"}, {"ζ", "z"}, {"η", "i"},
                {"θ", "th"}, {"ι", "i"}, {"κ", "k"}, {"λ", "l"}, {"μ", "m"}, {"ν", "n"}, {"ξ", "x"},
                {"ο", "o"}, {"π", "p"}, {"ρ", "r"}, {"σ", "s"}, {"ς", "s"}, {"τ", "t"}, {"υ", "y"},
                {"φ", "f"}, {"χ", "ch"}, {"ψ", "ps"}, {"ω", "o"},
        };
        for (String[] r : t) {
            GRECO.put(r[0].codePointAt(0), r[1]);
        }
        String[][] d = {
                {"ου", "ou"}, {"αυ", "av"}, {"ευ", "ev"}, {"ηυ", "iv"},
                {"γγ", "ng"}, {"γκ", "gk"}, {"γξ", "nx"}, {"γχ", "nch"}, {"μπ", "mp"}, {"ντ", "nt"},
        };
        for (String[] r : d) {
            DIGRAMMI_GRECI.put(r[0], r[1]);
        }
    }
}
