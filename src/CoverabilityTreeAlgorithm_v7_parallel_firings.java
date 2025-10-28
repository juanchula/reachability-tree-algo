import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.google.common.hash.Hashing;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.stream.Collectors;

/**
 * VERSION 7: Simplified Parallel Implementation with Shared Firing Queue
 *
 * Algoritmo de Árbol de Cobertura para Redes de Petri - Versión Paralela Simplificada
 *
 * Esta versión elimina completamente el concepto de batches y subredes:
 * - Cola compartida de "Firings" individuales (marcado + transición)
 * - Múltiples threads procesan disparos directamente de la cola compartida
 * - Deduplicación global de disparos para evitar trabajo duplicado
 * - Ejecución directa usando matrices I_minus/I_plus completas
 *
 * CARACTERÍSTICAS:
 * - Parent pointer traversal para omega detection
 * - MurmurHash3 para hashing rápido
 * - SIN instrumentación de timing
 * - SIN complejidad de batches
 * - SIN complejidad de subredes
 */
public class CoverabilityTreeAlgorithm_v7_parallel_firings {

    // Constante para representar omega (unbounded)
    public static final int OMEGA = Integer.MAX_VALUE;

    // ==================== CLASES INTERNAS ====================

    /**
     * Representa un trabajo de disparo: una transición a disparar desde un marcado específico
     */
    static class Firing {
        Marcado fromMarking;
        Transicion transition;

        public Firing(Marcado fromMarking, Transicion transition) {
            this.fromMarking = fromMarking;
            this.transition = transition;
        }

        @Override
        public String toString() {
            return "Firing(" + fromMarking.id + ", " + transition + ")";
        }
    }

    
    /**
     * Representa una transición en la red de Petri
     */
    static class Transicion {
        int id;
        Map<Integer, Integer> iMinus; // plaza_id -> tokens requeridos
        Map<Integer, Integer> iPlus;  // plaza_id -> tokens producidos

        public Transicion(int id) {
            this.id = id;
            this.iMinus = new HashMap<>();
            this.iPlus = new HashMap<>();
        }

        @Override
        public String toString() {
            return "T" + id;
        }
    }

    
    /**
     * Representa un marcado (estado) de la red de Petri
     */
    static class Marcado {
        String id;
        List<Integer> estado; // Lista de tokens por plaza (puede contener OMEGA)

        public Marcado(String id, List<Integer> estado) {
            this.id = id;
            this.estado = new ArrayList<>(estado);
        }

        /**
         * Genera hash del estado (no del id) para detectar marcados repetidos
         * Usa MurmurHash3 (mucho más rápido que MD5)
         */
        public String hash() {
            String estadoStr = estado.toString();
            return Hashing.murmur3_128().hashString(estadoStr, StandardCharsets.UTF_8).toString();
        }

        @Override
        public String toString() {
            // Reemplazar OMEGA con 'ω' para mejor visualización
            List<String> estadoStr = estado.stream()
                .map(t -> t == OMEGA ? "ω" : String.valueOf(t))
                .collect(Collectors.toList());
            return id + ": " + estadoStr;
        }
    }

    /**
     * Representa un nodo en el árbol de cobertura
     */
    static class NodoArbol {
        Marcado marcado;
        NodoArbol padre;
        Integer transicionDesdePadre;

        public NodoArbol(Marcado marcado, NodoArbol padre, Integer transicionDesdePadre) {
            this.marcado = marcado;
            this.padre = padre;
            this.transicionDesdePadre = transicionDesdePadre;
            // Lista simple (no concurrente)
        }

        @Override
        public String toString() {
            return "Node(" + marcado.id + ", " + marcado.toString() + ")";
        }
    }

    /**
     * Gestor principal del algoritmo de construcción del árbol de cobertura
     */
    static class GestorDisparos {
        // Datos de entrada
        List<Integer> M0;
        int[][] iMinusMatrix;
        int[][] iPlusMatrix;

        // Estructuras de datos
        List<Transicion> transiciones;

        // Estructuras paralelas (thread-safe)
        ConcurrentHashMap<String, NodoArbol> arbol; // id_marcado -> NodoArbol
        ConcurrentHashMap<String, Marcado> visitados; // hash_estado -> Marcado
        Set<String> firings; // Firings done

        // Configuración de paralelismo
        private final int numThreads;
        private ExecutorService executor;
        private ConcurrentLinkedQueue<Firing> firingQueue;
        private AtomicInteger activeThreads;

        // NOTA: Eliminada la deduplicación global incorrecta
        // Los diferentes paths al mismo estado DEBEN ser explorados (representan diferentes nodos en el árbol)
        // La deduplicación de estados ya se maneja en executeFiring() con el mapa 'visitados'

        // Contador para generar IDs únicos de marcados
        AtomicInteger nextMarkingId = new AtomicInteger(1);

        // Estadísticas
        AtomicInteger nodosExplorados;
        long tiempoInicio;

        public GestorDisparos(JsonNode jsonData, int numThreads) {
            this.numThreads = numThreads;

            // Leer datos de entrada
            ArrayNode m0Array = (ArrayNode) jsonData.get("M0");
            this.M0 = new ArrayList<>();
            for (JsonNode elem : m0Array) {
                M0.add(elem.asInt());
            }

            ArrayNode iMinusArray = (ArrayNode) jsonData.get("I_minus");
            int numPlaces = iMinusArray.size();
            int numTrans = iMinusArray.get(0).size();

            iMinusMatrix = new int[numPlaces][numTrans];
            iPlusMatrix = new int[numPlaces][numTrans];

            for (int i = 0; i < numPlaces; i++) {
                ArrayNode row = (ArrayNode) iMinusArray.get(i);
                for (int j = 0; j < numTrans; j++) {
                    iMinusMatrix[i][j] = row.get(j).asInt();
                }
            }

            ArrayNode iPlusArray = (ArrayNode) jsonData.get("I_plus");
            for (int i = 0; i < numPlaces; i++) {
                ArrayNode row = (ArrayNode) iPlusArray.get(i);
                for (int j = 0; j < numTrans; j++) {
                    iPlusMatrix[i][j] = row.get(j).asInt();
                }
            }

            // Crear transiciones a partir de las matrices de incidencia
            transiciones = new ArrayList<>();
            for (int tId = 0; tId < numTrans; tId++) {
                Transicion trans = new Transicion(tId);
                for (int pId = 0; pId < numPlaces; pId++) {
                    if (iMinusMatrix[pId][tId] > 0) {
                        trans.iMinus.put(pId, iMinusMatrix[pId][tId]);
                    }
                    if (iPlusMatrix[pId][tId] > 0) {
                        trans.iPlus.put(pId, iPlusMatrix[pId][tId]);
                    }
                }
                transiciones.add(trans);
            }


            // Inicializar estructuras paralelas
            arbol = new ConcurrentHashMap<>();
            visitados = new ConcurrentHashMap<>();
            firingQueue = new ConcurrentLinkedQueue<>();
            firings = Collections.newSetFromMap(new ConcurrentHashMap<>());
            activeThreads = new AtomicInteger(0);
            nodosExplorados = new AtomicInteger(0);

            // Inicializar executor
            executor = Executors.newFixedThreadPool(numThreads);
        }

        /**
         * Genera un ID único para un nuevo marcado basado en el nodo padre y la transición
         */
        private String generateMarkingId(NodoArbol parentNode, int transitionId) {
            if (parentNode == null) {
                return "m0";
            }
            return parentNode.marcado.id + "_t" + transitionId;
        }

        public String generateFiringId(Marcado m, int transitionId) {
            return m.toString() + "_t" + transitionId;
        }

        /**
         * Worker thread que procesa disparos individuales de la cola compartida
         */
        private void workerThread() {
            try {
                while (true) {
                    Firing firing = firingQueue.poll();

                    if (firing == null) {
                        Thread.sleep(100);
                        firing = firingQueue.poll();

                        if (firing == null && activeThreads.get() == 0) {
                            break;
                        }
                        else if (firing == null) {
                            continue;
                        }
                    }

                    activeThreads.incrementAndGet();

                    try {
                        NodoArbol nuevoNodo = executeFiring(firing);

                        if (nuevoNodo != null) {
                            List<Transicion> nuevasTrans = transicionesSensibilizadas(nuevoNodo.marcado);
                            for (Transicion trans : nuevasTrans) {
                                firingQueue.add(new Firing(nuevoNodo.marcado, trans));
                                if (!firings.add(generateFiringId(nuevoNodo.marcado, trans.id))) {
                                    throw new RuntimeException("Shouldnt add same firing twice");
                                }
                            }
                        }
                    } catch (Exception e) {
                        System.err.println("Error procesando firing: " + e.getMessage());
                    } finally {
                        activeThreads.decrementAndGet();
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } 
        }

        /**
         * Determina qué transiciones están sensibilizadas en un marcado dado.
         * Una transición está sensibilizada si todas las plazas de entrada tienen
         * suficientes tokens (considerando que omega >= cualquier número).
         */
        public List<Transicion> transicionesSensibilizadas(Marcado marcado) {
            List<Transicion> sensibilizadas = new ArrayList<>();

            for (Transicion trans : transiciones) {
                boolean habilitada = true;
                for (Map.Entry<Integer, Integer> entry : trans.iMinus.entrySet()) {
                    int plazaId = entry.getKey();
                    int tokensRequeridos = entry.getValue();
                    int tokensDisponibles = marcado.estado.get(plazaId);

                    // Omega puede disparar cualquier transición
                    if (tokensDisponibles == OMEGA) {
                        continue;
                    }

                    if (tokensDisponibles < tokensRequeridos) {
                        habilitada = false;
                        break;
                    }
                }

                if (habilitada) {
                    sensibilizadas.add(trans);
                }
            }

            return sensibilizadas;
        }

        /**
         * Ejecuta un disparo completo usando las matrices I_minus e I_plus completas.
         * Retorna el nuevo estado del marcado después del disparo.
         */
        public List<Integer> ejecutarDisparoCompleto(Transicion trans, Marcado marcado) {
            List<Integer> nuevoEstado = new ArrayList<>(marcado.estado);

            // Para cada plaza en la red, aplicar los efectos de la transición
            for (int plazaId = 0; plazaId < marcado.estado.size(); plazaId++) {
                int tokensActuales = marcado.estado.get(plazaId);

                // Consumir tokens (I_minus)
                int tokensConsumidos = iMinusMatrix[plazaId][trans.id];
                // Producir tokens (I_plus)
                int tokensProducidos = iPlusMatrix[plazaId][trans.id];

                // Aritmética con omega
                int nuevosTokens;
                if (tokensActuales == OMEGA) {
                    // ω - n = ω (si podemos restar), ω + n = ω
                    nuevosTokens = OMEGA;
                } else {
                    nuevosTokens = tokensActuales - tokensConsumidos + tokensProducidos;
                }

                nuevoEstado.set(plazaId, nuevosTokens);
            }

            return nuevoEstado;
        }

        /**
         * Detecta y establece omegas comparando con los marcados ancestros.
         */
        public List<Integer> detectarOmegas(List<Integer> estadoParcial, NodoArbol nodoPadre) {
            // Early termination: si todas las plazas ya son omega, no hay nada que hacer
            boolean allOmega = true;
            for (int tokens : estadoParcial) {
                if (tokens != OMEGA) {
                    allOmega = false;
                    break;
                }
            }
            if (allOmega) {
                return new ArrayList<>(estadoParcial);
            }

            // Marcar qué plazas deben ser omega (sin modificar estadoParcial durante el loop)
            boolean[] marcarOmega = new boolean[estadoParcial.size()];

            // Atravesar ancestros usando parent pointers
            NodoArbol ancestro = nodoPadre;

            while (ancestro != null) {
                Marcado ancestroMarcado = ancestro.marcado;

                // Paso 1: Verificar si estadoParcial >= ancestroMarcado (componente a componente)
                boolean isCovering = true;
                boolean hasStrictlyGreater = false;

                for (int pId = 0; pId < estadoParcial.size(); pId++) {
                    int currentTokens = estadoParcial.get(pId);
                    int ancestorTokens = ancestroMarcado.estado.get(pId);

                    // Manejar omegas: ω >= cualquier valor, y ω == ω
                    if (ancestorTokens == OMEGA) {
                        if (currentTokens != OMEGA) {
                            isCovering = false;
                            break;
                        }
                        // Si ambos son omega, continuar (no cuenta como strictly greater)
                    } else if (currentTokens == OMEGA) {
                        // Current es omega, ancestor no -> automatically covering y strictly greater
                        hasStrictlyGreater = true;
                    } else {
                        // Ambos son valores finitos
                        if (currentTokens < ancestorTokens) {
                            isCovering = false;
                            break;
                        } else if (currentTokens > ancestorTokens) {
                            hasStrictlyGreater = true;
                        }
                    }
                }

                // Paso 2: Si hay covering + strictly greater, marcar omegas
                if (isCovering && hasStrictlyGreater) {
                    for (int pId = 0; pId < estadoParcial.size(); pId++) {
                        int currentTokens = estadoParcial.get(pId);
                        int ancestorTokens = ancestroMarcado.estado.get(pId);

                        // Marcar omega solo donde hay crecimiento estricto con valores finitos
                        if (currentTokens != OMEGA && ancestorTokens != OMEGA &&
                            currentTokens > ancestorTokens) {
                            marcarOmega[pId] = true;
                        }
                    }
                }

                // Avanzar al siguiente ancestro
                ancestro = ancestro.padre;
            }

            // Aplicar las marcas de omega
            List<Integer> estadoFinal = new ArrayList<>(estadoParcial);
            for (int pId = 0; pId < estadoFinal.size(); pId++) {
                if (marcarOmega[pId]) {
                    estadoFinal.set(pId, OMEGA);
                }
            }

            return estadoFinal;
        }

        /**
         * Ejecuta un disparo específico (marcado + transición).
         * Retorna el NodoArbol creado, o null si el marcado ya fue visitado.
         */
        public NodoArbol executeFiring(Firing firing) throws Exception {
            // Obtener nodo padre
            NodoArbol nodoPadre = arbol.get(firing.fromMarking.id);

            // Generar ID para nuevo marcado
            String nuevoId = generateMarkingId(nodoPadre, firing.transition.id);

            // EJECUCIÓN DIRECTA del disparo completo usando las matrices
            List<Integer> estadoDespuesDisparo = ejecutarDisparoCompleto(firing.transition, firing.fromMarking);

            // Detectar omegas comparando con ancestros
            List<Integer> estadoFinal = detectarOmegas(estadoDespuesDisparo, nodoPadre);

            // Crear nuevo marcado
            Marcado nuevoMarcado = new Marcado(nuevoId, estadoFinal);

            // Verificar si ya fue visitado (usando hash del estado, no del id)
            String hashEstado = nuevoMarcado.hash();

            // Check visitados de forma atómica - esto previene duplicados
            Marcado marcadoExistente = visitados.putIfAbsent(hashEstado, nuevoMarcado);
            if (marcadoExistente != null) {
                // Ya visitado, no agregar al árbol
                return null;
            }

            // Crear nodo y agregarlo al árbol (thread-safe)
            NodoArbol nuevoNodo = new NodoArbol(nuevoMarcado, nodoPadre, firing.transition.id);

            // Usar putIfAbsent para el árbol también por si otro thread creó el mismo nodo
            NodoArbol nodoExistente = arbol.putIfAbsent(nuevoId, nuevoNodo);
            if (nodoExistente != null) {
                // Otro thread ya creó este nodo, revertir cambios
                visitados.remove(hashEstado, nuevoMarcado);
                throw new RuntimeException("Same node id added multiple times");
            }

            //System.out.println("NodoPadre: " + nodoPadre.toString());
            //System.out.println("NodoHijo: " + nuevoNodo.toString());

            nodosExplorados.incrementAndGet();
            return nuevoNodo;
        }

        /**
         * Verificación de omegas incorrectamente colocados.
         *
         * Este método detecta casos donde un nodo debería tener omegas pero no las tiene,
         * lo que indica que el algoritmo de detección de omegas falló en encontrar el covering
         * correcto en el momento apropiado.
         *
         * Ejemplo del problema detectado:
         * [0, 1] -> [0, 2] -> [0, w]
         * Aquí, [0,2] está incorrecto porque debería ser [0,w] (ya que [0,2] >= [0,1])
         *
         * Algoritmo de verificación:
         * 1. Para cada nodo en el árbol, recorrer todos sus ancestros
         * 2. Si existe algún ancestro A tal que estado_actual >= A (covering completo)
         *    y estado_actual > A (al menos una plaza estrictamente mayor),
         *    entonces el nodo actual debería tener omegas
         * 3. Reportar discrepancias encontradas
         */
        public void verificarOmegasIncorrectamenteColocados() {
            System.out.println("\n=== Verificación de Omegas ===");
            System.out.println("Buscando nodos que deberían tener omegas pero no las tienen...");

            List<String> discrepancias = new ArrayList<>();

            // Recorrer todos los nodos en el árbol
            for (Map.Entry<String, NodoArbol> entry : arbol.entrySet()) {
                String nodeId = entry.getKey();
                NodoArbol nodoActual = entry.getValue();
                Marcado marcadoActual = nodoActual.marcado;

                // Saltar el nodo raíz (no tiene ancestros)
                if (nodoActual.padre == null) {
                    continue;
                }

                // Verificar si este nodo ya tiene omegas
                boolean tieneOmegas = marcadoActual.estado.stream().anyMatch(tokens -> tokens == OMEGA);

                // Para cada ancestro, verificar si debería haber omegas
                NodoArbol ancestro = nodoActual.padre;
                boolean deberiaTenerOmegas = false;
                String motivo = "";

                while (ancestro != null) {
                    Marcado marcadoAncestro = ancestro.marcado;

                    // Verificar covering completo + strictly greater
                    boolean isCovering = true;
                    boolean hasStrictlyGreater = false;

                    for (int pId = 0; pId < marcadoActual.estado.size(); pId++) {
                        int currentTokens = marcadoActual.estado.get(pId);
                        int ancestorTokens = marcadoAncestro.estado.get(pId);

                        // Manejar omegas: ω >= cualquier valor, y ω == ω
                        if (ancestorTokens == OMEGA) {
                            if (currentTokens != OMEGA) {
                                isCovering = false;
                                break;
                            }
                        } else if (currentTokens == OMEGA) {
                            // Current es omega, ancestor no -> automatically covering y strictly greater
                            hasStrictlyGreater = true;
                        } else {
                            // Ambos son valores finitos
                            if (currentTokens < ancestorTokens) {
                                isCovering = false;
                                break;
                            } else if (currentTokens > ancestorTokens) {
                                hasStrictlyGreater = true;
                            }
                        }
                    }

                    // Si encontramos covering + strictly greater, este nodo debería tener omegas
                    if (isCovering && hasStrictlyGreater) {
                        deberiaTenerOmegas = true;
                        motivo = "Cubre a ancestro " + ancestro.marcado.id;
                        break;
                    }

                    ancestro = ancestro.padre;
                }

                // Si debería tener omegas pero no las tiene, reportar discrepancia
                if (deberiaTenerOmegas && !tieneOmegas) {
                    String discrepancia = String.format(
                        "NODO %s: %s - DEBERÍA TENER OMEGAS (%s)",
                        nodeId, marcadoActual.toString(), motivo
                    );
                    discrepancias.add(discrepancia);
                }
            }

            // Reportar resultados
            if (discrepancias.isEmpty()) {
                System.out.println("✅ Verificación completada: No se encontraron omegas incorrectamente colocados");
            } else {
                System.out.println("❌ Se encontraron " + discrepancias.size() + " nodos con omegas incorrectamente colocados:");
                for (String discrepancia : discrepancias) {
                    System.out.println("  - " + discrepancia);
                }
                System.out.println("\n⚠️ Esto indica un error en el algoritmo de detección de omegas");
            }
        }

        /**
         * Verificación de marcados repetidos en el árbol.
         *
         * Este método detecta si existen diferentes nodos en el árbol que tienen el mismo estado,
         * lo cual debería ser detectado y evitado por la deduplicación basada en hash.
         *
         * Si se encuentran marcados repetidos, indica un problema con la detección de duplicados.
         */
        public void verificarMarcadosRepetidos() {
            System.out.println("\n=== Verificación de Marcados Repetidos ===");
            System.out.println("Buscando nodos con estados idénticos...");

            Map<String, List<String>> hashToNodeIds = new HashMap<>();

            // Construir mapa de hash -> lista de node IDs
            for (Map.Entry<String, NodoArbol> entry : arbol.entrySet()) {
                String nodeId = entry.getKey();
                NodoArbol nodo = entry.getValue();
                String estadoHash = nodo.marcado.hash();

                hashToNodeIds.computeIfAbsent(estadoHash, k -> new ArrayList<>()).add(nodeId);
            }

            // Buscar hashes que aparecen más de una vez
            List<String> repetidos = new ArrayList<>();
            for (Map.Entry<String, List<String>> entry : hashToNodeIds.entrySet()) {
                List<String> nodeIds = entry.getValue();
                if (nodeIds.size() > 1) {
                    String repetido = String.format(
                        "Hash %s aparece %d veces: %s",
                        entry.getKey(), nodeIds.size(), String.join(", ", nodeIds)
                    );
                    repetidos.add(repetido);
                }
            }

            // Reportar resultados
            if (repetidos.isEmpty()) {
                System.out.println("✅ Verificación completada: No se encontraron marcados repetidos");
            } else {
                System.out.println("❌ Se encontraron " + repetidos.size() + " grupos de marcados repetidos:");
                for (String repetido : repetidos) {
                    System.out.println("  - " + repetido);
                }
                System.out.println("\n⚠️ Esto indica un error en la deduplicación de estados");
            }
        }

        /**
         * Verificación COMPLETA de omegas comparando contra TODOS los nodos del árbol.
         *
         * Este método realiza una verificación exhaustiva que compara cada nodo contra
         * TODOS los demás nodos en el árbol (no solo sus ancestros) para detectar casos
         * donde un nodo debería tener omegas pero no las tiene.
         *
         * Regla de omega: Un nodo N debe tener omegas si existe CUALQUIER otro nodo A
         * en el árbol tal que:
         * 1. estado[N] >= estado[A] (covering completo, componente a componente)
         * 2. estado[N] > estado[A] (al menos una plaza estrictamente mayor)
         *
         * Nota: Esta verificación es más estricta que el algoritmo estándar que solo
         * compara contra ancestros. Puede encontrar casos que el algoritmo normal no detecta.
         */
        public void verificarOmegasContraTodosLosNodos() {
            System.out.println("\n=== Verificación COMPLETA de Omegas (contra TODOS los nodos) ===");
            System.out.println("Buscando nodos que deberían tener omegas comparando contra todos los demás nodos...");

            List<NodoArbol> todosLosNodos = new ArrayList<>(arbol.values());
            List<String> discrepancias = new ArrayList<>();

            // Para cada nodo en el árbol, compararlo contra TODOS los demás nodos
            for (int i = 0; i < todosLosNodos.size(); i++) {
                NodoArbol nodoActual = todosLosNodos.get(i);
                Marcado marcadoActual = nodoActual.marcado;

                // Saltar comparación consigo mismo
                if (nodoActual.padre == null) {
                    continue;
                }

                // Verificar si este nodo ya tiene omegas
                boolean tieneOmegas = marcadoActual.estado.stream().anyMatch(tokens -> tokens == OMEGA);

                // Comparar contra todos los demás nodos
                boolean deberiaTenerOmegas = false;
                String nodoCausante = "";

                for (int j = 0; j < todosLosNodos.size(); j++) {
                    if (i == j) continue; // Saltar comparación consigo mismo

                    NodoArbol otroNodo = todosLosNodos.get(j);
                    Marcado otroMarcado = otroNodo.marcado;

                    // Verificar covering completo + strictly greater
                    boolean isCovering = true;
                    boolean hasStrictlyGreater = false;

                    for (int pId = 0; pId < marcadoActual.estado.size(); pId++) {
                        int currentTokens = marcadoActual.estado.get(pId);
                        int otherTokens = otroMarcado.estado.get(pId);

                        // Manejar omegas: ω >= cualquier valor, y ω == ω
                        if (otherTokens == OMEGA) {
                            if (currentTokens != OMEGA) {
                                isCovering = false;
                                break;
                            }
                            // Si ambos son omega, continuar (no cuenta como strictly greater)
                        } else if (currentTokens == OMEGA) {
                            // Current es omega, other no -> automatically covering y strictly greater
                            hasStrictlyGreater = true;
                        } else {
                            // Ambos son valores finitos
                            if (currentTokens < otherTokens) {
                                isCovering = false;
                                break;
                            } else if (currentTokens > otherTokens) {
                                hasStrictlyGreater = true;
                            }
                        }
                    }

                    // Si encontramos covering + strictly greater, este nodo debería tener omegas
                    if (isCovering && hasStrictlyGreater) {
                        deberiaTenerOmegas = true;
                        nodoCausante = otroNodo.marcado.id;
                        break; // Encontramos al menos un nodo que causa omegas
                    }
                }

                // Si debería tener omegas pero no las tiene, reportar discrepancia
                if (deberiaTenerOmegas && !tieneOmegas) {
                    String discrepancia = String.format(
                        "NODO %s: %s - DEBERÍA TENER OMEGAS (cubre a nodo %s: %s)",
                        nodoActual.marcado.id, marcadoActual.toString(), nodoCausante, arbol.get(nodoCausante).marcado.toString()
                    );
                    discrepancias.add(discrepancia);
                }
            }

            // Reportar resultados
            if (discrepancias.isEmpty()) {
                System.out.println("✅ Verificación completada: No se encontraron nodos que debieran tener omegas (comparación contra todos los nodos)");
            } else {
                System.out.println("❌ Se encontraron " + discrepancias.size() + " nodos que deberían tener omegas (comparación contra todos los nodos):");
                for (String discrepancia : discrepancias) {
                    System.out.println("  - " + discrepancia);
                }
                System.out.println("\n⚠️ Esto puede indicar:");
                System.out.println("   1. Un error en el algoritmo de detección de omegas (limitado a ancestros)");
                System.out.println("   2. Casos donde la definición de omega debería considerar nodos no-ancestros");
                System.out.println("   3. Diferencias entre la teoría (todos los nodos) y la implementación (solo ancestros)");
            }
        }

        /**
         * Algoritmo principal: construye el árbol de cobertura usando procesamiento paralelo simple.
         *
         * Flujo:
         * 1. Inicializar con M0
         * 2. Agregar disparos iniciales a la cola compartida
         * 3. Iniciar threads workers que procesan disparos individuales
         * 4. Esperar a que todos los threads terminen
         */
        public NodoArbol construirArbolCobertura() throws Exception {
            tiempoInicio = System.currentTimeMillis();

            // Crear marcado inicial
            Marcado marcadoInicial = new Marcado("m0", M0);
            NodoArbol nodoRaiz = new NodoArbol(marcadoInicial, null, null);
            arbol.put("m0", nodoRaiz);

            // Marcar M0 como visitado
            String hashInicial = marcadoInicial.hash();
            visitados.put(hashInicial, marcadoInicial);
            nodosExplorados.set(1);

            // Agregar disparos iniciales a la cola compartida
            List<Transicion> transIniciales = transicionesSensibilizadas(marcadoInicial);
            for (Transicion trans : transIniciales) {
                firingQueue.add(new Firing(marcadoInicial, trans));
            }

            // Crear thread para feedback de progreso
            Thread progressThread = new Thread(() -> {
                try {
                    long lastProgressTime = System.currentTimeMillis();
                    int lastReportedNodes = 0;

                    while (activeThreads.get() > 0 || !firingQueue.isEmpty()) {
                        Thread.sleep(2000); // Mostrar progreso cada 2 segundos

                        long currentTime = System.currentTimeMillis();
                        if (currentTime - lastProgressTime >= 2000) {
                            int currentNodes = nodosExplorados.get();
                            int queueSize = firingQueue.size();
                            long elapsedSeconds = (currentTime - tiempoInicio) / 1000;
                            int nodesPerSecond = lastReportedNodes > 0
                                ? (currentNodes - lastReportedNodes) * 1000 / (int)(currentTime - lastProgressTime)
                                : 0;

                            System.out.printf("\r[%ds] Nodos: %d | Queue: %d | Threads: %d | Vel: %d nodos/s | activeThreads: %d",
                                elapsedSeconds, currentNodes, queueSize, activeThreads.get(), nodesPerSecond, activeThreads.get());
                            System.out.flush();

                            lastProgressTime = currentTime;
                            lastReportedNodes = currentNodes;
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            progressThread.start();

            // Iniciar worker threads
            CountDownLatch completionLatch = new CountDownLatch(numThreads);
            for (int i = 0; i < numThreads; i++) {
                executor.submit(() -> {
                    try {
                        workerThread();
                    } finally {
                        completionLatch.countDown();
                    }
                });
            }

            // Esperar a que todos los threads terminen (con timeout de 15 segundos)
            boolean completed = completionLatch.await(15, TimeUnit.SECONDS);
            if (!completed) {
                System.err.println("\nADVERTENCIA: Timeout de 15 segundos alcanzado - posible bucle infinito");
                executor.shutdownNow();
                progressThread.interrupt();
                throw new RuntimeException("Ejecución interrumpida por timeout");
            }

            // Detener thread de progreso
            progressThread.interrupt();

            // Limpiar línea de progreso
            System.out.print("\r" + " ".repeat(80) + "\r");

            long tiempoTotal = System.currentTimeMillis() - tiempoInicio;
            System.out.println("\n=== Estadísticas ===");
            System.out.println("Nodos explorados: " + nodosExplorados.get());
            System.out.println("Tiempo de ejecución: " + tiempoTotal + " ms");
            System.out.println("Marcados únicos (por hash): " + visitados.size());
            System.out.println("Threads utilizados: " + numThreads);

            // VERIFICACIÓN: Verificar que no haya omegas incorrectamente colocados
            verificarOmegasIncorrectamenteColocados();

            // VERIFICACIÓN: Verificar que no haya marcados repetidos
            verificarMarcadosRepetidos();

            // VERIFICACIÓN COMPLETA: Verificar omegas comparando contra TODOS los nodos
            verificarOmegasContraTodosLosNodos();

            executor.shutdown();
            return nodoRaiz;
        }
    }

    // ==================== MÉTODO PRINCIPAL ====================

    public static void main(String[] args) {
        // Leer archivo de entrada
        String inputFile = args.length > 0 ? args[0] : "nets/net_1.json";
        int numThreads = args.length > 1 ? Integer.parseInt(args[1]) : 2; // Default 2 threads

        System.out.println("VERSION 7: HEllo");
        System.out.println("Leyendo red de Petri desde: " + inputFile);
        System.out.println("Enfoque: Procesamiento paralelo directo de disparos individuales");
        System.out.println("Threads utilizados: " + numThreads);

        try {
            // Parsear JSON
            ObjectMapper mapper = new ObjectMapper();
            JsonNode jsonData = mapper.readTree(new File(inputFile));

            // Crear gestor y construir árbol
            GestorDisparos gestor = new GestorDisparos(jsonData, numThreads);

            System.out.println("\nConstruyendo árbol de cobertura...");
            NodoArbol raiz = gestor.construirArbolCobertura();

            // Generar archivo DOT (skip para árboles muy grandes para evitar OOM)
            int numNodes = gestor.nodosExplorados.get();
            if (numNodes <= 10000) {
                //gestor.generarDot("reachability_tree.dot");
            } else {
                System.out.println("\n(Generación de DOT omitida para árbol con " + numNodes + " nodos)");
            }

            System.out.println("\n¡Proceso completado exitosamente!");

        } catch (FileNotFoundException e) {
            System.err.println("Error: Archivo '" + inputFile + "' no encontrado");
            System.exit(1);
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
