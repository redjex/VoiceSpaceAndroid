# Does decoding across clip boundaries change word errors?

**The montage produced 24 more edits than the separately decoded clips: 249 vs 225 (+1.88 percentage points WER).** Calls accounted for 19 additional edits and YouTube for five. Pooled across domains, the montage had 41 more deletions, one fewer substitution and 16 fewer insertions. Aligning the separate hypotheses globally instead leaves their total at 225 edits, though some edit types and domain assignments change.

| Domain | Ref words | Separate S/D/I | Separate WER | Montage S/D/I | Montage WER |
|---|---:|---:|---:|---:|---:|
| Calls | 673 | 101/18/20 | 20.65% | 94/49/15 | 23.48% |
| YouTube | 604 | 57/15/14 | 14.24% | 63/25/3 | 15.07% |
| All | 1,277 | 158/33/34 | 17.62% | 157/74/18 | 19.50% |

**Edge words were more likely to be substituted or deleted in both modes.** On the montage, 86 of 390 edge words failed (22.05%), versus 145 of 887 interior words (16.35%). The montage increased that failure rate by 4.87 points at edges and 2.37 points in interiors. The excess is not confined to edges: there were 19 additional edge failures and 21 additional interior failures.

| Domain | Edge / interior positions | Separate edge | Separate interior | Montage edge | Montage interior |
|---|---:|---:|---:|---:|---:|
| Calls | 196 / 477 | 40 (20.41%) | 79 (16.56%) | 51 (26.02%) | 92 (19.29%) |
| YouTube | 194 / 410 | 27 (13.92%) | 45 (10.98%) | 35 (18.04%) | 53 (12.93%) |
| All | 390 / 887 | 67 (17.18%) | 124 (13.98%) | 86 (22.05%) | 145 (16.35%) |

## Method

The paired inputs are the 200 clips in the fourth OpenSTT holdout (100 calls, 100 YouTube). `run.py` checks the montage, reference, manifest, graph, vocabulary and LM hashes. It verifies each half-open slice of montage PCM against the source clip's frozen PCM digest. `Decode.java` calls the production `GigaAmRecognizer(..., -2)` once on the entire 495.275 s montage with its alternating domains and 250 ms gaps, then independently on each unpadded slice. The same loaded model serves all calls. Both conditions use ordinary production chunk selection and frozen fusion settings (width 8, shortlist 12, alpha .12, bonus 1). No retuning or reference-conditioned decoding.

`score.py` lowercases, folds ё to е and extracts alphanumeric words, matching the existing WER scorer. The montage gets one unconstrained Levenshtein alignment over the whole reference; separate clips get independent alignments. Ties in traceback prefer diagonal, then deletion, then insertion. The domain of each edit comes from its aligned reference position. An insertion, which has no reference word, is assigned to the preceding reference position (first position if leading). At a seam its domain attribution can therefore be ambiguous. `results.json` also reports the sensitivity check of aligning the separately decoded hypotheses as a continuous text.

An **edge** is the first or last reference word of an original clip (a one-word clip counts once); all other positions are **interior**. These labels refer to clip boundaries, not acoustic-model chunk boundaries. For the per-position comparison the numerator is substitutions plus deletions: each reference word can fail at most once. Insertions are included in WER and listed separately. Percentages pool word positions, rather than averaging clip percentages. The comparison is descriptive for this fixed montage: context, silence and chunk alignment change together.

## Reproduce

From the repository root, with Python 3 and JDK 17 (`javac` and `java` on PATH):

```text
python tests/seam-study/run.py
python tests/seam-study/score.py
```

Prerequisites: `build/ctc-fusion-blind/{holdout.wav,clips.jsonl,reference.txt}` (regenerable from the cached source archives with `python tests/evaluation/beam_holdout.py --ctc-fusion`), desktop ORT 1.24.3 at `build/research/onnxruntime-desktop-1.24.3.jar`, and `build/model-alternative/{v3_e2e_ctc.int8.onnx,v3_e2e_ctc_vocab.txt,ru-ctc.lm}`. The latter LM is the frozen `build/ctc-fusion/ru-ctc.lm`; see `tests/ctc-fusion` for training provenance. The first command writes `hypotheses.tsv` in this directory (montage followed by clip-ID-keyed transcripts); the second can independently rescore that saved output.
