package biz.brumm.domain.model;

import java.util.List;

/** Antwort der Freigabe-Uebersicht: erfordert die Freigabe und listet Server/Tools. */
public record McpConsentOverview(boolean required, List<McpServerConsentView> servers,
                                 List<McpToolConsentView> tools) {
}
