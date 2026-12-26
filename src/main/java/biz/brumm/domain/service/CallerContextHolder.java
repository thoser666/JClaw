package biz.brumm.domain.service;

import biz.brumm.domain.model.CallerContext;

/**
 * Threadgebundener Kontext des aktuellen Aufrufers (P4-31), analog zu
 * {@link RunBudgetContext}. Wird in einem {@code try-with-resources}-Scope gesetzt und
 * beim Verlassen zuverlaessig wiederhergestellt, damit kein Kontext zwischen Threads
 * oder Anfragen leckt.
 */
public final class CallerContextHolder {

    private static final ThreadLocal<CallerContext> CURRENT = new ThreadLocal<>();

    private CallerContextHolder() {
    }

    /** Aktiver Kontext oder {@code null}, wenn kein Aufrufer-Kontext gebunden ist. */
    public static CallerContext current() {
        return CURRENT.get();
    }

    /** Aktiver Kontext oder der uneingeschraenkte System-Kontext. */
    public static CallerContext currentOrDefault() {
        CallerContext context = CURRENT.get();
        return context == null ? CallerContext.system() : context;
    }

    public static Scope activate(CallerContext context) {
        CallerContext previous = CURRENT.get();
        if (context == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(context);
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
