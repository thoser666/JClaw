package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.TtsPersona;
import biz.brumm.domain.model.VoiceCall;
import biz.brumm.domain.service.VoiceCallService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * REST-API für Voice Calls & TTS-Personas (P4-14).
 */
@RestController
@RequestMapping("/api/v1/voice")
public class VoiceCallController {

    private final VoiceCallService voiceCallService;

    public VoiceCallController(VoiceCallService voiceCallService) {
        this.voiceCallService = voiceCallService;
    }

    /* ---------- Personas ---------- */

    @PostMapping("/personas")
    public ResponseEntity<TtsPersona> registerPersona(@RequestBody TtsPersona persona) {
        return ResponseEntity.ok(voiceCallService.registerPersona(persona));
    }

    @GetMapping("/personas")
    public ResponseEntity<List<TtsPersona>> listPersonas() {
        return ResponseEntity.ok(voiceCallService.listPersonas());
    }

    @GetMapping("/personas/{id}")
    public ResponseEntity<TtsPersona> getPersona(@PathVariable String id) {
        TtsPersona persona = voiceCallService.getPersona(id);
        if (persona == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(persona);
    }

    /* ---------- Calls ---------- */

    @PostMapping("/calls")
    public ResponseEntity<VoiceCall> createCall(@RequestBody Map<String, String> body) {
        String sessionId = body.get("sessionId");
        String personaId = body.get("personaId");
        return ResponseEntity.ok(voiceCallService.createCall(sessionId, personaId));
    }

    @GetMapping("/calls/{id}")
    public ResponseEntity<VoiceCall> getCall(@PathVariable String id) {
        VoiceCall call = voiceCallService.getCall(id);
        if (call == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(call);
    }

    @GetMapping("/calls")
    public ResponseEntity<List<VoiceCall>> listCalls() {
        return ResponseEntity.ok(voiceCallService.listCalls());
    }

    @PostMapping("/calls/{id}/turn")
    public ResponseEntity<VoiceCall> takeTurn(@PathVariable String id,
                                              @RequestBody Map<String, String> body) {
        String nextTurn = body.get("nextTurn");
        String ttsText = body.get("ttsText");
        return ResponseEntity.ok(voiceCallService.takeTurn(id, nextTurn, ttsText));
    }

    @DeleteMapping("/calls/{id}")
    public ResponseEntity<Void> endCall(@PathVariable String id) {
        voiceCallService.endCall(id);
        return ResponseEntity.noContent().build();
    }
}