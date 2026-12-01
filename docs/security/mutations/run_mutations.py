"""Mutation runner for the output validator lists (MUTATION-RERUN-A83-A86, DECISIONS_REQUIRED A-95).

Usage (from the repository root, Windows or POSIX):
    python -I docs/security/mutations/run_mutations.py docs/security/mutations/a83_order_claim.py [name ...]

A list file defines TESTS (the surefire -Dtest value), MIN_TESTS (the least number of tests the control must run, so
a filter Maven did not receive whole is caught) and MUTANTS: (name, file relative to the repository root,
[(old, new), ...]). Every old text must occur exactly once (line endings are matched to the file). The runner first
runs the tests on the unchanged source (control: must pass), then each mutant. A mutant is RED only when surefire
reports failing tests, with the failing test classes printed; RED with every test failing is marked SUSPECT. A compile
error, a pattern that no longer compiles (static initializer error), a timeout or a run without a test summary is
INVALID, never RED (A-90 evidence correction: a runner that never started Maven reported every mutant as red). The
source is restored after every mutant and checked by SHA-256. Run it on a clean working tree, with no editor or other
session writing the mutated file.
"""
import hashlib
import os
import pathlib
import re
import runpy
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[3]
BACKEND = ROOT / "backend"
WRAPPER = BACKEND / ("mvnw.cmd" if os.name == "nt" else "mvnw")
SUMMARY = re.compile(r"^\[(?:INFO|ERROR|WARNING)\] Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: \d+\s*$",
                     re.M)


FAILED_CLASS = re.compile(r"<<< (?:FAILURE|ERROR)! -- in [\w.]*?\.(\w+)\s*$", re.M)
# A mutant that breaks a pattern fails every test in a static initializer: not a behavioural kill (review QA M1).
BROKEN = ("ExceptionInInitializerError", "PatternSyntaxException", "NoClassDefFoundError")
TIMEOUT_S = 900


def run_tests(tests):
    """Returns (verdict, detail, test count)."""
    # Full path to the wrapper: with NoDefaultCurrentDirectoryInExePath=1, a bare "mvnw.cmd" is never found.
    cmd = [str(WRAPPER), "-B", "-o", "test", "-Dtest=" + tests, "-Dsurefire.failIfNoSpecifiedTests=false"]
    try:
        out = subprocess.run(cmd, cwd=BACKEND, capture_output=True, text=True, encoding="utf-8", errors="replace",
                             shell=False, timeout=TIMEOUT_S).stdout
    except subprocess.TimeoutExpired:
        return "INVALID", f"timeout after {TIMEOUT_S} s", 0
    if "COMPILATION ERROR" in out:
        return "INVALID", "compile error", 0
    broken = [b for b in BROKEN if b in out]
    if broken:
        return "INVALID", "broken pattern: " + ", ".join(broken), 0
    totals = SUMMARY.findall(out)
    if not totals:
        return "INVALID", "no test summary", 0
    run, failed = int(totals[-1][0]), int(totals[-1][1]) + int(totals[-1][2])
    if not failed:
        return "GREEN", f"{run} passed", run
    classes = sorted(set(FAILED_CLASS.findall(out)))
    suspect = " SUSPECT: every test failed" if failed == run else ""
    return "RED", f"{failed} of {run} failing in {', '.join(classes) or '?'}{suspect}", run


def main():
    spec = runpy.run_path(sys.argv[1])
    only = set(sys.argv[2:])
    tests, mutants, minimum = spec["TESTS"], spec["MUTANTS"], spec["MIN_TESTS"]
    verdict, detail, count = run_tests(tests)
    print(f"control: {verdict} ({detail})", flush=True)
    if verdict != "GREEN":
        sys.exit("control run is not green: no mutant verdict is meaningful")
    # Review QA L6: a test filter that Maven did not receive whole would still be green, with fewer tests.
    if count < minimum:
        sys.exit(f"control ran {count} tests, fewer than MIN_TESTS={minimum}: the test filter did not apply")
    counts = {}
    for name, rel, pairs in mutants:
        if only and name not in only:
            continue
        path = ROOT / rel
        original = path.read_bytes()
        text = original.decode("utf-8")
        nl = "\r\n" if "\r\n" in text else "\n"
        mutated, problem = text, None
        for old, new in pairs:
            old, new = old.replace("\n", nl), new.replace("\n", nl)
            if mutated.count(old) != 1:
                problem = f"anchor found {mutated.count(old)} times: {old[:60]!r}"
                break
            mutated = mutated.replace(old, new)
        if problem:
            verdict, detail = "NOT APPLIED", problem
        else:
            path.write_bytes(mutated.encode("utf-8"))
            try:
                verdict, detail, _ = run_tests(tests)
            finally:
                path.write_bytes(original)
                if hashlib.sha256(path.read_bytes()).digest() != hashlib.sha256(original).digest():
                    sys.exit(f"source not restored: {rel}")
        counts[verdict] = counts.get(verdict, 0) + 1
        print(f"{verdict:12} {name} ({detail})", flush=True)
    print("summary:", ", ".join(f"{k} {v}" for k, v in sorted(counts.items())), flush=True)
    # Review QA L4: the last compiled class may be a mutant; the next build recompiles from the restored source
    # (newer timestamp), or run `./mvnw -o compile`.
    print("note: backend/target may hold the last mutant's class; the next build recompiles it", flush=True)


if __name__ == "__main__":
    main()
