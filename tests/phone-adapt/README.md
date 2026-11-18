# Russian telephone acoustic adapter (`-4`)

**Android:** install `ru-phone-ctc.adapter` alongside the three existing `-2` model files. The artifact in this directory is the trained model, not a placeholder. `-4` keeps the `-2` standard cuts, 8-prefix/12-token beam, character LM and word bonus. Only the frame acoustic scores change. A missing or malformed adapter fails loading; `-2` has no adapter dependency.

## Data and freeze protocol

Source: [Malecc/asr_public_phone_calls_2](https://huggingface.co/datasets/Malecc/asr_public_phone_calls_2), revision `b5fc77f6f717706e9d5e6f931ec5133465e14a78`, first train shard (4,336 rows; 495,300,079 bytes). Only that train shard was downloaded. `prepare.py` checks its SHA-256 before reading. It takes the first qualifying mono Russian-script 0.4–15 s utterances in shard order, deduplicates by PCM hash and filename, and assigns development clips by PCM hash modulo eight. Caps: 1,024 train, 160 dev. The development set is clip-disjoint; hashed clip IDs do not establish speaker/call disjointness. No publisher validation or test data is used here. Source redistribution rights are not specified by the mirror's README; raw audio is not included here.

The production Java frontend and int8 encoder produce cached log-probabilities. For each human transcript, constrained Viterbi chooses a CTC-compatible tokenization under the frozen acoustics, permitting case variants and optional terminal punctuation. The adapter uses 257 residual scales and 257 biases: `log_softmax(x*(1+delta)+bias)`. Adam fits these to supervised PyTorch CTC loss over train clips only. Of eight epochs, choose minimum mean per-utterance target-length-normalized CTC loss on held-back TRAIN clips. Freeze the binary and hashes before running a new external test. No encoder or language-model weights are changed. The separate beam WER uses all dev clips and repository word normalization.

The frozen checkpoint is epoch 8. After choosing the epoch by CTC loss, we swept five residual strengths on this same dev set, selecting **0.75** by beam WER. Baseline `-2`: 652 errors / 1,095 reference words (59.54%); adapted `-4`: 589 / 1,095 (53.79%). Insertions dropped from 353 to 277, while deletions increased from 23 to 40. This is a model-selection result, not an independent test estimate.

## Reproduction (repo root, PowerShell)

Requires the existing `build/model-alternative` CTC+LM files and `build/research/onnxruntime-desktop-1.24.3.jar`. Python dependencies used: CPU torch 2.10.0, numpy 2.4.4, scipy 1.17.1, pyarrow 26.0.1, soundfile 0.14.0. Download only the named file:

```powershell
curl.exe -fLsS --retry 2 -o build/phone-train.parquet https://huggingface.co/datasets/Malecc/asr_public_phone_calls_2/resolve/b5fc77f6f717706e9d5e6f931ec5133465e14a78/data/train-00000-of-00139.parquet
python tests/phone-adapt/run.py --train
```

`--train` rebuilds the model and reports. Without flags, `run.py` verifies the cached manifest and model hashes, recomputes both beam WERs, and checks actual recognizer output against cached-score decoding. `frozen.json` records corpus and artifact hashes, CTC development history and selected epoch. `dev.json` records S/D/I and reference word counts. The full clip-level manifest, PCM hashes, logits, hypotheses, and references remain under `build/phone-adapt/`.
