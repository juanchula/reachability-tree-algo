# 📊 Scripts de Benchmark y Comparación

**Ubicación:** `/Volumes/Datos/juan-mac-mini-m4/PPS/2026/intentos/V4 - reachability-tree-algo/`

---

## 🚀 Scripts Disponibles

### 1. `comparacion_rapida.sh` - Comparación Side-by-Side

**Propósito:** Ejecutar TINA y nuestro algoritmo en paralelo y mostrar resultados inmediatamente.

**Uso:**
```bash
# Comparación básica con archivo JSON
./comparacion_rapida.sh nets/net_1.json

# Con archivos diferentes (JSON y PNML)
./comparacion_rapida.sh nets/net_1.json nets/net_1_tina.pnml

# Con timeout personalizado para TINA
TINA_TIMEOUT=60 ./comparacion_rapida.sh nets/net_3_omega.json
```

**Output:**
- Muestra en tiempo real la ejecución de ambos
- Tabla comparativa final con tiempos y estados
- Detección de omegas
- Speedup calculado automáticamente

**Ejemplo de output:**
```
╔══════════════════════════════════════════════════════════════════════════════╗
║                         RESULTADOS DE LA COMPARACIÓN                         ║
╠══════════════════════════════════════════════════════════════════════════════╣
║  Red: net_1
║  Fecha: 2026-02-25 16:30:45
╠══════════════════════════════════════════════════════════════════════════════╣

┌─────────────────────────────────────────────────────────────────────────────┐
│ MÉTRICAS PRINCIPALES                                                        │
├──────────────────────────┬──────────────────┬──────────────────┬────────────┤
│ Herramienta              │ Estado           │ Tiempo (ms)      │ Estados    │
├──────────────────────────┼──────────────────┼──────────────────┼────────────┤
│ TINA                     │ OK               │ 11               │ 6          │
│ Nuestro (v5 seq)         │ OK               │ 8                │ 11         │
│ Nuestro (v4 4 threads)   │ OK               │ 9                │ 11         │
└──────────────────────────┴──────────────────┴──────────────────┴────────────┘

🚀 Nuestro algoritmo es 1.38x más rápido que TINA en esta red

✅ RED ACOTADA:
   Nuestro algoritmo no detectó omegas
   → Todos los estados son finitos
   → TINA termina sin problemas
```

---

### 2. `benchmark_completo.sh` - Benchmark Exhaustivo

**Propósito:** Ejecutar benchmarks completos con múltiples versiones, generar reportes, tablas y gráficos.

**Uso:**
```bash
# Benchmark completo de toda una carpeta
./benchmark_completo.sh --nets nets/ --output resultados/

# Con timeout personalizado
./benchmark_completo.sh --nets nets/ --output resultados/ --tina-timeout 60

# Solo nuestro algoritmo (skip TINA)
./benchmark_completo.sh --nets nets/ --output resultados/ --skip-tina

# Solo TINA (skip nuestro algoritmo)
./benchmark_completo.sh --nets nets/ --output resultados/ --skip-ours
```

**Output generado:**
```
resultados/benchmark_20260225_163045/
├── benchmark_20260225_163045.md       # Reporte principal
├── tabla_comparativa.md               # Tabla Markdown detallada
├── graficos/
│   ├── tiempos_comparacion.svg        # Gráfico de barras comparativo
│   └── speedup.svg                    # Gráfico de speedup
├── logs/
│   ├── tina_net_1.log                 # Logs de TINA
│   ├── nuestro_net_1_v5_sequential.log
│   └── ...
└── outputs/
    ├── tina_net_1.ts                  # Output de TINA
    ├── nuestro_net_1_v5.dot           # Nuestro output (DOT)
    └── ...
```

**Características:**
- ✅ Soporta timeout para TINA (detecta redes no-acotadas)
- ✅ Ejecuta múltiples versiones de nuestro algoritmo:
  - v5_sequential (recomendada)
  - v4 con 1 thread
  - v4 con 4 threads
  - v10_batch_parallel
- ✅ Genera tabla comparativa en Markdown
- ✅ Genera gráficos SVG
- ✅ Detecta automáticamente omegas
- ✅ Logs separados por ejecución

---

## 📋 Ejemplos de Uso

### Ejemplo 1: Comparación Rápida (Red Pequeña)

```bash
cd "/Volumes/Datos/juan-mac-mini-m4/PPS/2026/intentos/V4 - reachability-tree-algo"

# Ejecutar comparación rápida
./comparacion_rapida.sh nets/net_1.json
```

**Qué hace:**
1. Ejecuta TINA con `net_1_tina.pnml` (si existe)
2. Ejecuta nuestro algoritmo v5_sequential con `net_1.json`
3. Ejecuta nuestro algoritmo v4 con 4 threads
4. Muestra tabla comparativa en consola

**Duración:** ~5 segundos

---

### Ejemplo 2: Comparación con Red No-Acotada

```bash
# Red grande con omegas (TINA puede colgarse)
TINA_TIMEOUT=30 ./comparacion_rapida.sh nets/net_3_omega.json
```

**Qué hace:**
1. Ejecuta TINA con timeout de 30 segundos
2. Si TINA no termina → reporta TIMEOUT
3. Nuestro algoritmo termina y detecta omegas
4. Muestra ventaja de nuestro algoritmo en redes no-acotadas

**Output esperado:**
```
✗ TINA: TIMEOUT después de 30s
  → Probablemente red no-acotada (nuestro algoritmo terminará con omegas)

✓ Nuestro algoritmo completado en 2257ms
  Nodos: 146930
  Omegas detectados: 15

🔍 ANÁLISIS DE OMEGAS:
   Nuestro algoritmo detectó 15 marcados con omega (∞)
   → Red NO ACOTADA
   → TINA probablemente se colgaría sin timeout
```

---

### Ejemplo 3: Benchmark Completo de Todas las Redes

```bash
# Ejecutar benchmark exhaustivo
./benchmark_completo.sh --nets nets/ --output resultados/

# Ver resultados
ls -la resultados/benchmark_*/
cat resultados/benchmark_*/tabla_comparativa.md
open resultados/benchmark_*/graficos/tiempos_comparacion.svg
```

**Qué hace:**
1. Busca todos los `.json` y `.pnml` en `nets/`
2. Ejecuta TINA en todos los `.pnml` (con timeout)
3. Ejecuta 4 versiones de nuestro algoritmo en todos los `.json`
4. Genera:
   - Tabla Markdown con todos los resultados
   - Gráficos SVG comparativos
   - Logs detallados
   - Outputs de cada ejecución

**Duración:** Depende del tamaño de las redes (1-10 minutos)

---

### Ejemplo 4: Comparar Solo Versiones de Nuestro Algoritmo

```bash
# Skip TINA, solo nuestro algoritmo
./benchmark_completo.sh --nets nets/ --output resultados/ --skip-tina

# Ver tabla comparativa de nuestras versiones
cat resultados/benchmark_*/tabla_comparativa.md | grep "Nuestro"
```

**Útil para:**
- Comparar diferentes versiones (v4, v5, v10)
- Probar diferentes configuraciones de threads
- Medir impacto de optimizaciones

---

## 🔧 Configuración de Parámetros

### Variables de Entorno

```bash
# Timeout para TINA (segundos)
export TINA_TIMEOUT=60

# Versión de nuestro algoritmo a usar
export NUESTRO_VERSION="v5_sequential"

# Número de threads para versiones paralelas
export NUM_THREADS=4

# Batch size para v10
export BATCH_SIZE=20
```

### Parámetros de Línea de Comandos

**comparacion_rapida.sh:**
```bash
./comparacion_rapida.sh <json> [pnml]
# <json>: Archivo JSON para nuestro algoritmo
# [pnml]: Archivo PNML para TINA (opcional)
```

**benchmark_completo.sh:**
```bash
./benchmark_completo.sh \
    --nets <carpeta> \           # Carpeta con redes
    --output <carpeta> \         # Carpeta de salida
    --tina-timeout <segundos> \  # Timeout TINA (default: 300)
    --skip-tina \                # No ejecutar TINA
    --skip-ours                  # No ejecutar nuestro algoritmo
```

---

## 📊 Interpretación de Resultados

### Tabla Comparativa

| Columna | Descripción |
|---------|-------------|
| **Red** | Nombre del archivo de red |
| **Tipo** | Formato (json/pnml) |
| **Herramienta** | TINA o versión de nuestro algoritmo |
| **Estado** | OK, TIMEOUT, ERROR |
| **Tiempo (ms)** | Tiempo de ejecución en milisegundos |
| **Estados/Nodos** | Cantidad de estados (TINA) o nodos (nosotros) |
| **Únicos** | Marcados únicos por hash (solo nuestro) |
| **Omegas** | Cantidad de omegas detectados (solo nuestro) |
| **Transiciones** | Transiciones en el grafo (solo TINA) |

### Speedup

- **Speedup > 1**: Nuestro algoritmo es más rápido
- **Speedup < 1**: TINA es más rápido
- **Speedup = 1**: Rendimiento similar

### Detección de Omegas

- **Omegas > 0**: Red NO ACOTADA (nuestro algoritmo termina, TINA puede colgarse)
- **Omegas = 0**: Red ACOTADA (ambos terminan)

---

## 🎯 Cuándo Usar Cada Script

### `comparacion_rapida.sh`

**Usar cuando:**
- ✅ Querés una comparación rápida (segundos)
- ✅ Estás debuggeando una red específica
- ✅ Querés ver resultados inmediatamente en consola
- ✅ No necesitás gráficos ni reportes detallados

**No usar cuando:**
- ❌ Tenés muchas redes para testear
- ❌ Necesitás reportes para documentación
- ❌ Querés comparar múltiples versiones

### `benchmark_completo.sh`

**Usar cuando:**
- ✅ Tenés múltiples redes para testear
- ✅ Necesitás reportes detallados
- ✅ Querés gráficos comparativos
- ✅ Vas a publicar/compartir resultados
- ✅ Necesitás logs de cada ejecución

**No usar cuando:**
- ❌ Solo querés probar una red rápidamente
- ❌ No te importan los gráficos
- ❌ Tenés poco tiempo (puede tardar minutos)

---

## 📁 Estructura de Archivos

```
V4 - reachability-tree-algo/
├── scripts/
│   ├── benchmark_completo.sh      # Benchmark exhaustivo
│   ├── comparacion_rapida.sh      # Comparación rápida
│   └── README_BENCHMARKS.md       # Este archivo
├── nets/
│   ├── net_1.json                 # Red pequeña
│   ├── net_3_omega.json           # Red grande con omegas
│   └── ...
├── bin/                            # Binarios compilados
├── lib/                            # Dependencias Java
└── resultados/                     # Output de benchmarks
    └── benchmark_YYYYMMDD_HHMMSS/
        ├── tabla_comparativa.md
        ├── graficos/
        ├── logs/
        └── outputs/
```

---

## 🐛 Troubleshooting

### TINA no se encuentra

```bash
# Verificar instalación
ls -la /Applications/nd.app/Contents/MacOS/bin/tina

# Si no existe, instalar TINA desde:
# https://projects.laas.fr/tina/download.php
```

### Nuestro algoritmo no compila

```bash
# Limpiar y recompilar
rm -rf bin/
mkdir -p bin
javac -cp "lib/*" -d bin src/CoverabilityTreeAlgorithm_v5_sequential.java
```

### Timeout muy corto para TINA

```bash
# Aumentar timeout
TINA_TIMEOUT=300 ./comparacion_rapida.sh nets/net_3_omega.json
# o
./benchmark_completo.sh --nets nets/ --output resultados/ --tina-timeout 300
```

### No se generan gráficos

```bash
# Verificar Python 3
python3 --version

# Instalar si es necesario
brew install python3
```

---

## 📝 Ejemplos de Comandos para Presentación

### Demo 1: Red Acotada Pequeña

```bash
./comparacion_rapida.sh nets/net_1.json
```

**Mostrar:**
- Ambos terminan rápido
- Rendimiento similar
- Sin omegas

### Demo 2: Red No-Acotada Grande

```bash
TINA_TIMEOUT=10 ./comparacion_rapida.sh nets/net_3_omega.json
```

**Mostrar:**
- TINA hace timeout
- Nuestro algoritmo termina
- Detecta omegas
- **Ventaja clave de nuestro enfoque**

### Demo 3: Benchmark Completo

```bash
./benchmark_completo.sh --nets nets/ --output resultados/
open resultados/benchmark_*/graficos/tiempos_comparacion.svg
```

**Mostrar:**
- Gráficos comparativos
- Tabla detallada
- Profesionalismo de los resultados

---

## 📞 Contacto y Soporte

**Documentación adicional:**
- `GUIA_COMPLETA_PRESENTACION.md` - Guía completa del algoritmo
- `TABLA_COMPARATIVA_COMPLETA.md` - Tablas detalladas
- `CLAUDE.md` - Documentación técnica del algoritmo

**Para reportar bugs:**
```bash
# Ejecutar con debug
bash -x ./comparacion_rapida.sh nets/net_1.json 2>&1 | tee debug.log
```

---

**Última actualización:** 25-Feb-2026  
**Versión:** 1.0  
**Autor:** Asistente de Investigación
