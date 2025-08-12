#!/usr/bin/env python3
"""Record from mic and transcribe to stdout using Faster-Whisper.

Configuration values are drawn from :mod:`server.config`, allowing them to be
supplied via command line flags, environment variables or a ``nomem.yaml``
file. See ``server/config.py`` for details.
"""

import queue
import sys
import threading
import time

import numpy as np
import sounddevice as sd
from faster_whisper import WhisperModel

from server.config import (
    TRANSCRIPTION_MODEL,
    TRANSCRIPTION_DEVICE,
    TRANSCRIPTION_COMPUTE_TYPE,
    TRANSCRIPTION_LANGUAGE,
    TRANSCRIPTION_BEAM_SIZE,
    TRANSCRIPTION_VAD,
    TRANSCRIPTION_SAMPLE_RATE,
    TRANSCRIPTION_BLOCK_SECONDS,
    TRANSCRIPTION_PROCESS_INTERVAL,
    TRANSCRIPTION_CONTEXT_SECONDS,
    TRANSCRIPTION_TIMESTAMPS,
)


def main() -> None:
    model = WhisperModel(
        TRANSCRIPTION_MODEL.get(),
        device=TRANSCRIPTION_DEVICE.get(),
        compute_type=TRANSCRIPTION_COMPUTE_TYPE.get(),
    )

    samplerate = TRANSCRIPTION_SAMPLE_RATE.get()
    channels = 1
    dtype = "float32"
    beam_size = TRANSCRIPTION_BEAM_SIZE.get()
    use_vad = TRANSCRIPTION_VAD.get()
    language = TRANSCRIPTION_LANGUAGE.get()
    process_interval = TRANSCRIPTION_PROCESS_INTERVAL.get()
    context_seconds = TRANSCRIPTION_CONTEXT_SECONDS.get()
    block_seconds = TRANSCRIPTION_BLOCK_SECONDS.get()
    show_timestamps = TRANSCRIPTION_TIMESTAMPS.get()

    # Thread-safe queue for incoming audio blocks
    audio_q: queue.Queue[np.ndarray] = queue.Queue()

    # Rolling buffer (numpy) holding the last context_seconds of audio
    # Store as a Python list of small arrays; we'll concat when processing
    rolling: list[np.ndarray] = []
    rolling_samples_limit = int(context_seconds * samplerate)

    last_printed_end = 0.0  # seconds, wall-clock relative to rolling buffer start

    # Protect rolling buffer & last_printed_end access
    lock = threading.Lock()

    # When we started collecting audio, to map sample index -> seconds
    start_monotonic = time.monotonic()

    def audio_callback(indata, frames, time_info, status):
        if status:  # e.g., overflow/underflow info
            # Write to stderr so stdout stays clean for transcripts
            print(f"# audio status: {status}", file=sys.stderr, flush=True)
        # Ensure mono float32 at target samplerate
        if indata.ndim > 1:
            data = indata.mean(axis=1)
        else:
            data = indata
        audio_q.put(data.copy())

    # Background thread: consume audio blocks into rolling buffer
    def collector():
        nonlocal rolling
        while running.is_set():
            try:
                block = audio_q.get(timeout=0.2)
            except queue.Empty:
                continue
            with lock:
                rolling.append(block)
                # Trim to context window
                if len(rolling) > 1:
                    total = sum(len(x) for x in rolling)
                    while total > rolling_samples_limit and len(rolling) > 1:
                        popped = rolling.pop(0)
                        total -= len(popped)

    # Background thread: periodically transcribe the rolling buffer and print only new segments
    def transcriber():
        nonlocal last_printed_end
        next_time = time.monotonic()
        while running.is_set():
            now = time.monotonic()
            if now < next_time:
                time.sleep(0.05)
                continue
            next_time = now + process_interval

            with lock:
                if not rolling:
                    continue
                audio = np.concatenate(rolling, axis=0)

            if len(audio) == 0:
                continue

            # Transcribe current rolling buffer
            segments, info = model.transcribe(
                audio,
                language=language,
                beam_size=beam_size,
                vad_filter=use_vad,
            )

            # Print only segments beyond the last printed end time
            # segment.start/end are in seconds relative to the *start of the provided audio array*
            new_last_end = last_printed_end
            for seg in segments:
                # Small epsilon to avoid duplicates at boundaries
                if seg.start is None or seg.end is None:
                    text = seg.text.strip()
                    if text:
                        print(text, flush=True)
                    continue

                if seg.end <= last_printed_end + 1e-3:
                    continue  # already printed this (or earlier)

                text = seg.text.strip()
                if not text:
                    continue

                if show_timestamps:
                    # Print timestamps relative to current buffer
                    print(f"[{seg.start:7.2f} -> {seg.end:7.2f}] {text}", flush=True)
                else:
                    print(text, flush=True)

                # Track furthest end time we printed in this pass
                if seg.end > new_last_end:
                    new_last_end = seg.end

            # Update for the next round
            last_printed_end = new_last_end

    # Start audio stream
    blocksize = int(block_seconds * samplerate)
    running = threading.Event()
    running.set()

    try:
        collector_thread = threading.Thread(target=collector, daemon=True)
        transcriber_thread = threading.Thread(target=transcriber, daemon=True)
        collector_thread.start()
        transcriber_thread.start()

        with sd.InputStream(
            samplerate=samplerate,
            channels=channels,
            dtype=dtype,
            blocksize=blocksize,
            callback=audio_callback,
        ):
            print("# Recording… press Ctrl+C to stop.", file=sys.stderr, flush=True)
            while True:
                time.sleep(0.2)
    except KeyboardInterrupt:
        pass
    finally:
        running.clear()
        # Give threads a moment to finish
        time.sleep(0.3)


if __name__ == "__main__":
    main()
