package biz.brumm.domain.service;

import biz.brumm.domain.model.MediaAttachment;
import biz.brumm.domain.model.TtsPersona;
import biz.brumm.domain.model.VoiceCall;
import biz.brumm.domain.port.out.MediaProvider;
import biz.brumm.domain.port.out.SecretStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VoiceCallServiceTest {

    private ObjectProvider<MediaProvider> mediaProvider(MediaProvider provider) {
        @SuppressWarnings("unchecked")
        ObjectProvider<MediaProvider> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(provider);
        return p;
    }

    private ObjectProvider<MediaProvider> noMediaProvider() {
        @SuppressWarnings("unchecked")
        ObjectProvider<MediaProvider> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(null);
        return p;
    }

    private ObjectProvider<SecretStore> noSecretStore() {
        @SuppressWarnings("unchecked")
        ObjectProvider<SecretStore> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(null);
        return p;
    }

    @Test
    void registerAndListPersonas() {
        VoiceCallService service = new VoiceCallService(mediaProvider(mock(MediaProvider.class)), noSecretStore());
        TtsPersona p = service.registerPersona(new TtsPersona("p1", "Alloy", "alloy", "de", "mp3", null));
        assertThat(p.name()).isEqualTo("Alloy");
        assertThat(service.listPersonas()).hasSize(1);
        assertThat(service.getPersona("p1")).isEqualTo(p);
        assertThat(service.getPersona("nope")).isNull();
    }

    @Test
    void createCallSetsActiveAndCallerTurn() {
        MediaProvider mp = mock(MediaProvider.class);
        when(mp.isAvailable()).thenReturn(true);
        VoiceCallService service = new VoiceCallService(mediaProvider(mp), noSecretStore());
        VoiceCall call = service.createCall("s1", "p1");
        assertThat(call.state()).isEqualTo(VoiceCall.State.ACTIVE);
        assertThat(call.currentTurn()).isEqualTo("caller");
        assertThat(call.sessionId()).isEqualTo("s1");
        assertThat(call.personaId()).isEqualTo("p1");
    }

    @Test
    void createCallFailsWithoutMediaProvider() {
        VoiceCallService service = new VoiceCallService(noMediaProvider(), noSecretStore());
        assertThatThrownBy(() -> service.createCall("s1", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Media-Provider");
    }

    @Test
    void takeTurnSwitchesSpeakerAndSynthesizesTts() throws Exception {
        MediaProvider mp = mock(MediaProvider.class);
        when(mp.isAvailable()).thenReturn(true);
        when(mp.textToSpeech("Hallo Welt", "alloy", "mp3")).thenReturn(new byte[] {1, 2, 3});
        VoiceCallService service = new VoiceCallService(mediaProvider(mp), noSecretStore());
        service.registerPersona(new TtsPersona("p1", "Alloy", "alloy", "de", "mp3", null));
        VoiceCall call = service.createCall("s1", "p1");

        VoiceCall updated = service.takeTurn(call.id(), "callee", "Hallo Welt");

        assertThat(updated.currentTurn()).isEqualTo("callee");
        assertThat(updated.state()).isEqualTo(VoiceCall.State.ACTIVE);
        verify(mp).textToSpeech("Hallo Welt", "alloy", "mp3");
    }

    @Test
    void takeTurnWithoutTtsText() throws Exception {
        MediaProvider mp = mock(MediaProvider.class);
        when(mp.isAvailable()).thenReturn(true);
        VoiceCallService service = new VoiceCallService(mediaProvider(mp), noSecretStore());
        VoiceCall call = service.createCall("s1", null);

        VoiceCall updated = service.takeTurn(call.id(), "callee", null);

        assertThat(updated.currentTurn()).isEqualTo("callee");
    }

    @Test
    void takeTurnFailsOnUnknownCall() {
        MediaProvider mp = mock(MediaProvider.class);
        when(mp.isAvailable()).thenReturn(true);
        VoiceCallService service = new VoiceCallService(mediaProvider(mp), noSecretStore());
        assertThatThrownBy(() -> service.takeTurn("nope", "callee", "x"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nicht gefunden");
    }

    @Test
    void takeTurnFailsOnInactiveCall() {
        MediaProvider mp = mock(MediaProvider.class);
        when(mp.isAvailable()).thenReturn(true);
        VoiceCallService service = new VoiceCallService(mediaProvider(mp), noSecretStore());
        VoiceCall call = service.createCall("s1", null);
        service.endCall(call.id());

        assertThatThrownBy(() -> service.takeTurn(call.id(), "callee", "x"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("nicht aktiv");
    }

    @Test
    void endCallTransitionsToEnded() {
        MediaProvider mp = mock(MediaProvider.class);
        when(mp.isAvailable()).thenReturn(true);
        VoiceCallService service = new VoiceCallService(mediaProvider(mp), noSecretStore());
        VoiceCall call = service.createCall("s1", null);

        VoiceCall ended = service.endCall(call.id());

        assertThat(ended.state()).isEqualTo(VoiceCall.State.ENDED);
        assertThat(ended.endedAt()).isNotNull();
        assertThat(service.getCall(call.id()).state()).isEqualTo(VoiceCall.State.ENDED);
    }

    @Test
    void endCallFailsOnUnknownCall() {
        MediaProvider mp = mock(MediaProvider.class);
        when(mp.isAvailable()).thenReturn(true);
        VoiceCallService service = new VoiceCallService(mediaProvider(mp), noSecretStore());
        assertThatThrownBy(() -> service.endCall("nope"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ttsSynthesisIsBestEffortOnProviderFailure() throws Exception {
        MediaProvider mp = mock(MediaProvider.class);
        when(mp.isAvailable()).thenReturn(true);
        when(mp.textToSpeech("x", null, "mp3")).thenThrow(new RuntimeException("boom"));
        VoiceCallService service = new VoiceCallService(mediaProvider(mp), noSecretStore());
        VoiceCall call = service.createCall("s1", null);

        // Sollte nicht werfen, TTS ist best-effort
        VoiceCall updated = service.takeTurn(call.id(), "callee", "x");
        assertThat(updated.currentTurn()).isEqualTo("callee");
    }

    @Test
    void listCallsReturnsAll() {
        MediaProvider mp = mock(MediaProvider.class);
        when(mp.isAvailable()).thenReturn(true);
        VoiceCallService service = new VoiceCallService(mediaProvider(mp), noSecretStore());
        service.createCall("s1", null);
        service.createCall("s2", null);
        assertThat(service.listCalls()).hasSize(2);
    }
}