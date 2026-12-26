package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.config.AiFallbackProperties;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Geordnete Modellkette eines Agent-Laufs: das konfigurierte Modell zuerst, danach die
 * kompatiblen Fallback-Modelle (P4-32). Der aktuelle Index bleibt fuer den restlichen Lauf
 * erhalten, damit ein Wechsel nicht bei jeder Iteration zurueckfaellt.
 */
final class ModelFallbackChain {

    private final List<String> models;
    private int index;

    private ModelFallbackChain(List<String> models) {
        this.models = models;
    }

    static ModelFallbackChain create(String primaryModel, AiFallbackProperties properties) {
        Set<String> ordered = new LinkedHashSet<>();
        addIfPresent(ordered, primaryModel);
        if (properties != null && properties.models() != null) {
            properties.models().forEach(model -> addIfPresent(ordered, model));
        }
        if (ordered.isEmpty()) {
            ordered.add("");
        }
        return new ModelFallbackChain(List.copyOf(ordered));
    }

    String current() {
        return models.get(index);
    }

    boolean hasNext() {
        return index + 1 < models.size();
    }

    String next() {
        if (!hasNext()) {
            throw new IllegalStateException("Kein Fallback-Modell konfiguriert.");
        }
        index++;
        return current();
    }

    private static void addIfPresent(Set<String> target, String model) {
        if (model != null && !model.isBlank()) {
            target.add(model.trim());
        }
    }
}
