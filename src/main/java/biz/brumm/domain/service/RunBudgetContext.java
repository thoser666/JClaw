package biz.brumm.domain.service;

import biz.brumm.domain.model.RunBudget;

/**
 * Threadgebundener Kontext fuer das aktive Lauf-Budget. Wird in einem
 * {@code try-with-resources}-Scope gesetzt und beim Verlassen zuverlaessig
 * wiederhergestellt bzw. entfernt, damit kein Budget zwischen Anfragen leckt.
 */
public final class RunBudgetContext {

    private static final ThreadLocal<RunBudget> CURRENT = new ThreadLocal<>();

    private RunBudgetContext() {
    }

    public static RunBudget current() {
        return CURRENT.get();
    }

    public static Scope activate(RunBudget budget) {
        RunBudget previous = CURRENT.get();
        if (budget == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(budget);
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
