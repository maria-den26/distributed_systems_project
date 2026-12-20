"""Compare Linux UDP counters around a series; fail on uncontrolled kernel errors."""
import json
import sys
from pathlib import Path

before = {r["container"]: r for r in json.loads(Path(sys.argv[1]).read_text(encoding="utf-8-sig"))}
after = {r["container"]: r for r in json.loads(Path(sys.argv[2]).read_text(encoding="utf-8-sig"))}
if before.keys() != after.keys():
    raise SystemExit("Container set changed during series")
fields = ["InErrors", "SndbufErrors", "NoPorts"]
totals = {key: sum(after[c][key]-before[c][key] for c in before) for key in fields}
if any(after[c][key] < before[c][key] for c in before for key in fields):
    raise SystemExit("Kernel counters reset during series")
print(json.dumps({"nodes": len(before), "delta": totals}, indent=2))
if any(totals.values()):
    raise SystemExit("Uncontrolled UDP errors: results require investigation")
