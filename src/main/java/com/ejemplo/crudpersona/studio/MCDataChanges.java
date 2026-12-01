package com.ejemplo.crudpersona.studio;

import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Shared by stores for the same database; dispatches after a write has closed its resources. */
final class MCDataChanges {
    private static final Map<Path, WeakReference<MCDataChanges>> MCbuses = new HashMap<>();
    private final CopyOnWriteArrayList<Consumer<String>> MClisteners = new CopyOnWriteArrayList<>();
    private final ThreadLocal<Set<String>> MCpending = new ThreadLocal<>();

    static synchronized MCDataChanges forDirectory(Path MCdirectory) {
        MCbuses.entrySet().removeIf(MCe -> MCe.getValue().get() == null);
        Path MCkey = MCdirectory.toAbsolutePath().normalize();
        MCDataChanges MCbus = MCbuses.containsKey(MCkey) ? MCbuses.get(MCkey).get() : null;
        if (MCbus == null) {
            MCbus = new MCDataChanges();
            MCbuses.put(MCkey, new WeakReference<>(MCbus));
        }
        return MCbus;
    }

    void addChangeListener(Consumer<String> MClistener) { MClisteners.addIfAbsent(MClistener); }
    void removeChangeListener(Consumer<String> MClistener) { MClisteners.remove(MClistener); }

    void notifyDataChanged(String MCtopic) {
        for (Consumer<String> MClistener : MClisteners) {
            try { MClistener.accept(MCtopic); }
            catch (RuntimeException MCe) {
                System.getLogger(MCDataChanges.class.getName()).log(System.Logger.Level.WARNING,
                        "No se pudo actualizar una vista: " + MCtopic, MCe);
            }
        }
    }

    @FunctionalInterface interface MCWrite<T, E extends Exception> { T run() throws E; }

    <T, E extends Exception> T write(String MCtopic, MCWrite<T, E> MCoperation) throws E {
        boolean MCouter = MCpending.get() == null;
        if (MCouter) MCpending.set(new LinkedHashSet<>());
        try {
            T MCresult = MCoperation.run();
            MCpending.get().add(MCtopic);
            return MCresult;
        } finally {
            if (MCouter) {
                Set<String> MCtopics = MCpending.get();
                MCpending.remove();
                // Nested successful writes may have committed even if a later operation failed.
                MCtopics.forEach(this::notifyDataChanged);
            }
        }
    }
}
