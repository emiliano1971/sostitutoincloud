package it.gavia.sostitutoincloud.util;

import it.gavia.sostitutoincloud.util.DocumentoFiscaleUtils.TestoSdi;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testi conformi al tracciato FatturaPA (DocumentoFiscaleUtils.testoSdi, errore SDI 00200):
 * Latin-1 invariato, traslitterazione degli altri caratteri, "N.D." per gli alfabeti non latini.
 */
class DocumentoFiscaleTestoTest {

    private static TestoSdi t(String v) {
        return DocumentoFiscaleUtils.testoSdi(v, 60);
    }

    /** Ogni carattere nell'insieme ammesso dallo SDI. */
    private static void conforme(String v) {
        assertNull(DocumentoFiscaleUtils.carattereNonAmmessoSdi(v), v);
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "Mihelič, Mihelic",
            "Łukasz, Lukasz",
            "Dvořák, Dvorák",
            "Őri, Ori",
            "Đorđević, Dordevic",
            "Rūta Mačiežienė, Ruta Macieziene",
            "Иван Петров, Ivan Petrov",
            "Γιώργος, Giorgos",
            "Tomáš Gianluca Müller, Tomás Gianluca Müller",
            "Иван Müller, Ivan Müller",
            "Œuvre Ħal, OEuvre Hal",
            "ЖУКОВ Щукин, ZHUKOV Shchukin",
            "Παπαδόπουλος Ευάγγελος, Papadopoulos Evangelos",
    })
    @DisplayName("Traslitterazione: Latin-1 invariato, il resto ridotto")
    void traslitterazione(String ingresso, String atteso) {
        TestoSdi r = t(ingresso);
        assertEquals(atteso, r.testo());
        assertTrue(r.modificato(), "modifica segnalata");
        assertFalse(r.alfabetoNonLatino());
        conforme(r.testo());
    }

    @Test
    @DisplayName("Latin-1 invariato e senza avviso: Müller, ñ, ç, ß, ø, æ, þ")
    void latin1Invariato() {
        for (String v : new String[]{"Müller", "Muñoz Garçon", "Straße Ørsted Æther Þór", "Dvorák"}) {
            TestoSdi r = t(v);
            assertEquals(v, r.testo());
            assertFalse(r.modificato(), v);
        }
    }

    @Test
    @DisplayName("Forma scomposta (e + accento combinante): NFC la ricompone in é, invariata")
    void nfc() {
        TestoSdi r = t("José");
        assertEquals("José", r.testo());
        assertFalse(r.modificato());
    }

    @Test
    @DisplayName("Cinese: caratteri rimossi, 'N.D.' e segnalazione di alfabeto non latino")
    void cinese() {
        TestoSdi r = t("王小明");
        assertEquals("N.D.", r.testo());
        assertTrue(r.modificato());
        assertTrue(r.alfabetoNonLatino());
        TestoSdi misto = t("王 Smith");
        assertEquals("Smith", misto.testo());
        assertTrue(misto.alfabetoNonLatino());
        assertTrue(t("محمد").alfabetoNonLatino());
    }

    @Test
    @DisplayName("Controlli e invisibili eliminati, spazi compressi: senza avviso")
    void controlliESpazi() {
        TestoSdi r = t("  Mario\u0007​   Ros­si\u0085\tBianchi  ");
        assertEquals("Mario Rossi Bianchi", r.testo());
        assertFalse(r.modificato(), "solo spazi e invisibili: nessun avviso");
        conforme(r.testo());
    }

    @Test
    @DisplayName("Vuoto, null o solo spazi/controlli → 'N.D.'")
    void vuoto() {
        assertEquals("N.D.", t(null).testo());
        assertEquals("N.D.", t("").testo());
        assertEquals("N.D.", t("   ").testo());
        assertFalse(t("   ").modificato(), "valore assente: nessun avviso");
        assertEquals("N.D.", t("\u0001​").testo());
    }

    @Test
    @DisplayName("Taglio a 60 contato in caratteri dopo la traslitterazione, senza spezzare caratteri composti")
    void taglio() {
        String lungo = "é".repeat(30) + "č".repeat(40);           // 70 caratteri
        TestoSdi r = t(lungo);
        assertEquals(60, r.testo().length());
        assertEquals("é".repeat(30) + "c".repeat(30), r.testo());
        assertTrue(r.modificato());
        // Scomposto: 70 "e" + accento combinante → 70 "é" (NFC) → 60 caratteri, nessun accento orfano
        TestoSdi scomposto = t("é".repeat(70));
        assertEquals("é".repeat(60), scomposto.testo());
        // Taglio che lascia uno spazio finale: trim
        assertEquals("a".repeat(59), DocumentoFiscaleUtils.testoSdi("a".repeat(59) + " b", 60).testo());
        conforme(r.testo());
    }

    @Test
    @DisplayName("Virgolette e trattini tipografici, puntini, euro")
    void tipografia() {
        TestoSdi r = DocumentoFiscaleUtils.testoSdi("L’albergo “Da Mario” – 50€…", 200);
        assertEquals("L'albergo \"Da Mario\" - 50EUR...", r.testo());
        assertTrue(r.modificato());
        conforme(r.testo());
    }

    @Test
    @DisplayName("carattereNonAmmessoSdi: rifiuta č, i C1 e oltre U+00FF; accetta tab/LF/CR e Latin-1")
    void validazione() {
        assertNull(DocumentoFiscaleUtils.carattereNonAmmessoSdi("<a>Müller\tñ\r\nÿ</a>"));
        String c = DocumentoFiscaleUtils.carattereNonAmmessoSdi("<Cognome>Mihelič</Cognome>");
        assertNotNull(c);
        assertTrue(c.contains("U+010D") && c.contains("posizione 15"), c);
        assertTrue(DocumentoFiscaleUtils.carattereNonAmmessoSdi("a\u0085b").contains("U+0085"));
        assertNotNull(DocumentoFiscaleUtils.carattereNonAmmessoSdi("a\u0007b"));
        assertNotNull(DocumentoFiscaleUtils.carattereNonAmmessoSdi("王"));
        assertNotNull(DocumentoFiscaleUtils.carattereNonAmmessoSdi("😀"));
    }
}
