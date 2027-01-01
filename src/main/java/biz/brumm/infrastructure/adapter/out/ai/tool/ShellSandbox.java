package biz.brumm.infrastructure.adapter.out.ai.tool;

import biz.brumm.config.SandboxProperties;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.CallerContextHolder;
import biz.brumm.domain.service.CredentialLeakGuard;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Shell-Sandbox Stufe 1 (Issue #67): prueft Befehle vor dem Prozessstart. Bei aktivierter
 * Sandbox muessen das Arbeitsverzeichnis und Pfadargumente in den erlaubten Wurzeln liegen,
 * das erste Befehlswort muss in der Allowlist stehen und Shell-Metazeichen/Verkettungen sind
 * verboten. Blockaden werden als {@code sandbox.blocked} mit redigierter, gekuerzter
 * Referenz und Grund auditiert; Befehle und Argumente landen nicht im Audit.
 *
 * <p>Die Pruefung ist eine Begrenzung, keine Garantie gegen alle Angriffe. Netzwerk- und
 * OS-Isolation folgen in spaeteren Stufen von Issue #67.</p>
 */
public class ShellSandbox {

    public static final String COMPONENT = "shell";
    public static final int MAX_REFERENCE_LENGTH = 120;

    private final SandboxProperties properties;
    private final Path configuredWorkdir;
    private final AuditService auditService;
    private final CredentialLeakGuard credentialLeakGuard;
    private final boolean windows;

    public ShellSandbox(SandboxProperties properties, Path configuredWorkdir, AuditService auditService,
                        CredentialLeakGuard credentialLeakGuard) {
        this.properties = properties == null ? SandboxProperties.defaults() : properties;
        this.configuredWorkdir = configuredWorkdir.toAbsolutePath().normalize();
        this.auditService = auditService;
        this.credentialLeakGuard = credentialLeakGuard;
        this.windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public boolean isEnabled() {
        return properties.enabled();
    }

    /**
     * Prueft den Befehl. Liefert {@code null}, wenn er erlaubt ist oder die Sandbox aus ist.
     * Sonst blockiert die Methode den Aufruf, protokolliert {@code sandbox.blocked} und liefert
     * eine Fehlermeldung fuer das Werkzeug.
     */
    public String checkAndAudit(String command) {
        if (!isEnabled()) {
            return null;
        }
        Block block = validate(command == null ? "" : command);
        if (block == null) {
            return null;
        }
        recordBlocked(block);
        return "Fehler: Sandbox blockiert: " + block.message();
    }

    private Block validate(String command) {
        Roots roots;
        try {
            roots = resolveRoots();
        } catch (IOException | InvalidPathException e) {
            return new Block("workdir-unavailable",
                    "Arbeitsverzeichnis oder erlaubte Wurzel ist nicht verfuegbar.",
                    reference(configuredWorkdir.toString()));
        }
        if (!insideAny(roots.workdir(), roots.roots())) {
            return new Block("workdir-outside-roots",
                    "Arbeitsverzeichnis liegt ausserhalb der erlaubten Wurzeln.",
                    reference(configuredWorkdir.toString()));
        }

        ParsedCommand parsed = parse(command);
        if (parsed.errorReason() != null) {
            return new Block(parsed.errorReason(), parsed.errorMessage(), reference(firstWord(command)));
        }
        List<String> tokens = parsed.tokens();
        if (tokens.isEmpty()) {
            return new Block("empty-command", "Befehl darf nicht leer sein.", reference("shell"));
        }

        String program = tokens.get(0);
        if (!isCommandAllowed(program)) {
            return new Block("command-not-allowed", "Befehl ist nicht in der Allowlist erlaubt.",
                    reference(program));
        }
        if (hasPathSeparator(program)) {
            Block programBlock = validatePath(program, roots);
            if (programBlock != null) {
                return programBlock;
            }
        }
        for (int i = 1; i < tokens.size(); i++) {
            Block argumentBlock = validateArgument(tokens.get(i), roots);
            if (argumentBlock != null) {
                return argumentBlock;
            }
        }
        return null;
    }

    private Roots resolveRoots() throws IOException {
        Path realWorkdir = configuredWorkdir.toRealPath();
        if (!Files.isDirectory(realWorkdir)) {
            throw new IOException("Arbeitsverzeichnis ist kein Verzeichnis.");
        }
        List<String> configuredRoots = properties.shell().workdirRoots();
        if (configuredRoots.isEmpty()) {
            return new Roots(realWorkdir, List.of(realWorkdir));
        }
        List<Path> realRoots = new ArrayList<>();
        for (String root : configuredRoots) {
            Path realRoot = Path.of(root).toAbsolutePath().normalize().toRealPath();
            if (!Files.isDirectory(realRoot)) {
                throw new IOException("Erlaubte Wurzel ist kein Verzeichnis.");
            }
            realRoots.add(realRoot);
        }
        return new Roots(realWorkdir, List.copyOf(realRoots));
    }

    private Block validateArgument(String token, Roots roots) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        if (token.startsWith("-")) {
            int equals = token.indexOf('=');
            if (equals < 0 || equals == token.length() - 1) {
                return null;
            }
            String value = token.substring(equals + 1);
            if (!isPathCandidate(value) && !existsInWorkdir(value, roots.workdir())) {
                return null;
            }
            return validatePath(value, roots);
        }
        if (!isPathCandidate(token) && !existsInWorkdir(token, roots.workdir())) {
            return null;
        }
        return validatePath(token, roots);
    }

    private Block validatePath(String token, Roots roots) {
        if (token.startsWith("~")) {
            return pathOutside(token);
        }
        Path candidate;
        try {
            Path raw = Path.of(token);
            candidate = (raw.isAbsolute() ? raw : roots.workdir().resolve(raw)).normalize();
        } catch (InvalidPathException e) {
            return pathOutside(token);
        }
        if (!insideAny(candidate, roots.roots())) {
            return pathOutside(token);
        }
        try {
            Path real = resolveRealPath(candidate);
            if (!insideAny(real, roots.roots())) {
                return pathOutside(token);
            }
        } catch (IOException | InvalidPathException e) {
            return pathOutside(token);
        }
        return null;
    }

    private Path resolveRealPath(Path candidate) throws IOException {
        Path current = candidate;
        List<Path> missing = new ArrayList<>();
        while (current != null && !Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
            Path name = current.getFileName();
            if (name == null) {
                break;
            }
            missing.add(name);
            current = current.getParent();
        }
        if (current == null) {
            throw new IOException("Kein existierender Pfadanteil.");
        }
        Path result = current.toRealPath();
        for (int i = missing.size() - 1; i >= 0; i--) {
            result = result.resolve(missing.get(i));
        }
        return result.normalize();
    }

    private boolean insideAny(Path path, List<Path> roots) {
        for (Path root : roots) {
            if (path.startsWith(root)) {
                return true;
            }
        }
        return false;
    }

    private boolean isCommandAllowed(String program) {
        List<String> allowed = properties.shell().allowCommands();
        if (allowed.isEmpty()) {
            return false;
        }
        for (String entry : allowed) {
            if (windows ? entry.equalsIgnoreCase(program) : entry.equals(program)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasPathSeparator(String token) {
        return token.indexOf('/') >= 0 || token.indexOf('\\') >= 0;
    }

    private boolean isPathCandidate(String token) {
        if (token.contains("://")) {
            return false;
        }
        if (token.startsWith("~") || token.indexOf('/') >= 0 || token.indexOf('\\') >= 0) {
            return true;
        }
        if (".".equals(token) || "..".equals(token)) {
            return true;
        }
        return windows && token.length() >= 2 && token.charAt(1) == ':' && Character.isLetter(token.charAt(0));
    }

    private boolean existsInWorkdir(String token, Path realWorkdir) {
        try {
            return Files.exists(realWorkdir.resolve(token), LinkOption.NOFOLLOW_LINKS);
        } catch (InvalidPathException e) {
            return false;
        }
    }

    private Block pathOutside(String token) {
        return new Block("path-outside-roots", "Pfad liegt ausserhalb der erlaubten Wurzeln.", reference(token));
    }

    private ParsedCommand parse(String command) {
        ParseState state = new ParseState();
        for (int i = 0; i < command.length(); i++) {
            ParsedCommand error = state.consume(command, i, windows);
            if (error != null) {
                return error;
            }
        }
        return state.finish();
    }

    private static boolean isMetacharacter(char c) {
        return c == ';' || c == '&' || c == '|' || c == '<' || c == '>' || c == '(' || c == ')'
                || c == '`' || c == '\n' || c == '\r';
    }

    private static boolean isCommandSubstitution(String command, int index) {
        return command.charAt(index) == '$' && index + 1 < command.length() && command.charAt(index + 1) == '(';
    }

    private static ParsedCommand substitutionBlocked() {
        return ParsedCommand.error("shell-metacharacter",
                "Shell-Metazeichen, Verkettungen und Substitution sind in der Sandbox nicht erlaubt.");
    }

    private String firstWord(String command) {
        String trimmed = command.strip();
        int end = 0;
        while (end < trimmed.length() && !Character.isWhitespace(trimmed.charAt(end))) {
            end++;
        }
        return end == 0 ? "shell" : trimmed.substring(0, end);
    }

    private String reference(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (credentialLeakGuard != null) {
            value = credentialLeakGuard.redact(value);
        }
        StringBuilder clean = new StringBuilder(Math.min(value.length(), MAX_REFERENCE_LENGTH));
        for (int i = 0; i < value.length() && clean.length() < MAX_REFERENCE_LENGTH; i++) {
            char c = value.charAt(i);
            clean.append(Character.isISOControl(c) ? '?' : c);
        }
        String result = clean.toString().strip();
        return result.isEmpty() ? "shell" : result;
    }

    private void recordBlocked(Block block) {
        if (auditService == null) {
            return;
        }
        auditService.recordBestEffort(AuditEventTypes.SANDBOX_BLOCKED, AuditOutcome.BLOCKED,
                CallerContextHolder.currentOrDefault().actor(), null, block.reference(),
                Map.of("component", COMPONENT, "reason", block.reason(), "tool", "runCommand"));
    }

    private static final class ParseState {

        private final List<String> tokens = new ArrayList<>();
        private final StringBuilder current = new StringBuilder();
        private boolean inSingle;
        private boolean inDouble;
        private boolean escaped;
        private boolean tokenStarted;

        ParsedCommand consume(String command, int index, boolean windows) {
            char c = command.charAt(index);
            if (escaped) {
                current.append(c);
                escaped = false;
                tokenStarted = true;
                return null;
            }
            if (inSingle) {
                consumeSingle(c);
                return null;
            }
            if (inDouble) {
                return consumeDouble(command, index, c, windows);
            }
            return consumeUnquoted(command, index, c, windows);
        }

        private void consumeSingle(char c) {
            tokenStarted = true;
            if (c == '\'') {
                inSingle = false;
            } else {
                current.append(c);
            }
        }

        private ParsedCommand consumeDouble(String command, int index, char c, boolean windows) {
            tokenStarted = true;
            if (c == '"') {
                inDouble = false;
                return null;
            }
            if (!windows && c == '\\') {
                escaped = true;
                return null;
            }
            if (c == '`' || isCommandSubstitution(command, index)) {
                return substitutionBlocked();
            }
            current.append(c);
            return null;
        }

        private ParsedCommand consumeUnquoted(String command, int index, char c, boolean windows) {
            if (c == '\'') {
                inSingle = true;
                tokenStarted = true;
                return null;
            }
            if (c == '"') {
                inDouble = true;
                tokenStarted = true;
                return null;
            }
            if (!windows && c == '\\') {
                escaped = true;
                tokenStarted = true;
                return null;
            }
            if (isMetacharacter(c) || isCommandSubstitution(command, index)) {
                return substitutionBlocked();
            }
            if (Character.isWhitespace(c)) {
                flushToken();
                return null;
            }
            current.append(c);
            tokenStarted = true;
            return null;
        }

        private void flushToken() {
            if (tokenStarted) {
                tokens.add(current.toString());
                current.setLength(0);
                tokenStarted = false;
            }
        }

        ParsedCommand finish() {
            if (inSingle || inDouble) {
                return ParsedCommand.error("shell-syntax",
                        "Shell-Syntax ist ungueltig (Anfuehrungszeichen nicht geschlossen).");
            }
            if (escaped) {
                return ParsedCommand.error("shell-syntax",
                        "Shell-Syntax ist ungueltig (Escape am Zeilenende).");
            }
            flushToken();
            return new ParsedCommand(List.copyOf(tokens), null, null);
        }
    }

    private record Roots(Path workdir, List<Path> roots) {
    }

    private record Block(String reason, String message, String reference) {
    }

    private record ParsedCommand(List<String> tokens, String errorReason, String errorMessage) {

        static ParsedCommand error(String reason, String message) {
            return new ParsedCommand(List.of(), reason, message);
        }
    }
}
