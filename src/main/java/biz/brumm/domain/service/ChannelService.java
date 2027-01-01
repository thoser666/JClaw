package biz.brumm.domain.service;

import biz.brumm.domain.model.*;
import biz.brumm.domain.port.out.ChannelAdapter;
import biz.brumm.domain.port.out.ChannelMediaAdapter;
import biz.brumm.domain.port.out.ChannelStore;
import biz.brumm.domain.port.out.PluginHookDispatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * Service für Channel-Verwaltung: CRUD, Nachrichten senden, Bindungen verwalten.
 */
public class ChannelService {

    private static final Logger log = LoggerFactory.getLogger(ChannelService.class);

    private final ChannelStore channelStore;
    private final CredentialLeakGuard credentialLeakGuard;
    private final PluginHookDispatcher pluginHooks;
    private final PromptInjectionGuard promptInjectionGuard;
    private final AuditService auditService;
    private final TaintTracker taintTracker;
    private final ChannelDeliveryService deliveryService;
    private final Map<ChannelType, ChannelAdapter> adapters = new EnumMap<>(ChannelType.class);

    public ChannelService(ChannelStore channelStore, List<ChannelAdapter> adapterList,
                          CredentialLeakGuard credentialLeakGuard, PluginHookDispatcher pluginHooks) {
        this(channelStore, adapterList, credentialLeakGuard, pluginHooks, null, null, null);
    }

    public ChannelService(ChannelStore channelStore, List<ChannelAdapter> adapterList,
                          CredentialLeakGuard credentialLeakGuard, PluginHookDispatcher pluginHooks,
                          PromptInjectionGuard promptInjectionGuard) {
        this(channelStore, adapterList, credentialLeakGuard, pluginHooks, promptInjectionGuard, null, null);
    }

    public ChannelService(ChannelStore channelStore, List<ChannelAdapter> adapterList,
                          CredentialLeakGuard credentialLeakGuard, PluginHookDispatcher pluginHooks,
                          PromptInjectionGuard promptInjectionGuard, AuditService auditService) {
        this(channelStore, adapterList, credentialLeakGuard, pluginHooks, promptInjectionGuard, auditService, null);
    }

    public ChannelService(ChannelStore channelStore, List<ChannelAdapter> adapterList,
                          CredentialLeakGuard credentialLeakGuard, PluginHookDispatcher pluginHooks,
                          PromptInjectionGuard promptInjectionGuard, AuditService auditService,
                          TaintTracker taintTracker) {
        this(channelStore, adapterList, credentialLeakGuard, pluginHooks, promptInjectionGuard,
                auditService, taintTracker, null);
    }

    public ChannelService(ChannelStore channelStore, List<ChannelAdapter> adapterList,
                          CredentialLeakGuard credentialLeakGuard, PluginHookDispatcher pluginHooks,
                          PromptInjectionGuard promptInjectionGuard, AuditService auditService,
                          TaintTracker taintTracker, ChannelDeliveryService deliveryService) {
        this.channelStore = channelStore;
        this.credentialLeakGuard = credentialLeakGuard;
        this.pluginHooks = pluginHooks;
        this.promptInjectionGuard = promptInjectionGuard;
        this.auditService = auditService;
        this.taintTracker = taintTracker;
        this.deliveryService = deliveryService;
        for (ChannelAdapter adapter : adapterList) {
            adapters.put(adapter.channelType(), adapter);
            registriert(adapter.channelType());
        }
    }

    private void registriert(ChannelType type) {
        log.info("Channel-Adapter fuer {} registriert.", type);
    }

    // --- Channel CRUD ---

    public List<Channel> findAll() {
        return channelStore.findAllChannels();
    }

    public Optional<Channel> findById(String id) {
        return channelStore.findChannelById(id);
    }

    public Channel save(Channel channel) {
        Channel saved = channelStore.saveChannel(channel);
        credentialLeakGuard.refresh();
        return saved;
    }

    public void delete(String id) {
        channelStore.deleteChannelById(id);
    }

    // --- Adapter ---

    public Optional<ChannelAdapter> getAdapter(ChannelType type) {
        return Optional.ofNullable(adapters.get(type));
    }

    public Set<ChannelType> availableAdapterTypes() {
        return adapters.keySet();
    }

    // --- Nachrichten senden ---

    /**
     * Kommunikationsgrenze des Aufrufers (P4-31): ein geerbter Kontext darf nur an erlaubte
     * Channels senden. Ohne gebundenen Kontext bleibt das Verhalten unveraendert.
     */
    private static void requireChannelAllowed(Channel channel) throws ChannelAdapter.ChannelException {
        CallerContext caller = CallerContextHolder.current();
        if (caller != null && !caller.allowsChannel(channel.id())) {
            throw new ChannelAdapter.ChannelException(
                    "Versand blockiert: Channel '" + channel.name()
                            + "' liegt ausserhalb der Kommunikationsgrenzen des Aufrufers.");
        }
    }

    public ChannelMessage send(Channel channel, String content, String threadId, String sessionId)
            throws ChannelAdapter.ChannelException {
        requireChannelAllowed(channel);
        ChannelAdapter adapter = adapters.get(channel.type());
        if (adapter == null) {
            throw new ChannelAdapter.ChannelException(
                    "Kein Adapter fuer Channel-Typ " + channel.type() + " registriert.");
        }

        String sanitized = credentialLeakGuard.redact(content);

        // message_sending (OpenClaw): blockbarer Hook vor dem eigentlichen Versand
        PluginHookDispatcher.HookOutcome sendDecision = pluginHooks.dispatch("message_sending",
                Map.of("channelId", channel.id(), "sessionId", sessionId == null ? "" : sessionId,
                        "threadId", threadId == null ? "" : threadId, "content", sanitized));
        if (sendDecision.blocked()) {
            log.warn("Nachricht an '{}' blockiert durch message_sending-Hook: {}", channel.name(), sendDecision.message());
            throw new ChannelAdapter.ChannelException(
                    "Versand blockiert durch message_sending-Hook: " + sendDecision.message());
        }

        if (deliveryService != null) {
            ChannelDeliveryService.DeliveryResult result = deliveryService.enqueueAndDeliver(
                    channel, sanitized, threadId, sessionId, null);
            if (!result.delivered()) {
                throw new ChannelAdapter.ChannelException(
                        result.error() + " Nachricht wurde dauerhaft vorgemerkt.");
            }
            return result.message();
        }

        if (!adapter.isAvailable(channel)) {
            throw new ChannelAdapter.ChannelException(
                    "Channel '" + channel.name() + "' ist nicht verfuegbar.");
        }

        ChannelMessage outbound = ChannelMessage.outbound(channel.id(), sanitized, threadId, sessionId);
        ChannelMessage sent = adapter.send(channel, outbound);
        channelStore.saveMessage(sent);
        log.info("Nachricht an '{}' gesendet.", channel.name());

        // message_sent (OpenClaw): beobachtet nach erfolgreichem Versand
        pluginHooks.dispatch("message_sent",
                Map.of("channelId", channel.id(), "sessionId", sessionId == null ? "" : sessionId,
                        "threadId", threadId == null ? "" : threadId, "content", sanitized,
                        "messageId", sent.id()));
        return sent;
    }

    // --- Medien-Nachrichten (P3-07) ---

    /**
     * Sendet eine Medien-Nachricht (Audio/Bild/Dokument) über den Channel-Adapter.
     *
     * @throws ChannelAdapter.ChannelException wenn kein Adapter registriert, der Channel nicht
     *         verfügbar ist, der Adapter keine Medien unterstützt oder der Versand fehlschlägt
     */
    public ChannelMessage sendMedia(Channel channel, String caption, String threadId, String sessionId,
                                    MediaAttachment attachment)
            throws ChannelAdapter.ChannelException {
        requireChannelAllowed(channel);
        if (attachment == null || attachment.isEmpty()) {
            throw new ChannelAdapter.ChannelException("Medien-Anhang fehlt oder ist leer.");
        }
        ChannelAdapter adapter = adapters.get(channel.type());
        if (adapter == null) {
            throw new ChannelAdapter.ChannelException(
                    "Kein Adapter fuer Channel-Typ " + channel.type() + " registriert.");
        }
        if (!(adapter instanceof ChannelMediaAdapter mediaAdapter) || !mediaAdapter.supportsMedia()) {
            throw new ChannelAdapter.ChannelException(
                    "Channel-Typ " + channel.type() + " unterstuetzt keine Medien-Nachrichten.");
        }

        String sanitizedCaption = caption == null ? "" : credentialLeakGuard.redact(caption);

        // message_sending (OpenClaw): blockbarer Hook vor dem eigentlichen Versand
        PluginHookDispatcher.HookOutcome sendDecision = pluginHooks.dispatch("message_sending",
                Map.of("channelId", channel.id(), "sessionId", sessionId == null ? "" : sessionId,
                        "threadId", threadId == null ? "" : threadId,
                        "content", sanitizedCaption, "mediaType", attachment.kind().name()));
        if (sendDecision.blocked()) {
            log.warn("Medien-Nachricht an '{}' blockiert durch message_sending-Hook: {}",
                    channel.name(), sendDecision.message());
            throw new ChannelAdapter.ChannelException(
                    "Versand blockiert durch message_sending-Hook: " + sendDecision.message());
        }

        if (deliveryService != null) {
            ChannelDeliveryService.DeliveryResult result = deliveryService.enqueueAndDeliver(
                    channel, sanitizedCaption, threadId, sessionId, attachment);
            if (!result.delivered()) {
                throw new ChannelAdapter.ChannelException(
                        result.error() + " Nachricht wurde dauerhaft vorgemerkt.");
            }
            return result.message();
        }

        if (!adapter.isAvailable(channel)) {
            throw new ChannelAdapter.ChannelException(
                    "Channel '" + channel.name() + "' ist nicht verfuegbar.");
        }

        ChannelMessage outbound = ChannelMessage.outbound(channel.id(), sanitizedCaption, threadId, sessionId);
        ChannelMessage sent = mediaAdapter.sendMedia(channel, outbound, attachment);
        channelStore.saveMessage(sent);
        log.info("Medien-Nachricht ({}) an '{}' gesendet.", attachment.kind(), channel.name());

        pluginHooks.dispatch("message_sent",
                Map.of("channelId", channel.id(), "sessionId", sessionId == null ? "" : sessionId,
                        "threadId", threadId == null ? "" : threadId, "content", sanitizedCaption,
                        "messageId", sent.id(), "mediaType", attachment.kind().name()));
        return sent;
    }

    // --- Eingehende Nachricht verarbeiten ---

    /**
     * Verarbeitet eine eingehende Nachricht. Gibt {@code false} zurueck, wenn ein Hook oder
     * der Prompt-Injection-Schutz (Modus {@code block}) die Nachricht verwirft; dann wird sie
     * nicht gespeichert und nicht weiterverarbeitet.
     */
    public boolean handleInbound(ChannelMessage message) {
        // message_received (OpenClaw): blockbarer Hook — blockiert, wird die Nachricht
        // verworfen (nicht gespeichert, nicht weiterverarbeitet).
        PluginHookDispatcher.HookOutcome received = pluginHooks.dispatch("message_received",
                Map.of("channelId", message.channelId(), "sessionId", message.sessionId() == null ? "" : message.sessionId(),
                        "threadId", message.threadId() == null ? "" : message.threadId(), "content", message.content(),
                        "direction", "inbound"));
        if (received.blocked()) {
            log.warn("Eingehende Nachricht auf '{}' verworfen (message_received-Hook blockiert): {}",
                    message.channelId(), received.message());
            return false;
        }
        if (promptInjectionGuard != null) {
            PromptInjectionGuard.CheckResult check =
                    promptInjectionGuard.check("channel:" + message.channelId(), message.content());
            if (check.blocked()) {
                log.warn("Eingehende Nachricht auf '{}' blockiert (Prompt-Injection-Schutz).", message.channelId());
                return false;
            }
        }
        if (taintTracker != null) {
            taintTracker.markChannelInbound(message.channelId());
        }
        channelStore.saveMessage(message);
        log.info("Eingehende Nachricht auf '{}' empfangen.", message.channelId());
        return true;
    }

    // --- Bindungen ---

    public Optional<ChannelBinding> findBinding(String channelId, String externalId) {
        return channelStore.findBindingByExternalId(channelId, externalId);
    }

    public List<ChannelBinding> findBindingsByChannel(String channelId) {
        return channelStore.findBindingsByChannel(channelId);
    }

    public ChannelBinding createBinding(String channelId, String externalId,
                                         String sessionId, BindingType bindingType) {
        ChannelBinding binding = ChannelBinding.of(
                UUID.randomUUID().toString(), channelId, externalId,
                sessionId, bindingType);
        ChannelBinding saved = channelStore.saveBinding(binding);
        if (auditService != null) {
            Map<String, String> metadata = new LinkedHashMap<>();
            metadata.put("channelId", channelId);
            metadata.put("bindingId", binding.id());
            metadata.put("externalId", externalId);
            metadata.put("sessionId", sessionId);
            metadata.put("bindingType", bindingType == null ? "" : bindingType.name());
            auditService.write(AuditEventTypes.CHANNEL_BINDING_CREATED, AuditOutcome.ALLOWED,
                    AuditService.SYSTEM_ACTOR, sessionId, binding.id(), metadata);
        }
        return saved;
    }

    public void deleteBinding(String id) {
        channelStore.deleteBindingById(id);
        if (auditService != null) {
            auditService.write(AuditEventTypes.CHANNEL_BINDING_DELETED, AuditOutcome.ALLOWED,
                    AuditService.SYSTEM_ACTOR, null, id, Map.of("bindingId", id == null ? "" : id));
        }
    }

    // --- Nachrichten abfragen ---

    public List<ChannelMessage> getMessagesBySession(String sessionId) {
        return channelStore.findMessagesBySession(sessionId);
    }

    public List<ChannelMessage> getMessagesByChannel(String channelId, int limit) {
        return channelStore.findMessagesByChannel(channelId, limit);
    }
}
