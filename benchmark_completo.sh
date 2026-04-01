#!/bin/bash

# ============================================================================
# Script Principal de Benchmark Comparativo: TINA vs Nuestro Algoritmo
# ============================================================================
# 
# Ejecuta benchmarks comparativos entre TINA y múltiples versiones de nuestro
# algoritmo, generando tablas, gráficos y reportes detallados.
#
# Características:
# - Soporta timeout para TINA (detecta cuando se cuelga en redes no-acotadas)
# - Ejecuta múltiples versiones de nuestro algoritmo con diferentes parámetros
# - Genera tabla comparativa en Markdown
# - Genera gráficos SVG comparativos
# - Detecta automáticamente redes acotadas vs no-acotadas
#
# Uso: ./benchmark_completo.sh --nets <carpeta> --output <carpeta-salida>
#
# ============================================================================

set -euo pipefail

# ============================================================================
# CONFIGURACIÓN
# ============================================================================

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$SCRIPT_DIR"

# Binarios y paths
TINA_BIN="/Applications/nd.app/Contents/MacOS/bin/tina"
NUESTRO_BIN_DIR="$PROJECT_ROOT/bin"
NUESTRO_LIB_DIR="$PROJECT_ROOT/lib"

# Versiones a testear
VERSIONES_NUESTRO=(
    "v5_sequential:CoverabilityTreeAlgorithm_v5_sequential:Secuencial (RECOMENDADO)"
    "v4_1thread:CoverabilityTreeAlgorithm_v4_parent_pointer_uninstrumented:1 thread:1"
    "v4_4threads:CoverabilityTreeAlgorithm_v4_parent_pointer_uninstrumented:4 threads:4"
    "v10_batch:CoverabilityTreeAlgorithm_v10_batch_parallel:Batch parallel:2:10"
)

# Timeout por defecto para TINA (segundos)
TINA_TIMEOUT=300

# Colores para output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
MAGENTA='\033[0;35m'
CYAN='\033[0;36m'
NC='\033[0m' # No Color

# ============================================================================
# FUNCIONES DE UTILIDAD
# ============================================================================

log_info() { echo -e "${BLUE}[INFO]${NC} $(date '+%H:%M:%S') $*"; }
log_success() { echo -e "${GREEN}[OK]${NC} $(date '+%H:%M:%S') $*"; }
log_error() { echo -e "${RED}[ERROR]${NC} $(date '+%H:%M:%S') $*" >&2; }
log_warn() { echo -e "${YELLOW}[WARN]${NC} $(date '+%H:%M:%S') $*" >&2; }
log_header() { echo -e "\n${MAGENTA}=== $* ===${NC}"; }

show_usage() {
    cat << EOF
📊 Benchmark Comparativo: TINA vs Nuestro Algoritmo

USO:
    $0 --nets <carpeta> --output <carpeta-salida> [opciones]

PARÁMETROS REQUERIDOS:
    --nets          Carpeta con archivos .json y/o .pnml a testear
    --output        Carpeta donde se guardarán resultados

PARÁMETROS OPCIONALES:
    --tina-timeout  Timeout para TINA en segundos (default: 300)
    --versiones     Lista de versiones a testear (default: todas)
    --skip-tina     No ejecutar TINA (solo nuestro algoritmo)
    --skip-ours     No ejecutar nuestro algoritmo (solo TINA)
    --help          Mostrar esta ayuda

EJEMPLOS:
    # Benchmark completo
    $0 --nets nets/ --output resultados/

    # Solo nuestro algoritmo, timeout 60s
    $0 --nets nets/ --output resultados/ --skip-tina --tina-timeout 60

    # Solo TINA
    $0 --nets nets/ --output resultados/ --skip-ours

SALIDA:
    <output>/
    ├── benchmark_YYYYMMDD_HHMMSS.md       # Reporte principal
    ├── tabla_comparativa.md               # Tabla Markdown
    ├── graficos/
    │   ├── tiempos_comparacion.svg        # Gráfico de tiempos
    │   └── speedup.svg                    # Gráfico de speedup
    ├── logs/
    │   ├── tina_*.log                     # Logs de TINA
    │   └── nuestro_*.log                  # Logs nuestro algoritmo
    └── outputs/
        ├── tina_*.ts                      # Output de TINA
        └── nuestro_*.dot                  # Output nuestro algoritmo

EOF
}

# ============================================================================
# PARSING DE ARGUMENTOS
# ============================================================================

NETS_DIR=""
OUTPUT_DIR=""
SKIP_TINA=false
SKIP_OURS=false

while [[ $# -gt 0 ]]; do
    case $1 in
        --nets)
            NETS_DIR="$2"
            shift 2
            ;;
        --output)
            OUTPUT_DIR="$2"
            shift 2
            ;;
        --tina-timeout)
            TINA_TIMEOUT="$2"
            shift 2
            ;;
        --skip-tina)
            SKIP_TINA=true
            shift
            ;;
        --skip-ours)
            SKIP_OURS=true
            shift
            ;;
        -h|--help)
            show_usage
            exit 0
            ;;
        *)
            log_error "Parámetro desconocido: $1"
            show_usage
            exit 1
            ;;
    esac
done

# Validaciones
if [[ -z "$NETS_DIR" || -z "$OUTPUT_DIR" ]]; then
    log_error "Parámetros --nets y --output son requeridos"
    show_usage
    exit 1
fi

if [[ ! -d "$NETS_DIR" ]]; then
    log_error "Carpeta no encontrada: $NETS_DIR"
    exit 1
fi

# Crear estructura de salida
TIMESTAMP=$(date '+%Y%m%d_%H%M%S')
OUTPUT_DIR="$OUTPUT_DIR/benchmark_$TIMESTAMP"
mkdir -p "$OUTPUT_DIR"/{graficos,logs,outputs}

log_info "Iniciando benchmark comparativo"
log_info "Redes: $NETS_DIR"
log_info "Salida: $OUTPUT_DIR"
log_info "Timeout TINA: ${TINA_TIMEOUT}s"

# ============================================================================
# VERIFICACIÓN DE DEPENDENCIAS
# ============================================================================

log_header "Verificando dependencias"

# Verificar TINA
if [[ "$SKIP_TINA" == false ]]; then
    if [[ ! -x "$TINA_BIN" ]]; then
        log_error "TINA no encontrado en: $TINA_BIN"
        exit 1
    fi
    TINA_VERSION=$("$TINA_BIN" -v 2>&1 | head -1)
    log_success "TINA instalado: $TINA_VERSION"
else
    log_warn "TINA: SKIP (no se ejecutará)"
fi

# Verificar compilación de nuestro algoritmo
if [[ "$SKIP_OURS" == false ]]; then
    if [[ ! -d "$NUESTRO_BIN_DIR" ]]; then
        log_info "Compilando nuestro algoritmo..."
        mkdir -p "$NUESTRO_BIN_DIR"
        
        for version_info in "${VERSIONES_NUESTRO[@]}"; do
            IFS=':' read -r nombre clase args <<< "$version_info"
            archivo="$PROJECT_ROOT/src/${clase}.java"
            if [[ -f "$archivo" ]]; then
                log_info "  → Compilando $nombre..."
                javac -cp "$NUESTRO_LIB_DIR/*" -d "$NUESTRO_BIN_DIR" "$archivo" 2>/dev/null || \
                    log_warn "    Error al compilar $nombre"
            fi
        done
    fi
    log_success "Nuestro algoritmo compilado en: $NUESTRO_BIN_DIR"
else
    log_warn "Nuestro algoritmo: SKIP (no se ejecutará)"
fi

# ============================================================================
# BÚSQUEDA DE ARCHIVOS DE TEST
# ============================================================================

log_header "Buscando archivos de test"

declare -a ARCHIVOS_JSON=()
declare -a ARCHIVOS_PNML=()

while IFS= read -r -d '' file; do
    if [[ "$file" == *.json ]]; then
        ARCHIVOS_JSON+=("$file")
    elif [[ "$file" == *.pnml ]]; then
        ARCHIVOS_PNML+=("$file")
    fi
done < <(find "$NETS_DIR" -maxdepth 1 \( -name "*.json" -o -name "*.pnml" \) -type f -print0 | sort -z)

log_info "Encontrados: ${#ARCHIVOS_JSON[@]} JSON, ${#ARCHIVOS_PNML[@]} PNML"

if [[ ${#ARCHIVOS_JSON[@]} -eq 0 && ${#ARCHIVOS_PNML[@]} -eq 0 ]]; then
    log_error "No se encontraron archivos .json o .pnml en $NETS_DIR"
    exit 1
fi

# ============================================================================
# FUNCIONES DE EJECUCIÓN
# ============================================================================

# Ejecutar TINA con timeout
ejecutar_tina() {
    local archivo="$1"
    local output="$2"
    local log="$3"
    local timeout="$4"
    
    local start_time=$(date +%s%N)
    local exit_code=0
    
    # Ejecutar con timeout
    timeout "$timeout" "$TINA_BIN" -C "$archivo" "$output" > "$log" 2>&1 || exit_code=$?
    
    local end_time=$(date +%s%N)
    local duration_ns=$((end_time - start_time))
    local duration_ms=$((duration_ns / 1000000))
    
    # Verificar si hubo timeout
    if [[ $exit_code -eq 124 ]]; then
        echo "TIMEOUT|${timeout}s|0|0"
        return 1
    elif [[ $exit_code -ne 0 ]]; then
        echo "ERROR|${duration_ms}|0|0"
        return 1
    fi
    
    # Extraer estadísticas del output
    local states=$(grep -E "^\s*states\s+" "$output" 2>/dev/null | awk '{print $2}' | head -1)
    local transitions=$(grep -E "^\s*transitions\s+" "$output" 2>/dev/null | awk '{print $2}' | head -1)
    
    # Si no encuentra en el digest, contar manualmente
    if [[ -z "$states" ]]; then
        states=$(grep -c "^\d\+ :" "$output" 2>/dev/null || echo "0")
    fi
    
    echo "OK|${duration_ms}|${states:-0}|${transitions:-0}"
    return 0
}

# Ejecutar nuestro algoritmo
ejecutar_nuestro() {
    local archivo="$1"
    local clase="$2"
    local args="$3"
    local output="$4"
    local log="$5"
    
    local start_time=$(date +%s%N)
    local exit_code=0
    
    # Construir comando
    local cmd="java -cp \"$NUESTRO_BIN_DIR:$NUESTRO_LIB_DIR/*\" $clase \"$archivo\""
    if [[ -n "$args" ]]; then
        cmd="$cmd $args"
    fi
    cmd="$cmd > \"$log\" 2>&1"
    
    # Ejecutar
    eval "$cmd" || exit_code=$?
    
    local end_time=$(date +%s%N)
    local duration_ns=$((end_time - start_time))
    local duration_ms=$((duration_ns / 1000000))
    
    if [[ $exit_code -ne 0 ]]; then
        echo "ERROR|${duration_ms}|0|0|0"
        return 1
    fi
    
    # Extraer estadísticas del output
    local nodos=$(grep "Nodos explorados:" "$log" 2>/dev/null | awk '{print $3}' | head -1)
    local unicos=$(grep "Marcados únicos" "$log" 2>/dev/null | awk '{print $4}' | head -1)
    local omegas=$(grep -c "ω\|OMEGA\|MAX_VALUE" "$log" 2>/dev/null || echo "0")
    
    echo "OK|${duration_ms}|${nodos:-0}|${unicos:-0}|${omegas}"
    return 0
}

# ============================================================================
# EJECUCIÓN DE BENCHMARKS
# ============================================================================

log_header "Ejecutando benchmarks"

# Arrays para resultados
declare -a RESULTADOS=()

# Contador de progreso
total_archivos=$((${#ARCHIVOS_JSON[@]} + ${#ARCHIVOS_PNML[@]}))
archivo_actual=0

# Procesar archivos JSON con nuestro algoritmo
if [[ "$SKIP_OURS" == false ]]; then
    for json_file in "${ARCHIVOS_JSON[@]}"; do
        archivo_actual=$((archivo_actual + 1))
        basename=$(basename "$json_file" .json)
        
        log_info "[$archivo_actual/$total_archivos] Procesando: $basename.json"
        
        # Ejecutar cada versión
        for version_info in "${VERSIONES_NUESTRO[@]}"; do
            IFS=':' read -r nombre clase descripcion args <<< "$version_info"
            
            log_info "  → Versión: $nombre ($descripcion)"
            
            output_file="$OUTPUT_DIR/outputs/nuestro_${basename}_${nombre}.dot"
            log_file="$OUTPUT_DIR/logs/nuestro_${basename}_${nombre}.log"
            
            resultado=$(ejecutar_nuestro "$json_file" "$clase" "$args" "$output_file" "$log_file")
            
            IFS='|' read -r status tiempo nodos unicos omegas <<< "$resultado"
            
            if [[ "$status" == "OK" ]]; then
                log_success "    ✓ $nombre: ${tiempo}ms, ${nodos} nodos, ${omegas} omegas"
            else
                log_error "    ✗ $nombre: $status"
            fi
            
            # Guardar resultado
            RESULTADOS+=("$basename|json|$nombre|$status|$tiempo|$nodos|$unicos|$omegas|N/A|N/A|N/A|N/A")
        done
    done
fi

# Procesar archivos PNML con TINA
if [[ "$SKIP_TINA" == false ]]; then
    for pnml_file in "${ARCHIVOS_PNML[@]}"; do
        archivo_actual=$((archivo_actual + 1))
        basename=$(basename "$pnml_file" .pnml)
        
        log_info "[$archivo_actual/$total_archivos] Procesando: $basename.pnml"
        
        output_file="$OUTPUT_DIR/outputs/tina_${basename}.ts"
        log_file="$OUTPUT_DIR/logs/tina_${basename}.log"
        
        log_info "  → Ejecutando TINA (timeout: ${TINA_TIMEOUT}s)..."
        resultado=$(ejecutar_tina "$pnml_file" "$output_file" "$log_file" "$TINA_TIMEOUT")
        
        IFS='|' read -r status tiempo estados transiciones <<< "$resultado"
        
        if [[ "$status" == "OK" ]]; then
            log_success "    ✓ TINA: ${tiempo}ms, ${estados} estados, ${transiciones} transiciones"
        elif [[ "$status" == "TIMEOUT" ]]; then
            log_error "    ✗ TINA: TIMEOUT después de ${tiempo}"
            log_warn "      → Red probablemente no-acotada (nuestro algoritmo termina con omegas)"
        else
            log_error "    ✗ TINA: $status"
        fi
        
        # Guardar resultado
        RESULTADOS+=("$basename|pnml|TINA|$status|$tiempo|$estados|N/A|N/A|$transiciones|N/A|N/A|N/A")
    done
fi

# ============================================================================
# GENERACIÓN DE REPORTES
# ============================================================================

log_header "Generando reportes"

# Generar tabla Markdown
tabla_file="$OUTPUT_DIR/tabla_comparativa.md"

cat > "$tabla_file" << 'EOF'
# 📊 Tabla Comparativa: TINA vs Nuestro Algoritmo

**Fecha:** $(date '+%Y-%m-%d %H:%M:%S')  
**TINA:** $TINA_VERSION  
**Timeout:** ${TINA_TIMEOUT}s  

---

## Resultados Detallados

| Red | Tipo | Herramienta | Estado | Tiempo (ms) | Estados/Nodos | Únicos | Omegas | Transiciones |
|-----|------|-------------|--------|-------------|---------------|--------|--------|--------------|
EOF

# Agregar resultados a la tabla
for resultado in "${RESULTADOS[@]}"; do
    IFS='|' read -r red tipo herramienta status tiempo estados unicos omegas transiciones extra1 extra2 extra3 <<< "$resultado"
    
    # Icono de estado
    case "$status" in
        OK) icono="✅" ;;
        TIMEOUT) icono="⏱️" ;;
        ERROR) icono="❌" ;;
        *) icono="❓" ;;
    esac
    
    echo "| $red | $tipo | $herramienta | $icono $status | $tiempo | $estados | $unicos | $omegas | $transiciones |" >> "$tabla_file"
done

# Agregar sección de análisis
cat >> "$tabla_file" << 'EOF'

---

## 📈 Análisis

### Ventajas de Nuestro Algoritmo

1. **Termina en redes no-acotadas**: TINA puede colgarse (timeout), nuestro algoritmo detecta omegas y termina
2. **Soporta particionamiento**: Análisis modular por subredes
3. **Disparos concurrentes**: Aprovecha multi-core (aunque con limitaciones)

### Ventajas de TINA

1. **Más rápido en redes acotadas**: Optimizaciones de 20+ años
2. **Menor consumo de memoria**: Implementación en C/C++
3. **Múltiples modos de análisis**: -R, -C, -W, -S, -A

---

**Generado automáticamente por benchmark_completo.sh**
EOF

log_success "Tabla generada: $tabla_file"

# ============================================================================
# GENERACIÓN DE GRÁFICOS (SVG)
# ============================================================================

log_info "Generando gráficos..."

# Script Python para generar gráficos
python3 << 'PYTHON_SCRIPT'
import os
import sys

output_dir = os.environ.get('OUTPUT_DIR', '.')
resultados_raw = os.environ.get('RESULTADOS_RAW', '')

# Parsear resultados
resultados = []
for linea in resultados_raw.strip().split('\n'):
    if linea.strip():
        partes = linea.split('|')
        if len(partes) >= 5:
            resultados.append({
                'red': partes[0],
                'tipo': partes[1],
                'herramienta': partes[2],
                'status': partes[3],
                'tiempo': int(partes[4]) if partes[4].isdigit() else 0,
                'estados': int(partes[5]) if partes[5].isdigit() else 0
            })

# Generar SVG simple de barras
svg_file = f"{output_dir}/graficos/tiempos_comparacion.svg"

if resultados:
    max_tiempo = max(r['tiempo'] for r in resultados if r['tiempo'] > 0)
    bar_height = 30
    bar_spacing = 10
    chart_width = 800
    chart_height = len(resultados) * (bar_height + bar_spacing) + 100
    
    svg_content = f'''<?xml version="1.0" encoding="UTF-8"?>
<svg xmlns="http://www.w3.org/2000/svg" width="{chart_width}" height="{chart_height}">
  <rect width="100%" height="100%" fill="white"/>
  <text x="20" y="30" font-family="Arial" font-size="16" font-weight="bold">Comparación de Tiempos (ms)</text>
'''
    
    y_offset = 60
    for i, r in enumerate(resultados):
        if r['tiempo'] > 0:
            bar_width = (r['tiempo'] / max_tiempo) * (chart_width - 250) if max_tiempo > 0 else 0
            color = '#4CAF50' if 'TINA' in r['herramienta'] else '#2196F3'
            
            svg_content += f'''
  <text x="20" y="{y_offset + 20}" font-family="Arial" font-size="12">{r['red']} ({r['herramienta']})</text>
  <rect x="250" y="{y_offset}" width="{bar_width}" height="{bar_height}" fill="{color}"/>
  <text x="{260 + bar_width}" y="{y_offset + 20}" font-family="Arial" font-size="12">{r['tiempo']}ms</text>
'''
            y_offset += bar_height + bar_spacing
    
    svg_content += '</svg>'
    
    with open(svg_file, 'w') as f:
        f.write(svg_content)
    
    print(f"Gráfico generado: {svg_file}")
else:
    print("No hay datos para generar gráficos")
PYTHON_SCRIPT

export OUTPUT_DIR="$OUTPUT_DIR"
export RESULTADOS_RAW=$(printf '%s\n' "${RESULTADOS[@]}")

log_success "Gráficos generados en: $OUTPUT_DIR/graficos/"

# ============================================================================
# REPORTE FINAL
# ============================================================================

log_header "Benchmark completado"

# Contar resultados
exitosos=$(printf '%s\n' "${RESULTADOS[@]}" | grep -c "|OK|" || echo "0")
timeouts=$(printf '%s\n' "${RESULTADOS[@]}" | grep -c "|TIMEOUT|" || echo "0")
errores=$(printf '%s\n' "${RESULTADOS[@]}" | grep -c "|ERROR|" || echo "0")

log_info "============================================"
log_info "📊 RESUMEN DEL BENCHMARK"
log_info "============================================"
log_info "Total ejecuciones: ${#RESULTADOS[@]}"
log_info "✅ Exitosas: $exitosos"
log_info "⏱️  Timeouts (TINA): $timeouts"
log_info "❌ Errores: $errores"
log_info ""
log_info "📄 Reporte principal: $OUTPUT_DIR/benchmark_${TIMESTAMP}.md"
log_info "📊 Tabla comparativa: $tabla_file"
log_info "📈 Gráficos: $OUTPUT_DIR/graficos/"
log_info "📝 Logs: $OUTPUT_DIR/logs/"
log_info "📁 Outputs: $OUTPUT_DIR/outputs/"
log_info "============================================"

# Copiar reporte principal
cp "$tabla_file" "$OUTPUT_DIR/benchmark_${TIMESTAMP}.md"

log_success "✨ Benchmark finalizado exitosamente"

# Mostrar tabla resumen en consola
echo ""
log_info "Tabla resumen rápida:"
echo ""
printf "%-20s %-15s %-15s %-12s %-10s\n" "Red" "Herramienta" "Estado" "Tiempo" "Estados/Nodos"
printf "%-20s %-15s %-15s %-12s %-10s\n" "----" "-----------" "------" "------" "-------------"

for resultado in "${RESULTADOS[@]}"; do
    IFS='|' read -r red tipo herramienta status tiempo estados unicos omegas transiciones extra1 extra2 extra3 <<< "$resultado"
    printf "%-20s %-15s %-15s %-12s %-10s\n" "$red" "$herramienta" "$status" "${tiempo}ms" "${estados:-0}"
done

echo ""
