package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.RunTrajectory;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.model.ToolInvocation;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Kodiert die Nutzdaten einer {@link RunTrajectory} als JSON (Spalte {@code trajectory_json}).
 */
final class RunTrajectoryCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private RunTrajectoryCodec() {
    }

    static String encodePayload(RunTrajectory trajectory) {
        ObjectNode node = MAPPER.createObjectNode();
        if (trajectory.prompt() != null) {
            node.put("prompt", trajectory.prompt());
        }
        if (trajectory.completion() != null) {
            node.put("completion", trajectory.completion());
        }
        if (trajectory.error() != null) {
            node.put("error", trajectory.error());
        }
        node.put("iterations", trajectory.iterations());
        node.put("promptTokens", trajectory.usage().promptTokens());
        node.put("completionTokens", trajectory.usage().completionTokens());
        ArrayNode invocations = node.putArray("toolInvocations");
        for (ToolInvocation invocation : trajectory.toolInvocations()) {
            invocations.addObject()
                    .put("name", invocation.name())
                    .put("arguments", invocation.arguments())
                    .put("result", invocation.result());
        }
        try {
            return MAPPER.writeValueAsString(node);
        } catch (JacksonException e) {
            throw new IllegalStateException("Run-Trajektorie kann nicht serialisiert werden.", e);
        }
    }

    static Payload decodePayload(String json) {
        if (json == null || json.isBlank()) {
            return Payload.EMPTY;
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            List<ToolInvocation> invocations = new ArrayList<>();
            JsonNode invocationsNode = node.get("toolInvocations");
            if (invocationsNode != null) {
                for (JsonNode invocation : invocationsNode) {
                    invocations.add(new ToolInvocation(text(invocation, "name"),
                            text(invocation, "arguments"), text(invocation, "result")));
                }
            }
            TokenUsage usage = new TokenUsage(intValue(node, "promptTokens"), intValue(node, "completionTokens"));
            return new Payload(text(node, "prompt"), text(node, "completion"), invocations,
                    intValue(node, "iterations"), usage, text(node, "error"));
        } catch (JacksonException e) {
            throw new IllegalStateException("Gespeicherte Run-Trajektorie ist beschaedigt.", e);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    private static int intValue(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? 0 : value.asInt();
    }

    record Payload(String prompt, String completion, List<ToolInvocation> toolInvocations,
                   int iterations, TokenUsage usage, String error) {

        static final Payload EMPTY = new Payload(null, null, List.of(), 0, TokenUsage.NONE, null);
    }
}
