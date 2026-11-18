# Final width-4 GigaAM oracle

Run from the repository root with Python 3 and a JDK supporting `--release 17`:

```
python tests/evaluation/beam_holdout.py
python tests/oracle/export.py
python tests/oracle/test_score.py
python tests/oracle/score.py
```

The first command is unnecessary if the prior fixture in `build/beam-eval` is already present. Export and score optionally take another fixture directory containing `holdout.wav` and `reference.txt`. Export reads the unmodified mono PCM16 samples from the 16 kHz WAV. As in the import pipeline it calls **production `PcmChunks.forEach`**, then the production recognizer, once per returned chunk. No clipping at reference boundaries. The opt-in observer reads only surviving hypotheses after the last encoded frame, ranked by log mass in the pruned beam. Identical rendered strings keep the best prefix score; no re-search, aggregation across surface forms, or artificial padding to four alternatives. Rank one is checked against the actual returned words. A silence bypass would export one empty string with neutral score.

`build/beam-eval/oracle/nbest.tsv` contains start and exclusive end sample, 1-based rank, log mass, and raw text. `metrics.json` includes input and export hashes and one set of ranks realizing the oracle. Evaluation normalizes both sides with the prior lowercase, ё→е, Unicode word-run rule. The Levenshtein DP considers the entire joined reference: for each chunk it forks the row of distances to all reference prefixes, advances one row per candidate word, then takes columnwise minima **only at chunk ends**. This permits unrestricted cross-boundary alignments while enforcing one entire choice per chunk. The DP also carries the fork's originating column for traceback. The test compares distance and witness to exhaustive enumeration on 150 seeded small random lattices.

## Measured on the prior 467.899-second OpenSTT montage

25 chunks, 1,117 reference words. All 100 final strings were distinct within their chunks, but only 43 remained distinct within chunks after WER normalization. Rank one: **210 edits (18.8004%)**. Exact oracle: **209 edits (18.7108%)**. Maximum net gain: **1/210 errors (0.4762%)**, or **0.0895 WER percentage points**. This ceiling concerns choosing whole final candidates, not changing the search itself. Given this ceiling we did not fit or test a final-list language model reranker.

Desktop CPU ORT 1.24.3 with int8 encoder. These rank-one tokens differ from the previously saved Android width-4 run (214 edits); this oracle bounds only this export, not that Android run. Model and runtime SHA-256:

```
4e0e076a6076cd110277e529b8ac8f32cd5297f7fbebad5341ae8ddb7d00817b  v3_e2e_rnnt_encoder.int8.onnx
7b0a16d67fd2cb37061decc93c69e364a9ab27afee3c57495d55b1c974cf7231  v3_e2e_rnnt_decoder.onnx
602ff7017a93311aad34df1437c8d7f49911353c13d6eae7a6ee7b041339465c  v3_e2e_rnnt_joint.onnx
39abae20e692998290c574e606f11a9edef2902a1995463fcff63d1490cf22b7  v3_e2e_rnnt_vocab.txt
ca7664d1bec1527606629cdae0803beb124ef47cadd90e2f0201b092141ec107  onnxruntime-desktop-1.24.3.jar
```
