#!/usr/bin/env python3
"""Print one table of test metrics for the whole repo.

Usage: python3 scripts/metrics.py [folder]   (default: the current folder)

Searches the folder for the reports the test tools write and prints line and
branch coverage plus mutation scores as Markdown. Inside GitHub Actions the
table is also added to the run's Summary page.

Reports it reads (the part name is the closest folder that is not a build folder):
  coverage-summary.json  Vitest (frontend)
  jacoco.csv             JaCoCo (Java services)
  coverage.json          coverage.py (AI agent)
  mutations.xml          PIT mutation testing (Java services)
"""

import csv
import json
import os
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

SKIPPED_DIRS = {"node_modules", ".git", ".venv", "htmlcov"}
BUILD_DIRS = {"target", "site", "jacoco", "pit-reports", "coverage", "reports"}


def part_name(report: Path, root: Path) -> str:
    """Name a report after its project folder, e.g. auth-service/target/site/jacoco/jacoco.csv -> auth-service."""
    for folder in reversed(report.relative_to(root).parent.parts):
        if folder not in BUILD_DIRS:
            return folder.removeprefix("coverage-").removeprefix("mutation-")
    return root.resolve().name


def ratio(covered: int, total: int) -> str:
    if total == 0:
        return "n/a"
    return f"{100 * covered / total:.1f}% ({covered}/{total})"


def vitest(path: Path) -> tuple[str, str]:
    total = json.loads(path.read_text())["total"]
    return (
        ratio(total["lines"]["covered"], total["lines"]["total"]),
        ratio(total["branches"]["covered"], total["branches"]["total"]),
    )


def jacoco(path: Path) -> tuple[str, str]:
    lines = [0, 0]
    branches = [0, 0]
    with path.open(newline="") as f:
        for row in csv.DictReader(f):
            lines[0] += int(row["LINE_COVERED"])
            lines[1] += int(row["LINE_COVERED"]) + int(row["LINE_MISSED"])
            branches[0] += int(row["BRANCH_COVERED"])
            branches[1] += int(row["BRANCH_COVERED"]) + int(row["BRANCH_MISSED"])
    return ratio(*lines), ratio(*branches)


def coverage_py(path: Path) -> tuple[str, str]:
    totals = json.loads(path.read_text())["totals"]
    return (
        ratio(totals["covered_lines"], totals["num_statements"]),
        ratio(totals.get("covered_branches", 0), totals.get("num_branches", 0)),
    )


def pit(path: Path) -> tuple[str, int, int, int]:
    mutations = ET.parse(path).getroot().findall("mutation")
    detected = sum(m.get("detected") == "true" for m in mutations)
    survived = sum(m.get("status") == "SURVIVED" for m in mutations)
    no_coverage = sum(m.get("status") == "NO_COVERAGE" for m in mutations)
    return ratio(detected, len(mutations)), detected, survived, no_coverage


COVERAGE_READERS = {"coverage-summary.json": vitest, "jacoco.csv": jacoco, "coverage.json": coverage_py}


def main() -> int:
    root = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    coverage_rows: list[tuple[str, str, str]] = []
    mutation_rows: list[tuple[str, str, int, int, int]] = []

    for folder, dirs, files in os.walk(root):
        dirs[:] = [d for d in dirs if d not in SKIPPED_DIRS]
        for file in files:
            path = Path(folder) / file
            if file in COVERAGE_READERS:
                coverage_rows.append((part_name(path, root), *COVERAGE_READERS[file](path)))
            elif file == "mutations.xml":
                mutation_rows.append((part_name(path, root), *pit(path)))

    out = ["## Test metrics", ""]
    if coverage_rows:
        out += ["| Part | Line coverage | Branch coverage |", "|---|---|---|"]
        out += [f"| {name} | {lines} | {branches} |" for name, lines, branches in sorted(coverage_rows)]
        out.append("")
    if mutation_rows:
        out += ["| Part | Mutation score | Killed | Survived | No test reaches it |", "|---|---|---|---|---|"]
        out += [f"| {n} | {score} | {k} | {s} | {nc} |" for n, score, k, s, nc in sorted(mutation_rows)]
        out.append("")
    if not coverage_rows and not mutation_rows:
        out += [f"No coverage or mutation reports found under {root}.", ""]

    text = "\n".join(out)
    print(text)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a") as f:
            f.write(text + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
