#!/bin/bash

# ============================================================================
# Comparación Rápida: TINA vs Nuestro Algoritmo (Side-by-Side)
# ============================================================================
# 
# Ejecuta una comparación rápida entre TINA y nuestro algoritmo
# mostrando resultados en tiempo real.
#
# Uso: ./comparacion_rapida.sh <archivo.json> [archivo.pnml]
#
# ============================================================================

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TINA_BIN="/Applications/nd.app/Contents/MacOS/bin/tina"
NUESTRO_BIN="$SCRIPT_DIR/bin"
NUESTRO_LIB="$SCRIPT_DIR/lib"

# Colores
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
MAGENTA='\033[0;35m'
CYAN='\033[0;36m'
NC='\033[0m'

log_header() { echo -e "\n${MAGENTA}╔════════════════════════════════════════╗${NC}"; echo -e "${MAGENTA}║${NC} ${CYAN}$*${NC}"; echo -e "${MAGENTA}╚════════════════════════════════════════╝${NC}\n"; }
log_info() { echo -e "${BLUE}➜${NC} $*"; }
log_success() { echo -e "${GREEN}✓${NC} $*"; }
log_error() { echo -e "${RED}✗${NC} $*" >&2; }

show_usage() {
    cat << EOF
⚡ Comparación Rápida: TINA vs Nuestro Algoritmo

USO:
    $0 <archivo.json> [archivo.pnml]

DESCRIPCIÓN:
    Ejecuta ambos algoritmos sobre la misma red (o redes equivalentes)
    y muestra una comparación side-by-side de resultados.

PARÁMETROS:
    <archivo.json>   Archivo JSON para nuestro algoritmo
    [archivo.pnml]   Archivo PNML para TINA (opcional, si no se provee usa el mismo nombre)

EJEMPLOS:
    # Comparar red pequeña
    $0 nets/net_1.json

    # Comparar con archivos diferentes
    $0 nets/net_1.json nets/net_1_tina.pnml

    # Red grande con timeout
    TINA_TIMEOUT=60 $0 nets/net_3_omega.json

SALIDA:
    Muestra en consola:
    - Tiempo de ejecución de cada uno
    - Estados/nodos generados
    - Detección de omegas (solo nuestro algoritmo)
    - Tabla comparativa final

EOF
}

# ============================================================================
# PARSING
# ============================================================================

if [[ $# -lt 1 ]]; then
    show_usage
    exit 1
fi

JSON_FILE="$1"
PNML_FILE="${2:-${JSON_FILE%.json}_tina.pnml}"
TINA_TIMEOUT="${TINA_TIMEOUT:-300}"

# Verificar archivos
if [[ ! -f "$JSON_FILE" ]]; then
    log_error "Archivo JSON no encontrado: $JSON_FILE"
    exit 1
fi

# ============================================================================
# PREPARACIÓN
# ============================================================================

log_header "Comparación Rápida: TINA vs Nuestro Algoritmo"

basename=$(basename "$JSON_FILE" .json)
TMP_DIR="/tmp/tina_compare_$$"
mkdir -p "$TMP_DIR"

log_info "Red: $basename"
log_info "JSON: $JSON_FILE"
log_info "PNML: $PNML_FILE (si existe)"
log_info "Timeout TINA: ${TINA_TIMEOUT}s"

# Verificar compilación
if [[ ! -d "$NUESTRO_BIN" ]]; then
    log_info "Compilando nuestro algoritmo..."
    mkdir -p "$NUESTRO_BIN"
    javac -cp "$NUESTRO_LIB/*" -d "$NUESTRO_BIN" "$SCRIPT_DIR/src/CoverabilityTreeAlgorithm_v5_sequential.java" 2>/dev/null || true
fi

# ============================================================================
# EJECUCIÓN - TINA
# ============================================================================

log_header "1. Ejecutando TINA"

if [[ -f "$PNML_FILE" ]]; then
    log_info "Archivo PNML encontrado: $PNML_FILE"
    
    TINA_OUTPUT="$TMP_DIR/tina_output.ts"
    TINA_LOG="$TMP_DIR/tina.log"
    
    log_info "Ejecutando: tina -C $PNML_FILE $TINA_OUTPUT"
    
    start_time=$(date +%s%N)
    
    if timeout "$TINA_TIMEOUT" "$TINA_BIN" -C "$PNML_FILE" "$TINA_OUTPUT" > "$TINA_LOG" 2>&1; then
        end_time=$(date +%s%N)
        tina_time=$(( (end_time - start_time) / 1000000 ))
        
        # Extraer estadísticas
        tina_states=$(grep -E "^\s*states\s+" "$TINA_OUTPUT" 2>/dev/null | awk '{print $2}' | head -1)
        tina_trans=$(grep -E "^\s*transitions\s+" "$TINA_OUTPUT" 2>/dev/null | awk '{print $2}' | head -1)
        
        if [[ -z "$tina_states" ]]; then
            tina_states=$(grep -c "^\d\+ :" "$TINA_OUTPUT" 2>/dev/null || echo "0")
        fi
        
        log_success "TINA completado en ${tina_time}ms"
        log_info "  Estados: ${tina_states:-?}"
        log_info "  Transiciones: ${tina_trans:-?}"
        
        TINA_STATUS="OK"
    else
        exit_code=$?
        end_time=$(date +%s%N)
        tina_time=$(( (end_time - start_time) / 1000000 ))
        
        if [[ $exit_code -eq 124 ]]; then
            log_error "TINA: TIMEOUT después de ${TINA_TIMEOUT}s"
            log_warn "  → Probablemente red no-acotada (nuestro algoritmo terminará con omegas)"
            TINA_STATUS="TIMEOUT"
            tina_states="N/A"
            tina_trans="N/A"
        else
            log_error "TINA: ERROR (exit code: $exit_code)"
            TINA_STATUS="ERROR"
            tina_states="N/A"
            tina_trans="N/A"
        fi
    fi
else
    log_warn "Archivo PNML no encontrado: $PNML_FILE"
    log_info "  Para comparar con TINA, necesitás el archivo en formato .pnml"
    log_info "  Podés convertirlo con: ./convert_to_formats.sh --converters tina --input nets/"
    TINA_STATUS="N/A"
    tina_time="N/A"
    tina_states="N/A"
    tina_trans="N/A"
fi

# ============================================================================
# EJECUCIÓN - NUESTRO ALGORITMO
# ============================================================================

log_header "2. Ejecutando Nuestro Algoritmo"

log_info "Versión: v5_sequential (RECOMENDADA)"
log_info "Ejecutando: java -cp bin:lib/* CoverabilityTreeAlgorithm_v5_sequential $JSON_FILE"

NUESTRO_OUTPUT="$TMP_DIR/nuestro_output.dot"
NUESTRO_LOG="$TMP_DIR/nuestro.log"

start_time=$(date +%s%N)

if java -cp "$NUESTRO_BIN:$NUESTRO_LIB/*" CoverabilityTreeAlgorithm_v5_sequential "$JSON_FILE" > "$NUESTRO_LOG" 2>&1; then
    end_time=$(date +%s%N)
    nuestro_time=$(( (end_time - start_time) / 1000000 ))
    
    # Extraer estadísticas
    nuestro_nodos=$(grep "Nodos explorados:" "$NUESTRO_LOG" | awk '{print $3}' | head -1)
    nuestro_unicos=$(grep "Marcados únicos" "$NUESTRO_LOG" | awk '{print $4}' | head -1)
    nuestro_omegas=$(grep -c "ω\|OMEGA" "$NUESTRO_LOG" 2>/dev/null || echo "0")
    
    log_success "Nuestro algoritmo completado en ${nuestro_time}ms"
    log_info "  Nodos: ${nuestro_nodos:-?}"
    log_info "  Marcados únicos: ${nuestro_unicos:-?}"
    log_info "  Omegas detectados: ${nuestro_omegas:-0}"
    
    NUESTRO_STATUS="OK"
else
    log_error "Nuestro algoritmo: ERROR"
    NUESTRO_STATUS="ERROR"
    nuestro_time="N/A"
    nuestro_nodos="N/A"
    nuestro_unicos="N/A"
    nuestro_omegas="N/A"
fi

# ============================================================================
# EJECUCIÓN - NUESTRO ALGORITMO (PARALELO)
# ============================================================================

log_header "3. Ejecutando Nuestro Algoritmo (Paralelo)"

log_info "Versión: v4_parent_pointer_uninstrumented (4 threads)"
log_info "Ejecutando: java -cp bin:lib/* CoverabilityTreeAlgorithm_v4_parent_pointer_uninstrumented $JSON_FILE 4"

NUESTRO_PAR_OUTPUT="$TMP_DIR/nuestro_par_output.dot"
NUESTRO_PAR_LOG="$TMP_DIR/nuestro_par.log"

start_time=$(date +%s%N)

if java -cp "$NUESTRO_BIN:$NUESTRO_LIB/*" CoverabilityTreeAlgorithm_v4_parent_pointer_uninstrumented "$JSON_FILE" 4 > "$NUESTRO_PAR_LOG" 2>&1; then
    end_time=$(date +%s%N)
    nuestro_par_time=$(( (end_time - start_time) / 1000000 ))
    
    # Extraer estadísticas
    nuestro_par_nodos=$(grep "Nodos explorados:" "$NUESTRO_PAR_LOG" | awk '{print $3}' | head -1)
    
    log_success "Nuestro algoritmo (paralelo) completado en ${nuestro_par_time}ms"
    log_info "  Nodos: ${nuestro_par_nodos:-?}"
    
    NUESTRO_PAR_STATUS="OK"
else
    log_error "Nuestro algoritmo (paralelo): ERROR"
    NUESTRO_PAR_STATUS="ERROR"
    nuestro_par_time="N/A"
    nuestro_par_nodos="N/A"
fi

# ============================================================================
# TABLA COMPARATIVA
# ============================================================================

log_header "📊 Tabla Comparativa Final"

cat << EOF
╔══════════════════════════════════════════════════════════════════════════════╗
║                         RESULTADOS DE LA COMPARACIÓN                         ║
╠══════════════════════════════════════════════════════════════════════════════╣
║  Red: $basename
║  Fecha: $(date '+%Y-%m-%d %H:%M:%S')
╠══════════════════════════════════════════════════════════════════════════════╣

┌─────────────────────────────────────────────────────────────────────────────┐
│ MÉTRICAS PRINCIPALES                                                        │
├──────────────────────────┬──────────────────┬──────────────────┬────────────┤
│ Herramienta              │ Estado           │ Tiempo (ms)      │ Estados    │
├──────────────────────────┼──────────────────┼──────────────────┼────────────┤
EOF

printf "│ %-24 │ %-16 │ %-16 │ %-10 │\n" "TINA" "$TINA_STATUS" "$tina_time" "$tina_states"
printf "│ %-24 │ %-16 │ %-16 │ %-10 │\n" "Nuestro (v5 seq)" "$NUESTRO_STATUS" "$nuestro_time" "$nuestro_nodos"
printf "│ %-24 │ %-16 │ %-16 │ %-10 │\n" "Nuestro (v4 4 threads)" "$NUESTRO_PAR_STATUS" "$nuestro_par_time" "$nuestro_par_nodos"

cat << EOF
└──────────────────────────┴──────────────────┴──────────────────┴────────────┘

EOF

# Calcular speedup
if [[ "$tina_time" != "N/A" && "$tina_time" != "" && "$nuestro_time" != "N/A" && "$nuestro_time" != "" && "$nuestro_time" -gt 0 ]]; then
    speedup=$(echo "scale=2; $tina_time / $nuestro_time" | bc 2>/dev/null || echo "N/A")
    if (( $(echo "$speedup > 1" | bc -l 2>/dev/null || echo "0") )); then
        cat << EOF
🚀 Nuestro algoritmo es ${speedup}x más rápido que TINA en esta red
EOF
    elif (( $(echo "$speedup < 1" | bc -l 2>/dev/null || echo "0") )); then
        speedup_inv=$(echo "scale=2; $nuestro_time / $tina_time" | bc 2>/dev/null || echo "N/A")
        cat << EOF
⚠️  TINA es ${speedup_inv}x más rápido que nuestro algoritmo en esta red
EOF
    else
        cat << EOF
✅ Ambos tienen rendimiento similar
EOF
    fi
fi

# Análisis de omegas
if [[ "$nuestro_omegas" -gt 0 ]]; then
    cat << EOF

🔍 ANÁLISIS DE OMEGAS:
   Nuestro algoritmo detectó $nuestro_omegas marcados con omega (∞)
   → Red NO ACOTADA
   → TINA probablemente se colgaría sin timeout
   
EOF
elif [[ "$NUESTRO_STATUS" == "OK" ]]; then
    cat << EOF

✅ RED ACOTADA:
   Nuestro algoritmo no detectó omegas
   → Todos los estados son finitos
   → TINA termina sin problemas
   
EOF
fi

# Limpieza
rm -rf "$TMP_DIR"

cat << EOF
╚══════════════════════════════════════════════════════════════════════════════╝

EOF

log_success "Comparación finalizada"
