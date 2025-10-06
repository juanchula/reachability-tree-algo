# One-Shot Prompt: Coverability Tree Algorithm for Petri Nets

## Task

Implement a **Coverability Tree Algorithm for Petri Nets with Concurrent Firing** in Java. The entire implementation should be in a **single file** (~570 lines).

---

## Requirements

### Input Format (JSON)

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

Where:
- `M0`: Initial marking (token vector per place)
- `I_minus`: Pre-incidence matrix (rows=places, cols=transitions)
- `I_plus`: Post-incidence matrix
- `subnet_definitions`: Network partitioning into subnets

### Output Format (Graphviz DOT)

```dot
digraph ReachabilityTree {
  node [shape=box];

  "m0" [label="[1, 0, 0, 0, 0, 0, 0, 0, 0]"];
  "m0_t0" [label="[0, ω, 0, ω, 0, ω, 0, 0, 0]"];

  "m0" -> "m0_t0" [label="t0"];
}
```

---

## Algorithm Specification

### 1. Core Algorithm (BFS)

```
Initialize:
  - Create initial marking M0 with id "m0"
  - Add M0 to tree and visitados (ConcurrentHashMap)
  - Create BFS queue with M0

While queue is not empty:
  1. Dequeue marking M
  2. Find enabled transitions in M
  3. For each enabled transition T:
     a. Get affected subnets containing T
     b. Execute subfirings in parallel (one thread per subnet)
     c. Synchronize using Future.get()
     d. Merge partial results
     e. Detect omegas by comparing with ancestors
     f. Hash the final state (MD5 of token vector)
     g. If not visited (atomic putIfAbsent):
        - Add to tree
        - Enqueue new marking
```

### 2. Concurrent Subfiring

When firing transition T from marking M:
1. Identify subredes that contain T
2. Submit each subfiring to ExecutorService thread pool
3. Each thread processes only places in its subnet:
   - `newTokens = currentTokens - I_minus[p][t] + I_plus[p][t]`
4. Wait for all threads (Future.get())
5. Merge results into complete marking

### 3. Omega Detection (Critical!)

Use marking ID as prefix tree:
- `"m0_t1_t2_t3"` has ancestors: `["m0", "m0_t1", "m0_t1_t2"]`
- For each ancestor marking:
  - If `newState[p] > ancestorState[p]` → `newState[p] = ω`
  - If ancestor already has `ω` → inherit `ω`

### 4. State Hashing

- Hash the **token vector** (not the ID!)
- Use MD5 digest
- Different paths can reach same state → avoid reprocessing

---

## Java Classes Structure

```java
class Transicion {
    int id;
    Map<Integer, Integer> iMinus;  // place_id -> tokens required
    Map<Integer, Integer> iPlus;   // place_id -> tokens produced
}

class Subred {
    int id;
    Set<Integer> placeIndices;
    Set<Integer> transIndices;
}

class Marcado {
    String id;              // "m0_t1_t2"
    List<Integer> estado;   // token vector (can contain OMEGA)

    String hash();          // MD5 of estado
    List<String> getAncestors();  // Parse prefix tree from id
}

class NodoArbol {
    Marcado marcado;
    NodoArbol padre;
    Integer transicionDesdePadre;
    List<NodoArbol> hijos;
}

class GestorDisparos {
    // Data structures
    List<Transicion> transiciones;
    List<Subred> subredes;
    Map<Integer, List<Subred>> mapeoTransSubredes;
    Map<String, NodoArbol> arbol;
    ConcurrentHashMap<String, Marcado> visitados;
    ExecutorService threadPool;

    // Constructor: parse JSON, build structures
    GestorDisparos(JsonNode jsonData);

    // Core methods
    List<Transicion> transicionesSensibilizadas(Marcado m);
    NodoArbol dispararTransicion(Transicion t, Marcado m);
    Map<Integer, Integer> ejecutarSubdisparo(Subred s, Transicion t, Marcado m);
    List<Integer> fusionarResultados(List<Map<Integer, Integer>> results, Marcado base);
    List<Integer> detectarOmegas(List<Integer> estado, String idMarcado);

    // Main algorithm
    NodoArbol construirArbolCobertura();

    // Output
    void generarDot(String outputFile);
}
```

---

## Implementation Details

### Constants
```java
public static final int OMEGA = Integer.MAX_VALUE;
```

### Dependencies
Use **Jackson** for JSON parsing:
```java
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
```

### Thread Pool
```java
int numWorkers = Runtime.getRuntime().availableProcessors() * 2;
ExecutorService threadPool = Executors.newFixedThreadPool(numWorkers);
```

### Transition Enabling
A transition T is enabled in marking M if:
```java
for (plaza_id, tokens_required : T.iMinus.entrySet()) {
    int available = M.estado.get(plaza_id);
    if (available == OMEGA) continue;  // omega can fire anything
    if (available < tokens_required) return false;
}
return true;
```

### Omega Arithmetic
```java
if (tokens == OMEGA) {
    newTokens = OMEGA;  // ω ± n = ω
} else {
    newTokens = tokens - consumed + produced;
}
```

### DOT Generation
```java
// Replace OMEGA with ω symbol in output
List<String> estadoVisual = estado.stream()
    .map(t -> t == OMEGA ? "ω" : String.valueOf(t))
    .collect(Collectors.toList());
```

---

## Main Method

```java
public static void main(String[] args) {
    String inputFile = args.length > 0 ? args[0] : "nets/net_1.json";

    // Parse JSON
    ObjectMapper mapper = new ObjectMapper();
    JsonNode jsonData = mapper.readTree(new File(inputFile));

    // Build and run
    GestorDisparos gestor = new GestorDisparos(jsonData);
    NodoArbol raiz = gestor.construirArbolCobertura();
    gestor.generarDot("reachability_tree.dot");
    gestor.cerrar();  // shutdown thread pool
}
```

---

## Critical Implementation Notes

1. **Concurrent Firing**: Each transition firing spawns N threads (one per affected subnet)
2. **Synchronization**: Use `Future<Map<Integer, Integer>>` and `.get()` for barrier sync
3. **Omega Detection**: MUST compare with ALL ancestors in the path (prefix tree)
4. **Hash Uniqueness**: Hash the state vector, not the ID string
5. **Thread-Safety**: Use `ConcurrentHashMap.putIfAbsent()` for atomic visited check
6. **BFS Queue**: Simple `Queue<Marcado>` (no concurrency needed here)
7. **Visualization**: Replace `Integer.MAX_VALUE` with "ω" in DOT output

---

## Expected Output Example

For `nets/net_1.json`:
```
Leyendo red de Petri desde: nets/net_1.json

Construyendo árbol de cobertura...

=== Estadísticas ===
Nodos explorados: 12
Tiempo de ejecución: 51 ms
Marcados únicos (por hash): 12

Árbol de cobertura generado: reachability_tree.dot

¡Proceso completado exitosamente!
```

---

## Deliverables

1. Single file: `src/CoverabilityTreeAlgorithm.java` (~570 lines)
2. Output: `reachability_tree.dot` (valid Graphviz format)
3. Console output: Statistics (nodes explored, execution time, unique states)

---

## Testing

Test with these scenarios:
- **net_1.json**: Basic net (12 nodes expected)
- **net_3_omega.json**: Net with unbounded places (should detect ω correctly)

Compile:
```bash
javac -cp "lib/*" -d bin src/CoverabilityTreeAlgorithm.java
```

Run:
```bash
java -cp "bin:lib/*" CoverabilityTreeAlgorithm nets/net_1.json
```

---

## Success Criteria

✅ Parses JSON input correctly (M0, I_minus, I_plus, subnets)
✅ Fires transitions concurrently across subnets
✅ Detects omega (ω) using prefix tree comparison
✅ Generates valid DOT file with ω symbols
✅ Uses thread-safe data structures (ConcurrentHashMap)
✅ Completes in <100ms for small nets
✅ Single file implementation (~570 lines)
