#!/bin/bash

# ============================================================================
# Benchmark Comparativo: Nuestro Algoritmo vs TINA
# ============================================================================
# 
# Ejecuta ambos algoritmos sobre las mismas redes y compara:
# - Tiempo de ejecución
# - Número de estados/nodos generados
# - Memoria utilizada
#
# Uso: ./benchmark_tina_comparison.sh [--nets <carpeta>] [--output <archivo>]
#
# ============================================================================

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TINA_BIN="/Applications/nd.app/Contents/MacOS/bin/tina"
JAVA_ALGO="CoverabilityTreeAlgorithm_v5_sequential"

# Configuración
NETS_DIR="$SCRIPT_DIR/nets"
OUTPUT_FILE="$SCRIPT_DIR/tina_benchmark_results.md"
TMP_DIR="/tmp/tina_benchmark_$$"

# Colores para output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

log_info() { echo -e "${BLUE}[INFO]${NC} $*"; }
log_success() { echo -e "${GREEN}[OK]${NC} $*"; }
log_error() { echo -e "${RED}[ERROR]${NC} $*" >&2; }
log_warn() { echo -e "${YELLOW}[WARN]${NC} $*" >&2; }

# Crear directorio temporal
mkdir -p "$TMP_DIR"

# Parsing de argumentos
while [[ $# -gt 0 ]]; do
    case $1 in
        --nets)
            NETS_DIR="$2"
            shift 2
            ;;
        --output)
            OUTPUT_FILE="$2"
            shift 2
            ;;
        -h|--help)
            echo "Uso: $0 [--nets <carpeta>] [--output <archivo>]"
            exit 0
            ;;
        *)
            log_error "Parámetro desconocido: $1"
            exit 1
            ;;
    esac
done

# Verificar TINA instalado
if [[ ! -x "$TINA_BIN" ]]; then
    log_error "TINA no encontrado en: $TINA_BIN"
    exit 1
fi

# Verificar compilación Java
if [[ ! -d "$SCRIPT_DIR/bin" ]]; then
    log_info "Compilando algoritmo Java..."
    mkdir -p "$SCRIPT_DIR/bin"
    javac -cp "$SCRIPT_DIR/lib/*" -d "$SCRIPT_DIR/bin" "$SCRIPT_DIR/src/${JAVA_ALGO}.java"
fi

# Buscar archivos de red
pnml_files=()
json_files=()

while IFS= read -r -d '' file; do
    if [[ "$file" == *.pnml ]]; then
        pnml_files+=("$file")
    elif [[ "$file" == *.json ]]; then
        json_files+=("$file")
    fi
done < <(find "$NETS_DIR" -maxdepth 1 \( -name "*.pnml" -o -name "*.json" \) -type f -print0 | sort -z)

if [[ ${#pnml_files[@]} -eq 0 && ${#json_files[@]} -eq 0 ]]; then
    log_error "No se encontraron archivos .pnml o .json en $NETS_DIR"
    exit 1
fi

log_info "Encontrados ${#pnml_files[@]} archivos PNML y ${#json_files[@]} archivos JSON"

# Inicializar reporte Markdown
cat > "$OUTPUT_FILE" << 'EOF'
# 📊 Benchmark Comparativo: Nuestro Algoritmo vs TINA

**Fecha:** $(date '+%Y-%m-%d %H:%M:%S')  
**Algoritmo propio:** CoverabilityTreeAlgorithm_v5_sequential (Java)  
**TINA:** Version $(tina -v 2>&1 | head -1)  

---

## 📋 Resumen Ejecutivo

| Métrica | Nuestro Algoritmo | TINA | Speedup |
|---------|-------------------|------|---------|
EOF

# Arrays para resultados
declare -a results=()

# Función para ejecutar benchmark en un archivo
run_benchmark() {
    local net_file="$1"
    local basename="${net_file##*/}"
    local name_without_ext="${basename%.*}"
    local ext="${basename##*.}"
    
    log_info "Procesando: $basename"
    
    local tina_time=""
    local tina_states=""
    local tina_transitions=""
    local our_time=""
    local our_nodes=""
    local our_unique=""
    
    # Ejecutar TINA si es archivo PNML
    if [[ "$ext" == "pnml" ]]; then
        log_info "  → Ejecutando TINA..."
        local tina_output="$TMP_DIR/${name_without_ext}_tina.ts"
        
        # Medir tiempo y capturar output
        local start_time=$(date +%s%N)
        if "$TINA_BIN" -R "$net_file" "$tina_output" 2>/dev/null; then
            local end_time=$(date +%s%N)
            tina_time=$(echo "scale=3; ($end_time - $start_time) / 1000000000" | bc)
            
            # Extraer estadísticas del output de TINA
            if [[ -f "$tina_output" ]]; then
                tina_states=$(grep -E "^\s*states\s+" "$tina_output" | awk '{print $2}' | head -1)
                tina_transitions=$(grep -E "^\s*transitions\s+" "$tina_output" | awk '{print $2}' | head -1)
                
                # Si no encuentra en el digest, contar markings manualmente
                if [[ -z "$tina_states" ]]; then
                    tina_states=$(grep -c "^\d\+ :" "$tina_output" 2>/dev/null || echo "N/A")
                fi
            fi
            
            log_success "    TINA: ${tina_time}s, ${tina_states:-?} estados"
        else
            log_error "    Error en TINA"
            tina_time="ERROR"
        fi
    else
        log_warn "  ⊘ TINA requiere archivo .pnml"
        tina_time="N/A"
    fi
    
    # Ejecutar nuestro algoritmo si es archivo JSON
    if [[ "$ext" == "json" ]]; then
        log_info "  → Ejecutando algoritmo propio..."
        local start_time=$(date +%s%N)
        
        local algo_output
        if algo_output=$(java -cp "$SCRIPT_DIR/bin:lib/*" "$JAVA_ALGO" "$net_file" 2>&1); then
            local end_time=$(date +%s%N)
            our_time=$(echo "scale=3; ($end_time - $start_time) / 1000000000" | bc)
            
            # Extraer estadísticas del output
            our_nodes=$(echo "$algo_output" | grep "Nodos explorados:" | awk '{print $3}')
            our_unique=$(echo "$algo_output" | grep "Marcados únicos" | awk '{print $4}')
            
            log_success "    Nuestro: ${our_time}s, ${our_nodes:-?} nodos"
        else
            log_error "    Error en algoritmo propio"
            our_time="ERROR"
        fi
    else
        log_warn "  ⊘ Nuestro algoritmo requiere archivo .json"
        our_time="N/A"
    fi
    
    # Guardar resultado
    results+=("$basename|$tina_time|$tina_states|$tina_transitions|$our_time|$our_nodes|$our_unique")
}

# Ejecutar benchmarks
log_info "Iniciando benchmarks..."
echo

for pnml_file in "${pnml_files[@]}"; do
    run_benchmark "$pnml_file"
done

for json_file in "${json_files[@]}"; do
    run_benchmark "$json_file"
done

# Calcular estadísticas y generar tabla
echo "## 📈 Resultados Detallados" >> "$OUTPUT_FILE"
echo "" >> "$OUTPUT_FILE"
echo "| Red | TINA Tiempo | TINA Estados | TINA Trans | Nuestro Tiempo | Nuestros Nodos | Únicos | Speedup |" >> "$OUTPUT_FILE"
echo "|-----|-------------|--------------|------------|------------------|-----------------|--------|---------|" >> "$OUTPUT_FILE"

for result in "${results[@]}"; do
    IFS='|' read -r basename tina_time tina_states tina_trans our_time our_nodes our_unique <<< "$result"
    
    # Calcular speedup si ambos tiempos son válidos
    local speedup="N/A"
    if [[ "$tina_time" != "N/A" && "$tina_time" != "ERROR" && \
          "$our_time" != "N/A" && "$our_time" != "ERROR" && \
          "$tina_time" != "" && "$our_time" != "" ]]; then
        if (( $(echo "$our_time > 0" | bc -l) )); then
            speedup=$(echo "scale=2; $tina_time / $our_time" | bc)
        fi
    fi
    
    # Formatear tiempos
    tina_time_fmt="${tina_time:-N/A}s"
    our_time_fmt="${our_time:-N/A}s"
    
    echo "| $basename | $tina_time_fmt | ${tina_states:-?} | ${tina_trans:-?} | $our_time_fmt | ${our_nodes:-?} | ${our_unique:-?} | ${speedup}x |" >> "$OUTPUT_FILE"
done

# Agregar conclusiones
cat >> "$OUTPUT_FILE" << 'EOF'

---

## 📝 Notas

- **TINA**: Usa el comando `tina -R` para reachability graph
- **Nuestro algoritmo**: Versión v5_sequential (sin paralelismo, más rápida)
- **Speedup**: Tiempo TINA / Tiempo Nuestro (>1 significa que nuestro algoritmo es más rápido)
- **Estados/Nodos**: Pueden diferir porque TINA usa reachability graph y nuestro algoritmo usa coverability tree (con omegas)

---

**Generado automáticamente por benchmark_tina_comparison.sh**
EOF

# Limpiar
rm -rf "$TMP_DIR"

# Mostrar resumen
echo
log_info "============================================"
log_info "🎯 BENCHMARK COMPLETADO"
log_info "============================================"
log_info "📄 Reporte generado: $OUTPUT_FILE"
log_info "📊 Resultados: ${#results[@]} redes procesadas"
echo

# Mostrar tabla resumen en consola
log_info "Resumen rápido:"
echo ""
printf "%-40s %15s %15s %10s\n" "Red" "TINA" "Nuestro" "Speedup"
printf "%-40s %15s %15s %10s\n" "----" "----" "-------" "-------"

for result in "${results[@]}"; do
    IFS='|' read -r basename tina_time tina_states tina_trans our_time our_nodes our_unique <<< "$result"
    
    local speedup="N/A"
    if [[ "$tina_time" != "N/A" && "$tina_time" != "ERROR" && \
          "$our_time" != "N/A" && "$our_time" != "ERROR" && \
          "$tina_time" != "" && "$our_time" != "" ]]; then
        if (( $(echo "$our_time > 0" | bc -l) )); then
            speedup=$(echo "scale=2; $tina_time / $our_time" | bc)
        fi
    fi
    
    printf "%-40s %15s %15s %10s\n" "$basename" "${tina_time:-N/A}s" "${our_time:-N/A}s" "${speedup}x"
done

echo
log_success "✨ Benchmark finalizado"
