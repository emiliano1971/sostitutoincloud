package it.gavia.sostitutoincloud.service;

import it.gavia.sostitutoincloud.config.ImportSessionCache;
import it.gavia.sostitutoincloud.dao.ImportFileDAO;
import it.gavia.sostitutoincloud.dao.TenantDAO;
import it.gavia.sostitutoincloud.model.ImportFile;
import it.gavia.sostitutoincloud.util.SecurityUtils;
import lombok.extern.log4j.Log4j2;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Archivio dei file originali dell'import prenotazioni/ospiti (migration 043), per ricostruire
 * in seguito paese/cittadinanza e verificare i dati. Attivo solo per i tenant con
 * tenant.import_archivio_abilitato, letto dal DB a ogni conferma.
 *
 * <p>Ciclo alla conferma ({@link BookingImportService#confirm}):
 * <ol>
 *   <li>{@link #prepara} PRIMA di qualunque insert: scrive i file come .part in
 *       {import-path}/{tenantId}/{anno}/. Se la scrittura fallisce lancia IllegalStateException e
 *       l'import si blocca senza aver scritto nulla (l'originale è lo scopo dell'archivio);</li>
 *   <li>{@link #finalizza} dopo il ciclo: con almeno una prenotazione importata rinomina i .part,
 *       inserisce le righe import_file e scrive l'audit; con zero importate li cancella;</li>
 *   <li>{@link #annulla} se la conferma termina con un'eccezione: cancella i .part.</li>
 * </ol>
 * Con il flag spento nulla di tutto questo: nessun file, nessuna riga, nessun controllo del disco.
 *
 * <p>Retention: {@link #eliminaScaduti} (job giornaliero) cancella file e riga dopo
 * delete_after, per tutti i tenant anche con il flag spento, e scrive l'audit. Nessun endpoint
 * espone path o contenuto dei file.
 */
@Service
@Log4j2
public class ImportFileService {

    static final String TIPO_PRENOTAZIONI = "prenotazioni";
    static final String TIPO_OSPITI = "ospiti";
    static final String SUFFISSO_PARZIALE = ".part";
    private static final ZoneId ZONA = ZoneId.of("Europe/Rome");
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");
    private static final int MAX_NOME_ORIGINALE = 255;
    /** Righe scadute elaborate per giro del job. */
    private static final int LOTTO_RETENTION = 500;
    /** Un .part più vecchio di così è il resto di una conferma interrotta (crash): si cancella. */
    private static final long ORE_PARZIALE_ORFANO = 24;
    private static final Set<PosixFilePermission> PERMESSI_DIR = PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> PERMESSI_FILE = PosixFilePermissions.fromString("rw-------");

    /** File scritto come .part in attesa dell'esito della conferma. */
    record FileInPreparazione(String tipo, String nomeOriginale, Path parziale, Path finale,
                              String pathRelativo, long dimensione, String sha256) {}

    /** File preparati per una conferma; null = archiviazione non attiva per questa conferma. */
    public record Preparazione(UUID importId, Integer tenantId, Integer utenteId, LocalDateTime creatoIl,
                               List<FileInPreparazione> file) {}

    /** Esito di un giro di retention. */
    public record EsitoRetention(int eliminati, int mancanti, int errori, int parzialiRimossi) {}

    @Value("${app.storage.import-path}")
    private String importPath;

    @Value("${app.storage.min-free-mb:1024}")
    private long minFreeMb;

    @Value("${app.import-file.retention-mesi:12}")
    private int retentionMesi;

    private final TenantDAO tenantDAO;
    private final ImportFileDAO importFileDAO;
    private final ImportSessionCache importSessionCache;
    private final AuditService auditService;

    public ImportFileService(TenantDAO tenantDAO, ImportFileDAO importFileDAO,
                             ImportSessionCache importSessionCache, AuditService auditService) {
        this.tenantDAO = tenantDAO;
        this.importFileDAO = importFileDAO;
        this.importSessionCache = importSessionCache;
        this.auditService = auditService;
    }

    // ────────────────────────────── conferma ──────────────────────────────

    /**
     * Prima del ciclo di insert: scrive i file originali dell'anteprima come .part.
     *
     * @return null se il tenant non ha l'archivio attivo o l'anteprima non ha file raw (import v1)
     * @throws IllegalStateException salvataggio non riuscito: l'import va bloccato
     */
    public Preparazione prepara(Integer tenantId, String importSessionId) {
        if (!tenantDAO.isImportArchivioAbilitato(tenantId)) {
            log.debug("ImportFileService.prepara() - tenantId={} archivio import non attivo", tenantId);
            return null;
        }
        ImportSessionCache.Origine origine = importSessionCache.getOrigine(importSessionId);
        byte[] prenotazioni = origine != null ? importSessionCache.getRawFile(origine.bookingSessionId()) : null;
        if (prenotazioni == null) {
            log.warn("ImportFileService.prepara() - tenantId={} sessione {}: nessun file raw dell'anteprima "
                    + "(import a file singolo o sessione scaduta), nessun file archiviato", tenantId, importSessionId);
            return null;
        }

        UUID importId;
        try {
            importId = UUID.fromString(importSessionId);
        } catch (IllegalArgumentException e) {
            importId = UUID.randomUUID();
        }
        LocalDateTime adesso = LocalDateTime.now(ZONA).truncatedTo(ChronoUnit.SECONDS);
        String anno = String.valueOf(adesso.getYear());
        Path base = Path.of(importPath);
        Path dir = base.resolve(String.valueOf(tenantId)).resolve(anno);
        List<FileInPreparazione> scritti = new ArrayList<>();
        try {
            creaCartella(base);
            creaCartella(base.resolve(String.valueOf(tenantId)));
            creaCartella(dir);
            avvisoSpazio(dir);
            String prefisso = TIMESTAMP.format(adesso) + "_" + importId + "_";
            scritti.add(scrivi(dir, prefisso, TIPO_PRENOTAZIONI, prenotazioni,
                    importSessionCache.getFileName(origine.bookingSessionId()), tenantId, anno));
            String guest = origine.guestSessionId();
            byte[] ospiti = guest != null ? importSessionCache.getRawFile(guest) : null;
            if (ospiti != null) {
                scritti.add(scrivi(dir, prefisso, TIPO_OSPITI, ospiti, importSessionCache.getFileName(guest), tenantId, anno));
            }
        } catch (IOException | RuntimeException e) {
            scritti.forEach(f -> eliminaSilenzioso(f.parziale()));
            log.error("ImportFileService.prepara() - tenantId={} salvataggio dei file originali non riuscito: {}",
                    tenantId, e.getMessage(), e);
            throw new IllegalStateException("Archiviazione dei file originali non riuscita: import bloccato, "
                    + "nessuna prenotazione importata. Verificare lo spazio e i permessi dell'archivio import.", e);
        }
        Integer utenteId = null;
        try {
            utenteId = SecurityUtils.getCurrentUtenteId();
        } catch (RuntimeException e) {
            // conferma fuori da un contesto autenticato: utente non registrato
        }
        log.info("ImportFileService.prepara() - tenantId={} importId={} file preparati={}", tenantId, importId, scritti.size());
        return new Preparazione(importId, tenantId, utenteId, adesso, List.copyOf(scritti));
    }

    /**
     * Dopo il ciclo di insert. Con almeno una prenotazione importata i file diventano definitivi
     * (rename atomico, riga import_file, audit); con zero importate si cancellano. Un errore qui
     * non annulla l'import (le prenotazioni sono già salvate): log ERROR e audit import.file.errore.
     */
    public void finalizza(Preparazione p, int importate) {
        if (p == null) return;
        if (importate <= 0) {
            log.info("ImportFileService.finalizza() - importId={} nessuna prenotazione importata: file non archiviati",
                    p.importId());
            annulla(p);
            return;
        }
        LocalDateTime deleteAfter = p.creatoIl().plusMonths(retentionMesi);
        for (FileInPreparazione f : p.file()) {
            try {
                Files.move(f.parziale(), f.finale(), StandardCopyOption.ATOMIC_MOVE);
                Integer id = importFileDAO.insert(ImportFile.builder()
                        .fkTenantId(p.tenantId())
                        .fkUtenteId(p.utenteId())
                        .importId(p.importId())
                        .tipo(f.tipo())
                        .nomeOriginale(f.nomeOriginale())
                        .pathRelativo(f.pathRelativo())
                        .dimensioneBytes(f.dimensione())
                        .sha256(f.sha256())
                        .createdAt(p.creatoIl())
                        .deleteAfter(deleteAfter)
                        .build());
                auditService.log("import.file.archiviato", "ImportFile", id,
                        "File " + f.tipo() + " dell'import " + p.importId() + ": nome originale '" + f.nomeOriginale()
                                + "', " + f.dimensione() + " byte, SHA-256 " + f.sha256()
                                + ", da cancellare dopo il " + deleteAfter.toLocalDate());
                log.info("ImportFileService.finalizza() - importId={} tipo={} id={} byte={}",
                        p.importId(), f.tipo(), id, f.dimensione());
            } catch (Exception e) {
                eliminaSilenzioso(f.parziale());
                eliminaSilenzioso(f.finale());
                log.error("ImportFileService.finalizza() - importId={} tipo={} archiviazione non riuscita dopo l'import: {}",
                        p.importId(), f.tipo(), e.getMessage(), e);
                auditService.log("import.file.errore", "ImportFile", null,
                        "File " + f.tipo() + " dell'import " + p.importId() + " non archiviato (import riuscito): "
                                + e.getMessage());
            }
        }
    }

    /** Conferma interrotta o senza prenotazioni importate: i .part non restano. */
    public void annulla(Preparazione p) {
        if (p == null) return;
        p.file().forEach(f -> eliminaSilenzioso(f.parziale()));
    }

    private FileInPreparazione scrivi(Path dir, String prefisso, String tipo, byte[] contenuto, String nomeOriginale,
                                      Integer tenantId, String anno) throws IOException {
        String nome = prefisso + tipo + "." + estensione(nomeOriginale);
        Path finale = dir.resolve(nome);
        Path parziale = dir.resolve(nome + SUFFISSO_PARZIALE);
        Files.write(parziale, contenuto, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        permessi(parziale, PERMESSI_FILE);
        return new FileInPreparazione(tipo, nomeOriginaleSicuro(nomeOriginale), parziale, finale,
                tenantId + "/" + anno + "/" + nome, contenuto.length, sha256(contenuto));
    }

    // ────────────────────────────── retention ──────────────────────────────

    /**
     * Cancella file e riga degli import scaduti (delete_after passato), per tutti i tenant anche
     * con l'archivio spento, e i .part orfani più vecchi di 24 ore. Un errore su una riga non
     * ferma le altre. Audit con utente "system" e tenant della riga.
     */
    public EsitoRetention eliminaScaduti() {
        Path base = Path.of(importPath).toAbsolutePath().normalize();
        int eliminati = 0, mancanti = 0, errori = 0;
        for (ImportFile f : importFileDAO.findScaduti(LOTTO_RETENTION)) {
            try {
                Path file = base.resolve(f.getPathRelativo()).normalize();
                if (!file.startsWith(base)) {
                    throw new IllegalStateException("percorso fuori dall'archivio import: " + f.getPathRelativo());
                }
                boolean presente = Files.deleteIfExists(file);
                importFileDAO.delete(f.getId());
                String dettaglio = "File " + f.getTipo() + " dell'import " + f.getImportId() + " (nome originale '"
                        + f.getNomeOriginale() + "', SHA-256 " + f.getSha256() + ", archiviato il "
                        + f.getCreatedAt().toLocalDate() + ")";
                if (presente) {
                    eliminati++;
                    auditService.log("import.file.eliminato", "ImportFile", f.getId(),
                            dettaglio + " cancellato per retention", f.getFkTenantId(), null, null, "system");
                } else {
                    mancanti++;
                    log.warn("ImportFileService.eliminaScaduti() - file mancante su disco: id={} tenantId={}",
                            f.getId(), f.getFkTenantId());
                    auditService.log("import.file.mancante", "ImportFile", f.getId(),
                            dettaglio + " già assente su disco: riga cancellata per retention",
                            f.getFkTenantId(), null, null, "system");
                }
            } catch (Exception e) {
                errori++;
                log.error("ImportFileService.eliminaScaduti() - id={} non cancellato: {}", f.getId(), e.getMessage(), e);
            }
        }
        int parziali = eliminaParzialiOrfani(base);
        if (Files.isDirectory(base)) avvisoSpazio(base);
        log.info("ImportFileService.eliminaScaduti() - eliminati={} mancanti={} errori={} parzialiRimossi={}",
                eliminati, mancanti, errori, parziali);
        return new EsitoRetention(eliminati, mancanti, errori, parziali);
    }

    private int eliminaParzialiOrfani(Path base) {
        if (!Files.isDirectory(base)) return 0;
        Instant soglia = Instant.now().minus(ORE_PARZIALE_ORFANO, ChronoUnit.HOURS);
        int[] rimossi = {0};
        try {
            Files.walkFileTree(base, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (file.getFileName().toString().endsWith(SUFFISSO_PARZIALE)
                            && attrs.lastModifiedTime().toInstant().isBefore(soglia)) {
                        eliminaSilenzioso(file);
                        rimossi[0]++;
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            log.warn("ImportFileService - pulizia dei .part non riuscita: {}", e.getMessage());
        }
        return rimossi[0];
    }

    // ────────────────────────────── utilità ──────────────────────────────

    /** Warning nel log se lo spazio libero del volume scende sotto app.storage.min-free-mb. */
    private void avvisoSpazio(Path dir) {
        try {
            long liberiMb = Files.getFileStore(dir).getUsableSpace() / (1024 * 1024);
            if (liberiMb < minFreeMb) {
                log.warn("ImportFileService - spazio libero basso sul volume dell'archivio import: {} MB (soglia {} MB)",
                        liberiMb, minFreeMb);
            }
        } catch (IOException e) {
            log.warn("ImportFileService - spazio libero non leggibile per {}: {}", dir, e.getMessage());
        }
    }

    private void creaCartella(Path dir) throws IOException {
        if (Files.isDirectory(dir)) return;
        Files.createDirectories(dir);
        permessi(dir, PERMESSI_DIR);
    }

    /** Permessi solo per il proprietario, dove il filesystem è POSIX. */
    private static void permessi(Path p, Set<PosixFilePermission> permessi) {
        try {
            Files.setPosixFilePermissions(p, permessi);
        } catch (UnsupportedOperationException | IOException e) {
            // filesystem non POSIX: restano i permessi di default
        }
    }

    /** Stessa regola di readTable: Excel se .xlsx/.xls, altrimenti CSV. */
    static String estensione(String nomeOriginale) {
        String n = nomeOriginale != null ? nomeOriginale.toLowerCase(Locale.ROOT) : "";
        if (n.endsWith(".xlsx")) return "xlsx";
        if (n.endsWith(".xls")) return "xls";
        return "csv";
    }

    /** Solo per i metadati: senza percorso, caratteri di controllo e oltre 255 caratteri. */
    static String nomeOriginaleSicuro(String nome) {
        if (nome == null) return null;
        String s = nome.replace('\\', '/');
        s = s.substring(s.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "").trim();
        return s.length() > MAX_NOME_ORIGINALE ? s.substring(0, MAX_NOME_ORIGINALE) : s;
    }

    static String sha256(byte[] contenuto) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contenuto));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 non disponibile", e);
        }
    }

    private static void eliminaSilenzioso(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (IOException e) {
            log.warn("ImportFileService - impossibile cancellare {}: {}", p, e.getMessage());
        }
    }
}
