# Algoritmo de Árbol de Cobertura para Redes de Petri con Disparos Concurrentes

## Estado: ✅ IMPLEMENTADO

Implementación completa en Java de un algoritmo que construye el árbol de cobertura (coverability tree) de una red de Petri particionada en subredes, ejecutando los disparos de manera concurrente para maximizar el rendimiento.

**Archivo principal**: `src/CoverabilityTreeAlgorithm.java` (~570 líneas, todo en un solo archivo)

## Objetivo

Implementar un algoritmo que construya el árbol de cobertura (coverability tree) de una red de Petri particionada en subredes, ejecutando los disparos de manera concurrente para maximizar el rendimiento.

## Formato de Entrada

La red de Petri se proporciona en formato JSON con la siguiente estructura:

```json
{
  "M0": [1, 0, 0, 0, 0, 0, 0, 0, 0],
  "I_minus": [
    [1, 0, 0, 0, 0, 0, 0],
    [0, 1, 0, 0, 0, 0, 0],
    ...
  ],
  "I_plus": [
    [0, 0, 0, 0, 0, 0, 1],
    [1, 0, 0, 0, 0, 0, 0],
    ...
  ],
  "subnet_definitions": [
    {
      "id": 0,
      "place_indices": [0, 7, 8],
      "trans_indices": [0, 4, 5, 6]
    },
    ...
  ]
}
```

Donde:
- `M0`: Marcado inicial (vector de tokens por plaza)
- `I_minus`: Matriz de incidencia previa (filas=plazas, columnas=transiciones)
- `I_plus`: Matriz de incidencia posterior
- `subnet_definitions`: Particionamiento de la red en subredes

## Formato de Salida

Archivo `.dot` en formato Graphviz representando el árbol de alcanzabilidad:

```dot
digraph ReachabilityTree {
  node [shape=box];
  
  "m0" [label="[1, 0, 0, 0, 0, 0, 0, 0, 0]"];
  "m0_t0" [label="[0, 1, 0, 1, 0, 1, 0, 0, 0]"];
  
  "m0" -> "m0_t0" [label="t0"];
}
```

## Algoritmo Principal

### 1. Particionamiento

Cada transición puede aparecer en múltiples subredes. Cuando se dispara una transición T, se ejecutan en paralelo todos los subdisparos correspondientes en cada subred que contiene T.

### 2. Flujo de Ejecución

```
Para cada marcado M en la cola:
  1. Identificar transiciones sensibilizadas
  2. Para cada transición T sensibilizada:
     a. Obtener subredes afectadas por T
     b. Ejecutar subdisparos en paralelo (un thread por subred)
     c. Sincronizar con AtomicInteger/CountDownLatch
     d. Fusionar resultados parciales
     e. Detectar omegas comparando con ancestros
     f. Serializar marcado final (hash del estado)
     g. Si no fue visitado:
        - Agregar a ConcurrentHashMap de visitados
        - Agregar nodo al árbol
        - Encolar nuevas transiciones sensibilizadas
```

### 3. Detección de Omegas

Usar el identificador de marcado como prefix tree:
- `m0_t1_t2_t3` tiene ancestros: `m0`, `m0_t1`, `m0_t1_t2`
- Comparar marcado actual con cada ancestro
- Si `M_actual[p] > M_ancestro[p]` en el mismo camino → `M_actual[p] = ω`

### 4. Sincronización

**ConcurrentHashMap** para marcados visitados:
- Operación atómica `putIfAbsent(hash, marcado)`
- Evita procesamiento duplicado de marcados
- Permite múltiples threads insertando simultáneamente

**AtomicInteger** para contar subdisparos completados:
- Inicializar con número de subredes afectadas
- Cada thread decrementa al terminar
- Thread principal espera a que llegue a cero

## Clases Principales (Implementación Java)

```java
class Transicion {
    int id;
    Map<Integer, Integer> iMinus;  // plaza -> tokens requeridos
    Map<Integer, Integer> iPlus;   // plaza -> tokens producidos
}

class Subred {
    int id;
    Set<Integer> placeIndices;
    Set<Integer> transIndices;
}

class Marcado {
    String id;  // "m0_t1_t2"
    List<Integer> estado;  // puede contener OMEGA (Integer.MAX_VALUE)

    String hash();  // MD5 hash del estado (no del id)
    List<String> getAncestors();  // prefix tree parsing
}

class NodoArbol {
    Marcado marcado;
    NodoArbol padre;
    Integer transicionDesdePadre;
    List<NodoArbol> hijos;
}

class GestorDisparos {
    List<Transicion> transiciones;
    List<Subred> subredes;
    Map<Integer, List<Subred>> mapeoTransSubredes;
    Map<String, NodoArbol> arbol;  // id -> nodo
    ConcurrentHashMap<String, Marcado> visitados;  // hash -> Marcado
    ExecutorService threadPool;

    NodoArbol dispararTransicion(Transicion t, Marcado marcado);
    Map<Integer, Integer> ejecutarSubdisparo(Subred, Transicion, Marcado);
    List<Integer> fusionarResultados(List<Map<Integer, Integer>>, Marcado);
    List<Integer> detectarOmegas(List<Integer> estado, String idMarcado);
    List<Transicion> transicionesSensibilizadas(Marcado marcado);
    void generarDot(String outputFile);
    NodoArbol construirArbolCobertura();
}
```

## Consideraciones de Implementación

### Paralelismo
- Usar ThreadPoolExecutor con tamaño fijo (núm. cores × 2)
- Cada subdisparo es una tarea independiente
- Barrier/CountDownLatch para sincronización

### Detección de Ciclos
- Hash basado en el **estado de tokens**, no en el id del marcado
- Diferentes caminos pueden llegar al mismo marcado

### Representación de Omega
- **Implementado como**: `Integer.MAX_VALUE`
- Operaciones: ω + n = ω, ω - n = ω (si n < ω)
- Visualización en DOT: símbolo 'ω'

### Generación del .dot
- Recorrer el árbol desde la raíz
- Crear nodos con label mostrando el vector de marcado
- Crear aristas con label mostrando la transición disparada

## Ejemplo de Ejecución

```
Input: red.json
M0 = [1, 0, 0, 0, 0, 0, 0, 0, 0]

1. Procesar M0:
   - Sensibilizada: T0
   - Disparar T0 en subredes 0,1,2,3 (paralelo)
   - Resultado: M1 = [0, 1, 0, 1, 0, 1, 0, 0, 0]
   - Hash(M1) no visitado → agregar
   
2. Procesar M1:
   - Sensibilizadas: T1, T2, T3
   - Disparar cada una (3 disparos concurrentes)
   - Generar M2, M3, M4
   ...

Output: reachability_tree.dot
```

---

## Implementación Completada

### Estructura del Proyecto

```
algoritmo_v2025-10/
├── src/
│   └── CoverabilityTreeAlgorithm.java  # Implementación completa (~570 líneas)
├── lib/
│   ├── jackson-core-2.15.2.jar
│   ├── jackson-databind-2.15.2.jar
│   └── jackson-annotations-2.15.2.jar
├── nets/
│   ├── net_1.json
│   ├── net_2.json
│   ├── net_3_omega.json
│   └── net_4.json
├── pom.xml                              # Maven configuration
└── CLAUDE.md                            # Esta documentación
```

### Compilación y Ejecución

**Compilar:**
```bash
mkdir -p bin
javac -cp "lib/*" -d bin src/CoverabilityTreeAlgorithm.java
```

**Ejecutar:**
```bash
java -cp "bin:lib/*" CoverabilityTreeAlgorithm nets/net_1.json
```

**Salida:**
- Archivo: `reachability_tree.dot`
- Estadísticas en consola: nodos explorados, tiempo de ejecución, marcados únicos

### Características Implementadas

✅ **Parsing JSON**: Jackson Databind para leer M0, I_minus, I_plus, subnet_definitions
✅ **Disparos Concurrentes**: ExecutorService con pool de threads (cores × 2)
✅ **Subdisparos Paralelos**: Cada subred ejecuta en thread separado con Future/sync
✅ **Detección de Omegas**: Prefix tree de IDs + comparación con ancestros
✅ **Hash de Estados**: MD5 del vector de marcado (no del ID)
✅ **Thread-Safety**: ConcurrentHashMap para visitados, AtomicInteger para contadores
✅ **Generación DOT**: Graphviz válido con símbolos ω para omega
✅ **BFS Completo**: Queue-based exploration hasta agotar estados alcanzables

### Resultados de Testing

**net_1.json**:
- Nodos explorados: 12
- Tiempo: 51ms
- Marcados únicos: 12

**net_3_omega.json**:
- Nodos explorados: 20
- Tiempo: 65ms
- Marcados únicos: 20
- ✅ Detección correcta de omegas

### Tecnologías Utilizadas

- **Java 17** (OpenJDK)
- **Jackson 2.15.2** (JSON parsing)
- **java.util.concurrent** (ExecutorService, ConcurrentHashMap, Future, AtomicInteger)
- **java.security.MessageDigest** (MD5 hashing)
```