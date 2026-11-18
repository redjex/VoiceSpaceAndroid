# Russian character trigram shallow fusion

`GigaAmRecognizer(modelDir, -1)` runs CTC prefix beam alone; `-2` adds a character LM inside the frame expansion. Both use the E2E CTC graph. For `-2`, put `build/ctc-fusion/ru-ctc.lm` in **the same directory** as `v3_e2e_ctc.int8.onnx` and `v3_e2e_ctc_vocab.txt`. A missing or invalid LM is an error. `0` remains greedy CTC; the default remains RNNT.

Each frame extends prefixes with the 12 highest acoustic nonblanks, handles blank and repeat stays, sums blank/nonblank alignment mass by token-ID prefix, then keeps the best 8 by acoustic log mass + LM score. Only new emissions update the two-character history. The score added for a character is `alpha * (log P(char|history) + bonus)`. Word-start markers score a space; leading and consecutive spaces are skipped. Case and ё are folded for scoring; punctuation and non-Russian letters are ignored by the LM and retained for display. Word times use the best surviving alignment for the winning token prefix. Search and history reset per acoustic chunk.

## Training data and reproduction

Run from repository root with Python 3.11 and a JDK 17:

```
python tests/ctc-fusion/train.py
python tests/ctc-fusion/tune.py
```

Training takes only `subs[].text` from [Radio-T caption JSONs](https://github.com/ufian/radio-t-data/tree/f9ac16cb15039ff167b0d40dda8b86ed68928b8f/data_clean), episodes **880–889** at that pinned revision. The trainer has a fixed URL allowlist and caches under `build/ctc-fusion/captions`. It does not scan the evaluation cache. The benchmarked episodes 898–900 are excluded, and no OpenSTT references or hypotheses enter training. The ten JSONs contain 6,077,408 bytes; after extracting Russian words, there are 197,601 words and 1,087,751 scored characters including internal spaces. Per-input URLs, sizes and SHA-256s are in `build/ctc-fusion/training.json`.

Start each caption with two spaces of history; interpolate trigram and bigram with lower orders using 16 pseudo-observations, with add-one unigram smoothing. Export all 33³ natural log probabilities in big-endian signed int16 units of 1/1024 after a four-byte `RCT1` header. The LM is **71,878 bytes**, alongside a 224,893,347-byte graph and 2,007-byte vocabulary. Expected LM SHA-256 is in `frozen.json`.

## Old holdout only

The tuning script verifies hashes of the old `build/beam-eval` WAV and reference before use. It runs the production Java frontend, chunk selection and beam on desktop ORT CPU 1.24.3. The reference has 1,117 words across 200 clips joined into 467.899 seconds. Decoder width and acoustic shortlist were fixed. Below: word errors on the joined transcript (lower is better); individual S/D/I counts and percentages are in `build/ctc-fusion/dev.json`.

| Alpha | Bonus 1 | Bonus 2.5 | Bonus 4 |
|---:|---:|---:|---:|
| 0 (beam only) | 220 | — | — |
| .12 | **218** | 218 | 221 |
| .25 | 220 | 222 | 231 |
| .45 | 229 | 225 | 262 |

Freeze the first minimum in sweep order: alpha **0.12**, bonus **1.0**. Beam alone: 131 substitutions, 63 deletions, 26 insertions (19.696% WER). Fusion: 124 substitutions, 69 deletions, 25 insertions (19.517%). Prior greedy CTC on this same input also had 220 errors (132/64/24). Two fewer dev edits after tuning is not evidence of a blind-set improvement. `frozen.json` records settings and digest before blind use.

`FusionChecks.java` verifies prefix mass and Viterbi emission traces against exhaustive alignment enumeration, repeat/blank behavior, extension-only scoring across multi-character pieces, and a width-one counterexample where final-only reranking cannot recover the fused result.
