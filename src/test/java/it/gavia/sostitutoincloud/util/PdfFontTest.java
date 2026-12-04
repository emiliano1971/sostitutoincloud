package it.gavia.sostitutoincloud.util;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PdfFont: font letti dal classpath (come nel WAR del container) e segnaposto □ per i caratteri
 * senza glifo, con log WARN che riporta solo i codici Unicode e il documento.
 */
class PdfFontTest {

    @Test
    @DisplayName("I quattro font e le due licenze si leggono dal classpath (/fonts), non dal file system")
    void fontDalClasspath() throws Exception {
        for (String r : new String[]{"LiberationSans-Regular.ttf", "LiberationSans-Bold.ttf",
                "DejaVuSans.ttf", "DejaVuSans-Bold.ttf",
                "LICENSE-LiberationSans-OFL-1.1.txt", "LICENSE-DejaVuSans-Bitstream-Vera.txt"}) {
            try (InputStream in = PdfFont.class.getResourceAsStream("/fonts/" + r)) {
                assertNotNull(in, r);
                byte[] b = in.readAllBytes();
                assertTrue(b.length > 1000, r);
                if (r.endsWith(".ttf")) {
                    // Intestazione TrueType intatta: il filtering Maven non deve toccare i font
                    assertEquals(0x00010000, ((b[0] & 0xff) << 24) | ((b[1] & 0xff) << 16) | ((b[2] & 0xff) << 8) | (b[3] & 0xff), r);
                }
            }
        }
    }

    @Test
    @DisplayName("Latino esteso, cirillico e greco invariati; cinese, arabo ed ebraico → □")
    void segnaposto() {
        for (String v : new String[]{"Rūta Mačiežienė", "Tomáš Gianluca Müller", "Łukasz", "Őri",
                "Иван Петров", "Γιώργος", "Đorđević € — “x”"}) {
            assertEquals(v, PdfFont.perHtml(v, "test"), v);
            assertEquals(v, PdfFont.perModulo(v, "test"), v);
        }
        assertEquals("□□□ Wang", PdfFont.perHtml("王小明 Wang", "test"));
        assertEquals("□□□□", PdfFont.perHtml("محمد", "test"), "arabo: segnaposto anche se DejaVu ha i glifi");
        assertEquals("□□□", PdfFont.perHtml("דוד", "test"), "ebraico: segnaposto anche se Liberation ha i glifi");
        assertEquals("José", PdfFont.perHtml("José", "test"), "NFC");
        assertEquals("a\n\tb", PdfFont.perHtml("a\n\tb", "test"));
    }

    @Test
    @DisplayName("Log WARN: codici Unicode e documento, mai il testo")
    void logSenzaTesto() {
        List<String> messaggi = new ArrayList<>();
        Logger logger = (Logger) LogManager.getLogger(PdfFont.class);
        AbstractAppender appender = new AbstractAppender("pdf-font-test", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                messaggi.add(event.getLevel() + " " + event.getMessage().getFormattedMessage());
            }
        };
        appender.start();
        logger.addAppender(appender);
        try {
            PdfFont.perHtml("<p>Wang 王小明</p>", "fattura id=42");
            PdfFont.perHtml("<p>Rūta Mačiežienė</p>", "fattura id=43");
        } finally {
            logger.removeAppender(appender);
            appender.stop();
        }
        assertEquals(1, messaggi.size(), messaggi.toString());
        String m = messaggi.get(0);
        assertTrue(m.startsWith("WARN"), m);
        assertTrue(m.contains("fattura id=42"), m);
        assertTrue(m.contains("U+5C0F") && m.contains("U+660E") && m.contains("U+738B"), m);
        assertFalse(m.contains("Wang") || m.contains("王"), "mai il testo del nome: " + m);
    }
}
