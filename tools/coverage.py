#!/usr/bin/env python3
"""Reads the Kover XML report of every module and prints per-metric totals, naming the module.

The measurement used to scrape the `<tfoot>` of the JaCoCo HTML report with a regex. That made the
number depend on the format of an HTML page nobody controls: if JaCoCo changed its format, the
measurement became a parse error instead of a number, and the number is the thing that matters. Kover
writes a real XML report, and **the floor is enforced by the build** —`koverVerify`, during `check`—,
not by this script. This one only reports.

The counters are read from the CLASS level, never from the methods: a class repeats its own totals
at the end, so summing every counter would count the code twice.
"""

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

# Every module that has code and therefore has a coverage report.
MODULES = ("core", "data-iso")


def totals_of(report: Path) -> dict[str, tuple[int, int]] | None:
    """The module's totals per metric as {metric: (missed, covered)}, or None if it cannot be read."""
    if not report.exists():
        return None
    try:
        root = ET.parse(report).getroot()
    except ET.ParseError:
        return None
    totals: dict[str, list[int]] = {}
    for cls in root.iter("class"):
        for counter in cls.findall("counter"):
            bucket = totals.setdefault(counter.get("type", ""), [0, 0])
            bucket[0] += int(counter.get("missed", 0))
            bucket[1] += int(counter.get("covered", 0))
    return {metric: (missed, covered) for metric, (missed, covered) in totals.items()}


def classes_of(report: Path) -> int:
    """How many classes the report names."""
    return len(list(ET.parse(report).getroot().iter("class")))


def percentage(covered: int, total: int) -> float:
    """The covered share, as a percentage. No code is 0 %, not 100 %."""
    return (covered * 100 / total) if total else 0.0


def main() -> int:
    failed = 0
    for module in MODULES:
        report = Path(f"{module}/build/reports/kover/report.xml")
        totals = totals_of(report)
        if totals is None:
            print(f"✗ sin informe Kover legible en {report}")
            failed = 1
            continue

        print(f"\n  ── :{module} ──")
        for label, metric in (("instrucciones", "INSTRUCTION"), ("ramas", "BRANCH")):
            missed, covered = totals.get(metric, (0, 0))
            total = missed + covered
            print(
                f"  {label:<16} {covered} of {total:<16} {percentage(covered, total):.0f}%"
            )
        _, covered_methods = totals.get("METHOD", (0, 0))
        print(
            f"  {'clases':<16} {classes_of(report)}   metodos cubiertos: {covered_methods}"
        )
        print(f"  informe completo: {report}")
    return failed


if __name__ == "__main__":
    sys.exit(main())
