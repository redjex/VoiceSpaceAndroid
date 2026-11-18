# Android greedy vs. beam import check

## Disjoint blind comparison

From the project root, run `python tests/evaluation/beam_holdout.py` to regenerate the original fixture if missing, then `python tests/evaluation/beam_holdout.py --blind`. Using the same cached archives, this excludes all 200 prior validation clips and all 200 clips in the original beam montage by ID and SHA-256 of decoded PCM. It selects the first 100 remaining eligible clips in each split in manifest-path hash order, without consulting decoder output. Clip-disjoint does not imply speaker-, show-, or training-disjoint.

Frozen blind input in `build/beam-blind/`: 200 clips, 463.583875 s, 1,153 reference words. SHA-256: WAV `54f362323ebe27af6ea76ab12aa9c95311c83b5de8917a432b34a1c298747d52`, reference `3aec8e3ed2a6197ea7eb667b1fbfb82919a18443fcdca79fb2210643adc20865`, clip manifest `cc86bdc612162dafcf4787d6d330af6459120e639199b967789f801bd7f99502`.

Install the harness as below and run `python tests/beam-android/run.py --dir build/beam-blind --widths 1 4`. After installing the candidate APK and width-0-enabled test APK, use `--widths 0` with the same directory. The runner skips measured widths, appends new scores to `android-results.json`, and retains individual transcripts. To reproduce timing independently, copy only the WAV and reference to a fresh directory. Baseline installed app/test APK hashes: `0cf81f3f063e6ccbc79c48551c144e6607e2519bc4ffe4526361209ba58c1d60` / `9e3f6d988b36ebde49d7b69d69e1015e66bf6cf4d126beb5b040943580017db5`.

This opt-in instrumentation runs the same WAV through `TranscriptionPipeline.process` twice: GigaAM width 1 (greedy), then width 4. Each invocation starts in a fresh target process. The device timer wraps the pipeline call: Android media decoding to scratch PCM, loading and running both models, assigning speakers to words, grouping the transcript and scratch cleanup. It excludes APK launch, file transfer, report serialization and scoring. A partial result (`speaker_error` or `no_speech`) fails the run.

| Blind run | WER | Sub / del / ins | Full pipeline (s) | RTF |
|---|---:|---:|---:|---:|
| Greedy (1) | 23.94% | 126 / 136 / 14 | 71.174 | 0.154 |
| Beam (4) | 21.51% | 121 / 109 / 18 | 157.428 | 0.340 |
| CTC candidate (0) | 19.77% | 156 / 53 / 19 | 65.155 | 0.141 |

Post-benchmark debug-app smoke check: launching `.MainActivity` with `adb shell am start -W` returned `Status: ok` (cold launch, 941 ms); `dumpsys activity activities` confirmed `.OnboardingActivity` was resumed. This checks normal app startup separately from the instrumentation imports.

Selector 0 switches to the int8 CTC model rather than changing RNNT beam width. Copy `v3_e2e_ctc.int8.onnx` (SHA-256 `2e3fcb7a7b66030336fd10c2fcfb033bd1dc7e1bf238fe5cfd83b1d0cfc9d28e`) and `v3_e2e_ctc_vocab.txt` (`142de7570b3de5b3035ce111a89c228e80e6085273731d944093ddf24fa539cd`) from `build/model-alternative/` into the same private model directory before its run. Compared with width 4 it made 20 fewer edits (228 vs 248), with fewer deletions despite more substitutions. Its measured import was 92.273 s shorter.

On this blind fixture width 4 reduced errors from 276 to 248 (2.43 percentage points lower WER) and took 2.21× the full-pipeline time. Each width was measured once on the same Android 17 x86_64 emulator. [Blind results JSON](../../build/beam-blind/android-results.json).

## Original fixture measured output — 2026-11-18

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
