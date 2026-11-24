# Verificación ejecutada — V4 (2026-11-24)

Máquina: macOS (Apple Silicon). Toolchain: Java 17.0.14 (`javac`), `cc` (Clang),
Python 3.9. La prueba compila en un directorio temporal: no toca `bin/` ni el
árbol de fuentes.

## 1. Prueba de humo Java v10 + V4-C (real, ejecutada)

```bash
cd "V4 - reachability-tree-algo"
python3 tests/smoke_v4.py
```

Salida literal:

```
PASS Java v10: net_2.json, 22 nodos y hashes únicos
PASS Java v10: omega.json, 2 nodos y hashes únicos
PASS Java v10: archivo ausente informa error
PASS V4-C: net_2.json, 22 nodos y hashes únicos
PASS V4-C: omega.json, 2 nodos y hashes únicos
PASS V4-C: archivo ausente informa error
LÍMITE: conteos por hash no prueban igualdad de vectores ni corrección general de ω
```

Qué valida: compila `CoverabilityTreeAlgorithm_v10_batch_parallel.java` con `javac`
y `coverability_tree_c` con `cc -O3 -pthread`; ambas implementaciones exploran
`nets/net_2.json` (22 nodos y 22 hashes únicos) y una red mínima no acotada
(2 nodos); ambas informan error con exit 1 ante archivo inexistente.

## 2. Prueba del generador (path corregido el 2026-11-24)

```bash
python3 src/scripts/tests/test_generate_net.py
```

```
Test passed: generated net matches net_1.json
```

Antes fallaba con `FileNotFoundError: net_1.json` por rutas relativas al cwd; ahora
resuelve `generate_net.py` y `nets/net_1.json` desde el archivo del test.

## Límites declarados

Los conteos por hash (64/128 bits) no prueban igualdad de vectores ni corrección
general de ω; la CLI de V4-C imprime estadísticas y no exporta JSON/DOT del árbol.
