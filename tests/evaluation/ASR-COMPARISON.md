# Russian offline ASR: paired decoder selection

## Follow-up: keep the current encoder and cut policy; speed up log-mels

Both alternatives improved pooled WER on the two opening excerpts but lost on four fixed later excerpts. Each later excerpt starts at the first caption beginning at or after 210 s, through the cue covering 60 s (or the last cue). These are disjoint audio from the same four shows, not independent shows. Timings below are desktop CPU recognition seconds excluding model load and I/O. WER is pooled word edits / reference words.

| Configuration | Openings (816 words / 369 s) | Time | Later excerpts (536 words / 233 s) | Time |
|---|---:|---:|---:|---:|
| Last round's selected int8 decoder | 99 / 12.13% | 24.10 s | 97 / 18.10% | 14.84 s |
| Search last 8 s for the lowest-energy cut instead of 3 s | 95 / 11.64% | 24.25 s | 104 / 19.40% | 15.16 s |
| Original FP32 encoder instead of int8 | 97 / 11.89% | 23.82 s | 99 / 18.47% | 14.70 s |

The production change precomputes FFT rotations and uses the normalized PCM amplitude bound to simplify spectral magnitude. On a 20 s Radio-T slice in the desktop JVM, alternating implementations after eight warmups gave median **14.636 → 10.251 ms** over 16 runs each, with bit-identical features. All four later transcripts were identical before/after (97 edits: 34 substitutions, 21 deletions, 42 insertions). End-to-end runs were 14.84 → 13.21 s; repeating in reverse order gave 12.46 s each. Only the isolated frontend speedup is clear. The host ASR quality suite passed.

To reproduce, prepare both opening sets as below; run `python tests/evaluation/round2_holdout.py`. Use `asr_compare.py TAG --prior-frontend` for the reference, adding `--wide-cut` or `--fp32` separately for alternatives. Repeat with `--round2-final` for the later excerpts; drop `--prior-frontend` for the shipped frontend. `--fp32` expects the original unquantized graph alongside the int8 graph. Run `asr_edits.py TAG ...` for scores and `frontend_pair.py` for paired log-mel timing (both under `tests/evaluation`). Later WAV/reference SHA256 prefixes: 898 `60a39124a3c9/eb850236388a`, 899 `113c306cf3bd/b839abbd97b3`, Vegas `ea2d25ea38cd/c90946c55deb`, On Chairs `61e8e5f5d005/d595c11ccced`.

## Previous round

**Decision:** retain the deployed int8 GigaAM-v3 E2E RNNT weights. On analysis windows longer than six seconds add 0.75 to the blank class logit before greedy argmax. This slightly favors advancing to the next frame instead of emitting an uncertain token. Same encoder, no overlap, no extra model calls per frame or transcript cleanup. Six seconds is the existing live window cap: short isolated utterances and live windows keep baseline decoding. This is an offline long-recording improvement.

| Excerpt (one performance/episode each) | Reference words | Baseline WER | Selected WER | Whisper small Q5_1 WER |
|---|---:|---:|---:|---:|
| [Edwin Bagdasaryan, Vegas](https://www.youtube.com/watch?v=MChJmJ1jLo0) | 388 | 29 / 7.47% | 28 / 7.22% | 62 / 15.98% |
| [Radio-T 899](https://radio-t.com/p/2024/03/02/podcast-899/) | 428 | 75 / 17.52% | 71 / 16.59% | 104 / 24.30% |
| [On Chairs ep. 4](https://www.youtube.com/watch?v=UyjYUQVDVlI), confirmation | 345 | 126 / 36.52% | 118 / 34.20% | — |
| Radio-T 898, confirmation | 386 | 79 / 20.47% | 74 / 19.17% | — |

Each cell gives word edits / WER. The first two excerpts were new to this project evaluation, but were used to compare alternatives. The last two were scored **after** fixing the duration gate and bias. The new samples use the opening through the first caption end at least 180 seconds after the start (publisher Russian captions, non-auto, starting at first cue for stand-up; time zero and [Radio-T caption data](https://github.com/ufian/radio-t-data/tree/f9ac16cb15039ff167b0d40dda8b86ed68928b8f/data_clean) for podcasts). Continuous PCM includes music, laughter, pauses and cross-talk. See `holdout.py` for exact selection; hashes and per-clip edit counts in `asr-comparison.json`.

**Why the numbers change.** The baseline made 45 insertions, 27 substitutions and 3 deletions on #899. Eight insertions were `да`; `2` versus `второе` costs a substitution despite the related meaning. Whisper spelled the recurring `рефреш` as `рефрэш` eight times, and inserted `аплодисменты` eight times on Vegas. Other Vegas mismatches include reversed word order, `кофэ`/`кофе` and split/fused negation. Caption agreement isn't verbatim accuracy: some extra words may be audible, not hallucinated. On confirmation #898 the selected decoder reduced insertions 37→28 but raised deletions 19→24 (substitutions 23→22); on On Chairs insertions fell 95→84, substitutions rose 28→31, deletions stayed at 3. No filler suppression or reference-specific rewriting.

**Rejected variants.** Padding the right edge of every GigaAM chunk with up to 200 ms silence (capped at 20 s) increased edits 29→30 on Vegas, 75→76 on #899, and 144→150 on Open STT calls. Applying +0.75 globally improved long-excerpt scores but increased calls to 152 edits. The selected gate preserves the baseline on live-sized windows. [whisper.cpp](https://github.com/ggml-org/whisper.cpp), via pywhispercpp 1.5.1 Windows wheel, used multilingual [small Q5_1](https://huggingface.co/ggerganov/whisper.cpp/blob/main/ggml-small-q5_1.bin), CPU only, 2 threads, Russian, greedy, temperature 0, no temperature fallback. Its first-pair times were 108 s / 92 s (Vegas / #899), versus 15 s / 15 s for baseline GigaAM, excluding startup and file I/O. These concurrent desktop runs indicate scale, not controlled latency, phone RAM, battery or Android speed. Nothing Whisper-specific is packaged in the app.

**Original 222 recordings, paired regression:** word edits decreased from 144 to 141 on 100 calls (646 words), stayed at 80 on 100 YouTube clips (512 words), fell from 90 to 88 on 20 Podlodka clips (1,165 words), 51 to 49 on Radio-T 900 (430 words), and 128 to 123 on Kulakov (342 words). This comparison is aggregated per corpus, not a guarantee of improvement on every utterance. `tests/asr/run.ps1` also passed the existing PCM, frontend and endpoint checks.

## Reproduce

Prepare the original 222 recordings, weights and desktop ORT/JDK as in [README](README.md). From repository root with Python 3.11, `imageio-ffmpeg`, `yt-dlp`, `numpy` and optional `pywhispercpp==1.5.1`:

```powershell
python tests/evaluation/holdout.py
python tests/evaluation/holdout.py --confirm
python tests/evaluation/asr_compare.py baseline --baseline --full
python tests/evaluation/asr_compare.py selected --full
python tests/evaluation/asr_compare.py confirm-baseline --baseline --confirm
python tests/evaluation/asr_compare.py confirm-selected --confirm
curl.exe -fL https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin -o tests/evaluation/cache/ggml-small-q5_1.bin
python tests/evaluation/whisper_compare.py
python tests/evaluation/asr_report.py
```

The runner compiles the production recognizer and persistence DTO stub. `--baseline` removes only the blank offset in a scratch copy. Every emitted word span must be ordered and within the original waveform. Scoring is case-insensitive word Levenshtein distance with ё→е, splitting punctuation; no numeral normalization. Traceback tie preference is diagonal, deletion, insertion. No tuning for individual words, model training overlap checks, speaker-attribution scoring or claim of general Russian WER. Four captioned excerpts are not enough to estimate performance across all shows.
