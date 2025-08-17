from pathlib import Path

from faster_whisper import WhisperModel

from server.config import (
    TRANSCRIPTION_BEAM_SIZE,
    TRANSCRIPTION_COMPUTE_TYPE,
    TRANSCRIPTION_DEVICE,
    TRANSCRIPTION_LANGUAGE,
    TRANSCRIPTION_MODEL,
    TRANSCRIPTION_TIMESTAMPS,
    TRANSCRIPTION_VAD,
)


def transcribe(audio_file: Path) -> str:
    if not audio_file.exists():
        msg = f"Audio file not found: {audio_file}"
        raise FileNotFoundError(msg)

    # Load model with config
    model = WhisperModel(
        TRANSCRIPTION_MODEL.get(),
        device=TRANSCRIPTION_DEVICE.get(),
        compute_type=TRANSCRIPTION_COMPUTE_TYPE.get(),
    )

    # Run transcription
    segments, info = model.transcribe(
        str(audio_file),
        language=TRANSCRIPTION_LANGUAGE.get(),
        beam_size=TRANSCRIPTION_BEAM_SIZE.get(),
        vad_filter=TRANSCRIPTION_VAD.get(),
    )

    # Output results
    show_timestamps = TRANSCRIPTION_TIMESTAMPS.get()

    out = ""

    for seg in segments:
        text = seg.text.strip()
        if not text:
            continue
        if show_timestamps:
            out += f"[{seg.start:7.2f} -> {seg.end:7.2f}] {text}\n"
        else:
            out += text + "\n"

    return out
