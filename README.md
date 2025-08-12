# Nomem

An AI organiser and assistant to help remember things, built on technologies that run locally.

A decent GPU is recommended.

## Configuration

Configuration values are managed by `server/config.py`. Each setting is a
``ConfigVar`` that can draw its value from, in order of precedence:

1. Command line flags, e.g. `--transcription.model=small`
2. Environment variables prefixed with `NOMEM_`, e.g. `NOMEM_TRANSCRIPTION_MODEL=small`
3. A `nomem.yaml` file in the current directory:

```yaml
transcription:
  model: small
```

Config variables are imported and resolved at runtime:

```python
from server.config import TRANSCRIPTION_MODEL
model = TRANSCRIPTION_MODEL.get()
```

## Scratch

* Needs [cudNN](https://developer.nvidia.com/cudnn) + [CUDA Toolkit](https://developer.nvidia.com/cuda-downloads) for
  GPU transcription.

```
python transcribe.py --transcription.model large-v3 --transcription.device cuda \
    --transcription.compute_type float16 --transcription.timestamps --transcription.vad
```
