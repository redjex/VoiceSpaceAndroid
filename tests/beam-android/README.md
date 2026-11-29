# Android greedy vs. beam import check

## Ninth holdout: strong quantized model

**Frozen before inference; Android measurements pending.** The [fixture hashes and paired order](ninth-freeze.json) cover 100 new OpenSTT calls (657 words) and 100 new YouTube clips (515 words), 475.990 s total. The fixture alternates sources with 250 ms gaps. Exact clip IDs and decoded PCM were excluded against the original evaluation, all seven prior montages, cached WAVs, and phone train/dev (basenames and PCM). Speaker and pretraining overlap are unknown.

```powershell
python tests/evaluation/beam_holdout.py --strong-blind
python tests/beam-android/test_ninth_fixture.py
```

After the zip parity test releases the emulator and the test APK with `StrongQuantizedRecognizer(File)` and its model have been provisioned, run:

```powershell
python tests/beam-android/run.py --dir build/strong-blind --strong-paired
python tests/beam-android/clip_scores.py build/strong-blind
```

The order is `-2,-7,-7,-2`, each a fresh-process full import. The runner records APK and installed model hashes, elapsed time, overall and per-source WER in `build/strong-blind/android-paired.json`.

## Eighth holdout: distinct acoustic model

**Keep `-2` for accuracy.** The Zipformer (`-6`) finished faster in both run orders on this emulator, but made 407 more word errors. Deletions rose from 62 to 529. Both selectors reproduced their error counts on calls and YouTube when the order was reversed.

| Selector | Calls WER (645 words) | YouTube WER (648 words) | Overall WER (1,293 words) | Pair 1: `-2,-6` | Pair 2: `-6,-2` |
|---|---:|---:|---:|---:|---:|
| `-2` baseline | 21.55% (139 edits) | 15.28% (99) | 18.41% (238) | 74.955 s | 76.964 s |
| `-6` Zipformer | 61.55% (397 edits) | 38.27% (248) | 49.88% (645) | 64.837 s | 64.633 s |

Times cover the full mixed-source Android import. All four runs used the same app and test APKs. [Ordered measurements](../../build/distinct-blind/android-paired.json) · [APK and model hashes](../../build/distinct-blind/paired-freeze.json).

The [input hashes and paired order](eighth-freeze.json) were fixed before inference. `python tests/evaluation/beam_holdout.py --distinct-blind` joins 100 manually transcribed OpenSTT calls and 100 manually transcribed YouTube clips, alternating with 250 ms gaps (508.020 s; 645 call words and 648 YouTube words). It excludes the original validation set, all six previous montage manifests and cached evaluation WAVs by clip ID and decoded PCM hash, plus phone train/dev basenames and PCM hashes. This checks exact clips, not speakers, shows, near-duplicates or pretraining exposure.

The [standalone `-2` full import](../../build/distinct-blind/android-results.json) took **77.696 s**: **18.41% WER** (238/1,293: 156 substitutions, 62 deletions, 20 insertions). Calls: **21.55%** (139/645); YouTube: **15.28%** (99/648). This pre-change timing is separate from the paired comparison.

Reproduce on the emulator with the baseline model files already provisioned:

```powershell
python tests/evaluation/beam_holdout.py --distinct-blind
python tests/beam-android/test_eighth_fixture.py
python tests/new-acoustic/provision.py --push
.\gradlew.bat :app:installDebug :app:installDebugAndroidTest -PmanualNewAcoustic=true -PvoiceAbi=x86_64
python tests/beam-android/run.py --dir build/distinct-blind --distinct-paired
python tests/beam-android/clip_scores.py build/distinct-blind
```

The provisioner accepts `--download` on a fresh model cache. Each import starts in a fresh process; APKs and private models are hash-verified outside the timer. `*.clips.jsonl` records reference-anchored edits, WER, source and time interval for every clip in each transcript. These are errors from one alignment of the complete recording, not 200 separate recognition runs.

## Seventh holdout: clean phone adapter

The [fixture and schedule](seventh-freeze.json) were frozen before standalone baseline inference. `python tests/evaluation/beam_holdout.py --clean-phone-blind` joined 100 manually transcribed call clips and 100 manually transcribed YouTube clips: 504.449 s, 1,235 words. The generator excludes original validation clips, all five previous 200-clip montages and cached evaluation WAVs by ID and decoded PCM hash. It also excludes basenames and PCM hashes from the existing phone manifest (1,024 train and 160 dev clips). These are exact clip checks; speakers, shows, near-duplicates and base-model training are not covered.

[Standalone Android `-2` baseline](../../build/clean-phone-blind/android-results.json): **22.75% overall WER** (281/1,235: 175 substitutions, 83 deletions, 23 insertions); calls **29.51%** (185/627), YouTube **15.79%** (96/608). Full import: **87.807 s** on `emulator-5554`.

The frozen clean adapter made **one fewer call error**, with no change in YouTube error count. Each selector reproduced its domain edit counts in both run orders. This is a one-word improvement on one holdout; it does not establish a general accuracy gain.

| Selector | Calls WER (627 words) | YouTube WER (608 words) | Overall WER (1,235 words) | Sub / del / ins | Pair 1 (s) | Reversed pair (s) | Mean (s) |
|---|---:|---:|---:|---:|---:|---:|---:|
| `-2` baseline | 29.51% (185) | 15.79% (96) | 22.75% (281) | 175 / 83 / 23 | 74.567 | 74.735 | 74.651 |
| `-5` clean adapter | 29.35% (184) | 15.79% (96) | 22.67% (280) | 173 / 86 / 21 | 75.086 | 74.781 | 74.933 |

On this emulator the adapter took 0.519 s longer in the first pair and 0.046 s longer in the reversed pair. All four full imports used the same APKs and LM. There were zero holdout basename or decoded-PCM matches across the frozen train/dev manifest, including all 58 accepted clips actually used to train `-5`.

Reproduce with `python tests/beam-android/run.py --dir build/clean-phone-blind --clean-phone-paired --adapter tests/clean-phone/ru-clean-phone.adapter`. [Ordered measurements](../../build/clean-phone-blind/android-paired.json) · [Paired run hashes](../../build/clean-phone-blind/paired-freeze.json) · [Adapter training freeze](../clean-phone/frozen.json).

## Sixth holdout: trained phone adapter

**Keep `-2`.** The frozen phone adapter added 50 word errors on calls and 39 on YouTube. Overall WER rose by 7.62 percentage points. Deletions increased from 76 to 179; the six fewer substitutions and eight fewer insertions did not offset them. Both runs of each selector reproduced its edit counts.

| Selector | Calls WER (639 words) | YouTube WER (529 words) | Overall WER (1,168 words) | Sub / del / ins | Pair 1 (s) | Reversed pair (s) | Mean (s) |
|---|---:|---:|---:|---:|---:|---:|---:|
| `-2` baseline | 23.63% (151) | 14.74% (78) | 19.61% (229) | 133 / 76 / 20 | 66.671 | 66.803 | 66.737 |
| `-4` phone adapter | 31.46% (201) | 22.12% (117) | 27.23% (318) | 127 / 179 / 12 | 66.827 | 66.607 | 66.717 |

Each time is a full Android import of the same mixed-source recording. The adapter was 0.156 s slower in the first pair and 0.196 s faster in the reversed pair; there was no consistent timing advantage. [Paired measurements](../../build/phone-blind/android-paired.json) · [Frozen APK, fixture, LM and adapter hashes](../../build/phone-blind/paired-freeze.json).

Exact PCM overlap check: none of the 200 unique holdout clip hashes occurred in the adapter training manifest (1,024 train clips, 160 dev clips; `build/phone-adapt/manifest.json` SHA-256 `3ae80892ab73d2e7c8ef2a4818fbb14dda83a2dcf42519e6900d55a83efb8541`). This comparison covers whole decoded PCM clips, not near-duplicates, speakers or base-model pretraining data.

Frozen before baseline inference: `python tests/evaluation/beam_holdout.py --phone-blind` produced 100 calls and 100 YouTube clips, alternating with 250 ms gaps (459.587 s, 1,168 manually transcribed reference words). The generator excludes prior validation and cached WAVs and all four previous montage manifests by clip ID and decoded PCM hash. This establishes clip-level disjointness only. SHA-256 commitments for `build/phone-blind`:

| WAV | Reference | Clip manifest |
|---|---|---|
| `6809b050736139b5b8d2f6379a795ce88df92e58cc729c1e844af7501c796b7a` | `ca7d87b034eb4d797a3242b634672cd1106e9e6b2731a98df8813d7e271661e8` | `1c17c41fa4f2a3fe7136b7a46481af17df409f4c61cf50379e8c7201f55a9898` |

Predeclared full-import schedule on `emulator-5554`: standalone `--widths -2` on the pre-change build; after candidate installation, `--phone-paired --adapter PATH` in order `-2,-4,-4,-2` on the same APKs (`--dir build/phone-blind` for both commands). Match the adapter's installed basename. Report WER overall and by source using the existing alignment, and each full-import elapsed time. No tuning on this holdout.

The [standalone pre-change `-2` run](../../build/phone-blind/android-results.json) completed in **68.348 s**: calls **23.63%** (151/639), YouTube **14.74%** (78/529), overall **19.61%** (229/1,168; 133 substitutions, 76 deletions, 20 insertions).

## Fifth holdout: pause-aware chunking

The pause-aware selector (`-3`) made **14 more errors** than fixed chunking (`-2`), while saving 2.57 s per full Android import on average. Both domains regressed. Keep `-2` for accuracy.

| Selector | Overall WER | Calls WER | YouTube WER | Sub / del / ins | Pair 1 (s) | Reversed pair (s) | Mean (s) |
|---|---:|---:|---:|---:|---:|---:|---:|
| `-2` fixed | 16.42% | 21.61% | 11.53% | 118 / 45 / 22 | 70.457 | 69.090 | 69.774 |
| `-3` pause-aware | 17.66% | 22.71% | 12.91% | 124 / 54 / 21 | 67.592 | 66.818 | 67.205 |

`-3` added six call errors and eight YouTube errors. It saved 2.866 s in the first pair and 2.272 s in the reversed pair on this emulator. [Paired report](../../build/chunk-blind/android-paired.json) · [Frozen test configuration](../../build/chunk-blind/paired-freeze.json).

`python tests/evaluation/beam_holdout.py --chunk-blind` generates `build/chunk-blind/` from the same cached OpenSTT archives. It excludes all validation IDs and decoded PCM hashes, cached evaluation WAVs, and the three previous 200-clip manifests (`beam-eval`, `beam-blind`, `ctc-fusion-blind`). The new montage alternates 100 call clips and 100 YouTube clips separated by 250 ms, with 1,127 words over 467.380 s. This is a clip-disjoint test; speakers and shows may recur.

| Frozen input | SHA-256 |
|---|---|
| WAV | `938c805a0410e92c6fe74d3c67868e020d43aa1cc377eb486ef727c4ca20d9e8` |
| Reference | `4b07346bb05a1188ab20002d327b7cdcffa5dc1b577271ddab363d07b6977461` |
| Clip manifest | `5fee8bf19b0bd1651277d87b66c513aee5bc9936106e873262ddb4eaae6a9607` |

The separate pre-change `-2` full import took **80.544 s**, with **16.42% WER** (118 substitutions, 45 deletions, 22 insertions). Calls: 118/546 errors (21.61%); YouTube: 67/581 (11.53%). Domain scores use the single montage alignment: substitutions and deletions follow their reference word, insertions the preceding reference word (leading insertions follow the first word). [Pre-change report and APK hashes](../../build/chunk-blind/android-results.json).

Run `python tests/beam-android/run.py --dir build/chunk-blind --widths -2` before installing a candidate. On the frozen candidate build, install the app and opt-in instrumentation as under **Reproduce**, retaining the same CTC graph, vocabulary, LM and diarizer. Run `python tests/beam-android/run.py --dir build/chunk-blind --chunk-paired` for `-2,-3,-3,-2` in fresh processes. This freezes APK, LM and fixture hashes before the first paired run. The baseline is not included in either timing pair.

## Fourth holdout: CTC shallow fusion

On the frozen fourth holdout, the CTC beam with LM made **10 fewer word errors** than greedy CTC (251 vs. 261) and added **4.34 s** to the mean full import on the Android 17 x86_64 emulator. All five imports completed on the same refreshed build, in order `0, -2, -2, 0, -1`.

| Decoder | WER | Sub / del / ins | Full import times (s) | Mean (s) |
|---|---:|---:|---:|---:|
| Greedy CTC (`0`) | 20.44% | 169 / 72 / 20 | 68.098, 68.088 | 68.093 |
| CTC beam (`-1`) | 19.97% | 164 / 70 / 21 | 73.778 | 73.778 |
| CTC beam with LM (`-2`) | 19.66% | 160 / 72 / 19 | 72.338, 72.523 | 72.430 |

Compared with greedy, the LM beam took 4.240 s longer in the first pair and 4.435 s longer in the reversed pair (+6.37% on average). It made four fewer errors than the acoustic-only beam, whose timing is a single observation. The separate pre-change greedy baseline also made 261 errors and took 67.563 s. [Paired results](../../build/ctc-fusion-blind/android-paired.json) · [Frozen configuration and hashes](../../build/ctc-fusion-blind/paired-freeze.json) · [Pre-change baseline](../../build/ctc-fusion-blind/android-results.json).

`python tests/evaluation/beam_holdout.py --ctc-fusion` creates `build/ctc-fusion-blind/{holdout.wav,reference.txt,clips.jsonl}` from the cached OpenSTT audio and its manual transcripts. It excludes the original validation IDs and PCM, both beam montages, and every WAV in the evaluation cache (including the four round-2 final excerpts). It alternates 100 call and 100 YouTube clips with 250 ms gaps. The frozen montage is 495.275 s with 1,277 reference words; these are clip-level exclusions, not guarantees about speakers or shows.

| Frozen input | SHA-256 |
|---|---|
| WAV | `8bb7896d523659242c527f93be00cb5ea043bf307db8d2013f6e536074f34d9c` |
| Reference | `797bfbdce173cbe8195e59b86601e9c804e39111dc5ab3ff0867d8b88ee7d9cb` |
| Clip manifest | `31bf3c07abd85161d1e8062622e3b8b604d5ff17511099eb2f6665d73811f850` |

1. On the installed baseline, run `python tests/beam-android/run.py --dir build/ctc-fusion-blind --widths 0`. Keep this measurement separate from the pairs.
2. Freeze the candidate decoder settings and `build/ctc-fusion/ru-ctc.lm` without using blind scores. Install the frozen app and test harness as under **Reproduce**. Copy that LM into the app's `no_backup/speech-compact-v2/ru-ctc.lm` directory entry.
3. Run `python tests/beam-android/run.py --dir build/ctc-fusion-blind --paired`. Before measuring, the runner verifies the installed LM and pins both APK hashes, input hashes, emulator fingerprint and run order in `paired-freeze.json`. It runs two full-import pairs in opposite order (`0,-2` then `-2,0`), followed by one acoustic-only beam (`-1`). Selector `0` is greedy CTC; `-2` is the CTC beam with LM. `android-paired.json` records results in order and `android-pair-*.json` preserves each transcript. Repeating the command resumes the same frozen schedule. Compare elapsed seconds within each pair; the separate pre-change baseline is not a paired observation.

## Disjoint blind comparison

From the project root, run `python tests/evaluation/beam_holdout.py` to regenerate the original fixture if missing, then `python tests/evaluation/beam_holdout.py --blind`. Using the same cached archives, this excludes all 200 prior validation clips and all 200 clips in the original beam montage by ID and SHA-256 of decoded PCM. It selects the first 100 remaining eligible clips in each split in manifest-path hash order, without consulting decoder output. Clip-disjoint does not imply speaker-, show-, or training-disjoint.

Frozen blind input in `build/beam-blind/`: 200 clips, 463.583875 s, 1,153 reference words. SHA-256: WAV `54f362323ebe27af6ea76ab12aa9c95311c83b5de8917a432b34a1c298747d52`, reference `3aec8e3ed2a6197ea7eb667b1fbfb82919a18443fcdca79fb2210643adc20865`, clip manifest `cc86bdc612162dafcf4787d6d330af6459120e639199b967789f801bd7f99502`.

Install the harness as below and run `python tests/beam-android/run.py --dir build/beam-blind --widths 1 4`. After installing the candidate APK and width-0-enabled test APK, use `--widths 0` with the same directory. The runner skips measured widths, appends new scores to `android-results.json`, and retains individual transcripts. To reproduce timing independently, copy only the WAV and reference to a fresh directory. Baseline installed app/test APK hashes: `0cf81f3f063e6ccbc79c48551c144e6607e2519bc4ffe4526361209ba58c1d60` / `9e3f6d988b36ebde49d7b69d69e1015e66bf6cf4d126beb5b040943580017db5`.

This opt-in instrumentation runs the same WAV through `TranscriptionPipeline.process` twice: GigaAM width 1 (greedy), then width 4. Each invocation starts in a fresh target process. The device timer wraps the pipeline call: Android media decoding to scratch PCM, loading and running both models, assigning speakers to words, grouping the transcript and scratch cleanup. It excludes APK launch, file transfer, report serialization and scoring. A partial result (`speaker_error` or `no_speech`) fails the run.

| Blind run | WER | Sub / del / ins | Full pipeline (s) | RTF |
|---|---:|---:|---:|---:|
| Greedy (1) | 23.94% | 126 / 136 / 14 | 71.174 | 0.154 |
| Beam (4) | 21.51% | 121 / 109 / 18 | 157.428 | 0.340 |
| CTC candidate (0) | 19.77% | 156 / 53 / 19 | 65.155 | 0.141 |

Post-benchmark debug-app smoke check: launching `.MainActivity` with `adb shell am start -W` returned `Status: ok` (cold launch, 941 ms); `dumpsys activity activities` confirmed `.OnboardingActivity` was resumed. This checks normal app startup separately from the instrumentation imports.

Selector 0 switches to the int8 CTC model rather than changing RNNT beam width. Copy `v3_e2e_ctc.int8.onnx` (SHA-256 `2e3fcb7a7b66030336fd10c2fcfb033bd1dc7e1bf238fe5cfd83b1d0cfc9d28e`) and `v3_e2e_ctc_vocab.txt` (`142de7570b3de5b3035ce111a89c228e80e6085273731d944093ddf24fa539cd`) from `build/model-alternative/` into the same private model directory before its run. Compared with width 4 it made 20 fewer edits (228 vs 248), with fewer deletions despite more substitutions. Its measured import was 92.273 s shorter.

On this blind fixture width 4 reduced errors from 276 to 248 (2.43 percentage points lower WER) and took 2.21× the full-pipeline time. Each width was measured once on the same Android 17 x86_64 emulator. [Blind results JSON](../../build/beam-blind/android-results.json).

## Original fixture measured output — 2026-11-18

Both imports completed on the Android 17 x86_64 emulator (`CP21.260330.012/15545953`). Both used the identical hash-verified 467.899 s WAV (`c00440568e8eedc074ac2b0d5606f8e3e4a69530abb12fd7b62939b947bf182d`) and 1,117-word reference (`3359a15b00bc58129b5d680f915433384c6f8f24fab12ffc7bd30d367ea56343`).

| Decoder | WER | Sub / del / ins | Edits | Full import (s) | Real-time factor | Output segments |
|---|---:|---:|---:|---:|---:|---:|
| Greedy (1) | 21.93% | 97 / 132 / 16 | 245 | 67.676 | 0.145 | 261 |
| Beam (4) | 19.16% | 96 / 99 / 19 | 214 | 148.163 | 0.317 | 272 |

Width 4 made 31 fewer word edits (2.78 percentage points lower WER), mainly by reducing deletions. It took 80.49 s longer, or 2.19× the greedy time. The WAV alternates 100 OpenSTT call clips and 100 YouTube clips with 250 ms gaps. It is a montage, not one conversation: both runs estimated eight speakers (the model limit), which cannot be treated as ground truth. These are single measurements on an emulator, not latency estimates for a phone. Full outputs from this run: [`android-results.json`](../../build/beam-eval/android-results.json), [greedy aligned transcript](../../build/beam-eval/android-width-1.json), [beam aligned transcript](../../build/beam-eval/android-width-4.json).

## Reproduce

Use a debuggable x86_64 emulator, with the app's six compact model files already installed in `no_backup/speech-compact-v2/` (int8 GigaAM encoder, decoder, joint, vocabulary, quantized Nemotron graph and its external data). Put `holdout.wav` and its UTF-8 `reference.txt` under `build/beam-eval/`. From the project root:

```powershell
.\gradlew.bat :app:installDebug :app:installDebugAndroidTest -PmanualBeamCheck=true -PvoiceAbi=x86_64
python tests/beam-android/run.py --serial emulator-5554
```

`--dir` overrides the input/output directory. `android-width-{1,4}.json` contains the actual aligned segments and elapsed nanoseconds; `android-results.json` records the emulator fingerprint, input hashes, edit counts, WER and real-time factor (elapsed / audio duration). WER uses `tests/evaluation/asr_edits.py`: lowercase alphanumeric words, ё→е, no punctuation or speaker labels, single Levenshtein alignment across the whole recording. Speaker counts are model estimates; WER does not measure diarization accuracy. One fixed-order timing per width is a spot measurement; OS caches, thermal state and host load can vary.
