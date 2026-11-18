# Nemotron CPU regression checks

From the repository root, with JDK 17, Python 3.11+, numpy and onnxruntime. Set `$model` to a directory containing the pinned `model_quantized.onnx` and `_data` sidecar from `server/deploy/models.manifest`; set `$ort` to the desktop `com.microsoft.onnxruntime:onnxruntime:1.24.3` jar. No network access is used by these tests.

```powershell
$out = (New-Item -Force -ItemType Directory build/nemotron-checks).FullName
javac -cp $ort -d $out app/src/main/java/com/voicespace/app/Nemotron*.java tests/nemotron/Nemotron*.java
java -cp $out com.voicespace.app.NemotronFrontendCheck
python tests/nemotron/NemotronModelCheck.py "$model/model_quantized.onnx"
java -cp "$out;$ort" com.voicespace.app.NemotronTurnsCheck $model
```

Optionally append a mono 16 kHz PCM16 WAV path to the last command. It repeats/truncates the waveform to 27.2 seconds and tests the chunk boundary and adjacent durations. For A/B comparisons compile the original production sources into a separate output directory and pass `-Dbaseline=true` before `-cp` for that run. Compare printed turns (channel, onset, offset) as well as elapsed times. Timing excludes model load. This checks regression, not diarization accuracy against human labels.

To compare the streaming file overload with the array overload, run the following with a signed PCM16LE mono 16 kHz speech WAV. The repeated fixture must contain detectable speech between 54.4 and 55.4 seconds. The check compares chunk features bit-for-bit, progress, speaker IDs, and recording-global turn times across two cache updates. It also covers empty, sub-frame, exact chunk-boundary, and malformed odd-byte files.

```powershell
java -Xmx128m -cp "$out;$ort" com.voicespace.app.NemotronStreamingCheck $model $speechWav
```
