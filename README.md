# V4 — reachability-tree-algo

[![Build Java](https://img.shields.io/badge/build-mvn%20clean%20package-blue)](https://maven.apache.org/)
[![Build C](https://img.shields.io/badge/build-make-lightgrey)](https://www.gnu.org/software/make/)
[![License](https://img.shields.io/badge/license-Academic-green)](#licencia)

Versión final del trabajo de tesis sobre construcción del árbol de cobertura
(coverability tree) de redes de Petri. Contiene la evolución completa de la
implementación en Java (v1 a v10) y la versión final optimizada en C
(`coverability_tree_c`). La estrategia algorítmica es **batch parallelism
sobre la red completa**, con `parent pointers` para la detección de
cubrimiento, MurmurHash3 para deduplicación de marcados y un *thread pool*
persistente para evitar el costo de crear/destruir hilos por tarea.

## Relación con el resto de la tesis

- **V1** — `JP2620/ThesisPetrinet` — prototipo Python, división por plazas I/O.
- **V2** — `juanchula/tesis-arbol-alcanzabilidad` — migración a Python con
  parsing PNML/JSON y paralelismo inicial.
- **V3** — `juanchula/reachability-tree` — Java con `OptimizedSubnetDivider`,
  `ForkJoinPool` y `OmegaDetector` propio.
- **V4** (este repo) — Java v1–v10 + C final, paralelismo por lotes sobre la
  red completa.
- **Tesis LaTeX** — `juanchula/tesis-latex` — documento final y papers
  académicos.

V4 es la base de los resultados finales. La versión C (`coverability_tree`) es
la que se utiliza para las campañas reproducibles contra TINA en los casos
acotados comparables.

## Requisitos

- Java 11 o superior para las versiones Java.
- Maven 3.8+ o `javac` directo.
- GCC/Clang con `pthreads` para V4-C.
- `make`.
- Opcional: TINA para comparaciones externas (`brew install tina` o binario en
  `/Applications/nd.app/Contents/MacOS/bin/tina`).

## Compilación

### Java v10 (versión recomendada para producción)

```bash
mvn clean package
```

El JAR resultante queda en `target/`.

### Java v10 (compilación directa)

```bash
mkdir -p bin
javac -cp "lib/*" -d bin src/CoverabilityTreeAlgorithm_v10_batch_parallel.java
```

### V4-C (binario final de mayor rendimiento)

```bash
cd coverability_tree_c
make
```

El binario queda en `coverability_tree_c/coverability_tree`.

## Ejecución

### Java v10

```bash
java -Xmx4g -cp "bin:lib/*" \
  CoverabilityTreeAlgorithm_v10_batch_parallel \
  nets/net_2.json 4 100
```

Argumentos: `<archivo.json> [num_threads] [batch_size]`.

### V4-C

```bash
./coverability_tree_c/coverability_tree \
  nets/net_2.json 4 100
```

Argumentos: `<archivo.json> <num_threads> <batch_size>`.

## Formato de entrada

JSON con la siguiente estructura:

```json
{
  "M0": [1, 0, 0, 0, 0, 0, 0, 0, 0],
  "I_minus": [
    [1, 0, 0, 0, 0, 0, 0],
    [0, 1, 0, 0, 0, 0, 0]
  ],
  "I_plus": [
    [0, 0, 0, 0, 0, 0, 1],
    [1, 0, 0, 0, 0, 0, 0]
  ],
  "subnet_definitions": [
    {
      "id": 0,
      "place_indices": [0, 7, 8],
      "trans_indices": [0, 4, 5, 6]
    }
  ]
}
```

- `M0`: marcado inicial (vector de tokens por plaza).
- `I_minus`, `I_plus`: matrices de incidencia.
- `subnet_definitions`: particionamiento histórico (V4 v1–v6); la versión
  final v10/C **no utiliza subredes**, opera sobre la red completa.

## Salida

- `reachability_tree.dot`: archivo Graphviz con el árbol de cobertura
  (omitido automáticamente si supera los 10.000 nodos para evitar OOM).
- Métricas en consola: nodos explorados, tiempo de ejecución, marcados únicos.

## Pruebas y benchmarks

```bash
# Comparar versiones Java históricas
./benchmark_versions_single.sh

# Probar una red con varios conteos de hilos
./benchmark.sh nets/net_2.json 5 8

# Comparación completa con TINA
./benchmark_completo.sh

# Comparación simplificada con TINA
./benchmark_tina_comparison.sh

# Script de reproducibilidad para revisión
./scripts/run_reproducible.sh --net nets/net_2.json --threads 4
```

## Estructura del repositorio

```
.
├── README.md                       # Este archivo
├── BENCHMARK.md                    # Documentación de benchmarks
├── pom.xml                         # Configuración Maven
├── src/                            # Implementaciones Java v1–v10
│   ├── CoverabilityTreeAlgorithm_v1_Od2_string.java
│   ├── CoverabilityTreeAlgorithm_v2_Od_string.java
│   ├── CoverabilityTreeAlgorithm_v3_parent_pointer_instrumented.java
│   ├── CoverabilityTreeAlgorithm_v4_parent_pointer_uninstrumented.java
│   ├── CoverabilityTreeAlgorithm_v5_sequential.java
│   ├── CoverabilityTreeAlgorithm_v6_firings_queue.java
│   └── CoverabilityTreeAlgorithm_v10_batch_parallel.java   # Recomendada
├── coverability_tree_c/            # Implementación C final
│   ├── src/                        # main.c, algorithm.c, thread_pool.c, ...
│   ├── include/coverability_tree.h
│   └── Makefile
├── nets/                           # Redes de prueba
├── lib/                            # Jackson + Guava
├── scripts/                        # Scripts de reproducibilidad
├── benchmark*.sh                   # Scripts de benchmark
├── comparacion_rapida.sh
├── docs/
│   ├── internals/                  # Análisis, notas, bitácoras (no canónicas)
│   └── evidence/                   # Evidencia cruda de campañas
└── coverability_tree_c/coverability_tree  # Binario compilado
```

## Documentación adicional

- [`BENCHMARK.md`](BENCHMARK.md) — documentación de los scripts de benchmark.
- [`docs/evidence/`](docs/evidence/) — evidencia cruda de campañas comparativas.
- [`docs/internals/`](docs/internals/README.md) — análisis, notas y bitácoras
  internas de desarrollo. **No canónicas**; ver la tesis para la narrativa
  definitiva.

## Estado del proyecto

- **Implementación**: completa y validada en redes acotadas contra TINA.
- **Tests**: cobertura de los componentes principales en `ImprovedOmegaDetectionTest` (V3, complementario).
- **Benchmarks reproducibles**: ver `benchmark.sh` y `scripts/run_reproducible.sh`.
- **Última campaña S3PR cross-version**: ver `docs/evidence/campania-s3pr-real-20260603.md`.

## Licencia

Uso académico. Para otros usos contactar al autor.
