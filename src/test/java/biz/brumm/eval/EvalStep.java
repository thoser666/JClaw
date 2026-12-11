package biz.brumm.eval;

import java.util.List;

/**
 * Ein Schritt im Skript des Modells, anbieterneutral beschrieben. Die Runner setzen ihn für
 * Ollama in eine {@code ChatResponse} und für OpenAI-kompatible Endpunkte in JSON um.
 */
public sealed interface EvalStep {

    /** Antwort ohne Werkzeugaufruf. Token-Zahlen größer 0 werden als gemessener Verbrauch gemeldet. */
    record Answer(String text, int promptTokens, int completionTokens) implements EvalStep {
    }

    /** Antwort mit einem oder mehreren Werkzeugaufrufen. */
    record ToolCalls(List<ToolCall> calls) implements EvalStep {
    }

    /** Ein einzelner Werkzeugaufruf. */
    record ToolCall(String name, String argumentsJson) {
    }

    static EvalStep answer(String text) {
        return new Answer(text, 0, 0);
    }

    static EvalStep answer(String text, int promptTokens, int completionTokens) {
        return new Answer(text, promptTokens, completionTokens);
    }

    static ToolCall call(String name, String argumentsJson) {
        return new ToolCall(name, argumentsJson);
    }

    static EvalStep toolCall(String name, String argumentsJson) {
        return new ToolCalls(List.of(new ToolCall(name, argumentsJson)));
    }

    static EvalStep toolCalls(ToolCall... calls) {
        return new ToolCalls(List.of(calls));
    }
}
