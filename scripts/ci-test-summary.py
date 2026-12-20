#!/usr/bin/env python3
"""Adds up JUnit XML test reports and prints a Markdown table, one row per folder of reports.

CI appends the table to the run's summary page (GITHUB_STEP_SUMMARY). Locally, after the tests:
    python3 scripts/ci-test-summary.py 'target/surefire-reports/TEST-*.xml'      (maid-booking)
    python3 scripts/ci-test-summary.py '*/build/test-results/jvmTest/*.xml'      (maid-on-demand)

--no-skips fails (exit 1) when any test was skipped. maid-booking's CI uses it: there the
PostgreSQL tests must run against the job's database, and they skip themselves when it can't
be reached. The same file is in both repositories; change both.
"""
import argparse
import glob
import os
import sys
import xml.etree.ElementTree as ET


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("patterns", nargs="+", help="glob patterns of JUnit XML files (quote them)")
    parser.add_argument("--no-skips", action="store_true", help="fail when any test was skipped")
    args = parser.parse_args()

    files = sorted({f for p in args.patterns for f in glob.glob(p, recursive=True)})
    if not files:
        print("No test reports found for: " + " ".join(args.patterns), file=sys.stderr)
        return 1

    rows: dict[str, list[int]] = {}
    skipped_names: list[str] = []
    for path in files:
        root = ET.parse(path).getroot()
        suites = [root] if root.tag == "testsuite" else root.findall("testsuite")
        group = os.path.dirname(path)
        totals = rows.setdefault(group, [0, 0, 0])
        for suite in suites:
            totals[0] += int(suite.get("tests", 0))
            totals[1] += int(suite.get("failures", 0)) + int(suite.get("errors", 0))
            totals[2] += int(suite.get("skipped", 0))
            for case in suite.iter("testcase"):
                if case.find("skipped") is not None:
                    skipped_names.append(f"{case.get('classname')}.{case.get('name')}")

    lines = ["| Reports | Tests | Failed | Skipped |", "|---|---:|---:|---:|"]
    for group, (tests, failed, skipped) in rows.items():
        lines.append(f"| `{group}` | {tests} | {failed} | {skipped} |")
    tests, failed, skipped = (sum(r[i] for r in rows.values()) for i in range(3))
    lines.append(f"| **All** | **{tests}** | **{failed}** | **{skipped}** |")
    print("\n".join(lines))

    if args.no_skips and skipped_names:
        print(f"\n{len(skipped_names)} tests were skipped, and this run allows none:", file=sys.stderr)
        for name in skipped_names[:20]:
            print(f"  {name}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
