# GigaAM CTC projection fine-tune (local CPU)

**Keep the baseline.** Supervised head training improved the held-back telephone clips by 40 word errors, but added 243 errors on a separate mixed-domain recording. Both results used the exported graph, with the original decoder, vocabulary and LM.

| Evaluation | Reference words | Baseline S/D/I | Tuned S/D/I | WER before → after |
|---|---:|---:|---:|---:|
| 160 telephone clips, decoded individually | 1,095 | 276/23/353 | 302/125/185 | 59.54% → 55.89% |
| 200 mixed validation clips concatenated, full recognizer incl. chunking | 1,172 | 133/57/21 | 181/269/4 | 18.00% → 38.74% |

The head emits fewer extra words but loses many reference words. The first evaluation uses a previously studied dev split and does not establish broad improvement. No strength or epoch was selected on either evaluation set. Speaker or call disjointness is unknown. The external recording is a cached benchmark used by previous experiments, not a newly collected blind sample.

## Feasibility and method

Local hardware: Ryzen 7 5700X, ~32 GiB RAM, RTX 3050 (8 GiB). Installed PyTorch 2.10.0+cpu reports no CUDA. The workspace has a 224,893,347-byte GigaAM int8 CTC ONNX, FP32/int8 RNNT encoder exports and other models, but no native GigaAM CTC training checkpoint was found in `build` or `tests`. The CTC graph contains a dynamic-quantized 1×1 convolution. Its 257×768 matrix and bias can be recovered without rebuilding the encoder.

1. Read the pinned [telephone train cache](../phone-adapt/README.md): first 512 training rows (1,824.574 s); all 160 dev rows (585.84 s). Assert manifest, file hashes and unique audio IDs/PCM hashes. Cached output logits alone cannot supply these hidden activations; rerun the production Java frontend and instrument a temporary ONNX copy to expose the quantized encoder vector, scale and zero point at the projection input.
2. Dequantize activations and initialize a full linear projection from original weights. Maximum absolute difference between reconstructed and original log probabilities across all training clips: 0.0000191. Use frozen-baseline constrained Viterbi to choose tokenizations of the human references, verifying reconstruction for each target. Fit supervised CTC with Adam, seed 145, four fixed epochs, batch 16, LR 0.0003. Forward pass rounds the weights to the original uint8 grid; gradients update the underlying full matrix and bias.
3. Write the final rounded matrix and FP32 bias to the original initializers in a new graph. **179,394 / 197,376 matrix entries changed.** Restore just those two initializers in memory and assert the resulting protobuf equals the original model. The tap is not present at inference. Model/hash and loss details: [report.json](report.json).
4. Evaluate original and exported ONNX separately on all dev clips with the same Java production beam. Then hash-pin the resulting model and run both complete Java `-2` recognizers on the cached `build/strong-blind/holdout.wav` (475.99 s). Verify every constituent slice against its PCM digest and against all 1,184 phone-cache IDs/hashes. See [external.json](external.json).

## Reproduce (repo root, PowerShell)

Requires the caches named above, `build/model-alternative` CTC, vocab and LM, the existing desktop ORT 1.24.3 jar under `build/research`, JDK 17, Python 3.11 with NumPy 2.4.4, PyTorch 2.10.0+cpu and onnxruntime 1.24.3. ONNX 1.17.0 was installed only under the experiment's build directory. With dependencies present, both runs are offline.

```powershell
python -m pip install --target build/head-tune/deps --no-deps onnx==1.17.0
python -B tests/head-tune/run.py
python -B tests/head-tune/external.py
```

Standalone trained artifact: `build/head-tune/v3_e2e_ctc.head.int8.onnx`. Model binaries, audio, hypotheses and generated features stay under `build`; the baseline in `build/model-alternative` is never overwritten. These are desktop measurements, not device benchmarks.
