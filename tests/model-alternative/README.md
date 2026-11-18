# GigaAM v3 E2E CTC int8 candidate (selector `0`)

On the prior 200-clip OpenSTT beam fixture (467.899 s, 1,117 reference words), the desktop Java CTC backend made **220 edits: 132 substitutions, 64 deletions, 24 insertions; 19.70% WER**. The [desktop RNNT width-4 rank one](../oracle/README.md) scored 210 edits (18.80%). CTC did not beat beam. The [previous Android RNNT measurements](../beam-android/README.md) were 245 edits for greedy and 214 for beam. Do not compare desktop ASR-only time (24.32 s, RTF 0.052, one run) to full Android imports.

The 257-class CTC graph consumes `[1,64,T]` log-mels and int64 feature length and returns `[1,T',257]` log probabilities. Width `0` means frame argmax, merge adjacent repeated IDs, then remove blanks (`256`); no RNNT predictor, joint, blank bias, or LM. Shared Java frontend, low-energy chunk cuts and 40 ms emission-based word spans feed the usual speaker alignment. The app defaults to RNNT greedy. No asset download occurs inside the app for this candidate.

## Reproduction (PowerShell, project root)

```powershell
# Download only with network approval; omit -Download for already staged assets.
.\tests\model-alternative\provision.ps1 -Download
# OpenJDK 17 on PATH, Python 3, desktop ORT 1.24.3 jar in build/research.
python tests/model-alternative/benchmark.py
# Debug emulator; requires the existing compact Nemotron graph + external data.
.\gradlew.bat --offline :app:installDebug :app:installDebugAndroidTest -PmanualBeamCheck=true -PvoiceAbi=x86_64
.\tests\model-alternative\provision.ps1 -Push -Serial emulator-5554
python tests/beam-android/run.py --widths 0 --dir build/beam-eval --serial emulator-5554
```

The provisioning script pins upstream `istupakov/gigaam-v3-onnx` revision `322c3b29492673eb7d0b434bfa9dfb8653e34d02` and verifies both SHA-256s locally and after device staging. Keep `v3_e2e_ctc.int8.onnx` (224,893,347 bytes) and `v3_e2e_ctc_vocab.txt` (2,007 bytes) together under `build/model-alternative/`, or `no_backup/speech-compact-v2/` on the debug device. It leaves the RNNT assets available for paired runs.

`benchmark.py` reads the joined WAV without clip-boundary resets; it checks emission spans, then scores one alignment with the existing beam normalization. The raw hypothesis, input hashes, timing and edit counts go under `build/model-alternative/bench`. Android full-import outputs go under the specified fixture directory. Use `tests/evaluation/beam_holdout.py` to rebuild the prior fixture from cached OpenSTT archives if needed.
