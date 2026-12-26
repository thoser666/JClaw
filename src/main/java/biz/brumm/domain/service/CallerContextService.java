package biz.brumm.domain.service;

import biz.brumm.config.CallerProperties;
import biz.brumm.domain.model.CallerContext;
import org.springframework.stereotype.Service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Loest Aufrufer-Rollen aus der Konfiguration in einen {@link CallerContext} auf (P4-31).
 *
 * <p>Die Rolle {@code system} und ein fehlender Rollenname (Standardrolle) ergeben einen
 * uneingeschraenkten Kontext. Eine konfigurierte Rolle uebernimmt ihre Grenzen als Snapshot.
 * Eine unbekannte Rolle wirkt fail-closed.</p>
 */
@Service
public class CallerContextService {

    private final CallerProperties properties;

    public CallerContextService(CallerProperties properties) {
        this.properties = properties == null ? new CallerProperties(null, null) : properties;
    }

    public CallerContext resolve(String actor, String roleName) {
        String effectiveActor = actor == null || actor.isBlank() ? "http" : actor.trim();
        String role = roleName == null || roleName.isBlank() ? properties.defaultRole() : roleName.trim();
        if (CallerProperties.SYSTEM_ROLE.equals(role)) {
            return CallerContext.system().withActor(effectiveActor);
        }
        CallerProperties.Role configured = properties.roles().get(role);
        if (configured == null) {
            return CallerContext.denyAll(effectiveActor);
        }
        Set<String> tools = configured.tools() == null ? null : clean(configured.tools());
        boolean shell = configured.shell() == null || configured.shell();
        boolean fileWrite = configured.fileWrite() == null || configured.fileWrite();
        Set<String> channels = configured.channels() == null ? null : clean(configured.channels());
        return new CallerContext(effectiveActor, tools, shell, fileWrite, channels);
    }

    public boolean isKnownRole(String roleName) {
        if (roleName == null || roleName.isBlank()) {
            return false;
        }
        String role = roleName.trim();
        return CallerProperties.SYSTEM_ROLE.equals(role) || properties.roles().containsKey(role);
    }

    public String defaultRole() {
        return properties.defaultRole();
    }

    private static Set<String> clean(List<String> values) {
        Set<String> result = new LinkedHashSet<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                result.add(value.trim());
            }
        }
        return Set.copyOf(result);
    }
}
