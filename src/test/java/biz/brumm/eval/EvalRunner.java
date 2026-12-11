package biz.brumm.eval;

import biz.brumm.config.CompactionProperties;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.port.out.AgentTool;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.port.out.HookCallback;
import biz.brumm.domain.port.out.ToolPolicy;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Führt ein Szenario gegen einen echten Agenten-Adapter aus — wahlweise Ollama (Spring-AI
 * {@code ChatModel}) oder OpenAI-kompatibel (HTTP). Das Skript ist anbieterneutral
 * ({@link EvalStep}); die Aufzeichnung der Modellaufrufe ist es auch, damit die Szenarien
 * nur einmal geschrieben werden müssen.
 */
public interface EvalRunner extends AutoCloseable {

    enum Provider { OLLAMA, OPENAI }

    /** System-Prompt der Szenarien. */
    String SYSTEM_PROMPT = "Du bist JClaw (Eval).";

    static EvalRunner create(Provider provider, List<EvalStep> steps, List<AgentTool> tools, ToolPolicy policy,
                             HookCallback hooks, CompactionProperties compaction, ChatMemory memory) {
        return provider == Provider.OLLAMA
                ? new OllamaEvalRunner(steps, tools, policy, hooks, compaction, memory)
                : new OpenAiEvalRunner(steps, tools, policy, hooks, compaction, memory);
    }

    /** Startet einen Agentenlauf. */
    AgentResponse run(String prompt, String contextId, int maxIterations);

    /** Der Adapter als Provider-Port, z. B. für {@code SpawnAgentTool}. */
    AiProviderPort provider();

    /** Anzahl aller Modellaufrufe inklusive Compaction-Aufrufen. */
    int modelCalls();

    /** Werkzeugnamen, die das Modell im n-ten Aufruf angeboten bekam. */
    List<String> offeredTools(int callIndex);

    /** System-/User-/Assistant-Texte des n-ten Aufrufs (ohne Tool-Ergebnisse). */
    List<String> messageTexts(int callIndex);

    /** Tool-Ergebnisse, die das Modell im n-ten Aufruf gesehen hat (ohne JSON-Anführungszeichen). */
    List<String> toolResults(int callIndex);

    @Override
    void close();

    /** Entfernt die JSON-Anführungszeichen, die Spring AI um Text-Ergebnisse legt. */
    static String unquote(String toolResult) {
        if (toolResult != null && toolResult.length() >= 2
                && toolResult.startsWith("\"") && toolResult.endsWith("\"")) {
            return toolResult.substring(1, toolResult.length() - 1);
        }
        return toolResult;
    }

    @SuppressWarnings("unchecked")
    static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }
}
