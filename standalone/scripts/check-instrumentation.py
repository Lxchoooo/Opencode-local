#!/usr/bin/env python3
"""Fail closed unless the requested Android instrumentation actually passed."""
import argparse
import pathlib
import sys
import xml.etree.ElementTree as ET


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("results", type=pathlib.Path)
    parser.add_argument("--class", dest="class_name", help="Require this fully qualified test class")
    parser.add_argument("--method", help="Require this exact method (requires --class)")
    args = parser.parse_args()
    if args.method and not args.class_name:
        parser.error("--method requires --class")
    if not args.results.is_dir():
        parser.error("Instrumentation results directory does not exist")

    cases = []
    for report in sorted(args.results.rglob("TEST-*.xml")):
        try:
            cases.extend(ET.parse(report).getroot().iter("testcase"))
        except ET.ParseError as error:
            sys.exit(f"Unreadable instrumentation report: {report.name}: {error}")

    executed = [case for case in cases if case.find("skipped") is None]
    failures = [case for case in executed if case.find("failure") is not None or case.find("error") is not None]
    print(f"Instrumented cases executed={len(executed)}, failures={len(failures)}, skipped={len(cases)-len(executed)}")
    if not executed:
        sys.exit("Runner did not execute any test; Gradle success is insufficient")
    if failures:
        sys.exit("Instrumented test failure")

    if args.class_name:
        target = [case for case in cases if case.get("classname") == args.class_name
                  and (not args.method or case.get("name") == args.method)]
        if not target or any(case.find("skipped") is not None for case in target):
            sys.exit("Requested Android instrumentation did not run or was skipped")
        print(f"Requested instrumentation passed: {len(target)} case(s)")


if __name__ == "__main__":
    main()
