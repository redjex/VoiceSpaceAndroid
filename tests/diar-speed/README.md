# Offline speaker pass: where the time goes

Desktop JVM only (Ryzen 7 5700X, JDK 17, desktop ORT 1.24.3, 4 intra-op threads, shared machine). Nothing here was run on Android; the app ships ORT 1.32.0 on ARM. Baseline is commit 064059b.

`python tests/diar-speed/run.py prepare|turns|time 3|frontend|live|pass|tune|report`, then `python tests/diar-speed/der.py base new`.

**Result.** Model inference is 96–98% of the pass, and no change that keeps the turns identical reaches it. The production changes are exact but small: the measured total did not move outside run-to-run noise (±10–20%).

| Recording | Session load | Features before → after | Model | Cache update | Turns/other | Pass, s per audio minute |
|---|---:|---:|---:|---:|---:|---:|
| Radio-T 900, 180 s | 0.4 | 0.30 → 0.26 | 10.3 | 0.04 | 0.01 | 3.6 → 3.4 |
| Radio-T 901, 180 s | 0.3 | 0.27 → 0.19 | 10.4 | 0.04 | 0.01 | 3.6 → 3.4 |
| Radio-T 899, 522 s | 0.3 | 0.67 → 0.61 | 29.5 | 0.10 | 0.01 | 3.5 → 3.6 |
| Radio-T 800, 784 s | 0.3 | 1.17 → 0.87 | 50.9 | 0.15 | 0.02 | 4.0 → 3.5 |

Seconds, medians of 6 passes per variant in base,new,new,base order, one JVM per pass after a warm-up recording. The last column's differences are noise: the model column alone ranged 40–58 s on the 784 s recording. Aligning 1,305 words to 121 turns takes 0.09 ms.

**Identity.** Turns (speaker, start, end) are identical before/after on 10 recordings: 900, 901, 800 (5:00–8:00), VoxConverse aepyx and aggyz, the full 899, 898 and 800 downloads (522, 522 and 784 s), digital silence and noise. Log-mel bits are identical on all ten (SHA-256). The live 32/8 path gives identical logits and snapshots on 901 and aggyz. A recorder WAV read in place gives the same turns as its PCM (901, 899).

**Production changes.** `NemotronFrontend`: preemphasis once per sample, the trivial FFT rotations skipped, flat mel weights. `NemotronDiarizer`: the lookahead frames of one step are reused as the first frames of the next (10.5% of offline frames, 20% live), plus a file overload with a data offset. `RecordedSpeakers`: a finalized 16 kHz mono PCM16 recorder WAV is diarized in place instead of being decoded to a scratch file; anything else still goes through `AudioDecoder`.

**Inside the model.** 127 `MatMulNBits` nodes (8-bit weights, block 32, no `accuracy_level`) take 70% of a run. ORT dequantizes all 120 M weights on every call: an empty call costs 0.37 s at 4 threads (1.06 s at 1), about a quarter of each 27.2 s offline step and nearly half of each 2.56 s live step.

**Tried and not kept.**

| Idea | Desktop result | Verdict |
|---|---|---|
| CPU arena on, arena + memory pattern, spinning off (901, 5 alternated passes each) | 8.0–9.7 s against 8.1–10.5 s default; turns identical | inside noise |
| 2 / 6 / 8 threads instead of 4 (901) | 11.2–16.4 / 7.2–11.9 / 7.2–9.3 s; turns identical | hardware dependent, not transferable to a phone |
| 680- or 1020-frame steps instead of 340 (five labelled clips) | 22% / 30% less time, pooled DER 7.76% → 9.55% / 10.27% | rejected, worse speakers |
| `accuracy_level=4` on the same weights (graph file only) | per-call fixed cost 0.37 → 0.01 s; offline time unchanged on this x64 CPU (44.0 vs 44.4 s), a live-sized call 0.80 → 0.58 s; pooled DER 7.74% vs 7.76%, turns not identical | needs an Android measurement and the owner's decision |
