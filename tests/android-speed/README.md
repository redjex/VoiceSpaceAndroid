# GigaAM recognizer speed on an Android runtime

Scope: `GigaAmRecognizer` only (session setup, encoder, RNNT predictor/joint loop). Selector 1 (production greedy RNNT).

**What was measured.** A private headless x86_64 emulator (API 37, `google_apis_playstore_ps16k`, serial `emulator-5556`,
own AVD directory under `build/android-speed/avd`). The recognizer ran under ART through `app_process` with the
`libonnxruntime.so` from the `onnxruntime-android:1.32.0` AAR and the pinned model files. That is the app's runtime and
native library, in a shell-uid process rather than the installed APK. **Nothing was measured on ARM hardware.**

Audio: `build/beam-eval/holdout.wav` (467.9 s) and `build/beam-blind/holdout.wav` (463.6 s), full length, a fresh
process and fresh sessions per run, schedule `base,opt,opt,base,base,opt,opt,base`. The host was shared with other
builds and benchmarks, so only medians with min–max are given.

| Emulator | Stage (both files, 931.5 s audio) | Before, median (min–max) | After, median (min–max) |
|---|---|---:|---:|
| 6 cores | recognize total | 85.4 s (81.8–91.6) | 63.4 s (57.9–65.0) |
| 6 cores | real-time factor | 0.092 | 0.068 |
| 6 cores | encoder `run` | 71.7 s | 50.1 s |
| 6 cores | predictor + joint incl. Java/JNI | 12.1 s | 11.7 s |
| 4 cores | recognize total | 76.2 s (71.7–82.4) | 74.7 s (71.8–78.4) |
| 4 cores | real-time factor | 0.082 | 0.080 |
| 4 cores | encoder `run` | 63.8 s | 64.2 s |
| 4 cores | predictor + joint incl. Java/JNI | 10.3 s | 8.7 s |
| either | session setup per recognizer | 1.3–2.4 s | 1.3–2.4 s (unchanged) |

n = 4 runs per arm and emulator configuration. Stage rows are sums of the two per-file medians.
Words and timestamps were byte-identical between before and after in every run.

Reading it: with 6 cores the encoder now gets 4 workers instead of 2 and the total drops by about a quarter, outside the
run-to-run spread. With 4 cores the worker count stays at 2 and the total moves by 2 %, inside the spread; only the
joint stage (reused tensors) is clearly lower there (7.5 s -> 6.1 s).

## Changes in `GigaAmRecognizer.java`

1. Encoder intra-op threads: `encoderThreads()` instead of a fixed 2. Cores above the slowest max-frequency cluster
   (all cores if uniform or unreadable), minus two for the system, clamped to 2..4.
2. Predictor and joint sessions use 1 intra-op thread. With 4 workers the joint took 1.13 s vs 0.65 s and the
   predictor 0.49 s vs 0.22 s per 120 s of audio (6-core emulator, n = 2 each).
3. Joint and predictor inputs/outputs are bound once to direct buffers and reused (`OrtSession.run` with pinned outputs)
   instead of creating and closing 2–3 tensors, a map and result arrays on each of ~37 calls per audio second.

## Tried and not kept (emulator, 60–120 s excerpts, see `build/android-speed/runs/`)

| Idea | Result |
|---|---|
| 3 or 4 encoder threads on a 4-core emulator | slower: 15.2 s and 22.5 s vs 13.0 s (2 threads); 1 thread 20.4 s |
| 5 encoder threads on 6 cores | 6.05 s vs 6.18 s (4 threads): inside noise |
| `session.intra_op.allow_spinning=0` | no gain at 2 threads; slower at 3 (8.0 s vs 7.2 s) |
| XNNPACK EP (present in the AAR: providers CPU, NNAPI, XNNPACK, WEBGPU) | not faster (encoder 4.7 s vs 4.0–4.1 s); the int8 encoder is dynamic-quantized (`MatMulInteger`/`ConvInteger`), which XNNPACK does not take |
| `ORT_ENABLE_BASIC` graph optimization | not faster and changed the transcript (158 vs 160 words on a 60 s excerpt) |
| `session.set_denormal_as_zero=1` | inside noise |
| Batching joint calls over frames | impossible with these weights: the joint graph has a fixed batch of 1 |
| NNAPI, cached optimized model | not tested |

## Not verified

- Real arm64 phones. The thread rule is chosen for big.LITTLE (stay off the slowest cluster) but the only evidence is
  from uniform x86_64 virtual cores. On a 2+6 phone it stays at 2 threads, as before.
- Heat and battery with 4 busy workers on long recordings, and live transcription while recording.
- The installed APK: the instrumented `tests/beam-android` import was not run with this change.

## Reproduce

```bash
# own emulator (never emulator-5554); AVD config lives in build/android-speed/avd, hw.cpu.ncore = 4 or 8 (guest shows 6)
ANDROID_AVD_HOME='F:\Project\VoiceSpace\build\android-speed\avd' E:/AndroidStudio/Sdk/emulator/emulator.exe \
  -avd vs_speed -port 5556 -no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect
# once: unzip the onnxruntime-android-1.32.0.aar into build/android-speed/ort, then push to /data/local/tmp/vs:
#   models/ (the four v3_e2e_rnnt files from build/research/models) and lib/ (ort/jni/x86_64/*.so)
python tests/android-speed/bench.py build base-prof --src build/android-speed/src/base --profile --patch build/android-speed/profile-base.patch --serial emulator-5556
python tests/android-speed/bench.py build opt-prof --profile --patch build/android-speed/profile-opt.patch --serial emulator-5556
python tests/android-speed/bench.py run final6 --schedule base-prof,opt-prof,opt-prof,base-prof,base-prof,opt-prof,opt-prof,base-prof --serial emulator-5556
python tests/android-speed/bench.py report final6      # final4 for the 4-core boot
E:/AndroidStudio/Sdk/platform-tools/adb.exe -s emulator-5556 emu kill
```

`build/android-speed/src/base` is the pre-change copy of the three sources; `--profile` adds stage counters to a
scratch copy only. Desktop accuracy: `python tests/decode-study/run.py spd-after --sets ...` then
`python tests/decode-study/score.py spd-base spd-after`.
