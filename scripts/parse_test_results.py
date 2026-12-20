#!/usr/bin/env python3
"""Parse Gradle JUnit XML reports and emit an English Markdown summary."""

from __future__ import annotations

import argparse
import html
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def sanitize_cell(value: str) -> str:
    cleaned = " ".join(value.replace("|", "\\|").split())
    return cleaned


def parse_suite(xml_path: Path) -> dict:
    tree = ET.parse(xml_path)
    root = tree.getroot()
    if root.tag == "testsuite":
        suites = [root]
    elif root.tag == "testsuites":
        suites = list(root.findall("testsuite"))
    else:
        suites = []

    results = []
    for suite in suites:
        name = suite.attrib.get("name") or xml_path.stem.removeprefix("TEST-")
        tests = int(suite.attrib.get("tests", "0") or 0)
        failures = int(suite.attrib.get("failures", "0") or 0)
        errors = int(suite.attrib.get("errors", "0") or 0)
        skipped = int(suite.attrib.get("skipped", "0") or 0)
        time_sec = float(suite.attrib.get("time", "0") or 0.0)

        failed_cases = []
        for testcase in suite.findall("testcase"):
            failure = testcase.find("failure")
            error = testcase.find("error")
            issue = failure if failure is not None else error
            if issue is not None:
                case_name = testcase.attrib.get("name", "unknown")
                class_name = testcase.attrib.get("classname", name)
                message = (issue.attrib.get("message") or "").strip()
                body = (issue.text or "").strip().splitlines()
                excerpt = body[0] if body else ""
                failed_cases.append(
                    {
                        "classname": class_name,
                        "name": case_name,
                        "kind": "Error" if error is not None else "Failure",
                        "message": message or excerpt or "No failure details recorded.",
                    }
                )

        results.append(
            {
                "name": name,
                "tests": tests,
                "failures": failures,
                "errors": errors,
                "skipped": skipped,
                "time": time_sec,
                "failed_cases": failed_cases,
            }
        )
    return {"suites": results}


def build_markdown(results_dir: Path) -> tuple[str, bool]:
    xml_files = sorted(results_dir.glob("TEST-*.xml"))
    if not xml_files:
        xml_files = sorted(results_dir.glob("*.xml"))

    if not xml_files:
        lines = [
            "## Unit Test Report",
            "",
            f"> ⚠️ No JUnit XML report files were found in `{results_dir}`.",
            ">",
            "> This usually means Gradle failed during project configuration, dependency resolution, or Kotlin compilation before unit tests could execute. Check the test step log above for details.",
            "",
        ]
        return "\n".join(lines), False

    suites: list[dict] = []
    parse_errors: list[str] = []
    for xml_file in xml_files:
        try:
            parsed = parse_suite(xml_file)
            suites.extend(parsed["suites"])
        except ET.ParseError as exc:
            parse_errors.append(f"{xml_file.name}: {exc}")

    total_tests = sum(s["tests"] for s in suites)
    total_failures = sum(s["failures"] for s in suites)
    total_errors = sum(s["errors"] for s in suites)
    total_skipped = sum(s["skipped"] for s in suites)
    total_passed = max(0, total_tests - total_failures - total_errors - total_skipped)
    total_time = sum(s["time"] for s in suites)
    has_failures = (total_failures + total_errors) > 0 or bool(parse_errors)

    status_badge = "✅ All unit tests passed" if not has_failures else "❌ Some unit tests failed or errored"

    lines = [
        "## Unit Test Report (JUnit Summary)",
        "",
        f"**Overall Status:** {status_badge}",
        "",
        "| Metric | Value |",
        "| :--- | :---: |",
        f"| Total Tests | {total_tests} |",
        f"| Passed | {total_passed} |",
        f"| Failed | {total_failures} |",
        f"| Errors | {total_errors} |",
        f"| Skipped | {total_skipped} |",
        f"| Total Duration | {total_time:.2f} s |",
        "",
        "### Test Suites Breakdown",
        "",
        "| Test Suite | Total | Passed | Failed | Errors | Skipped | Duration (s) | Status |",
        "| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: |",
    ]

    for suite in sorted(suites, key=lambda item: item["name"]):
        passed = max(
            0,
            suite["tests"] - suite["failures"] - suite["errors"] - suite["skipped"],
        )
        suite_ok = (suite["failures"] + suite["errors"]) == 0
        icon = "✅" if suite_ok else "❌"
        lines.append(
            "| `{name}` | {tests} | {passed} | {failures} | {errors} | {skipped} | {time:.2f} | {icon} |".format(
                name=sanitize_cell(suite["name"]),
                tests=suite["tests"],
                passed=passed,
                failures=suite["failures"],
                errors=suite["errors"],
                skipped=suite["skipped"],
                time=suite["time"],
                icon=icon,
            )
        )

    failed_items = [case for suite in suites for case in suite["failed_cases"]]
    if failed_items:
        lines.extend(["", "### Failed Tests", ""])
        for item in failed_items:
            msg = html.escape(sanitize_cell(item["message"]))[:400]
            lines.append(
                f"- **{item['kind']}** `{sanitize_cell(item['classname'])}.{sanitize_cell(item['name'])}`: {msg}"
            )

    if parse_errors:
        lines.extend(["", "### XML Parse Errors", ""])
        for err in parse_errors:
            lines.append(f"- `{sanitize_cell(err)}`")

    lines.append("")
    return "\n".join(lines), has_failures


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Parse JUnit XML test results and output an English Markdown summary."
    )
    parser.add_argument(
        "--results-dir",
        type=Path,
        default=Path("app/build/test-results/testDebugUnitTest"),
        help="Directory containing JUnit XML files",
    )
    parser.add_argument(
        "--summary-file",
        type=Path,
        default=None,
        help="Optional output Markdown path (defaults to stdout)",
    )
    parser.add_argument(
        "--fail-on-error",
        action="store_true",
        help="Return exit code 1 if any test failed or no reports were found",
    )
    args = parser.parse_args()

    markdown, has_failures = build_markdown(args.results_dir)
    if args.summary_file is not None:
        args.summary_file.parent.mkdir(parents=True, exist_ok=True)
        with args.summary_file.open("a", encoding="utf-8") as handle:
            handle.write(markdown + "\n")
    else:
        sys.stdout.write(markdown + "\n")

    if args.fail_on_error and (has_failures or not list(args.results_dir.glob("*.xml"))):
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
