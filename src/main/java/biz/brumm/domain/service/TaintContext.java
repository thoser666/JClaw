package biz.brumm.domain.service;

import biz.brumm.domain.model.TaintSource;
import biz.brumm.domain.model.TaintSourceKind;

import java.time.Instant;

/**
 * Threadgebundener Taint-Kontext des aktiven Agent-Laufs (Issue #61), analog zu
 * {@link RunBudgetContext}. Wird in einem {@code try-with-resources}-Scope gesetzt und
 * beim Verlassen zuverlaessig wiederhergestellt, damit kein Taint zwischen Anfragen leckt.
 */
public final class TaintContext {

    private static final ThreadLocal<TaintState> CURRENT = new ThreadLocal<>();

    private TaintContext() {
    }

    /** Aktiver Taint-Zustand oder {@code null}, wenn kein Lauf gebunden ist. */
    public static TaintState current() {
        return CURRENT.get();
    }

    public static boolean isTainted() {
        TaintState state = CURRENT.get();
        return state != null && state.isTainted();
    }

    /**
     * Liefert eine Kopie des aktiven Zustands fuer einen neuen Lauf. Ohne aktiven Kontext
     * startet der Lauf untainted.
     */
    public static TaintState inheritCurrent() {
        TaintState state = CURRENT.get();
        return state == null ? new TaintState() : state.inherited();
    }

    /** Markiert den aktiven Lauf als tainted. Ohne aktiven Kontext ist der Aufruf ein No-op. */
    public static void markUntrusted(TaintSourceKind kind, String toolName, String reference) {
        TaintState state = CURRENT.get();
        if (state != null) {
            state.add(new TaintSource(kind, toolName, Instant.now(), reference));
        }
    }

    public static Scope activate(TaintState state) {
        TaintState previous = CURRENT.get();
        if (state == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(state);
        }
        return () -> {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        };
    }

    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
