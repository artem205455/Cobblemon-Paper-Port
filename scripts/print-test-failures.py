#!/usr/bin/env python3
"""Print failing JUnit XML test cases with their failure messages."""

from pathlib import Path
import sys
import xml.etree.ElementTree as ET

found = False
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
                found = True
                print(f"FAILED: {suite_name} :: {case.attrib.get('name')}")
                message = node.attrib.get("message", "")
                if message:
                    print(f"MESSAGE: {message}")
                text = (node.text or "").strip()
                for line in text.splitlines()[:30]:
                    print(line)
                print("-" * 72)

if not found:
    print("No failing test cases found in JUnit XML reports.")
    sys.exit(1)
