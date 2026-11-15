# Compact model installation

## Root cause

The emulator has ~890 MB available. The previous pinned FP32 bundle needs 1,290,898,608 bytes plus a 200 MiB reserve. Its storage guard correctly refused installation, but the generic error hid the actual reason. Network failures also discarded partially downloaded files, making large retries expensive.

## Fix

- GigaAM v3 E2E RNN-T uses the official repository INT8 encoder, with original FP32 decoder/joint and vocabulary.
- Nemotron uses the community quantized graph and its matching external weights, retaining original filenames.
- Total: 352,740,884 bytes. These are the same model families, not bit-identical FP32 weights; accuracy may differ.
- Separate private `speech-compact-v2` directory; no mixed versions or modification of account recordings.
- Every asset has pinned revision, expected bytes and SHA-256.
- Partial files persist across cancellation/network errors; validated HTTP 206 Range responses resume them. HTTP 200 restarts by truncating instead of appending duplicate data.
- Three immediate network attempts; a later manual retry resumes the partial file. No unbounded retries.
- Manifest-bound atomic ready marker only after every hash passes. Bad-hash partial files are removed; completed valid assets retained.
- Space errors include actual free space, outstanding bytes and 96 MiB reserve. No unrelated application/user data is removed.

## Design

Visible model-readiness card, local-mode badge, static microphone illustration, compact record/import actions, restrained blue accents. Artwork is not represented as a real waveform. Download shows determinate progress, pause retains data, and the error dialog surfaces the installer reason rather than a generic connection failure.

The earlier full-FP32 desktop limitations in `VALIDATION.md` describe the previous run, not verification of this compact release. Latest Android validation results are appended there when executed.
