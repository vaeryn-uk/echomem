# Nomem

An AI organiser and assistant to help remember things, built on local-running technologies only.

## Scratch

* Needs [cudNN](https://developer.nvidia.com/cudnn) + [CUDA Toolkit](https://developer.nvidia.com/cuda-downloads) for
  GPU transcription.

```
python transcribe.py --model large-v3 --device cuda --compute-type float16  --timestamps --vad
```