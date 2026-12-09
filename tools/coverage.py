#!/usr/bin/env python3
"""Reads the JaCoCo HTML footer of every module and prints per-metric totals, naming the module.

The HTML is the only format JaCoCo emits by default, and asking Gradle 9 for the CSV does not
resolve, so this parses the footer's first row: Total | instructions | pct | branches | pct | classes.

Every module gets its own line and its own floor. A total below the floor is not a passing grade,
it is a number nobody is reading — and a floor that only applies to one module is not a floor, it is
a module with a floor.
"""

import re
import sys
from pathlib import Path

# Every module that has code and therefore has a coverage report.
MODULES = ("core", "data-iso")

# A total below this is not a passing grade, it is a number nobody is reading.
FLOOR = 70


def cells_of(report: Path) -> list[str] | None:
    """The footer's cells, or None when the report is missing or unreadable."""
    if not report.exists():
        return None
    html = report.read_text()
    foot = re.search(r"<tfoot>.*?</tfoot>", html, re.DOTALL)
    if not foot:
        return None
    return [
        re.sub("<[^>]+>", "", cell).strip()
        for cell in re.findall(r"<td[^>]*>(.*?)</td>", foot.group(0))
    ]


def main() -> int:
    failed = 0
    for module in MODULES:
        report = Path(f"{module}/build/reports/jacoco/test/html/index.html")
        cells = cells_of(report)
        if cells is None:
            print(f"✗ sin informe JaCoCo legible en {report}")
            failed = 1
            continue
        if len(cells) < 7:
            print(f"✗ fila de total inesperada en {report}: {cells}")
            failed = 1
            continue

        print(f"\n  ── :{module} ──")
        print(f"  {'instrucciones':<16} {cells[1]:<22} {cells[2]}")
        print(f"  {'ramas':<16} {cells[3]:<22} {cells[4]}")
        print(f"  {'clases':<16} {cells[5]}   metodos cubiertos: {cells[6]}")
        print(f"  informe completo: {report}")

        pct = int(cells[2].rstrip("%")) if cells[2].endswith("%") else 0
        if pct < FLOOR:
            print(
                f"  ⚠ :{module} {pct}% de instrucciones: por debajo del {FLOOR}% "
                f"que este módulo se fijó como suelo"
            )
            failed = 1
    return failed


if __name__ == "__main__":
    sys.exit(main())
