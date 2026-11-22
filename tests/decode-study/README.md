# Onset-aware blank bias for greedy RNNT (desktop study)

**Shipped change.** `GigaAmRecognizer.blankBias`: on windows longer than the live cap the greedy RNNT decoder still adds 0.75 to the blank logit, but only while a token was emitted within the previous 200 ms (five encoder frames, the current frame included). The first token after a pause, and everything before the first token of a window, is decoded unbiased. Before, the offset applied to every frame of a long window, and whole short utterances lying between other speech were never started. Same weights, same number of model calls. The opt-in width-4 beam is untouched.

Desktop JVM, ORT CPU 1.24.3, pinned int8 weights. **Nothing here was run on Android.**

## Paired result (word edits, S/D/I)

| Corpus | Role | Ref words | Before | After |
|---|---|---:|---:|---:|
| `ctc-fusion-blind` montage | held-out | 1,277 | 295 | 254 |
| `chunk-blind` montage | held-out | 1,127 | 206 | 181 |
| `phone-blind` montage | held-out | 1,168 | 258 | 232 |
| `clean-phone-blind` montage | held-out | 1,235 | 312 | 283 |
| `distinct-blind` montage | held-out | 1,293 | 278 | 252 |
| `strong-blind` montage | held-out | 1,172 | 231 | 212 |
| **Six held-out montages** | held-out | 7,272 | **1,580 (21.73%)** | **1,414 (19.44%)** |
| Podlodka train, 34 clips (`podlodka-held`) | held-out | 1,827 | 151 (95/41/15) | 150 (99/32/19) |
| `beam-eval` + `beam-blind` montages | tuning | 2,270 | 517 | 450 |
| Podlodka train, 33 clips (`podlodka-dev`) | tuning | 1,861 | 106 | 107 |
| Open STT calls, 100 separate clips | regression | 646 | 141 | 141 |
| Open STT YouTube, 100 separate clips | regression | 512 | 80 | 80 |
| Podlodka test, 20 clips | regression | 1,165 | 88 | 88 |
| Radio-T 900 (captions) | regression | 430 | 49 | 51 |
| Kulakov stand-up (captions) | regression | 342 | 123 | 125 |
| Openings: Radio-T 899 / Vegas (captions) | regression | 428 / 388 | 71 / 28 | 69 / 29 |
| Confirmation: Radio-T 898 / On Chairs (captions) | regression | 386 / 345 | 74 / 118 | 77 / 123 |
| Four later excerpts (captions) | regression | 536 | 97 | 97 |

Held-out montages: calls 999 → 891 of 3,787 words, YouTube 581 → 523 of 3,485; all twelve source halves improved. Deletions fell 772 → 536; substitutions rose 741 → 797 and insertions 67 → 81. The manually transcribed regression corpora are unchanged (309 → 309 of 2,323). **The seven caption-scored corpora regress by 11 edits (560 → 571 of 2,855)**: deletions 85 → 63, insertions 283 → 313, substitutions 192 → 195. These are the corpora on which the 0.75 offset was originally selected; about a third of that earlier gain is given back. Per-corpus counts for both runs are in `results.json`.

Scope of the claim: the gain is on recordings where short utterances from different sources alternate. On continuous podcast speech with manual transcripts it is neutral (Podlodka 345 → 345 over the three sets), and against publisher captions it adds short words. The montages are joined clips, not real conversations.

## Data split, fixed before the change was written

- Tuning: `build/beam-eval`, `build/beam-blind`, `podlodka-dev`, and the regression corpora of `tests/evaluation` (which had already been used to choose the 0.75 offset).
- Held-out: the six later montages (only the *unchanged* decoder had been run on them here before the freeze; earlier rounds used them for CTC selectors, never for RNNT settings) and `podlodka-held`. `podlodka.py` ranks the 67 train rows of `bond005/podlodka_speech` by SHA-256 of the file name; the first 33 are dev, the last 34 held-out; none shares PCM with the 20 test clips.
- One candidate (gap 5 frames, offset 0.75) was frozen and scored once on the held-out sets.

Montages get a single alignment over the whole recording, with each edit assigned to the source of its reference word, as in `tests/beam-android`. Separate clips are aligned one by one and summed. Normalization is that of `tests/evaluation/asr_edits.py`. Unchanged baseline on this desktop: `beam-eval` 244 edits and `beam-blind` 273 (Android greedy: 245 and 276), and the 222 original recordings match `ASR-COMPARISON.md` exactly.

## Reproduce (repository root)

```
python tests/evaluation/prepare.py; python tests/evaluation/shows.py; python tests/evaluation/standup.py
python tests/evaluation/holdout.py; python tests/evaluation/holdout.py --confirm; python tests/evaluation/round2_holdout.py
python tests/evaluation/beam_holdout.py            # then --blind, --ctc-fusion, --chunk-blind, --phone-blind, --clean-phone-blind, --distinct-blind, --strong-blind
PYTHONPATH=tests/evaluation/cache/python python tests/decode-study/podlodka.py
ALL=beam-eval,beam-blind,ctc-fusion-blind,chunk-blind,phone-blind,clean-phone-blind,distinct-blind,strong-blind,podlodka-dev,podlodka-held,asr_calls_2_val,public_youtube700_val,podlodka,radio-t,standup,holdout,confirmation,round2-final
python tests/decode-study/run.py before --before --sets $ALL
python tests/decode-study/run.py after --sets $ALL
python tests/decode-study/score.py before after
```

`--before` compiles the committed recognizer blob `62730980`; without it the working-tree sources are used. Hypotheses land in `build/decode-study/TAG.tsv`. `slices.py` cuts a montage back into its clips for separate decoding.

## Tried on the tuning sets and not shipped

Edits on the two tuning montages (2,270 words, baseline 517) / on the long-form tuning sets (`podlodka-dev`, Podlodka test, Radio-T 900, stand-up, openings, confirmation, later excerpts; 5,881 words, baseline 754). Each row is one run through a scratch copy of the recognizer with the stated knob.

| Variant | Montages | Long-form |
|---|---:|---:|
| **Shipped: offset 0.75 within 5 frames of a token** | **450** | **766** |
| No blank offset | 442 | 789 |
| Offset 0.4 everywhere | 480 | 765 |
| Gap 3 / 7 / 12 / 25 frames | 440 / 467 / 496 / 510 | 786 / 761 / 751 / 752 |
| Gap 5 with offset 1.0 / 1.25 | 452 / 457 | 759 / 760 |
| Offset only on word-start tokens / only on continuations | 496 / 463 | 766 / 767 |
| Width-4 beam with offset (about 1.9x decode time) | 456 | 750 |
| Width-4 beam, no offset | 428 | not run |
| 2 s of audio context on both sides of each 20 s chunk, tokens kept by emission time | 536 | 756 |
| Same with 16 s cores / 4 s context | 520 / 537 | 774 / 758 |
| Chunk cap 10 s / 15 s | 452 / not run | 839 / 795 |
| Chunk cap 25 s / 30 s (encoder frame guard relaxed) | 508 / 548 | 775 / 741 |
| No offset + dither at 1e-4 / 1e-3 of full scale | 438 / 444 | not run |
| No offset + per-chunk peak normalization | 456 | not run |

The width-4 beam also did not help separately decoded clips (594 → 597 edits over 3,428 words). The same montage clips decoded one by one make 373 edits, so most of the remaining montage loss comes from sharing an encoder window, and neither level differences between neighbours nor the digital-silence gaps explain it. Gap 5 with offset 1.0 was within noise of the shipped setting on tuning data and was not scored on the held-out sets.
