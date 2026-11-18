# Machine-verified Russian phone adapter (`-5`)

Install `ru-clean-phone.adapter` next to the existing GigaAM CTC encoder, vocabulary and LM. `-5` uses standard utterance boundaries and the production LM beam. `frozen.json` identifies the exact artifact and its dependencies. `dev.json` compares against the existing `-2` and `-4` results.

**Provenance.** The only phone source is `Malecc/asr_public_phone_calls_2` train shard 0, revision `b5fc77f6f717706e9d5e6f931ec5133465e14a78`. Use the PCM-hash split and cached int8 logits from `tests/phone-adapt`; check the pinned shard, manifest and PCM digests. The verifier walks the training split in shard order. For each clip, collapse repeated tokens and blanks from unadapted GigaAM CTC greedy decoding. Require every normalized word, in order, to equal the supplied reference (case, punctuation and е/ё ignored). Never salvage partial turns.

Of the 20 ms frames whose RMS meets the larger of 0.003 full scale and 8% of the clip's 95th-percentile RMS, at least 95% must lie within 280 ms of a lexical token emission and all within 450 ms. Blank-only, missing-energy and uncovered clips fail. Run independent Whisper.cpp small multilingual Q5_1 on the first 128 surviving clips, Russian greedy decoding without a reference prompt, prior context or temperature fallback. Require exact word-sequence agreement again. The budget is on verifier calls, not acceptances. `verification.json` records training IDs, decisions and evidence for the final gate. Unexamined clips are not used.

**Fit and freeze.** Start 257 residual scales and 257 biases at zero. Train 32 fixed epochs on the accepted clips only, with the verified GigaAM tokenization as the CTC target. No dev selection, checkpoint sweep or subsequent interpolation. The freeze records the adapter and audit digests before dev evaluation. `dev.py` runs the actual `-5` selector on all 160 development clips (1,095 original reference words), including questionable dev references, for comparability. Its `-2` and `-4` rows come from `tests/phone-adapt/dev.json` on that same split.

**Limits.** Machine consensus is not human review. Agreement selects easier, often shorter speech, and either model can miss a quiet or overlapping speaker. Energy proximity is a coverage proxy, not diarization or a guarantee of word boundaries. The split excludes identical PCM but does not establish call or speaker independence. These dev scores are not blind results.

From the repository root, after generating the pinned train-only cache and logits as in `tests/phone-adapt`:

```powershell
$env:PYTHONPATH='tests/evaluation/cache/whisperpy;tests/evaluation/cache/python'
py -3.11 tests/clean-phone/verify.py
Remove-Item Env:PYTHONPATH
python tests/clean-phone/train.py
python tests/clean-phone/dev.py
```

The first command uses the local pywhispercpp 1.5.1 wheel environment and the hash-checked `tests/evaluation/cache/ggml-small-q5_1.bin` weights. No evaluation audio is read there. To score an existing freeze, copy the artifact into `build/model-alternative` and run only `dev.py`.
