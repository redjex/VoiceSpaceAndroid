# Does the phone adapter train on one-sided references?

The first publisher train shard contains **4,336 WAVs; all are 16 kHz, 16-bit, single-channel PCM**. This was read from the embedded audio headers, before the adapter frontend. In all 48 audited clips, decoding that WAV as signed 16-bit mono reproduces the training PCM SHA-256 exactly. No second channel was discarded by the adapter for these clips. This cannot establish what was recorded upstream: a mono waveform can contain either or both parties.

## Findings (48 actual train clips, 150.39 seconds, 250 reference words)

**Eight clips have corroborated extra passages; none meets the strict proxy for an entirely unreferenced second speaker.** This supports investigating incomplete references, but does not establish systematic missing-side labeling. In the other 40 clips, 31 have unresolved insertions and nine have no insertions in either recognizer. GigaAM had 100 substitutions / 5 deletions / 97 insertions and Whisper had 119 / 12 / 76. With such high disagreement against the reference, raw insertion counts alone are weak evidence.

Across the eight clips, nine corroborated passages contain 24 words. Seven passages had a single assigned speaker throughout; two included unassigned words. The diarizer found one speaker on 31 clips and two on 17. Of the latter, exact Whisper/reference matches were assigned to both speakers in four clips, to only one in four, and to neither in nine. In particular, absence of matches is common even for the purportedly covered speaker, limiting sensitivity.

Two examples, using PCM digest prefixes rather than private text:

* `056ee499c141`: four extra words at 2.86–4.14 s. Speaker 1 has nine exact reference matches and speaker 2 has one. The passage maps partly to speaker 2 and partly to uncertain timing: plausible partial omission, not an entirely absent speaker.
* `001092d3e27b`: three extra words at 0.18–0.72 s. Only one speaker detected, with one reference match. Both recognizers support extra words, but the speaker evidence gives no basis for calling them the other party.

## How the audit works

* Sample: sort the frozen 1,024 adapter **training** clips by full PCM SHA-256; take the first 48, without conditioning on errors, length, words, or number of speakers. Clips are not necessarily independent calls. This describes the adapter's selected data from one shard, not the publisher's entire dataset.
* Recognize each clip without a reference prompt, once with the application's unadapted GigaAM `-2` and once with OpenAI Whisper `small` (multilingual, Russian, temperature zero, CPU, word timestamps). Use the original publisher reference; verify normalized text against the training manifest. Align lowercase words (`ё→е`, strip punctuation) by Levenshtein distance. M/S/D/I mean exact match, substitution, deletion, insertion relative to the reference. D has no audio-side timestamp and cannot be attributed to a speaker here.
* A corroborated passage requires **at least two consecutive words** matching exactly across recognizers, each aligned as an insertion at the **same reference gap** in both. This guards against counting a shared word elsewhere in the clip. It can miss real omissions for inflection, punctuation-induced tokenization, repeats, ASR errors, and competing optimal alignments. Even two recognizers can agree on a hallucination or a nonverbatim reference.
* Diarize each complete clip independently with the app's offline quantized Nemotron. Label each Whisper word with the speaker turn covering ≥50% of its timestamped duration only if every competing speaker covers <25%; otherwise `?`. `speakers` in `evidence.json` gives **M/S/I counts for every detected speaker** (empty if no attributable words), plus `?` where needed. M/(M+S+I) measures exact reference match among hypothesized words attributed to that speaker, **not** recall of human speech. `both_match_by_speaker` is the subset of M where GigaAM also matched that reference token. `turns_ms` entries are [start, end, speaker]. Speaker IDs reset per clip. Multiple normalized tokens from one Whisper word inherit its interval.
* The strict **missing-side proxy** requires a corroborated passage entirely on one assigned speaker with zero exact reference matches anywhere in that clip, and ≥2 exact reference words on a different assigned speaker. Other corroborated passages are evidence for missing *words*, ambiguous about the *side*. Singletons and one-model-only insertions are unresolved. No-insertion clips need not have complete transcripts: both recognizers could miss speech. Short clips, overlap, boundary errors, or speaker merges/splits can defeat this test in either direction.

**Human listening: none.** No reference was independently transcribed or speaker-labeled by a person in this audit. For adjudication, have Russian-speaking reviewers first listen to the full original mono WAV without hypotheses, mark locally anonymous speakers/overlap and intelligible spans, then compare the publisher reference to each turn. Review both flagged and unflagged clips. A diarizer speaker slot is not a known phone endpoint.

## Reproduce from repo root

Use the pinned train shard and `build/phone-adapt/manifest.json` + `.pcm` from `tests/phone-adapt/prepare.py` (see its README for the shard download). Use the existing `build/model-alternative` `-2` files, `build/nemotron` quantized model and desktop ORT jar 1.24.3. Requires JDK 17+, Python 3.11, NumPy, PyArrow 26.0.1, SoundFile 0.14.0, CPU torch 2.10.0 and `openai-whisper==20250625`. The first Whisper run downloads `small.pt` to `build/phone-audit` if absent. No audio is uploaded by these steps.

```powershell
python tests/phone-audit/infer.py inspect
python tests/phone-audit/infer.py java
python tests/phone-audit/infer.py whisper
python tests/phone-audit/score.py
```

The last step checks the full redacted result against `evidence.json`; `--write` regenerates it. Exact model/shard/manifest/WAV/PCM digests are in the JSON. The only utterance-bearing audit intermediates (`java.tsv`, `whisper.jsonl`) stay locally under `build/phone-audit`. Do not publish them. No audio, filenames, reference text, or model transcript text is included in the public evidence.
