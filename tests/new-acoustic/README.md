# Selector -6: Russian Zipformer on Android

The full [Alpha Cephei Russian Zipformer](https://k2-fsa.github.io/sherpa/onnx/pretrained_models/offline-transducer/zipformer-transducer-models.html#sherpa-onnx-zipformer-ru-2024-09-18-russian) has a 68,187,180-byte quantized encoder. Sherpa's documented [Russian NeMo CTC models](https://k2-fsa.github.io/sherpa/onnx/pretrained_models/offline-ctc/nemo/russian.html) are GigaAM derivatives. We chose Zipformer for an independent Russian acoustic family that fits the device, using the upstream int8 encoder and joiner with fp32 decoder. The weights plus tokens occupy 70,546,219 bytes. The backend uses sherpa's filterbank frontend, CPU (2 threads), modified beam search (4 paths), and token emissions to estimate word spans. It uses the same PCM chunk boundaries, Nemotron diarization, grouping and scorer as the control. Word end estimates are last token emission + 40 ms, clipped to the chunk.

## Reproduce (project root)

Set `ANDROID_HOME` or put adb on PATH. Requires Python 3.9+, curl, the project's Gradle/JDK setup, a debuggable emulator, and provisioned Nemotron compact diarizer files. Downloads only occur on the host with `--download`; the recognizer needs no Android network permission. `provision.py` checks SHA-256 for both release archives, the Java JAR, and each deployed model file, including on-device bytes. It stages both x86_64 and arm64-v8a JNI; only x86_64 has been exercised here.

```powershell
python tests/new-acoustic/provision.py --download
.\gradlew.bat --offline :app:installDebug :app:installDebugAndroidTest -PmanualNewAcoustic=true -PvoiceAbi=x86_64
python tests/new-acoustic/provision.py --push --serial emulator-5554
python tests/beam-android/run.py --widths -6 --dir build/beam-eval --serial emulator-5554
```

The Java binding and statically linked sherpa JNI runtime (v1.12.28) are only packaged in the opt-in instrumentation APK. The model resides in `no_backup/speech-compact-v2/zipformer-ru/`. Default production recognition remains GigaAM. The runner writes `android-width--6.json` and an `android-results.json` row; use a fresh fixture output directory to remeasure. Do not run independent imports concurrently on one emulator: the runner stages audio at a shared path.

## Verification performed

On `emulator-5554` (x86_64), the upstream `test_wavs/1.wav` completed a full `-6` import in 7.578 s, one detected speaker. The three segment spans were 0–4240, 4680–4720 and 4920–6600 ms. Text: «родион потапыч высчитывал каждый новый вершок углубления и давно определил про себя». This checks native inference, emission alignment and downstream diarization, not held-out WER.
