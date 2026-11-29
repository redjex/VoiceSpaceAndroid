# Selector -7: large-v3-turbo Q5_0

Opt-in Android instrumentation backend for the multilingual Whisper large-v3-turbo model. The model is [ggerganov's Q5_0 conversion](https://huggingface.co/ggerganov/whisper.cpp/blob/98aa99a0a9db05ae2342309f5096248665f7cba3/ggml-large-v3-turbo-q5_0.bin); the CPU engine is [whisper.cpp v1.8.3](https://github.com/ggml-org/whisper.cpp/tree/2eeeba56e9edd762b4b38467bab96c2517163158). Provisioning verifies the source archive, the 574,041,195-byte model, and the final device model by SHA-256. Host downloads and generated libraries stay under `build/whisper-turbo`. Only the JNI library and bridge are packaged in the instrumentation APK. The model stays in app-private `no_backup/speech-compact-v2/whisper-turbo/`.

Decode settings: explicit Russian transcription, two CPU threads, greedy search, no temperature fallback and no previous chunk context. Whisper's estimated token times and split-on-word segments feed the existing grouping and speaker alignment. Input chunks and diarization match the standard import. Timing includes model load, ASR and diarization.

## Reproduce from project root

Python 3.11+, curl, `ANDROID_HOME`, SDK CMake 3.22.1, NDK 27.2.12479018 and a debuggable Android device with the existing compact diarizer and benchmark control files installed are required. The x86_64 build requires AVX2, FMA and F16C. Use `--build arm64-v8a` and matching `voiceAbi` for ARM (not device-tested). The push uses a reusable 16 MiB staging block; it checks `/data` free space before writing. Check that the device has enough remaining space for audio scratch and the planned experiment.

```powershell
python tests/whisper-turbo/provision.py --download --build x86_64
.\gradlew.bat --offline :app:installDebug :app:installDebugAndroidTest -PmanualWhisperTurbo=true -PvoiceAbi=x86_64
python tests/whisper-turbo/provision.py --push --serial emulator-5554
# Uses test_wavs/1.wav staged by tests/new-acoustic/provision.py
python tests/whisper-turbo/smoke.py --serial emulator-5554
```

The smoke runner and paired benchmark use the same device staging directory. Run them sequentially. The smoke WAV is public, separate from the blind fixture, and useful for checking native inference and alignment; its timing and text do not establish a held-out WER advantage.

On the 4,008,504 KiB x86_64 emulator the initial `MemAvailable` was 2,398,840 KiB. A sample during inference showed 783,142 KiB process PSS and 878,828 KiB RSS (one observation, not peak). `/data` had ~189 MiB free after provisioning; install the APK before pushing weights to avoid Android's low-storage install threshold. The library supports this emulator's 16 KiB page size.
