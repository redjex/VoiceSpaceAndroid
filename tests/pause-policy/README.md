# Frozen pause policy (`-3`)

Selector `-3` runs the same CTC graph, prefix beam and `ru-ctc.lm` as `-2`. Only the offline chunk boundaries differ. The default remains greedy RNNT. Live endpoints are unchanged.

Freeze: `AsrBoundary.java` SHA-256 `08977853e0967571d3299fbf69ea4dd0a3c41ba57e60a99a30b1757e704d847d`. For more than 20 s remaining, measure power in nonoverlapping 10 ms frames over the next 20 s. Starting at 6 s, cut at the middle of the first run of at least 180 ms below 0.025 times the 80th-percentile frame power. Keep at least 1 s at the tail; use the production endpoint if no dip qualifies. At 20 s or less process the entire remainder. No clip metadata, test for exact silence, audio deletion or overlapping windows. The in-memory recognizer and file-backed import call the same endpoint function.

## Dev comparison (desktop ORT CPU 1.24.3)

| Input | Selector | Chunks | S / D / I | WER |
|---|---:|---:|---:|---:|
| Old 200-clip montage, 467.899 s, 1,117 words | -2 | 25 | 124 / 69 / 25 | 19.52% |
| Same | -3 | 64 | 126 / 55 / 29 | 18.80% |
| Radio-T 900, continuous first 180.5 s, 430 caption words | -2 | 10 | 26 / 7 / 33 | 15.35% |
| Same | -3 | 18 | 23 / 5 / 33 | 14.19% |

One candidate, no sweep. The montage includes inserted gaps; the Radio-T excerpt comes from one podcast MP3 (`tests/evaluation/shows.py`). Both are old dev fixtures, not blind evidence. These are ASR word scores, not diarization or Android performance measurements.

Reproduce with `python tests/pause-policy/run.py`. The runner pins both WAV/reference pairs and the LM. It checks every streamed sample and boundary against whole-buffer chunk selection, then scores utterances in original order. Sample offsets, hypotheses and metrics are under `build/pause-policy/`.

## Android handoff

Build/install the manual test harness as in `tests/beam-android/README.md`. Use the same CTC graph, vocabulary, LM and diarizer required by `-2`. From a fresh input directory containing `holdout.wav` and `reference.txt`, run `python tests/beam-android/run.py --dir <directory> --widths -2 -3` for the full import comparison. The old `--paired` flag retains its original schedule.
