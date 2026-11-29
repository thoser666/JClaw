package biz.brumm.domain.model;

import java.time.Instant;
import java.util.List;

/**
 * Eine TTS-Persona (P4-14 Voice Calls & TTS-Personas): benannte Stimme mit
 * Sprache, Format und optionaler {@code SecretRef} für den API-Key.
 *
 * @param id        Eindeutige Personen-ID
 * @param name      Anzeigename der Persona
 * @param voice     TTS-Stimme (Provider-abhängig, z. B. "alloy", "nova")
 * @param language  Sprachcode (ISO-639-1, z. B. "de", "en")
 * @param format    Audio-Format (z. B. "mp3", "opus", "wav")
 * @param secretRef Verweis auf ein Geheimnis im SecretStore (optional), das
 *                  den API-Key für den TTS-Aufruf enthält
 */
public record TtsPersona(String id, String name, String voice, String language,
                          String format, String secretRef) {
    public TtsPersona {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Persona-ID erforderlich.");
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Persona-Name erforderlich.");
        if (voice == null || voice.isBlank()) throw new IllegalArgumentException("TTS-Stimme erforderlich.");
        if (language == null || language.isBlank()) language = "de";
        if (format == null || format.isBlank()) format = "mp3";
    }
}