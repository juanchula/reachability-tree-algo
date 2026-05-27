# V4 - reachability-tree-algo

Cuarta versión del trabajo de tesis. Contiene la evolución Java v1--v10 y la implementación final en C (`coverability_tree_c`). La versión final abandona la división por subredes como estrategia principal y usa procesamiento por lotes sobre la red completa, parent pointers, MurmurHash3 y un pool persistente de hilos.

## Requisitos

- Java 11+ para las versiones Java.
- Maven o `javac`.
- GCC/Clang con pthreads para V4-C.
- `make`.
- Opcional: TINA para comparación externa.

## Compilar Java v10

```bash
mkdir -p bin
javac -cp "lib/*" -d bin src/CoverabilityTreeAlgorithm_v10_batch_parallel.java
```

Ejecutar:

```bash
java -Xmx4g -cp "bin:lib/*" CoverabilityTreeAlgorithm_v10_batch_parallel nets/net_2.json 4 100
```

## Compilar V4-C

```bash
make -C coverability_tree_c
```

Ejecutar:

```bash
./coverability_tree_c/coverability_tree nets/net_2.json 4 100
```

Argumentos:

```text
coverability_tree <json_file> [num_threads] [batch_size]
```

## Benchmarks existentes

- `benchmark_versions_single.sh`: compara versiones Java históricas.
- `benchmark.sh`: prueba una red con varios conteos de hilos.
- `benchmark_completo.sh`: flujo comparativo con TINA, logs y reportes.
- `benchmark_tina_comparison.sh`: comparación simplificada con TINA.

## Script reproducible agregado

```bash
./scripts/run_reproducible.sh
```

Genera:

- `benchmark_results/<timestamp>/summary.md`.
- logs de compilación Java/C.
- logs de ejecución Java v10 y V4-C.
- conteos/tipos de salida parseados desde consola cuando están disponibles.

Opciones:

```bash
./scripts/run_reproducible.sh --net nets/net_2.json --threads 4 --batch-size 100
./scripts/run_reproducible.sh --skip-java
./scripts/run_reproducible.sh --skip-c
```

## Relación con el informe

V4/V4-C es la base de los resultados finales:

- V4 Java v1--v6 conserva parte de la evolución por subredes.
- V4 Java v7--v10 y V4-C se enfocan en batch parallelism sobre la red completa.
- V4-C es la implementación usada para las campañas reproducibles frente a TINA en los casos acotados comparables.
- TINA se usa como referencia externa de conteo/detección; no se afirma equivalencia estructural completa de salida.
