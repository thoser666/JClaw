package biz.brumm.eval;

import biz.brumm.domain.port.out.AgentTool;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Zählendes Werkzeug der Eval-Suite. Es liefert {@code probe:<Wert>} zurück und merkt
 * sich jeden Aufruf, damit Tests prüfen können, ob ein Werkzeug wirklich gelaufen ist
 * (Tool-Loop) oder ob Policy bzw. Hook es verhindert haben.
 */
public final class EvalProbeTool implements AgentTool {

    public static final String NAME = "eval_probe";

    private final AtomicInteger calls = new AtomicInteger();
    private final List<String> inputs = Collections.synchronizedList(new ArrayList<>());

    @Tool(name = NAME, description = "Echo-Werkzeug der Eval-Suite. Gibt den übergebenen Wert zurück.")
    public String probe(@ToolParam(description = "Beliebiger Wert") String value) {
        calls.incrementAndGet();
        inputs.add(value == null ? "" : value);
        return "probe:" + value;
    }

    public int calls() {
        return calls.get();
    }

    public List<String> inputs() {
        return List.copyOf(inputs);
    }
}
