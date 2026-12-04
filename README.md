# V4 — reachability-tree-algo

Versión final del Proyecto Integrador sobre construcción del árbol de cobertura
(coverability tree) de redes de Petri. Contiene la evolución completa de la
implementación en Java (v1 a v10) y la versión final optimizada en C
(`coverability_tree_c`). La estrategia algorítmica es **batch parallelism
sobre la red completa**, con `parent pointers` para la detección de
cubrimiento, MurmurHash3 para deduplicación de marcados y un *thread pool*
persistente para evitar el costo de crear/destruir hilos por tarea.

## Relación con las otras versiones

- **V1** — `JP2620/ThesisPetrinet` — prototipo Python, división por plazas I/O.
- **V2** — `juanchula/tesis-arbol-alcanzabilidad` — migración a Python con
  parsing PNML/JSON y paralelismo inicial.
- **V3** — `juanchula/reachability-tree` — Java con `OptimizedSubnetDivider`,
  `ForkJoinPool` y `OmegaDetector` propio.
- **V4** (este repo) — Java v1–v10 + C final, paralelismo por lotes sobre la
  red completa.
- **Informe LaTeX** — `juanchula/tesis-latex` — documento final y papers
  académicos.

V4 es la base de los resultados finales. La versión C (`coverability_tree`) es
la que se utiliza para las campañas reproducibles contra TINA en los casos
acotados comparables.

## Requisitos

- Java 11 o superior para las versiones Java.
- GCC/Clang con `pthreads` para V4-C.
- `make` para compilar C con el Makefile; Python 3.8+ para la prueba de humo.
- Opcional: TINA para comparaciones externas. En la máquina de desarrollo se
  encuentra en `/Applications/nd.app/Contents/MacOS/bin/tina`; consulte la
  distribución oficial para instalarlo en otro entorno.

Instalación de dependencias:

```bash
# macOS (Homebrew)
xcode-select --install && brew install openjdk@17
# Debian / Ubuntu
sudo apt install build-essential default-jdk python3
```

## Compilación

### Java v10

```bash
mkdir -p bin
javac -cp "lib/*" -d bin src/CoverabilityTreeAlgorithm_v10_batch_parallel.java
```

Ejecute los comandos desde la raíz de este repositorio. Las dependencias Java
están en `lib/`. **No use `mvn package` como compilación de V4:** el `pom.xml`
actual busca `src/main/java`, pero las implementaciones están en `src/`; en la
comprobación local Maven terminó con éxito y produjo un JAR vacío.

### V4-C (binario final de mayor rendimiento)

```bash
cd coverability_tree_c
make
```

Desde la raíz del repositorio, el binario queda en
`coverability_tree_c/coverability_tree`. Vuelva a la raíz con `cd ..` antes de
ejecutar los ejemplos siguientes. El binario depende del sistema y no se
versiona: compílelo en cada máquina.

`make arbol` compila además `coverability_tree_c/v4c_arbol`
(`tools/v4c_arbol.c`): corre el mismo algoritmo y, al terminar, imprime cada
nodo del árbol con su padre, la transición que lo generó y su marcado
(`TREE_NODE id=… parent=… transition=… marking=[…]`, con `w` para ω). Es la
herramienta que usa la demo de la defensa para dibujar el árbol.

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

Argumentos: `<archivo.json> [num_threads] [batch_size]`; valores por defecto
de C: 4 hilos y lote 100. Use enteros positivos para ambos parámetros.

## Formato de entrada

Para un ejemplo completo y ejecutable, consulte [`nets/net_2.json`](nets/net_2.json).
Las dos matrices deben tener una fila por plaza de `M0` y la misma cantidad de
columnas, una por transición.

- `M0`: marcado inicial (vector de tokens por plaza).
- `I_minus`, `I_plus`: matrices de incidencia.
- `subnet_definitions`: particionamiento histórico (V4 v1–v6); la versión
  final v10/C **no utiliza subredes**, opera sobre la red completa.

## Salida

- Métricas en consola: nodos explorados, tiempo de ejecución, marcados únicos.
- Los ejecutables Java v10 y C mantienen el árbol en memoria, pero sus CLI no
  exportan sus vectores ni arcos a DOT. No confunda el conteo con un grafo
  completo de disparos: los enlaces hacia marcados ya visitados no se conservan
  en el árbol observado.

En la prueba local del 12-11-2026, V4-C con `nets/net_2.json`, 2 hilos y
lote 100 informó 22 nodos y 22 marcados únicos por hash. La deduplicación
compara hashes, no vectores completos: una colisión es una limitación conocida.
Ese conteo por sí solo no demuestra equivalencia con otra herramienta.

## Prueba rápida

Desde la raíz del repositorio:

```bash
python3 tests/smoke_v4.py
```

La prueba compila Java v10 y C en un directorio temporal, ejecuta `net_2.json`
(22 nodos y hashes únicos) y un ejemplo mínimo con crecimiento no acotado
(2 nodos y hashes únicos), y comprueba el error por archivo inexistente. Es una
prueba de humo, no una prueba de igualdad de vectores, validación formal de ω ni
medición de rendimiento. No modifica los algoritmos ni requiere TINA.

Para guardar logs de una ejecución de ambas implementaciones:

```bash
./scripts/run_reproducible.sh --net nets/net_2.json --threads 4 --batch-size 100 --output benchmark_results/revision
```

El script compila y escribe logs y `summary.md` en el directorio indicado;
use uno nuevo para no sobrescribir una ejecución anterior. Los tiempos de una
sola corrida incluyen condiciones distintas y no constituyen una comparación
de rendimiento. Otros `benchmark*.sh` son históricos; no se han verificado aquí
como una suite automática completa.

## Plataformas verificadas

| Sistema | Compilador y JDK | Qué se comprobó |
|---|---|---|
| macOS 27 (Apple M4) | Apple clang 21, Java 17 | `make`, `make arbol`, `javac`, `tests/smoke_v4.py` y las campañas de `docs/evidence/` |
| Debian 13 (contenedor arm64, 4-12-2026) | gcc 14.2, OpenJDK 21 | `make`, `make arbol`, `javac` de v10, `net_3_omega.json` con 146.930 nodos en C y en Java, `tests/smoke_v4.py` |

En Debian, la salida de Java muestra bien los acentos solo con una configuración
regional UTF-8 (por ejemplo `LANG=C.UTF-8`).

## Límites conocidos

- Java v10 y C deduplican por hash, sin comparar el vector completo al detectar
  coincidencias: una colisión puede descartar un marcado distinto.
- En C la tabla de visitados tiene 100.000 buckets fijos y usa listas encadenadas;
  no se redimensiona. El árbol sí se redimensiona. El 4-12-2026 se probó compilar una copia con
  4.000.000 de buckets: en `net_3_omega.json` (146.930 nodos) y en una S3PR de 249.900 estados los
  tiempos no cambiaron (menos de un 2 %). Para redes de millones de estados no hay medición
  (evidencia en el repositorio de la tesis, `overleaf/docs/evidence/campania-tabla-visitados-20261204`).
- Las comparaciones documentadas son sobre redes y herramientas concretas;
  igualdad de conteos no demuestra equivalencia general. El tratamiento de ω
  no cuenta aquí con una demostración formal completa.

## Estructura del repositorio

```
.
├── README.md                       # Este archivo
├── BENCHMARK.md                    # Documentación de benchmarks
├── pom.xml                         # Configuración Maven histórica (ver advertencia)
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
│   ├── tools/v4c_arbol.c           # Sonda que imprime el árbol (make arbol)
│   └── Makefile
├── nets/                           # Redes de prueba
├── lib/                            # Jackson + Guava
├── tests/smoke_v4.py               # Prueba de humo Java v10 y C
├── scripts/                        # Scripts de reproducibilidad
├── benchmark*.sh                   # Scripts de benchmark
├── comparacion_rapida.sh
├── docs/
│   ├── internals/                  # Análisis, notas, bitácoras (no canónicas)
│   └── evidence/                   # Evidencia cruda de campañas
```

## Documentación adicional

- [`BENCHMARK.md`](BENCHMARK.md) — documentación de los scripts de benchmark.
- [`docs/evidence/`](docs/evidence/) — evidencia cruda de campañas comparativas.
- [`docs/evidence/campania-hilos-20261204/`](docs/evidence/campania-hilos-20261204/README.md) —
  hilos medidos de nuevo con 10 corridas por configuración (posterior al informe).
- [`docs/internals/`](docs/internals/README.md) — análisis, notas y bitácoras
  internas de desarrollo. **No canónicas**; ver la tesis para la narrativa
  definitiva.

## Estado del proyecto

- **Implementación**: Java v10 y C contrastadas con TINA en los casos documentados; no se afirma corrección general.
- **Tests**: prueba de humo local `tests/smoke_v4.py`; los tests de V3 pertenecen a otro repositorio.
- **Ejecución con logs**: `scripts/run_reproducible.sh`; no reemplaza una campaña estadística.
- **Última campaña S3PR cross-version**: ver `docs/evidence/campania-s3pr-real-20260603.md`.

## Licencia

MIT (ver [`LICENSE`](LICENSE)), © 2025-2026 Juan Ignacio Fernandez y Juan Pablo Saucedo Añez. Es la misma
licencia de MinConVec, de Gabriel Valenzuela.

Desarrollado como parte del Proyecto Integrador de Ingeniería en Computación de la Facultad de Ciencias
Exactas, Físicas y Naturales (FCEFyN), Universidad Nacional de Córdoba.

Los `.jar` de `lib/` (Jackson 2.15.2 y Guava 32.1.3) no están cubiertos por la licencia MIT: tienen licencia
Apache 2.0 y conservan sus avisos dentro de cada archivo (`META-INF/LICENSE` y `META-INF/NOTICE`).
