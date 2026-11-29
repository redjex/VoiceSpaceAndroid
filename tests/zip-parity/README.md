# Android `-6` versus upstream sherpa-onnx, clip by clip

The wrapper returns the same words as the native Android decoder on all 200 clips. Windows and Android builds of upstream sherpa-onnx do not always return the same tokens.

| OpenSTT domain | Clips | Reference words | Upstream Windows WER | Android `-6` WER | Different token ID sequences / native texts |
|---|---:|---:|---:|---:|---:|
| Phone (`asr_calls_2_val`) | 100 | 537 | 138/537 = 25.70% | 140/537 = 26.07% | 9 / 9 |
| YouTube (`public_youtube700_val`) | 100 | 580 | 112/580 = 19.31% | 111/580 = 19.14% | 3 / 3 |
| Pooled | 200 | 1,117 | 250/1,117 = 22.38% | 251/1,117 = 22.47% | 12 / 12 |

There was one additional reference-word edit on Android overall (+0.09 percentage point). Differences can matter on individual clips: on YouTube `77b8c4d38afb.wav` the native outputs contain «мяч» (Windows) and «меч» (Android); on phone `6a8ada04abea.wav`, «салам алейкум» versus «алам алейкум». Native emission times rounded to milliseconds differed on 41 clips (31 with identical IDs). The cross-platform differences are already present **before** the Java word assembly. The assemble-and-join step exactly matched `getText().trim()` on all clips; sherpa emits a leading space for the first word. The test isolates a platform/runtime effect, not a particular ORT kernel or a proven cause for Zipformer's errors versus the human transcripts. No decoding correction was indicated.

## Method and scope

- All 200 previously selected clips from `build/beam-eval/clips.jsonl` (SHA-256 `afede221e8764967415799772bc6412fbe54cce3593260537aa0994a4843ca58`), each decoded in a new stream. Slice each original 16-kHz mono PCM16 payload by its half-open manifest offsets, excluding montage gaps; verify every slice's hash. Both paths convert signed PCM16 to float by dividing by 32768. Score edit distance separately per clip, then sum numerators and denominators. Normalize lowercase, `ё→е`, Unicode word runs excluding `_`.
- Official v1.12.28 Windows x64 Python wheel vs v1.12.28 Android x86_64 Java/JNI release (`emulator-5554`). Hash-check the same quantized encoder/joiner, FP32 decoder, and tokens using the frozen values in `tests/new-acoustic/provision.py`. CPU, two threads, modified beam, four paths, zero blank penalty, 80-dimensional sherpa features, zero dither, no LM, hotwords or rescoring. Each binding exposes piece strings; invert the same `tokens.txt` (restore the SentencePiece `▁` from spaces) to compare token IDs.
- `Probe.java` runs the actual `ZipformerRecognizer` source in ART using `app_process`; a passive observer captures the result of the same decode that generated the returned words. A second recognizer is configured directly with the upstream Java API and decodes the same float array, bypassing the wrapper. The probe uses its own `/data/local/tmp/voicespace-zip-parity` and never installs or replaces an APK. Schedule the emulator step outside timed paired benchmarks. This is a recognizer/assembly check, not end-to-end scoring of montage segmentation or diarization.

## Reproduce (Windows, project root)

Requires JDK 17, `ANDROID_HOME` with Android 35/build-tools 35.0.0 and adb, Python 3.11 with numpy, and the documented `build/beam-eval` fixture. Provision the pinned release files per `tests/new-acoustic/README.md` (host staging only; no app model push needed).

```powershell
python -m pip install --target build/zip-parity/reference sherpa-onnx==1.12.28
python tests/zip-parity/run.py reference
python tests/zip-parity/run.py android --serial emulator-5554
python tests/zip-parity/run.py score
```

`build/zip-parity/comparison.jsonl` records the source ID and PCM hash, normalized human reference, both native texts, piece strings, IDs and timestamps, directly decoded Android result, assembled word list and per-clip edit counts. `summary.json` aggregates the comparison. The scorer fails on same-runtime decode or assembly discrepancies; cross-platform differences remain visible rather than being treated as required golden outputs.
