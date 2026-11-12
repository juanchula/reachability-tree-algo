#!/usr/bin/env python3
"""Compile V4 Java v10/C in a temporary directory and check small examples."""
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
C = ROOT / "coverability_tree_c"


def call(command, cwd, expected=0):
    try:
        result = subprocess.run([str(c) for c in command], cwd=cwd, capture_output=True, text=True, timeout=30)
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise RuntimeError(f"No se pudo ejecutar {command[0]}: {exc}") from exc
    if result.returncode != expected:
        raise RuntimeError(f"{command[0]}: exit {result.returncode}, esperado {expected}\n{result.stdout}\n{result.stderr}")
    return result.stdout + result.stderr


def counts(text, expected):
    for label in ("Nodos explorados", "Marcados únicos (por hash)"):
        match = re.search(rf"^{re.escape(label)}:\s*(\d+)\s*$", text, re.MULTILINE)
        if not match or int(match.group(1)) != expected:
            raise AssertionError(f"Se esperaba {label}: {expected}\n{text}")


def main():
    with tempfile.TemporaryDirectory(prefix="v4-smoke-") as name:
        tmp = Path(name)
        classes = tmp / "classes"
        classes.mkdir()
        binary = tmp / "coverability_tree"
        call(["javac", "-cp", ROOT / "lib/*", "-d", classes, ROOT / "src/CoverabilityTreeAlgorithm_v10_batch_parallel.java"], tmp)
        call(["cc", "-O3", "-pthread", "-I", C / "include", *sorted((C / "src").glob("*.c")), "-lm", "-o", binary], tmp)
        omega = tmp / "omega.json"
        omega.write_text(json.dumps({"M0": [1], "I_minus": [[1]], "I_plus": [[2]],
                                    "subnet_definitions": [{"id": 0, "place_indices": [0], "trans_indices": [0]}]}))
        java = ["java", "-cp", f"{classes}:{ROOT}/lib/*", "CoverabilityTreeAlgorithm_v10_batch_parallel"]
        for label, command in (("Java v10", java), ("V4-C", [binary])):
            for fixture, expected in ((ROOT / "nets/net_2.json", 22), (omega, 2)):
                counts(call([*command, fixture, "2", "100"], tmp), expected)
                print(f"PASS {label}: {fixture.name}, {expected} nodos y hashes únicos")
            call([*command, tmp / "no-existe.json", "2", "100"], tmp, expected=1)
            print(f"PASS {label}: archivo ausente informa error")
    print("LÍMITE: conteos por hash no prueban igualdad de vectores ni corrección general de ω")


if __name__ == "__main__":
    try:
        main()
    except (AssertionError, RuntimeError) as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        raise SystemExit(1)
