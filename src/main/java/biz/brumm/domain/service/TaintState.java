package biz.brumm.domain.service;

import biz.brumm.domain.model.TaintSource;

import java.util.ArrayList;
import java.util.List;

/**
 * Laufbezogener Taint-Zustand (Issue #61). Konservativ: Sobald mindestens eine
 * unvertrauenswuerdige Quelle erfasst ist, gilt der Lauf bis zu seinem Ende als tainted.
 * Die Quellenliste ist begrenzt, damit ein langer Lauf nicht unbegrenzt Speicher belegt.
 */
public final class TaintState {

    /** Maximale Zahl gespeicherter Taint-Quellen pro Lauf. */
    public static final int MAX_SOURCES = 32;

    private final List<TaintSource> sources = new ArrayList<>();

    public synchronized void add(TaintSource source) {
        if (source == null || sources.size() >= MAX_SOURCES) {
            return;
        }
        sources.add(source);
    }

    public synchronized boolean isTainted() {
        return !sources.isEmpty();
    }

    public synchronized List<TaintSource> sources() {
        return List.copyOf(sources);
    }

    /** Kopie fuer einen Sub-Agenten: er erbt den bisherigen Taint des Elternlaufs. */
    public synchronized TaintState inherited() {
        TaintState copy = new TaintState();
        copy.sources.addAll(sources);
        return copy;
    }
}
