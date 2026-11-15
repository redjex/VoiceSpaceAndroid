#!/usr/bin/env python3
"""Extract the 50 unique runtime outcomes; fail on missing, failed or crashed runs."""
from pathlib import Path
import re

root = Path(__file__).resolve().parent
source = root / "validation-redesign-checks.txt"
text = source.read_text()
checks = {}
for line in text.splitlines():
    match = re.match(r"(PASS|FAIL) (\d{2}) (.+)", line)
    if match:
        checks[int(match[2])] = (match[1], match[3])
valid = set(checks) == set(range(1, 51)) and all(status == "PASS" for status, _ in checks.values())
valid = valid and "REDESIGN RESULT: 50/50 PASS; 0 FAIL" in text and "Process crashed" not in text
lines = ["Android redesign instrumentation evidence", f"Source: {source.name}",
         f"Verified: {len(checks)} unique named scenarios; success={valid}", ""]
lines += [f"{number:02d}. {status} — {name}" for number, (status, name) in sorted(checks.items())]
(root / "validation-redesign-inventory.txt").write_text("\n".join(lines) + "\n")
print("\n".join(lines))
raise SystemExit(0 if valid else 1)
