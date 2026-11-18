"""Build comparable metrics and guard against truncated/mismatched runs. See ASR-COMPARISON.md."""
from asr_edits import score, cache
from prepare import base
import json,sys

tags=['baseline','selected','whisper','confirm-baseline','confirm-selected']
report={}; rows={}
for tag in tags:
    report[tag]=score(tag)
    entries=json.loads((cache/(tag+'-edits.json')).read_text('utf8'))
    assert len(entries)==(224 if tag in ('baseline','selected') else 2), tag
    rows[tag]={e['id']:e for e in entries}; assert len(rows[tag])==len(entries)
for tag,baseline in [('selected','baseline'),('whisper','baseline'),('confirm-selected','confirm-baseline')]:
    for k,e in rows[tag].items():
        assert all(e[v]==rows[baseline][k][v] for v in ['sha256','ref_hash']),k
for tag in ['selected','confirm-selected']:
    baseline=tag.replace('selected','baseline')
    for group,st in report[tag].items():
        assert st['edits']<=report[baseline][group]['edits'],(tag,group,st)
new={tag:[e for k,e in entries.items() if k.split('/')[0] in ('holdout','confirmation')] for tag,entries in rows.items()}
print(json.dumps(dict(metrics=report,new_clips=new),indent=2))
