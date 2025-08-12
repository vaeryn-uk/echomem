#!/usr/bin/env python3
import argparse
import queue
import sys
import threading
import time
import numpy as np
import sounddevice as sd
from faster_whisper import WhisperModel

def parse_args():
    p = argparse.ArgumentParser(
        description="Record from mic and transcribe to stdout using Faster-Whisper."
    )
    p.add_argument("--model", default="small", help="Model size or path (e.g., tiny, base, small, medium, large-v3).")
    p.add_argument("--device", default="auto", help="Device: auto, cpu, cuda, or specific GPU id.")
    p.add_argument("--compute-type", default="auto", help="Compute type: auto, int8, int8_float16, float16, float32.")
    p.add_argument("--language", default=None, help="Force language code (e.g., en, fr). Default: auto-detect.")
    p.add_argument("--beam-size", type=int, default=1, help="Beam size (1 = greedy).")
    p.add_argument("--vad", action="store_true", help="Enable VAD filtering.")
    p.add_argument("--sample-rate", type=int, default=16000, help="Capture sample rate (Hz).")
    p.add_argument("--block-seconds", type=float, default=0.5, help="Audio block size pulled from the mic.")
    p.add_argument("--process-interval", type=float, default=5.0, help="How often (s) to run transcription.")
    p.add_argument("--context-seconds", type=float, default=120.0, help="Keep this much recent audio for context.")
    p.add_argument("--timestamps", action="store_true", help="Print timestamps with each segment.")
    return p.parse_args()

def main():
    args = parse_args()

    # Initialize model
    model = WhisperModel(
        args.model,
        device=args.device,
        compute_type=args.compute_type
    )

    samplerate = args.sample_rate
    channels = 1
    dtype = "float32"

    # Thread-safe queue for incoming audio blocks
    audio_q = queue.Queue()

    # Rolling buffer (numpy) holding the last context_seconds of audio
    # Store as a Python list of small arrays; we'll concat when processing
    rolling = []
    rolling_samples_limit = int(args.context_seconds * samplerate)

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
            next_time = now + args.process_interval

            with lock:
                if not rolling:
                    continue
                audio = np.concatenate(rolling, axis=0)

            if len(audio) == 0:
                continue

            # Transcribe current rolling buffer
            # Note: Faster-Whisper accepts numpy float32 mono arrays with sampling_rate
            segments, info = model.transcribe(
                audio,
                language=args.language,
                beam_size=args.beam_size,
                vad_filter=args.vad,
                # You can tune these further if desired:
                # temperature=0.0,
                # no_speech_threshold=0.6,
                # log_prob_threshold=-1.0,
            )

            # Print only segments beyond the last printed end time
            # segment.start/end are in seconds relative to the *start of the provided audio array*
            new_last_end = last_printed_end
            for seg in segments:
                # Small epsilon to avoid duplicates at boundaries
                if seg.start is None or seg.end is None:
                    # Shouldn't happen normally, but guard anyway
                    text = seg.text.strip()
                    if text:
                        print(text, flush=True)
                    continue

                if seg.end <= last_printed_end + 1e-3:
                    continue  # already printed this (or earlier)

                text = seg.text.strip()
                if not text:
                    continue

                if args.timestamps:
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
    blocksize = int(args.block_seconds * samplerate)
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