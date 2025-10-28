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
 * VERSION 7 - FIXED: Corrected concurrency issues
 *
 * Fixed issues:
 * - Race conditions in node creation
 * - Premature thread termination
 * - Proper synchronization for parent-child relationships
 * - Better work coordination between threads
 */
public class CoverabilityTreeAlgorithm_v8 {

    // Constante para representar omega (unbounded)
    public static final int OMEGA = Integer.MAX_VALUE;

    // ==================== CLASES INTERNAS ====================

    /**
     * Representa un trabajo de disparo: una transición a disparar desde un marcado específico
     */
    static class Firing {
        Marcado fromMarking;
        Transicion transition;
        String parentNodeId; // Added to track parent node ID

        public Firing(Marcado fromMarking, Transicion transition, String parentNodeId) {
            this.fromMarking = fromMarking;
            this.transition = transition;
            this.parentNodeId = parentNodeId;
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
         */
        public String hash() {
            String estadoStr = estado.toString();
            return Hashing.murmur3_128().hashString(estadoStr, StandardCharsets.UTF_8).toString();
        }

        @Override
        public String toString() {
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
        List<NodoArbol> hijos;

        public NodoArbol(Marcado marcado, NodoArbol padre, Integer transicionDesdePadre) {
            this.marcado = marcado;
            this.padre = padre;
            this.transicionDesdePadre = transicionDesdePadre;
            // Using thread-safe list
            this.hijos = Collections.synchronizedList(new ArrayList<>());
        }

        @Override
        public String toString() {
            return "Node(" + marcado.id + ")";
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
        ConcurrentHashMap<String, Boolean> visitados; // hash_estado -> visited flag

        // Configuración de paralelismo
        private final int numThreads;
        private ExecutorService executor;
        private ConcurrentLinkedQueue<Firing> firingQueue;
        private AtomicInteger pendingWork; // Tracks pending work items
        private CountDownLatch completionLatch;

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
            pendingWork = new AtomicInteger(0);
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

        /**
         * Worker thread que procesa disparos individuales de la cola compartida
         */
        private void workerThread() {
            while (true) {
                Firing firing = firingQueue.poll();
                
                if (firing != null) {
                    // Process the firing
                    try {
                        NodoArbol nuevoNodo = executeFiring(firing);

                        if (nuevoNodo != null) {
                            // El disparo fue exitoso (marcado no visitado)
                            // Encontrar transiciones sensibilizadas desde el nuevo marcado
                            List<Transicion> nuevasTrans = transicionesSensibilizadas(nuevoNodo.marcado);

                            // Increment pending work BEFORE adding to queue
                            pendingWork.addAndGet(nuevasTrans.size());
                            
                            // Agregar nuevos disparos a la cola
                            for (Transicion trans : nuevasTrans) {
                                firingQueue.add(new Firing(nuevoNodo.marcado, trans, nuevoNodo.marcado.id));
                            }
                        }
                    } catch (Exception e) {
                        System.err.println("Error procesando firing: " + e.getMessage());
                        e.printStackTrace();
                    } finally {
                        // Decrement pending work after processing
                        pendingWork.decrementAndGet();
                    }
                } else {
                    // No work available, check if we should terminate
                    if (pendingWork.get() == 0) {
                        // Double-check with a small wait
                        try {
                            Thread.sleep(10);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                        
                        // If still no pending work and queue is empty, we're done
                        if (pendingWork.get() == 0 && firingQueue.isEmpty()) {
                            return;
                        }
                    } else {
                        // There's pending work, wait a bit for it to appear
                        try {
                            Thread.sleep(1);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                }
            }
        }

        /**
         * Determina qué transiciones están sensibilizadas en un marcado dado.
         */
        public List<Transicion> transicionesSensibilizadas(Marcado marcado) {
            List<Transicion> sensibilizadas = new ArrayList<>();

            for (Transicion trans : transiciones) {
                boolean habilitada = true;
                for (Map.Entry<Integer, Integer> entry : trans.iMinus.entrySet()) {
                    int plazaId = entry.getKey();
                    int tokensRequeridos = entry.getValue();
                    int tokensDisponibles = marcado.estado.get(plazaId);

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
         */
        public List<Integer> ejecutarDisparoCompleto(Transicion trans, Marcado marcado) {
            List<Integer> nuevoEstado = new ArrayList<>(marcado.estado);

            for (int plazaId = 0; plazaId < marcado.estado.size(); plazaId++) {
                int tokensActuales = marcado.estado.get(plazaId);
                int tokensConsumidos = iMinusMatrix[plazaId][trans.id];
                int tokensProducidos = iPlusMatrix[plazaId][trans.id];

                int nuevosTokens;
                if (tokensActuales == OMEGA) {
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
            // Early termination: si todas las plazas ya son omega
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

            boolean[] marcarOmega = new boolean[estadoParcial.size()];
            NodoArbol ancestro = nodoPadre;

            while (ancestro != null) {
                Marcado ancestroMarcado = ancestro.marcado;
                boolean isCovering = true;
                boolean hasStrictlyGreater = false;

                for (int pId = 0; pId < estadoParcial.size(); pId++) {
                    int currentTokens = estadoParcial.get(pId);
                    int ancestorTokens = ancestroMarcado.estado.get(pId);

                    if (ancestorTokens == OMEGA) {
                        if (currentTokens != OMEGA) {
                            isCovering = false;
                            break;
                        }
                    } else if (currentTokens == OMEGA) {
                        hasStrictlyGreater = true;
                    } else {
                        if (currentTokens < ancestorTokens) {
                            isCovering = false;
                            break;
                        } else if (currentTokens > ancestorTokens) {
                            hasStrictlyGreater = true;
                        }
                    }
                }

                if (isCovering && hasStrictlyGreater) {
                    for (int pId = 0; pId < estadoParcial.size(); pId++) {
                        int currentTokens = estadoParcial.get(pId);
                        int ancestorTokens = ancestroMarcado.estado.get(pId);

                        if (currentTokens != OMEGA && ancestorTokens != OMEGA &&
                            currentTokens > ancestorTokens) {
                            marcarOmega[pId] = true;
                        }
                    }
                }

                ancestro = ancestro.padre;
            }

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
            // Obtener nodo padre usando el ID guardado en el Firing
            NodoArbol nodoPadre = arbol.get(firing.parentNodeId);
            
            // Validar que el padre existe
            if (nodoPadre == null && !firing.parentNodeId.equals("m0")) {
                // This shouldn't happen but handle gracefully
                return null;
            }

            // Generar ID para nuevo marcado
            String nuevoId = generateMarkingId(nodoPadre, firing.transition.id);

            // Ejecutar disparo completo
            List<Integer> estadoDespuesDisparo = ejecutarDisparoCompleto(firing.transition, firing.fromMarking);

            // Detectar omegas
            List<Integer> estadoFinal = detectarOmegas(estadoDespuesDisparo, nodoPadre);

            // Crear nuevo marcado
            Marcado nuevoMarcado = new Marcado(nuevoId, estadoFinal);

            // Verificar si ya fue visitado (usando hash del estado)
            String hashEstado = nuevoMarcado.hash();

            // Use putIfAbsent to atomically check and set
            Boolean wasVisited = visitados.putIfAbsent(hashEstado, Boolean.TRUE);
            if (wasVisited != null) {
                // Already visited
                return null;
            }

            // Create node and add to tree
            NodoArbol nuevoNodo = new NodoArbol(nuevoMarcado, nodoPadre, firing.transition.id);

            // Add to tree atomically
            NodoArbol existingNode = arbol.putIfAbsent(nuevoId, nuevoNodo);
            if (existingNode != null) {
                // Another thread created the same node, rollback
                visitados.remove(hashEstado);
                return null;
            }

            // Add to parent's children (thread-safe due to synchronized list)
            if (nodoPadre != null) {
                nodoPadre.hijos.add(nuevoNodo);
            }

            nodosExplorados.incrementAndGet();
            return nuevoNodo;
        }

        /**
         * Algoritmo principal: construye el árbol de cobertura usando procesamiento paralelo.
         */
        public NodoArbol construirArbolCobertura() throws Exception {
            tiempoInicio = System.currentTimeMillis();

            // Crear marcado inicial
            Marcado marcadoInicial = new Marcado("m0", M0);
            NodoArbol nodoRaiz = new NodoArbol(marcadoInicial, null, null);
            arbol.put("m0", nodoRaiz);

            // Marcar M0 como visitado
            String hashInicial = marcadoInicial.hash();
            visitados.put(hashInicial, Boolean.TRUE);
            nodosExplorados.set(1);

            // Get initial transitions
            List<Transicion> transIniciales = transicionesSensibilizadas(marcadoInicial);
            
            // Set initial pending work
            pendingWork.set(transIniciales.size());
            
            // Add initial firings to queue
            for (Transicion trans : transIniciales) {
                firingQueue.add(new Firing(marcadoInicial, trans, "m0"));
            }

            // Progress monitoring thread
            Thread progressThread = new Thread(() -> {
                try {
                    long lastProgressTime = System.currentTimeMillis();
                    int lastReportedNodes = 0;

                    while (true) {
                        Thread.sleep(2000);
                        
                        // Check if work is complete
                        if (pendingWork.get() == 0 && firingQueue.isEmpty()) {
                            Thread.sleep(100); // Final check
                            if (pendingWork.get() == 0 && firingQueue.isEmpty()) {
                                break;
                            }
                        }

                        long currentTime = System.currentTimeMillis();
                        if (currentTime - lastProgressTime >= 2000) {
                            int currentNodes = nodosExplorados.get();
                            int queueSize = firingQueue.size();
                            int pending = pendingWork.get();
                            long elapsedSeconds = (currentTime - tiempoInicio) / 1000;
                            int nodesPerSecond = lastReportedNodes > 0
                                ? (currentNodes - lastReportedNodes) * 1000 / (int)(currentTime - lastProgressTime)
                                : 0;

                            System.out.printf("\r[%ds] Nodos: %d | Queue: %d | Pending: %d | Vel: %d nodos/s",
                                elapsedSeconds, currentNodes, queueSize, pending, nodesPerSecond);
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

            // Start worker threads
            completionLatch = new CountDownLatch(numThreads);
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < numThreads; i++) {
                futures.add(executor.submit(() -> {
                    try {
                        workerThread();
                    } finally {
                        completionLatch.countDown();
                    }
                }));
            }

            // Wait for completion with timeout
            boolean completed = completionLatch.await(30, TimeUnit.SECONDS);
            if (!completed) {
                System.err.println("\nADVERTENCIA: Timeout de 30 segundos alcanzado");
                executor.shutdownNow();
                progressThread.interrupt();
                throw new RuntimeException("Ejecución interrumpida por timeout");
            }

            // Stop progress thread
            progressThread.interrupt();

            // Clear progress line
            System.out.print("\r" + " ".repeat(100) + "\r");

            long tiempoTotal = System.currentTimeMillis() - tiempoInicio;
            System.out.println("\n=== Estadísticas ===");
            System.out.println("Nodos explorados: " + nodosExplorados.get());
            System.out.println("Tiempo de ejecución: " + tiempoTotal + " ms");
            System.out.println("Marcados únicos (por hash): " + visitados.size());
            System.out.println("Threads utilizados: " + numThreads);

            executor.shutdown();
            return nodoRaiz;
        }

        /**
         * Genera el archivo .dot en formato Graphviz.
         */
        public void generarDot(String outputFile) throws IOException {
            StringBuilder sb = new StringBuilder();
            sb.append("digraph ReachabilityTree {\n");
            sb.append("  node [shape=box];\n");
            sb.append("\n");

            // Recorrer el árbol en BFS
            Set<String> visitadosDot = new HashSet<>();
            Queue<NodoArbol> cola = new LinkedList<>();
            cola.add(arbol.get("m0"));

            while (!cola.isEmpty()) {
                NodoArbol nodo = cola.poll();

                if (visitadosDot.contains(nodo.marcado.id)) {
                    continue;
                }
                visitadosDot.add(nodo.marcado.id);

                // Generar nodo
                List<String> estadoVisual = nodo.marcado.estado.stream()
                    .map(t -> t == OMEGA ? "ω" : String.valueOf(t))
                    .collect(Collectors.toList());
                String label = estadoVisual.toString();
                sb.append("  \"").append(nodo.marcado.id).append("\" [label=\"").append(label).append("\"];\n");

                // Generar aristas hacia hijos
                for (NodoArbol hijo : nodo.hijos) {
                    String transLabel = "t" + hijo.transicionDesdePadre;
                    sb.append("  \"").append(nodo.marcado.id).append("\" -> \"")
                      .append(hijo.marcado.id).append("\" [label=\"").append(transLabel).append("\"];\n");
                    cola.add(hijo);
                }
            }

            sb.append("}\n");

            Files.write(Paths.get(outputFile), sb.toString().getBytes());
            System.out.println("\nÁrbol de cobertura generado: " + outputFile);
        }
    }

    // ==================== MÉTODO PRINCIPAL ====================

    public static void main(String[] args) {
        String inputFile = args.length > 0 ? args[0] : "net_3_omega.json";
        int numThreads = args.length > 1 ? Integer.parseInt(args[1]) : 2;

        System.out.println("VERSION 7 - FIXED: Corrected Parallel Implementation");
        System.out.println("Leyendo red de Petri desde: " + inputFile);
        System.out.println("Threads utilizados: " + numThreads);

        try {
            ObjectMapper mapper = new ObjectMapper();
            JsonNode jsonData = mapper.readTree(new File(inputFile));

            GestorDisparos gestor = new GestorDisparos(jsonData, numThreads);

            System.out.println("\nConstruyendo árbol de cobertura...");
            NodoArbol raiz = gestor.construirArbolCobertura();

            // Generate DOT file only for small trees
            int numNodes = gestor.nodosExplorados.get();
            if (numNodes <= 10000) {
                gestor.generarDot("reachability_tree_fixed.dot");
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

