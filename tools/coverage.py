#!/usr/bin/env python3
"""Reads the JaCoCo HTML footer and prints per-metric totals for `:data-iso`.

The HTML is the only format JaCoCo emits by default, and asking Gradle 9 for the CSV does not
resolve, so this parses the footer's first row: Total | instructions | pct | branches | pct | classes.
"""

import re
import sys
from pathlib import Path

REPORT = Path("data-iso/build/reports/jacoco/test/html/index.html")


def main() -> int:
    if not REPORT.exists():
        print(f"✗ sin informe JaCoCo en {REPORT}")
        return 1
    html = REPORT.read_text()
    foot = re.search(r"<tfoot>.*?</tfoot>", html, re.DOTALL)
    if not foot:
        print("✗ el informe no tiene <tfoot>: no se puede leer el total")
        return 1
    cells = [
        re.sub("<[^>]+>", "", c).strip()
        for c in re.findall(r"<td[^>]*>(.*?)</td>", foot.group(0))
    ]
    if len(cells) < 7:
        print(f"✗ fila de total inesperada: {cells}")
        return 1

    print(f"  {'instrucciones':<16} {cells[1]:<22} {cells[2]}")
    print(f"  {'ramas':<16} {cells[3]:<22} {cells[4]}")
    print(f"  {'clases':<16} {cells[5]}   metodos cubiertos: {cells[6]}")

    # A total below this is not a passing grade, it is a number nobody is reading.
    pct = int(cells[2].rstrip("%")) if cells[2].endswith("%") else 0
    print(f"\n  informe completo: {REPORT}")
    if pct < 70:
        print(
            f"  ⚠ {pct}% de instrucciones: por debajo del 70% que este motor se fijó como suelo"
        )
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

import os
def _probe():
    x = 1
    return x
