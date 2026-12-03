package it.gavia.sostitutoincloud.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * Notifiche SDI di prova (RC, NS, MC, MT) con il prefisso di namespace delle ricevute reali, e
 * cartelle di storage temporanee: i test SDI non toccano mai /opt/sostitutoincloud/storage/sdi.
 */
final class SdiNotificheFixture {

    static final String PIVA = "12345678901";
    private static final String NS =
            "xmlns:ns3=\"http://ivaservizi.agenziaentrate.gov.it/docs/xsd/fatture/v1.0\" versione=\"1.0\"";

    private SdiNotificheFixture() {}

    /** Radice temporanea con incoming/, outgoing/ ed elaborati/. */
    static Path creaStorage(String prefisso) {
        try {
            Path base = Files.createTempDirectory(prefisso);
            Files.createDirectories(base.resolve("incoming"));
            Files.createDirectories(base.resolve("outgoing"));
            Files.createDirectories(base.resolve("elaborati"));
            return base;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Svuota la radice temporanea tra un test e l'altro, lasciando le tre cartelle. */
    static void svuota(Path base) {
        for (String sotto : new String[]{"incoming", "outgoing", "elaborati"}) {
            Path dir = base.resolve(sotto);
            try (Stream<Path> s = Files.walk(dir)) {
                s.sorted(Comparator.reverseOrder()).filter(p -> !p.equals(dir)).forEach(p -> p.toFile().delete());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    static String nomeFattura(String prog) {
        return "IT" + PIVA + "_" + prog + ".xml";
    }

    static String nomeNotifica(String prog, String esito) {
        return "IT" + PIVA + "_" + prog + "_" + esito + "_001.xml";
    }

    static String rc(String prog, String idSdi) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<ns3:RicevutaConsegna " + NS + ">"
                + "<IdentificativoSdI>" + idSdi + "</IdentificativoSdI>"
                + "<NomeFile>" + nomeFattura(prog) + "</NomeFile><Hash>abc</Hash>"
                + "<DataOraRicezione>2026-12-01T10:00:00.000+01:00</DataOraRicezione>"
                + "<DataOraConsegna>2026-12-01T10:05:00.000+01:00</DataOraConsegna>"
                + "<Destinatario><Codice>0000000</Codice><Descrizione>Privato</Descrizione></Destinatario>"
                + "<MessageId>1</MessageId></ns3:RicevutaConsegna>";
    }

    static String ns(String prog, String idSdi) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<ns3:NotificaScarto " + NS + ">"
                + "<IdentificativoSdI>" + idSdi + "</IdentificativoSdI>"
                + "<NomeFile>" + nomeFattura(prog) + "</NomeFile>"
                + "<DataOraRicezione>2026-12-01T11:00:00.000+01:00</DataOraRicezione>"
                + "<ListaErrori>"
                + "<Errore><Codice>00313</Codice><Descrizione>Paese non valido</Descrizione></Errore>"
                + "<Errore><Codice>00417</Codice><Descrizione>Codice fiscale assente</Descrizione></Errore>"
                + "</ListaErrori><MessageId>2</MessageId></ns3:NotificaScarto>";
    }

    static String mc(String prog, String idSdi) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<ns3:NotificaMancataConsegna " + NS + ">"
                + "<IdentificativoSdI>" + idSdi + "</IdentificativoSdI>"
                + "<NomeFile>" + nomeFattura(prog) + "</NomeFile>"
                + "<DataOraRicezione>2026-12-01T12:00:00.000+01:00</DataOraRicezione>"
                + "<Descrizione>Fattura nel cassetto fiscale</Descrizione>"
                + "<MessageId>3</MessageId></ns3:NotificaMancataConsegna>";
    }

    static String mt(String prog, String idSdi) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<ns3:FileMetadati " + NS + ">"
                + "<IdentificativoSdI>" + idSdi + "</IdentificativoSdI>"
                + "<NomeFile>" + nomeFattura(prog) + "</NomeFile>"
                + "<CodiceDestinatario>0000000</CodiceDestinatario><Formato>FPR12</Formato>"
                + "<TentativiInvio>1</TentativiInvio><MessageId>4</MessageId></ns3:FileMetadati>";
    }

    /** XML con DOCTYPE ed entità esterna: va rifiutato dal parser (niente XXE). */
    static String xxe(String prog) {
        return "<?xml version=\"1.0\"?>\n<!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
                + "<RicevutaConsegna><IdentificativoSdI>&x;</IdentificativoSdI>"
                + "<NomeFile>" + nomeFattura(prog) + "</NomeFile></RicevutaConsegna>";
    }

    static Path scrivi(Path dir, String nome, String contenuto) {
        try {
            Files.createDirectories(dir);
            return Files.writeString(dir.resolve(nome), contenuto, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
