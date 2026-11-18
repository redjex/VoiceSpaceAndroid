# Growing-recorder diarization check

Run `python tests/live-diar/run.py` from the repo root. Requires JDK 17, curl, NumPy, SciPy, imageio-ffmpeg, the project quantized model in `build/nemotron`, and desktop ORT 1.24.3 in `build/research`. All downloaded inputs, class files and raw output stay in `build/live-diar`. The runner pins the caption revision and verifies the hashes of both captions and decoded PCM.

Radio-T **901**, first 180 s (distinct from the prior #900 benchmark). Four caption authors, 166.36 reference speaker-seconds. Ten-millisecond bins, best one-to-one mapping over the whole clip, overlap retained, no collar or silence exclusion. DER = (miss + false alarm + speaker confusion) / reference speaker-time. Captions are an approximate reference rather than human frame-level annotation. This is a configuration comparison on one previously unused excerpt, not a generalization estimate.

| Commit/lookahead (80ms units) | DER | Miss / FA / confusion (s) | Compute for 180s | First snapshot* | Frame lag p50 / p95* |
|---|---:|---|---:|---:|---:|
| Offline 340/40 | 12.98% | 5.64 / 11.69 / 4.27 | 22.11 s | 202.11 s | EOF only |
| **Live 32/8** | **13.57%** | 6.26 / 12.14 / 4.17 | **57.04 s** | 3.80 s | **2.85 / 4.02 s** |
| Live 24/16 | 13.55% | 6.72 / 11.61 / 4.22 | 81.13 s | 3.77 s | 3.23 / 4.13 s |

Choose **32/8**: comparable caption DER (+0.02 percentage points vs 24/16), 30% less compute and lower median lag. Cache and IDs persist throughout each run; the replay checks previously emitted turns never shorten, disappear or change ID, including after a listener mutates its snapshot. Offline array/file feature and turn equivalence also passed `NemotronStreamingCheck`.

\* AMD Ryzen 7 5700X, 4 ORT intra-op threads, no competing app ASR in the benchmark. `LiveBench` writes actual 128ms PCM blocks behind a 44-byte placeholder header; skips idle waiting, gating writes at each inference deadline. Estimated publication time = audio available at launch + measured processing time; lag is relative to each emitted frame. Excludes model load, polling, backlog and callback work. Separately `PacedCheck` used a concurrent wall-clock writer for 12.8s and the public API: first nonempty snapshot at 3.85s and final at 13.35s on repeat; one run took 9.53s to first nonempty and 13.54s to finish. The stride is an audio-time guarantee, not a wall-clock or Android performance guarantee.

Integration: pass a fresh recorder path and publish `finished=true` **after** stop/join, so the final file length includes the tail. Run off UI thread. Each callback replaces the previous snapshot, including active turns extending to the processed frontier. PCM, features, ORT inputs and cache are bounded independently of recording length; cumulative turn metadata necessarily grows with output size.

## Detection calibration and independent holdout

**Keep the existing 0.5 threshold.** With live 32/8 it scored **4.21% pooled DER** on three held-out excerpts (488.61 reference speaker-seconds); all three were below 8%. The fitted hysteresis scored 9.69% pooled. No further tuning was performed on these clips.

Run `python tests/live-diar/run.py --calibrate`. The runner checks decoded-audio and label hashes, then reads the model's eight committed logits per 10 ms. It also verifies that thresholding those logits exactly reconstructs the final Java turn masks. The scorer uses the same no-collar, overlap-inclusive metric as above, mapping speakers separately per recording. Pooling sums error time and reference time before division.

| Split / source | Evaluated audio | Reference speakers | Existing DER | Frozen hysteresis DER | Replay time (existing) |
|---|---:|---:|---:|---:|---:|
| Fit: Radio-T 901 opening | 180 s | 4 | 13.57% | 12.20% | 44.91 s |
| Holdout: Radio-T 800, **5:00–8:00** | 180 s | 3 | 6.05% | 5.53% | 44.95 s |
| Holdout: VoxConverse test `aepyx`, whole clip | 169.15 s | 4 | 4.01% | 17.05% | 37.80 s |
| Holdout: VoxConverse test `aggyz`, opening | 180 s | 8 | 2.62% | 7.41% | 42.41 s |

Fit: select the lowest DER on 901 from 171 causal onset/offset and consecutive-frame settings. Winner: enter after 12 consecutive logits >3, exit on one logit ≤−1; no backdating. On 901 this reduced false alarm from 12.14 to 8.77 s, at the cost of 1.54 s more miss. It transferred to the other podcast episode but missed 21.95 s on `aepyx` (baseline: 1.58 s). This is why the candidate is confined to the benchmark.

Radio-T audio is from the numbered episode CDN, with independently pinned caption files whose issue field must match. Episode 800 has a different recording date and segment, but shares hosts. The first two lexically ordered VoxConverse test IDs add a distinct source and RTTM speaker annotations paired by recording ID. References and PCM are clipped to identical intervals. The podcast captions approximate speech boundaries; none of these three short held-out recordings establishes a general ≤8% claim. The fit clip still exceeds the target, and model pretraining overlap is unknown.

Timing: replay of finalized bytes via the live Java inference path, up to 2.56 s committed per call, including snapshot/logit output, excluding model load, waiting for input and ASR. Held-out compute/audio ratio: **0.24** (125.16 s / 529.15 s) on desktop CPU; see the growing-file test above for publication latency. No on-device timing implied.
