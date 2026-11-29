package biz.brumm.domain.service;

import biz.brumm.domain.model.MediaAttachment;
import biz.brumm.domain.model.TtsPersona;
import biz.brumm.domain.model.VoiceCall;
import biz.brumm.domain.port.out.MediaProvider;
import biz.brumm.domain.port.out.SecretStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;

/**
 * Service für Voice Calls & TTS-Personas (P4-14).
 * <p>
 * Verwaltet Anrufe mit Call-Turn-Taking (Wechsel zwischen caller/callee) und
 * spielt über den {@link MediaProvider} TTS-Audio für die gewählte Persona
 * aus. SecretRefs werden über den {@link SecretStore} aufgelöst.
 *
 * <p>Feature-Gating: Der MediaProvider muss verfügbar sein (Denby-Default
 * über {@code jclaw.media.provider.enabled}); ohne Provider sind alle
 * Call-Operationen No-ops bzw. liefern leere Ergebnisse.
 */
@Service
public class VoiceCallService {

    private static final Logger log = LoggerFactory.getLogger(VoiceCallService.class);

    private final ObjectProvider<MediaProvider> mediaProviderProvider;
    private final ObjectProvider<SecretStore> secretStoreProvider;

    private final Map<String, VoiceCall> calls = new ConcurrentHashMap<>();
    private final Map<String, TtsPersona> personas = new ConcurrentHashMap<>();

    public VoiceCallService(ObjectProvider<MediaProvider> mediaProviderProvider,
                            ObjectProvider<SecretStore> secretStoreProvider) {
        this.mediaProviderProvider = mediaProviderProvider;
        this.secretStoreProvider = secretStoreProvider;
    }

    /* ---------- Personas ---------- */

    /**
     * Registriert eine TTS-Persona.
     */
    public TtsPersona registerPersona(TtsPersona persona) {
        personas.put(persona.id(), persona);
        return persona;
    }

    /**
     * @return alle registrierten Personas (leer wenn keines registriert)
     */
    public List<TtsPersona> listPersonas() {
        return new ArrayList<>(personas.values());
    }

    /**
     * Liefert eine registrierte Persona oder {@code null}.
     */
    public TtsPersona getPersona(String id) {
        return personas.get(id);
    }

    /* ---------- Calls ---------- */

    /**
     * Erstellt einen neuen Voice-Call (Status RINGING) und wechselt sofort in
     * den ACTIVE-Zustand mit dem caller als aktuellem Sprecher.
     */
    public VoiceCall createCall(String sessionId, String personaId) {
        MediaProvider mediaProvider = mediaProviderProvider.getIfAvailable();
        if (mediaProvider == null || !mediaProvider.isAvailable()) {
            throw new IllegalStateException(
                    "Media-Provider nicht verfügbar (jclaw.media.provider.enabled=true).");
        }
        VoiceCall call = new VoiceCall(UUID.randomUUID().toString(), sessionId, personaId,
                VoiceCall.State.ACTIVE, "caller", Instant.now(), null);
        calls.put(call.id(), call);
        log.info("Voice-Call erstellt: {} (session={}, persona={})", call.id(), sessionId, personaId);
        return call;
    }

    /**
     * @return den Call zur ID oder {@code null}
     */
    public VoiceCall getCall(String id) {
        return calls.get(id);
    }

    /**
     * @return alle aktiven/beendeten Calls
     */
    public List<VoiceCall> listCalls() {
        return new ArrayList<>(calls.values());
    }

    /**
     * Wechselt den aktuellen Sprecher (Turn-Taking) und spielt optional den
     * übergebenen Text als TTS über die Call-Persona aus.
     *
     * @param callId  Call-ID
     * @param nextTurn nächster Sprecher ("caller"/"callee")
     * @param ttsText Text der als TTS ausgespielt wird (optional)
     * @return der aktualisierte Call
     */
    public VoiceCall takeTurn(String callId, String nextTurn, String ttsText) {
        VoiceCall call = calls.get(callId);
        if (call == null) {
            throw new IllegalArgumentException("Call nicht gefunden: " + callId);
        }
        if (call.state() != VoiceCall.State.ACTIVE) {
            throw new IllegalStateException("Call ist nicht aktiv: " + call.state());
        }

        if (ttsText != null && !ttsText.isBlank()) {
            synthesizeTts(call, ttsText);
        }

        VoiceCall updated = call.withTurn(nextTurn);
        calls.put(callId, updated);
        log.info("Turn gewechselt bei Call {}: {} -> {}", callId, call.currentTurn(), nextTurn);
        return updated;
    }

    /**
     * Beendet einen Call.
     */
    public VoiceCall endCall(String callId) {
        VoiceCall call = calls.get(callId);
        if (call == null) {
            throw new IllegalArgumentException("Call nicht gefunden: " + callId);
        }
        VoiceCall updated = call.withEnded();
        calls.put(callId, updated);
        log.info("Voice-Call beendet: {}", callId);
        return updated;
    }

    /* ---------- Intern ---------- */

    private void synthesizeTts(VoiceCall call, String text) {
        MediaProvider mediaProvider = mediaProviderProvider.getIfAvailable();
        if (mediaProvider == null) {
            log.warn("TTS übersprungen: kein MediaProvider verfügbar.");
            return;
        }
        TtsPersona persona = call.personaId() != null ? personas.get(call.personaId()) : null;
        String voice = persona != null ? persona.voice() : null;
        String format = persona != null ? persona.format() : "mp3";
        try {
            byte[] audio = mediaProvider.textToSpeech(text, voice, format);
            log.info("TTS für Call {} ausgespielt ({} Bytes, persona={}, voice={}).",
                    call.id(), audio.length, persona != null ? persona.id() : "-", voice);
        } catch (Exception e) {
            log.warn("TTS für Call {} fehlgeschlagen: {}", call.id(), e.getMessage());
        }
    }
}