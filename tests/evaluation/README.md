# Russian speech: production CPU engine evaluation

These are the original unbiased decoder measurements. See [the paired ASR comparison](ASR-COMPARISON.md) for the subsequent decoder change, its regression results and the Whisper comparison.

Both unmodified Java engines processed every recording individually on Windows/JDK 17, using desktop ORT 1.24.3 and the quantized weights in `server/deploy/models.manifest`. Only the Android persistence DTO is stubbed. Audio is mono 16 kHz PCM16. These are offline engine results, not live microphone, Android decoding, device throughput or UI tests.

| Source | Recordings scored | Seconds | Word edits / reference words | WER |
|---|---:|---:|---:|---:|
| [Open STT](https://github.com/snakers4/open_stt) `asr_calls_2_val` | 100 | 224.38 | 144 / 646 | 22.29% |
| Open STT `public_youtube700_val` | 100 | 196.54 | 80 / 512 | 15.62% |
| [Podlodka test](https://huggingface.co/datasets/bond005/podlodka_speech) | 20 | 486.51 | 90 / 1,165 | 7.73% |
| [Radio-T #900](https://radio-t.com/p/2024/03/09/podcast-900/) | 1 | 180.50 | 51 / 430 | 11.86% |
| [Edwin Group: Leonid Kulakov stand-up](https://www.youtube.com/watch?v=GO9oUI4UIFo) | 1 | 183.42 | 128 / 342 | 37.43% |

**Speaker result.** On Radio-T, Nemotron predicted two recording-local channels for two labeled hosts. Against the [speaker-tagged captions](https://github.com/ufian/radio-t-data/blob/f9ac16cb15039ff167b0d40dda8b86ed68928b8f/data_clean/900/900_cc.json), DER = (4.77 s missed + 14.83 s false alarm + 1.03 s confusion) / 158.25 reference speaker-seconds = **13.04%**. `score.py` uses 10 ms frame centers, globally optimal one-to-one mapping per recording, no collar, overlap included, from time zero to clip end. The caption intervals are weak labels, not human-adjudicated voice-activity boundaries. This measures agreement on one excerpt; counting two channels is not proof of correct attribution throughout a show. Other sources lack timestamped speaker references; output turns are preserved but no DER is inferred from them.

**Selection and interpretation.** Both complete Azure Open STT validation archives and CSVs are fetched by `prepare.py`. Rank the manifest WAV paths by SHA-256 and take the lowest 100, independently of text, length and model output. These are samples, not scores on the entire validation sets. [Azure describes the validation references as manually annotated](https://learn.microsoft.com/en-us/azure/open-datasets/dataset-open-speech-text). Podlodka uses all 20 test rows; its validation parquet has the identical upstream file hash, so do not combine both splits. Radio-T uses the opening through the first caption end at or after 180 s. Stand-up uses 00:14.710–03:18.130 from a [published Russian stand-up corpus performance](https://github.com/kuzanna2016/multimodal_humour/tree/8d89bb255e35b493afc4c6144d6c1a56866112e6/annotation/RUS), the original non-auto Russian subtitle track, and all intervening audio including audience reactions. Subtitle omissions, coarse boundaries and editing can affect WER. No screening for model training overlap. These domains and reference standards should not be pooled into a general accuracy claim.

WER sums clip-wise word Levenshtein distances and divides by total reference words. Both sides lowercased, ё→е, punctuation/underscores split tokens, whitespace ignored. No transliteration, numeral expansion or synonym substitution: e.g. `8` and `восьмое` differ. Scores include empty hypotheses.

## Reproduce from repository root

Requirements: `java`, `javac` (17+), `curl`, Python 3.11+, numpy, scipy, pyarrow, imageio-ffmpeg, yt-dlp. This run used numpy 2.4.4, scipy 1.17.1, pyarrow 26.0.1, imageio-ffmpeg 0.6.0. Paths expected: `build/research/onnxruntime-desktop-1.24.3.jar`, `build/research/models/` (GigaAM), `build/nemotron/` (Nemotron). `run.py` verifies the six deployed model-file hashes before compiling. Scripts contain the exact data URLs/revisions and selection rules.

```powershell
python tests/evaluation/prepare.py
python tests/evaluation/shows.py
python tests/evaluation/standup.py
python tests/evaluation/run.py
python tests/evaluation/score.py
```

`metrics.json` contains corpus counts. `results.jsonl` records per-input/audio/reference/hypothesis evidence (paths, SHA-256, edits, turns in ms). `runtime.json` identifies production source, model and runtime bytes. The ignored `cache/` retains downloaded samples, text references, model hypotheses and actual turns (`*.out`). Raw show audio/captions are not redistributed. If YouTube changes availability, supply `cache/standup.webm` (video `GO9oUI4UIFo`, format `251-1`) and `cache/standup.ru.vtt` (publisher Russian captions); compare derived hashes before comparing numbers.
