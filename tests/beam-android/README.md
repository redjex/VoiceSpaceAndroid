# Android greedy vs. beam import check

This opt-in instrumentation runs the same WAV through `TranscriptionPipeline.process` twice: GigaAM width 1 (greedy), then width 4. Each invocation starts in a fresh target process. The device timer wraps the pipeline call: Android media decoding to scratch PCM, loading and running both models, assigning speakers to words, grouping the transcript and scratch cleanup. It excludes APK launch, file transfer, report serialization and scoring. A partial result (`speaker_error` or `no_speech`) fails the run.

## Measured output — 2026-11-18

Both imports completed on the Android 17 x86_64 emulator (`CP21.260330.012/15545953`). Both used the identical hash-verified 467.899 s WAV (`c00440568e8eedc074ac2b0d5606f8e3e4a69530abb12fd7b62939b947bf182d`) and 1,117-word reference (`3359a15b00bc58129b5d680f915433384c6f8f24fab12ffc7bd30d367ea56343`).

| Decoder | WER | Sub / del / ins | Edits | Full import (s) | Real-time factor | Output segments |
|---|---:|---:|---:|---:|---:|---:|
| Greedy (1) | 21.93% | 97 / 132 / 16 | 245 | 67.676 | 0.145 | 261 |
| Beam (4) | 19.16% | 96 / 99 / 19 | 214 | 148.163 | 0.317 | 272 |

Width 4 made 31 fewer word edits (2.78 percentage points lower WER), mainly by reducing deletions. It took 80.49 s longer, or 2.19× the greedy time. The WAV alternates 100 OpenSTT call clips and 100 YouTube clips with 250 ms gaps. It is a montage, not one conversation: both runs estimated eight speakers (the model limit), which cannot be treated as ground truth. These are single measurements on an emulator, not latency estimates for a phone. Full outputs from this run: [`android-results.json`](../../build/beam-eval/android-results.json), [greedy aligned transcript](../../build/beam-eval/android-width-1.json), [beam aligned transcript](../../build/beam-eval/android-width-4.json).

## Reproduce

Use a debuggable x86_64 emulator, with the app's six compact model files already installed in `no_backup/speech-compact-v2/` (int8 GigaAM encoder, decoder, joint, vocabulary, quantized Nemotron graph and its external data). Put `holdout.wav` and its UTF-8 `reference.txt` under `build/beam-eval/`. From the project root:

```powershell
.\gradlew.bat :app:installDebug :app:installDebugAndroidTest -PmanualBeamCheck=true -PvoiceAbi=x86_64
python tests/beam-android/run.py --serial emulator-5554
```

`--dir` overrides the input/output directory. `android-width-{1,4}.json` contains the actual aligned segments and elapsed nanoseconds; `android-results.json` records the emulator fingerprint, input hashes, edit counts, WER and real-time factor (elapsed / audio duration). WER uses `tests/evaluation/asr_edits.py`: lowercase alphanumeric words, ё→е, no punctuation or speaker labels, single Levenshtein alignment across the whole recording. Speaker counts are model estimates; WER does not measure diarization accuracy. One fixed-order timing per width is a spot measurement; OS caches, thermal state and host load can vary.
