"""Report real instrumentation XML separately from emulator/execution failures."""

import os
from pathlib import Path
from xml.etree import ElementTree as ET

files = sorted(Path(".").glob("**/build/outputs/androidTest-results/**/TEST-*.xml"))
lines = [
    "### Installed Android journeys",
    "",
    "Emulator step: " + os.getenv("EMULATOR_OUTCOME", "unknown"),
]
count = skipped = failed = 0
for path in files:
    root = ET.parse(path).getroot()  # noqa: S314 -- JUnit XML generated locally by our own test runner.
    for case in root.iter("testcase"):
        count += 1
        skipped += case.find("skipped") is not None
        for kind in ("failure", "error"):
            issue = case.find(kind)
            if issue is not None:
                failed += 1
                lines.append(f"- {kind}: `{case.get('classname', '')}.{case.get('name', '')}`")
                lines.extend(["```text", *(issue.text or "").strip().splitlines()[:12], "```"])
if not files:
    lines.append(
        "No instrumentation XML was produced. Inspect emulator startup and command logs; no assertion outcome can be inferred."
    )
else:
    lines.append(f"{count} executed test records; {failed} failures/errors; {skipped} skipped.")
if failed:
    lines.append("Instrumentation reported failing test cases. See the assertions above, even if the emulator step also failed.")
elif os.getenv("EMULATOR_OUTCOME") != "success":
    lines.append("Emulator setup or execution failed; passing or missing XML does not establish a successful journey run.")
lines.append(
    "Fixture screenshots, when produced by tests, are retained with the reports. This is emulator evidence, not physical-device acceptance."
)
text = "\n".join(lines) + "\n"
print(text)
with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as output:
    output.write(text)

if failed or count <= skipped:
    raise SystemExit("Installed journeys require at least one executed test and no failing assertions")
