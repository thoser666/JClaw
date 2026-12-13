package biz.brumm.eval;

import biz.brumm.infrastructure.adapter.out.ai.ModelCallException;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.content.Content;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Skriptbares {@link ChatModel} für die Agent-Eval-Suite.
 * <p>
 * Das Modell spielt vorab festgelegte Antworten in genau der Reihenfolge ab, in der der
 * Agent sie abruft. Jeder Aufruf wird mit seinem Prompt aufgezeichnet. Verlangt der Agent
 * mehr Antworten als im Skript stehen, schlägt der Aufruf fehl — so wird jede unerwartete
 * Schleifenrunde oder Rekursion im Test sichtbar.
 */
public final class ScriptedChatModel implements ChatModel {

    private static final AtomicInteger CALL_IDS = new AtomicInteger();

    private final List<ChatResponse> script;
    private final List<Prompt> prompts = new ArrayList<>();
    private final ChatOptions options = ToolCallingChatOptions.builder().model("scripted-model").build();

    private ScriptedChatModel(List<ChatResponse> script) {
        this.script = List.copyOf(script);
    }

    public static ScriptedChatModel of(List<ChatResponse> script) {
        return new ScriptedChatModel(script);
    }

    public static ScriptedChatModel of(ChatResponse... script) {
        return new ScriptedChatModel(List.of(script));
    }

    /** Antwort ohne Werkzeugaufruf. */
    public static ChatResponse answer(String text) {
        return new ChatResponse(List.of(new Generation(AssistantMessage.builder().content(text).build())));
    }

    /** Antwort mit gemeldetem Token-Verbrauch (wie Ollama: {@code prompt_eval_count}/{@code eval_count}). */
    public static ChatResponse answer(String text, int promptTokens, int completionTokens) {
        ChatResponseMetadata metadata = ChatResponseMetadata.builder()
                .usage(new DefaultUsage(promptTokens, completionTokens))
                .build();
        return new ChatResponse(List.of(new Generation(AssistantMessage.builder().content(text).build())), metadata);
    }

    /** Antwort, in der das Modell ein Werkzeug aufruft. */
    public static ChatResponse toolCall(String toolName, String argumentsJson) {
        return toolCall("call-" + CALL_IDS.incrementAndGet(), toolName, argumentsJson);
    }

    /** Antwort mit expliziter Tool-Call-ID. */
    public static ChatResponse toolCall(String toolCallId, String toolName, String argumentsJson) {
        return toolCalls(new AssistantMessage.ToolCall(toolCallId, "function", toolName, argumentsJson));
    }

    /** Ein einzelner Tool-Aufruf mit automatisch vergebener ID. */
    public static AssistantMessage.ToolCall call(String toolName, String argumentsJson) {
        return new AssistantMessage.ToolCall("call-" + CALL_IDS.incrementAndGet(), "function", toolName, argumentsJson);
    }

    /** Antwort, in der das Modell mehrere Werkzeuge in einer Nachricht aufruft. */
    public static ChatResponse toolCalls(AssistantMessage.ToolCall... calls) {
        AssistantMessage message = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(calls))
                .build();
        return new ChatResponse(List.of(new Generation(message)));
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        prompts.add(prompt);
        if (prompts.size() > script.size()) {
            // Nicht wiederholbar: ein neuer Versuch wuerde nur weitere Skript-Schritte verbrauchen.
            throw new ModelCallException("ScriptedChatModel: unerwarteter Aufruf #" + prompts.size()
                    + " (Skript hat nur " + script.size() + " Antwort(en)). Prompt: " + texts(prompt), false);
        }
        return script.get(prompts.size() - 1);
    }

    @Override
    public ChatOptions getOptions() {
        return options;
    }

    public int callCount() {
        return prompts.size();
    }

    public List<Prompt> prompts() {
        return List.copyOf(prompts);
    }

    public Prompt prompt(int index) {
        return prompts.get(index);
    }

    /** Nachrichtentexte eines aufgezeichneten Prompts. */
    public static List<String> texts(Prompt prompt) {
        return prompt.getInstructions().stream().map(Content::getText).toList();
    }
}
