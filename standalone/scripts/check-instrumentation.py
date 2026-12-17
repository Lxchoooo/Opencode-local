#!/usr/bin/env python3
"""Fail closed unless the requested Android instrumentation actually passed."""
import argparse
import pathlib
import sys
import xml.etree.ElementTree as ET


def validate_report(root):
    if root.tag not in ("testsuites", "testsuite"):
        raise ValueError("expected JUnit testsuite or testsuites")
    for suite in root.iter():
        if suite.tag not in ("testsuite", "testsuites"):
            continue
        # AGP writes both an aggregate and per-class counters. A runner can
        # report an error in the aggregate without writing a testcase failure.
        cases = list(suite.iter("testcase"))
        expected = {"tests": len(cases)}
        for attribute, child in (("failures", "failure"), ("errors", "error"), ("skipped", "skipped")):
            expected[attribute] = sum(case.find(child) is not None for case in cases)
        for name, count in expected.items():
            raw = suite.get(name)
            if raw is not None and (not raw.isascii() or not raw.isdecimal() or int(raw) != count):
                raise ValueError(f"inconsistent {name}={raw!r}; report contains {count}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("results", type=pathlib.Path)
    parser.add_argument("--class", dest="class_name", help="Require this fully qualified test class")
    parser.add_argument("--method", help="Require this exact method (requires --class)")
    parser.add_argument("--exact-count", type=int, help="Require this total, with all cases matching the requested filter")
    parser.add_argument("--device", help="Require the suite's AGP device property to match this serial")
    args = parser.parse_args()
    if args.method and not args.class_name:
        parser.error("--method requires --class")
    if args.exact_count is not None and args.exact_count < 1:
        parser.error("--exact-count must be positive")
    if not args.results.is_dir():
        parser.error("Instrumentation results directory does not exist")

    cases = []
    for report in sorted(args.results.rglob("TEST-*.xml")):
        try:
            root = ET.parse(report).getroot()
            validate_report(root)
            if args.device:
                for suite in root.iter("testsuite"):
                    if suite.findall("testcase"):
                        devices = [p.get("value") for p in
                                   suite.findall("./properties/property[@name='device']")]
                        if devices != [args.device]:
                            raise ValueError(f"expected tests from device {args.device!r}, got {devices!r}")
            cases.extend(root.iter("testcase"))
        except (ET.ParseError, OSError, ValueError) as error:
            sys.exit(f"Unreadable instrumentation report: {report.name}: {error}")

    executed = [case for case in cases if case.find("skipped") is None]
    failures = [case for case in cases if case.find("failure") is not None or case.find("error") is not None]
    print(f"Instrumented cases executed={len(executed)}, failures={len(failures)}, skipped={len(cases)-len(executed)}")
    if not executed:
        sys.exit("Runner did not execute any test; Gradle success is insufficient")
    if failures:
        sys.exit("Instrumented test failure")

    target = [case for case in executed
              if (not args.class_name or case.get("classname") == args.class_name)
              and (not args.method or case.get("name") == args.method)]
    if args.class_name:
        skipped_target = any(
            case.find("skipped") is not None
            and case.get("classname") == args.class_name
            and (not args.method or case.get("name") == args.method) for case in cases
        )
        if not target or skipped_target:
            sys.exit("Requested Android instrumentation did not run or was skipped")
        print(f"Requested instrumentation passed: {len(target)} case(s)")
    if args.exact_count is not None and not len(target) == len(cases) == args.exact_count:
        sys.exit(f"Expected exactly {args.exact_count} matching executed case(s) and no extra cases")


if __name__ == "__main__":
    main()
