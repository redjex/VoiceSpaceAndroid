# Local speech pipeline regression pass

## Changes

- Native 16 kHz PCM bypasses the sinc resampler, preserving the microphone samples
  exactly and avoiding 32 filter taps per sample. Other rates retain antialiased
  resampling. Invalid float PCM and incomplete interleaved frames fail explicitly.
- Both mel frontends evaluate only the nonzero support of each triangular filter.
  Coefficients, FFT, accumulation order and model contracts are unchanged.
- Word-to-speaker assignment sweeps time-ordered turns rather than scanning the
  complete turn list twice per word. Adjacent speaker turns no longer imply
  simultaneous speech. Multi-speaker labels require actual temporal intersection.
- Brief turns are no longer discarded by a blanket 250 ms cutoff. Speaker counts
  reflect channels assigned to recognized words rather than unrelated activity.
- Word timestamps remain encoder-emission estimates; this does not add forced
  alignment or change either model's decoding/cache policy.

## Verification (2026-11-15)

`assembleDebug` and debug instrumentation compilation/packaging succeeded offline
with `-PvoiceAbi=arm64-v8a`; both APKs installed using `adb install -r`.

```sh
adb shell am instrument -w -e speech_regression true \
  com.voicespace.app.test/com.voicespace.app.DesignSmokeTest
```

**PASS on the running ARM64 Android emulator:** sequential hand-off, simultaneous
speakers, short replies, gaps, shared emission timestamps, 20,000 fragmented turns,
bit-exact 16 kHz PCM, 48 kHz resample duration/gain, nonfinite PCM rejection, and
bit-exact sparse-versus-full-bin mel frontend parity.

Other checks attempted:

- `lintDebug --offline` blocked by missing cached `lint-gradle:31.13.2`.
- `engine_models` could not decode its absent external fixture
  `two-synthetic-voices.wav` (`Failed to instantiate extractor`); no new full-model
  quality or runtime claim is made.
- Existing `workspace` instrumentation fails its home-screen model-setup visibility
  assertion at `WorkspaceChecks.java:36`, outside the changed speech pipeline.

### Follow-up: real audio fixture restored

`engine_models` now defaults to `podcast-clip.wav` in external app files, accepts
`-e audio_path PATH`, and writes `podcast-inference-report.json` beside the default
fixture. Push the workspace's actual podcast clip before running:

```sh
.android-sdk/platform-tools/adb push artifacts/podcast-clip.wav /sdcard/Android/data/com.voicespace.app/files/podcast-clip.wav
.android-sdk/platform-tools/adb shell am instrument -w -e engine_models true com.voicespace.app.test/com.voicespace.app.DesignSmokeTest
.android-sdk/platform-tools/adb pull /sdcard/Android/data/com.voicespace.app/files/podcast-inference-report.json artifacts/android/podcast-inference-report.json
```

Actual full local GigaAM + Nemotron run: **4.932 seconds for 45 seconds of audio**,
11 transcript segments, two speaker labels. All exported timestamps are positive
length, chronological, and within the clip. This is an ARM64 emulator measurement,
not a physical phone benchmark or accuracy result. The English source produces
visibly corrupted words on this ASR configuration. A human-checked transcript and
speaker timeline are still required for WER/DER; neither is invented from model output.

No recordings, model files, or app data were deleted. Frontend operation-count
reductions are not a measured full-pipeline latency benchmark.
