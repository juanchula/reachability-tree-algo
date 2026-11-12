#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
NET="nets/net_2.json"
THREADS=4
BATCH_SIZE=100
OUT_DIR="$ROOT_DIR/benchmark_results/$(date +%Y%m%d_%H%M%S)"
RUN_JAVA=true
RUN_C=true

show_help() {
  cat <<'HELP'
Uso: scripts/run_reproducible.sh [--net FILE] [--threads N] [--batch-size N] [--output DIR] [--skip-java] [--skip-c]

Compila y ejecuta V4 Java v10 y/o V4-C sobre la misma red JSON.
HELP
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --net) NET="$2"; shift 2 ;;
    --threads) THREADS="$2"; shift 2 ;;
    --batch-size) BATCH_SIZE="$2"; shift 2 ;;
    --output) OUT_DIR="$2"; shift 2 ;;
    --skip-java) RUN_JAVA=false; shift ;;
    --skip-c) RUN_C=false; shift ;;
    -h|--help) show_help; exit 0 ;;
    *) echo "Argumento desconocido: $1" >&2; show_help; exit 2 ;;
  esac
done

mkdir -p "$OUT_DIR"
SUMMARY="$OUT_DIR/summary.md"
NET_PATH="$NET"
[[ -f "$NET_PATH" ]] || NET_PATH="$ROOT_DIR/$NET"
[[ -f "$NET_PATH" ]] || { echo "No existe red $NET" >&2; exit 1; }

{
  echo "# V4 reproducible run"
  echo
  echo "- Fecha: $(date '+%Y-%m-%dT%H:%M:%S%z')"
  echo "- Red: $NET_PATH"
  echo "- Threads: $THREADS"
  echo "- Batch_size: $BATCH_SIZE"
} > "$SUMMARY"

if [[ "$RUN_JAVA" == true ]]; then
  mkdir -p "$ROOT_DIR/bin"
  javac -cp "$ROOT_DIR/lib/*" -d "$ROOT_DIR/bin" "$ROOT_DIR/src/CoverabilityTreeAlgorithm_v10_batch_parallel.java" > "$OUT_DIR/java_compile.log" 2>&1
  START_NS=$(python3 - <<'PY'
import time; print(time.time_ns())
PY
)
  java -Xmx4g -cp "$ROOT_DIR/bin:$ROOT_DIR/lib/*" CoverabilityTreeAlgorithm_v10_batch_parallel "$NET_PATH" "$THREADS" "$BATCH_SIZE" > "$OUT_DIR/java_v10.log" 2>&1
  END_NS=$(python3 - <<'PY'
import time; print(time.time_ns())
PY
)
  echo "- Java_v10_wall_ms: $(( (END_NS - START_NS) / 1000000 ))" >> "$SUMMARY"
  grep -E 'Nodos explorados|Tiempo de ejecución|Marcados únicos|Total' "$OUT_DIR/java_v10.log" >> "$SUMMARY" || true
fi

if [[ "$RUN_C" == true ]]; then
  make -C "$ROOT_DIR/coverability_tree_c" > "$OUT_DIR/c_make.log" 2>&1
  START_NS=$(python3 - <<'PY'
import time; print(time.time_ns())
PY
)
  "$ROOT_DIR/coverability_tree_c/coverability_tree" "$NET_PATH" "$THREADS" "$BATCH_SIZE" > "$OUT_DIR/c_v10.log" 2>&1
  END_NS=$(python3 - <<'PY'
import time; print(time.time_ns())
PY
)
  echo "- C_v10_wall_ms: $(( (END_NS - START_NS) / 1000000 ))" >> "$SUMMARY"
  grep -E 'Nodos explorados|Tiempo de ejecución|Total nodes|Total time|Estados|nodes' "$OUT_DIR/c_v10.log" >> "$SUMMARY" || true
fi

cat "$SUMMARY"
