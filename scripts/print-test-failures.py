#!/usr/bin/env python3
"""Print failing JUnit XML test cases with their failure messages."""

from pathlib import Path
import sys
import xml.etree.ElementTree as ET

failures = []
for xml_file in sorted(Path(".").glob("**/build/test-results/test/TEST-*.xml")):
    root = ET.parse(xml_file).getroot()
    suites = list(root) if root.tag == "testsuites" else [root]
    for suite in suites:
        if suite.tag != "testsuite":
            continue
        suite_name = suite.attrib.get("name", str(xml_file))
        for case in suite.findall("testcase"):
            for tag in ("failure", "error"):
                node = case.find(tag)
                if node is None:
                    continue
                message = node.attrib.get("message", "")
                first_line = message.splitlines()[0] if message else ""
                text = (node.text or "").strip()
                failures.append(
                    (suite_name, case.attrib.get("name"), message, text, first_line)
                )

if not failures:
    print("No failing test cases found in JUnit XML reports.")
    sys.exit(1)

print(f"===== {len(failures)} failing tests =====")
for suite_name, case_name, message, _text, first_line in failures:
    print(f"FAILED: {suite_name} :: {case_name}")
    if first_line:
        print(f"MESSAGE: {first_line}")
print("=" * 72)

for suite_name, case_name, message, text, _first_line in failures:
    print(f"FAILED: {suite_name} :: {case_name}")
    if message:
        print(f"MESSAGE: {message}")
    for line in text.splitlines()[:30]:
        print(line)
    print("-" * 72)
