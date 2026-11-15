# Speech models: installed Memento investigation

Investigated 2026-11-14. **Recommendation: GigaAM v3 E2E RNN-T + Nemotron-3-Diarization using ONNX Runtime Android Java CPU.** These are the model families explicitly referenced by both installed APKs, not Whisper + pyannote. Model identity is verified statically; successful inference, performance, and the user's currently selected/downloaded model are **not** verified.

## Scope and local evidence

Only installed package APKs, their compiled constants/assets, and public websites/model metadata were inspected. No app-private storage, recordings, transcripts, preferences, account data, tokens, or network traffic were read. No app code was modified; no large model weights were downloaded.

`adb` used: `E:\AndroidStudio\Sdk\platform-tools\adb.exe`; device `emulator-5554` (`sdk_gphone16k_x86_64`). APKs pulled using `pm path` + `adb pull` into `build/research/`:

| Package | Local APK | Bytes | SHA-256 |
|---|---|---:|---|
| `app.memento.mobile` | `memento.apk` | 27,248,093 | `2e208c56dd13d84d8322c5c24a428fb22e591ab4bb4875ea0fe82fa5502a4598` |
| `app.memento.mobile.preview` | `memento-preview.apk` | 27,073,231 | `bf8500a06a46caf37175c09a968617d19a61373841ed39717028a8d2bd0e1ae3` |

Stable APK manifest: version `1.0.12` / code `111`, min SDK 26, target SDK 34, debuggable. Both APK ZIPs contain **only `arm64-v8a` native libraries**, `libonnxruntime.so` and `libonnxruntime4j_jni.so`. This does not demonstrate native x86_64 inference; emulator ARM translation may be involved.

Both DEX string tables contain:

- `GigaAM v3 (RU)`, `gigaam-v3-e2e-rnnt-fp32`, `v3_e2e_rnnt_encoder.onnx`, `v3_e2e_rnnt_decoder.onnx`, `v3_e2e_rnnt_joint.onnx`, `v3_e2e_rnnt_vocab.txt`.
- `https://huggingface.co/istupakov/gigaam-v3-onnx/resolve/` and `322c3b29492673eb7d0b434bfa9dfb8653e34d02`. The public HF API confirms this is a valid revision of that repository. Associating this revision with the constructed ASR URL is a strong inference from constants, not a traced request.
- ASR mirror base `https://obs.ru-moscow-1.hc.sbercloud.ru/d-ssdev-crowd/function_descriptions/memento/models/gigaam-v3/` (present in APK; availability and mirror byte identity not tested).
- `Nemotron 3 diarization`, `https://huggingface.co/onnx-community/Nemotron-3-Diarization-ONNX/resolve/main`, `/onnx/model.onnx`, `/onnx/model.onnx_data`.
- Native application classes `Asr`, `Models`, `Diarization`, and bridge events for download/progress/results. `whisperModel` also occurs in shared UI/bridge strings; this alone does **not** establish Whisper inference.

Both `assets/models/meta.json` files explicitly state:

```text
model = nvidia/Nemotron-3-Diarization
revision = f667ed73aee57d40cc39428eb768b4fd87a0a29e
n_spk = 8; d_model = 512; subsampling = 8
chunk_len = 340; chunk_right_context = 40; chunk_left_context = 0
fifo_len = 40; spkcache_len = 264; spkcache_update_period = 300
pred_score_threshold = 0.25; sil_threshold = 0.2
frontend = 16kHz, FFT512, win400, hop160, 128 mels,
           preemphasis0.97, center=true, constant padding, no normalization
```

APK assets include mel filters, windows, silence embedding, but **no ASR/diarization ONNX weights**. The metadata's revision refers to the upstream NVIDIA checkpoint, not necessarily the ONNX conversion commit. Small evidence extracts: `build/research/memento.apk.strings.txt`, `memento-preview.apk.strings.txt`. Raw APKs/extracted proprietary UI are research inputs only, not redistributable application components.

## Public files and download sizes

Repository tree API metadata verified the filenames/sizes below on current `main`; no weight download was necessary. Pin the selected repository revision and SHA-256 before production use. Sizes may differ at historical revisions.

### ASR: GigaAM v3 E2E RNN-T

Public pinned base (revision found in APK):

`https://huggingface.co/istupakov/gigaam-v3-onnx/resolve/322c3b29492673eb7d0b434bfa9dfb8653e34d02/`

Append each filename:

| File | Current-main bytes |
|---|---:|
| `v3_e2e_rnnt_encoder.onnx` | 885,084,534 |
| `v3_e2e_rnnt_decoder.onnx` | 4,599,910 |
| `v3_e2e_rnnt_joint.onnx` | 2,712,896 |
| `v3_e2e_rnnt_vocab.txt` | 13,354 |

Total approximately **892 MB decimal**. Public smaller alternatives in the same repository: `v3_e2e_rnnt_encoder.int8.onnx` (224,570,477), `v3_e2e_rnnt_decoder.int8.onnx` (1,159,170), `v3_e2e_rnnt_joint.int8.onnx` (687,791), same vocab: approximately **226 MB**. INT8 is an implementable candidate but **not the FP32 variant identified in the APK**, and CPU kernel compatibility/accuracy need testing.

The public YAML specifies 16 kHz, 64-bin HTK mel frontend, FFT/window 320, hop 160, `center=false`, subsampling factor 4, 320-dimensional decoder state, 1025 output classes. Do not reuse Nemotron's different frontend. E2E supports Russian punctuation and text normalization. Reference short-form API is limited to 25 s; use VAD/overlapping bounded chunks for long recordings rather than passing a whole meeting into one encoder invocation.

### Diarization: Nemotron 3 ONNX

Actual base string plus path constants reconstruct these public URLs:

- https://huggingface.co/onnx-community/Nemotron-3-Diarization-ONNX/resolve/main/onnx/model.onnx — 303,466 bytes.
- https://huggingface.co/onnx-community/Nemotron-3-Diarization-ONNX/resolve/main/onnx/model.onnx_data — 398,184,448 bytes.

Approximately **398 MB** total. Both files are required, colocated with original basenames; create the Java ORT session from a filesystem path so external data resolves correctly. Current repository additionally offers `model_quantized.onnx` + `_data` (~121 MB), `model_q4.onnx` + `_data` (~83 MB), and FP16 (~200 MB). These are **not verified Memento selections**; do not assume quantized/contrib ops or FP16 are suitable on both Android CPU ABIs.

Nemotron outputs activity probabilities for eight arrival-ordered speaker channels. The active channels yield an **automatic estimated speaker count, up to eight**, with no user-supplied count required. Count is imperfect and threshold-dependent; this is diarization, not real-name identity or persistent biometric recognition. Multiple channels can be active during overlap. Public output resolution is 10 ms; encoder/cache steps are 80 ms. APK `340+40` configuration means **30.4 s input-buffer latency**, excluding compute, so it is suitable for offline/after-recording processing rather than instant live speaker labels. Streaming requires correct FIFO/AOSC maintenance, not independent window resets.

## Licensing

- **GigaAM upstream and istupakov ONNX conversion: MIT**. Retain copyright/license notices. [Upstream](https://github.com/salute-developers/GigaAM), [conversion card](https://huggingface.co/istupakov/gigaam-v3-onnx), [conversion license](https://huggingface.co/istupakov/gigaam-v3-onnx/blob/main/LICENSE.txt).
- **Nemotron weights and ONNX conversion: OpenMDW-1.1**, not MIT/Apache. Public cards explicitly permit commercial/noncommercial use. Redistribution requires the agreement and applicable copyright/origin notices; agreement includes litigation-termination terms and places third-party-rights/consent due diligence on the integrator. Describe as open-weight with its specific license, not an unqualified assertion of OSI-approved open-source status. [Upstream card](https://huggingface.co/nvidia/Nemotron-3-Diarization), [conversion card](https://huggingface.co/onnx-community/Nemotron-3-Diarization-ONNX), [license text](https://openmdw.ai/license/1-1/).
- **ONNX Runtime: MIT** ([license](https://github.com/microsoft/onnxruntime/blob/main/LICENSE)). Licenses of any copied preprocessing/reference code must also be retained. The Memento application's own code/assets have **not** been established as open source; implement from public references instead of copying its implementation.

## Implementable Android Java approach

1. Use official `com.microsoft.onnxruntime:onnxruntime-android` with CPU execution and explicitly package **arm64-v8a and x86_64**. Check the chosen AAR actually includes both JNI ABIs; use a compatible current release, not Memento's ARM-only libraries. [Java integration](https://onnxruntime.ai/docs/get-started/with-java.html), [Android build/ABI and R8 instructions](https://onnxruntime.ai/docs/build/android.html). The emulator reports a 16 KB-page-size image: also validate JNI ELF alignment/loading on that image.
2. Decode/import audio with Android APIs, downmix/resample to mono 16 kHz, and keep absolute recording offsets. Download weights on explicit user request into app-private model storage with atomic completion, hashes, cancel/retry and available-space checks. FP32 pair totals approximately **1.29 GB**, before temporary files/runtime RAM; keep weights out of the base APK.
3. Implement GigaAM frontend and greedy RNN-T encoder/decoder/joint loop using public reference signatures. Preserve emitted token frame indices; group vocabulary subwords into words. Subsampling gives ~40 ms emission steps, **not guaranteed exact word boundaries**. Use the upstream timestamp/alignment reference or forced alignment if accurate word end times are required; never distribute words evenly across a segment and call them model timestamps.
4. Implement Nemotron's correct frontend and exported graph contract/cache handling from public references. Smooth/threshold channel probabilities into `(speakerId,start,end)` turns; compute count from meaningful-duration active speakers, not the constant eight output slots. Retain overlap and permit manual correction.
5. Assign word spans to speaker turns by temporal overlap; split display segments at speaker changes and use `unknown`/overlap where ambiguous. Persist times and stable per-recording speaker IDs; rename labels separately.
6. Run inference off the UI thread, sequentially if needed to limit memory, with progress/cancellation and proper tensor/session closure. First validate against public/consented Russian 1/2/3-speaker audio, silence, short clips, overlap, and >25 s recordings on native x86_64 and a physical ARM64 phone. Benchmark RAM, real-time factor, thermals and interruption recovery.

Public implementation reference: [onnx-asr GigaAM adapters](https://github.com/istupakov/onnx-asr/blob/main/src/onnx_asr/models/gigaam.py). Official GigaAM README documents word timestamps and ONNX inference; its default Python long-form path uses gated pyannote segmentation, but **that dependency is not intrinsic to GigaAM** and need not be included in an Android custom chunking pipeline. NVIDIA also links [NeMo-Speech.cpp](https://github.com/NVIDIA/NeMo-Speech.cpp); its Android packaging has not been evaluated here.

## Remaining blockers / confidence limits

- No downloaded weight identity, actual installed selection, successful inference, quality or speed was verified. Static constants show supported/configured models, not a runtime trace. Public `main` may drift from the APK frontend/export expectations.
- Exact Nemotron ONNX inputs/outputs/opset/cache contract must be inspected before coding against this conversion; the upstream NeMo API is not automatically its ONNX signature. Downloading the small graph only is enough to inspect schema, without its ~398 MB weights.
- Java needs real frontend, transducer decoding and diarization state/postprocessing; adding the ORT dependency alone does not implement the feature. x86_64/ARM64 CPU support is feasible in ORT, but **these particular graphs on both Android ABIs remain untested**. NVIDIA's published GPU speed figures do not predict phone CPU performance.
- Speaker count is capped at eight and not exact; Russian-specific diarization accuracy has not been established. ASR emission timestamps require calibration/alignment. Memento-equivalent output cannot be promised from model names alone.
- Recommended rollout: first offline FP32 parity proof on short public audio, then tested INT8 ASR + quantized diarization as an optional mobile profile. If full offline parity is too costly, an explicitly opt-in server pipeline can use the same families, but must not be silently substituted or upload recordings without consent.

Metadata sources: [ASR tree API](https://huggingface.co/api/models/istupakov/gigaam-v3-onnx/tree/main?recursive=true), [diarization tree API](https://huggingface.co/api/models/onnx-community/Nemotron-3-Diarization-ONNX/tree/main?recursive=true), [GigaAM E2E YAML](https://huggingface.co/istupakov/gigaam-v3-onnx/blob/main/v3_e2e_rnnt.yaml), [Nemotron ONNX config](https://huggingface.co/onnx-community/Nemotron-3-Diarization-ONNX/blob/main/config.json). All accessed 2026-11-14.
