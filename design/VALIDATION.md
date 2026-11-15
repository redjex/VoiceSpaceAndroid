# Workspace validation — 2026-11-14

## Compact release: actual Android installation and inference passed

This supersedes the earlier FP32 end-to-end blocker below. Standard downloads now use the compact bundle described in `MODEL-INSTALLER.md`.

- Actual Android HTTPS download: **352,740,884 bytes**, all six SHA-256 checks passed, atomic readiness marker installed. No manual weight copying was used for this first successful installation.
- Actual `TranscriptionPipeline` execution with both compact engines passed on the x86_64 emulator. Input: locally synthesized Russian speech alternating Microsoft Irina Desktop / Anna / Irina, no user microphone or recordings. Output: nonempty Russian text, emission-based timestamps, two estimated speakers with labels returning to speaker 1 for the final voice.
- Example actual output: `280–920 [1] Привет.`, `8840–9520 [2] Добрый день.`, `14080–14880 [1] Отлично.` Recognition was imperfect: spoken «спикеров» became «стикеров». Synthetic success is not a real-human diarization benchmark.
- Installer tests passed on Android using tiny injected HTTP fixtures: full download, verified skip, 206 resume, ignored-Range restart, interrupted resume, corrupt SHA removal, invalid start/end ranges and HTTP 403. Real HTTPS installation was tested separately, not mocked.
- Final workspace instrumentation passed at normal settings and at 840×1700 / density 420 / font scale 2.0, then settings restored.
- `assembleDebug assembleDebugAndroidTest lintDebug` passed. Updated native design includes visible model setup and static microphone artwork. `previews/workspace-empty-v2.png` is an isolated empty-state preview, not a user library.
- Emulator APK update also hit Android's package-manager low-space reserve after model installation. A verified backup of only this session's downloaded encoder was temporarily staged on the host, that model file removed, x86_64-specific APK installed, and the identical encoder restored. All installed model hashes revalidated afterward. No recordings or unrelated apps/data removed. Future emulator builds can use `-PvoiceAbi=x86_64`; default APK retains ARM64 and x86_64.

Still unverified: broad real-human speech accuracy, actual overlapping-speaker quality and ARM64 memory/performance. Earlier Windows runtime failures below are unchanged and not required for the successful Android run.

## Passed

- Server-free launcher flow added after the server outage: actual `MainActivity` opens production `RecordingsActivity` with a separate local store, without constructing the authentication client. Latest build/lint and workspace instrumentation passed, including launcher routing and available recording/import actions. No microphone was activated by tests.

- `gradlew.bat assembleDebug assembleDebugAndroidTest lintDebug` after integration fixes.
- Both APKs installed on `emulator-5554`; workspace instrumentation passed after the latest build.
- Android ONNX Runtime 1.32.0 JNI initialization, PCM WAV recovery, atomic recording metadata, audio decoding and level/timing checks.
- Empty library, native actions/touch targets, recording timer, honest missing-model state, transcript fixture timestamps and speaker labels.
- Earlier small-screen run at 840×1700 / density 420 / font scale 2.0 passed; settings restored to physical size and font scale 1.0.
- Agent frontend/cache comparisons against independent public references (see engine comments); these do not establish model inference correctness.
- Six original FP32 model files downloaded under `build/research/models`; all pinned SHA-256 digests verified.

## End-to-end inference remains blocked

The emulator has approximately 890 MB free, below the ~1.29 GB weights plus operational reserve. No unrelated applications or user data were deleted.

Windows desktop harness compiles the actual Java engines with a desktop-only metadata stub. With ORT 1.32.0 it fails in native `OrtEnvironment.createHandle`, before model loading: access violation in `msvcp140.dll` / `onnxruntime.dll`. Diagnostic retry with host-only ORT 1.24.3 also fails loading its native DLL. Android dependency remains 1.32.0; this diagnostic did not change the app runtime. Logs: `build/research/host-test/logs/20261114-161240-711.log`, `20261114-161346-266.log`; crash report `hs_err_pid9120.log`.

Input `build/research/two-synthetic-voices.wav` was synthesized locally using installed Russian Windows voices (Microsoft Irina Desktop and Anna). No microphone/user recordings were used. No transcript or speaker result was obtained; even successful synthetic inference would not establish real-human diarization accuracy.

Required next validation: resolve Windows native runtime compatibility or use a test device with sufficient storage/RAM, run real speech and silence through both engines, compare manually annotated multi-speaker speech, then measure ARM64 memory, cancellation and execution time. Until then this is an implemented but not end-to-end-validated inference integration.

## UI evidence

- `previews/workspace-empty.png`: current empty-library screen.
- `previews/workspace-transcript-fixture.png`: explicitly labelled test fixture, not model output.
- `previews/workspace-empty-large-type.png`: earlier large-type run.

Native Java Views adapt shadcn's visual conventions; no React dependency or WebView. Pinterest public metadata was accessible, but reference images were not visually inspected. Sources and limitations are in `TRANSCRIPTION-UI.md` and `MODELS.md`.
