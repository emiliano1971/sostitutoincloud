package it.gavia.sostitutoincloud.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * Lock delle operazioni sulle cartelle SDI delle risposte (incoming/, non_abbinati/,
 * elaborati/): job automatico, "Verifica risposte SDI", "Applica" e "Carica" non lavorano mai
 * insieme sullo stesso tenant. Due livelli, sempre con tryLock (nessuna attesa):
 * <ul>
 *   <li>operazioni di un tenant: lock globale in lettura + lock del tenant;</li>
 *   <li>verifica del super_admin su tutti i tenant: lock globale in scrittura, esclude tutto.</li>
 * </ul>
 * Lock in memoria: presuppone una sola istanza dell'applicazione (come SchedulingConfig).
 */
@Component
public class SdiRisposteLock {

    /** Operazione già in corso: il pulsante risponde 409, il job salta il tenant. */
    public static class OperazioneInCorsoException extends IllegalStateException {
        public OperazioneInCorsoException(String msg) {
            super(msg);
        }
    }

    public static final String MSG_IN_CORSO = "Operazione già in corso, riprova tra qualche istante";

    private final ReentrantReadWriteLock globale = new ReentrantReadWriteLock();
    private final Map<Integer, ReentrantLock> perTenant = new ConcurrentHashMap<>();
    /** Chi tiene il lock del tenant ("verifica automatica", "verifica manuale", ...), per il messaggio. */
    private final Map<Integer, String> occupatoDa = new ConcurrentHashMap<>();
    private volatile String globaleDa;

    /**
     * Esegue {@code azione} col lock del tenant.
     *
     * @throws OperazioneInCorsoException se il tenant (o la verifica globale) è già occupato
     */
    public <T> T conTenant(Integer tenantId, String descrizione, Supplier<T> azione) {
        if (!globale.readLock().tryLock()) {
            throw new OperazioneInCorsoException(messaggio(globaleDa));
        }
        try {
            ReentrantLock lock = perTenant.computeIfAbsent(tenantId, k -> new ReentrantLock());
            if (!lock.tryLock()) {
                throw new OperazioneInCorsoException(messaggio(occupatoDa.get(tenantId)));
            }
            String precedente = occupatoDa.put(tenantId, descrizione);
            try {
                return azione.get();
            } finally {
                if (precedente != null) {
                    occupatoDa.put(tenantId, precedente);   // rientro dallo stesso thread
                } else {
                    occupatoDa.remove(tenantId);
                }
                lock.unlock();
            }
        } finally {
            globale.readLock().unlock();
        }
    }

    /** Esegue {@code azione} escludendo ogni altra operazione su tutti i tenant. */
    public <T> T conTutti(String descrizione, Supplier<T> azione) {
        if (!globale.writeLock().tryLock()) {
            throw new OperazioneInCorsoException(MSG_IN_CORSO);
        }
        try {
            globaleDa = descrizione;
            return azione.get();
        } finally {
            globaleDa = null;
            globale.writeLock().unlock();
        }
    }

    private static String messaggio(String descrizione) {
        return descrizione != null ? MSG_IN_CORSO + " (" + descrizione + ")" : MSG_IN_CORSO;
    }
}
