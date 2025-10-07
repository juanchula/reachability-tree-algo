import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.google.common.hash.Hashing;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * VERSION 4: Parent Pointer Traversal (UNINSTRUMENTED)
 *
 * Algoritmo de Árbol de Cobertura para Redes de Petri con Disparos Concurrentes
 *
 * Este algoritmo construye el árbol de cobertura de una red de Petri particionada
 * en subredes, ejecutando los disparos de manera concurrente para maximizar el rendimiento.
 *
 * Omega (ω) se representa como Integer.MAX_VALUE en los vectores de marcado.
 *
 * OPTIMIZACIONES:
 * - Parent pointer traversal para omega detection (no string parsing ni hash lookups)
 * - MurmurHash3 para hashing rápido
 * - Coarse-grained parallelism (transition-level)
 * - Threshold-based threading
 * - SIN instrumentación de timing (máximo rendimiento)
 */
public class CoverabilityTreeAlgorithm_v4_parent_pointer_uninstrumented {

    // Constante para representar omega (unbounded)
    public static final int OMEGA = Integer.MAX_VALUE;

    // ==================== CLASES INTERNAS ====================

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
     * Representa una subred en el particionamiento de la red de Petri
     */
    static class Subred {
        int id;
        Set<Integer> placeIndices;
        Set<Integer> transIndices;

        public Subred(int id, Set<Integer> placeIndices, Set<Integer> transIndices) {
            this.id = id;
            this.placeIndices = placeIndices;
            this.transIndices = transIndices;
        }

        @Override
        public String toString() {
            return "Subnet" + id + "(places=" + placeIndices + ", trans=" + transIndices + ")";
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
        List<NodoArbol> hijos;

        public NodoArbol(Marcado marcado, NodoArbol padre, Integer transicionDesdePadre) {
            this.marcado = marcado;
            this.padre = padre;
            this.transicionDesdePadre = transicionDesdePadre;
            // Thread-safe list para evitar ArrayIndexOutOfBoundsException en acceso concurrente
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
        List<Subred> subredes;
        Map<Integer, List<Subred>> mapeoTransSubredes; // trans_id -> subredes que la contienen

        // Árbol de cobertura
        Map<String, NodoArbol> arbol; // id_marcado -> NodoArbol
        ConcurrentHashMap<String, Marcado> visitados; // hash_estado -> Marcado

        // Pool de threads para paralelismo
        ExecutorService threadPool;

        // Estadísticas
        AtomicInteger nodosExplorados;
        long tiempoInicio;

        public GestorDisparos(JsonNode jsonData) {
            this(jsonData, Runtime.getRuntime().availableProcessors() * 2);
        }

        public GestorDisparos(JsonNode jsonData, int numThreads) {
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

            // Crear subredes
            subredes = new ArrayList<>();
            ArrayNode subnetsArray = (ArrayNode) jsonData.get("subnet_definitions");
            for (JsonNode elem : subnetsArray) {
                int id = elem.get("id").asInt();

                Set<Integer> placeIndices = new HashSet<>();
                ArrayNode placeIndicesArray = (ArrayNode) elem.get("place_indices");
                for (JsonNode placeElem : placeIndicesArray) {
                    placeIndices.add(placeElem.asInt());
                }

                Set<Integer> transIndices = new HashSet<>();
                ArrayNode transIndicesArray = (ArrayNode) elem.get("trans_indices");
                for (JsonNode transElem : transIndicesArray) {
                    transIndices.add(transElem.asInt());
                }

                subredes.add(new Subred(id, placeIndices, transIndices));
            }

            // Mapeo de transición -> subredes que la contienen
            mapeoTransSubredes = new HashMap<>();
            for (Transicion trans : transiciones) {
                mapeoTransSubredes.put(trans.id, new ArrayList<>());
                for (Subred subnet : subredes) {
                    if (subnet.transIndices.contains(trans.id)) {
                        mapeoTransSubredes.get(trans.id).add(subnet);
                    }
                }
            }

            // Inicializar estructuras
            arbol = new ConcurrentHashMap<>();
            visitados = new ConcurrentHashMap<>();

            // Pool de threads: configurable
            threadPool = Executors.newFixedThreadPool(numThreads);

            nodosExplorados = new AtomicInteger(0);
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
         * Ejecuta el subdisparo de una transición en una subred específica.
         * Retorna un mapa con los cambios de tokens para las plazas de la subred.
         *
         * IMPORTANTE: Solo procesa las plazas que pertenecen a esta subred.
         */
        public Map<Integer, Integer> ejecutarSubdisparo(Subred subred, Transicion trans, Marcado marcado) {
            Map<Integer, Integer> cambios = new HashMap<>();

            for (int plazaId : subred.placeIndices) {
                int tokensActuales = marcado.estado.get(plazaId);

                // Consumir tokens (I_minus)
                int tokensConsumidos = trans.iMinus.getOrDefault(plazaId, 0);
                // Producir tokens (I_plus)
                int tokensProducidos = trans.iPlus.getOrDefault(plazaId, 0);

                // Aritmética con omega
                int nuevosTokens;
                if (tokensActuales == OMEGA) {
                    // ω - n = ω (si podemos restar), ω + n = ω
                    nuevosTokens = OMEGA;
                } else {
                    nuevosTokens = tokensActuales - tokensConsumidos + tokensProducidos;
                }

                cambios.put(plazaId, nuevosTokens);
            }

            return cambios;
        }

        /**
         * Fusiona los resultados parciales de los subdisparos en todas las subredes.
         * Cada resultado contiene solo las plazas de su subred, por lo que se combinan
         * para formar el marcado completo.
         */
        public List<Integer> fusionarResultados(List<Map<Integer, Integer>> resultados, Marcado marcadoBase) {
            List<Integer> nuevoEstado = new ArrayList<>(marcadoBase.estado);

            for (Map<Integer, Integer> resultado : resultados) {
                for (Map.Entry<Integer, Integer> entry : resultado.entrySet()) {
                    nuevoEstado.set(entry.getKey(), entry.getValue());
                }
            }

            return nuevoEstado;
        }

        /**
         * Detecta y establece omegas comparando con los marcados ancestros.
         *
         * Regla correcta: Para cada ancestro M_a, si:
         * 1. M_actual[p] >= M_a[p] para TODAS las plazas p (componente a componente), Y
         * 2. M_actual[p] > M_a[p] para AL MENOS UNA plaza p
         * Entonces: todas las plazas donde M_actual[p] > M_a[p] se marcan con ω
         *
         * Optimizaciones:
         * 1. Usar parent pointers en lugar de string parsing + hash lookups
         * 2. Saltar plazas que ya son ω (no pueden crecer más)
         * 3. Terminación temprana si todas las plazas son ω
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

            // Atravesar ancestros usando parent pointers (no string parsing ni hash lookups!)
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
                        // (Si el ancestro ya tiene omega, no puede haber crecimiento)
                        if (currentTokens != OMEGA && ancestorTokens != OMEGA &&
                            currentTokens > ancestorTokens) {
                            marcarOmega[pId] = true;
                        }
                    }
                }

                // Avanzar al siguiente ancestro (parent pointer!)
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
         * Dispara una transición desde un marcado dado, ejecutando subdisparos
         * en paralelo en todas las subredes afectadas.
         *
         * Retorna el NodoArbol generado, o null si el marcado ya fue visitado.
         */
        public NodoArbol dispararTransicion(Transicion trans, Marcado marcado) throws Exception {
            return dispararTransicionInterno(trans, marcado, true);
        }

        /**
         * Versión interna que permite controlar si se usa paralelismo para subredes.
         *
         * @param permitirParaleloSubredes Si es false, siempre ejecuta subredes secuencialmente
         */
        private NodoArbol dispararTransicionInterno(Transicion trans, Marcado marcado, boolean permitirParaleloSubredes) throws Exception {
            // Nuevo ID del marcado: padre_id + _t{trans_id}
            String nuevoId = marcado.id + "_t" + trans.id;

            // Obtener subredes afectadas por esta transición
            List<Subred> subredesAfectadas = mapeoTransSubredes.get(trans.id);

            if (subredesAfectadas == null || subredesAfectadas.isEmpty()) {
                // Transición no pertenece a ninguna subred (no debería pasar)
                return null;
            }

            // Threshold: solo usar threads si hay suficientes subredes
            // para justificar el overhead de sincronización
            List<Map<Integer, Integer>> resultados = new ArrayList<>();
            final int THRESHOLD_SUBREDES = 4;

            if (!permitirParaleloSubredes || subredesAfectadas.size() < THRESHOLD_SUBREDES) {
                // Ejecución secuencial para evitar overhead
                for (Subred subred : subredesAfectadas) {
                    resultados.add(ejecutarSubdisparo(subred, trans, marcado));
                }
            } else {
                // Ejecución paralela para trabajo grande
                List<Future<Map<Integer, Integer>>> futures = new ArrayList<>();
                for (Subred subred : subredesAfectadas) {
                    Future<Map<Integer, Integer>> future = threadPool.submit(() ->
                        ejecutarSubdisparo(subred, trans, marcado)
                    );
                    futures.add(future);
                }

                // Sincronizar: esperar a que todos los subdisparos terminen
                for (Future<Map<Integer, Integer>> future : futures) {
                    resultados.add(future.get());
                }
            }

            // Fusionar resultados parciales
            List<Integer> estadoFusionado = fusionarResultados(resultados, marcado);

            // Obtener nodo padre para omega detection
            NodoArbol nodoPadre = arbol.get(marcado.id);

            // Detectar omegas comparando con ancestros
            List<Integer> estadoFinal = detectarOmegas(estadoFusionado, nodoPadre);

            // Crear nuevo marcado
            Marcado nuevoMarcado = new Marcado(nuevoId, estadoFinal);

            // Verificar si ya fue visitado (usando hash del estado, no del id)
            String hashEstado = nuevoMarcado.hash();

            // Operación atómica: putIfAbsent
            Marcado anterior = visitados.putIfAbsent(hashEstado, nuevoMarcado);
            if (anterior != null) {
                // Ya visitado, no agregar al árbol
                return null;
            }

            // Crear nodo y agregarlo al árbol
            NodoArbol nuevoNodo = new NodoArbol(nuevoMarcado, nodoPadre, trans.id);
            nodoPadre.hijos.add(nuevoNodo);
            arbol.put(nuevoId, nuevoNodo);

            nodosExplorados.incrementAndGet();

            return nuevoNodo;
        }

        /**
         * Algoritmo principal: construye el árbol de cobertura usando BFS.
         *
         * Flujo:
         * 1. Inicializar con M0
         * 2. Mientras haya marcados en la cola:
         *    a. Sacar marcado
         *    b. Encontrar transiciones sensibilizadas
         *    c. Para cada transición, dispararla (en paralelo por subredes)
         *    d. Si el nuevo marcado no fue visitado, agregarlo a la cola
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

            // Cola para BFS
            Queue<Marcado> cola = new LinkedList<>();
            cola.add(marcadoInicial);

            // Variables para feedback de progreso
            long lastProgressTime = System.currentTimeMillis();
            final long PROGRESS_INTERVAL_MS = 2000; // Mostrar progreso cada 2 segundos
            int lastReportedNodes = 0;

            while (!cola.isEmpty()) {
                Marcado marcadoActual = cola.poll();

                // Mostrar progreso periódicamente
                long currentTime = System.currentTimeMillis();
                if (currentTime - lastProgressTime >= PROGRESS_INTERVAL_MS) {
                    int currentNodes = nodosExplorados.get();
                    int queueSize = cola.size();
                    long elapsedSeconds = (currentTime - tiempoInicio) / 1000;
                    int nodesPerSecond = lastReportedNodes > 0
                        ? (currentNodes - lastReportedNodes) * 1000 / (int)(currentTime - lastProgressTime)
                        : 0;

                    System.out.printf("\r[%ds] Nodos explorados: %d | Cola: %d | Velocidad: %d nodos/s",
                        elapsedSeconds, currentNodes, queueSize, nodesPerSecond);
                    System.out.flush();

                    lastProgressTime = currentTime;
                    lastReportedNodes = currentNodes;
                }

                // Encontrar transiciones sensibilizadas
                List<Transicion> transSensibilizadas = transicionesSensibilizadas(marcadoActual);

                // Coarse-grained parallelism: ejecutar transiciones en paralelo
                // Solo usar threads si hay suficientes transiciones para justificar overhead
                final int THRESHOLD_TRANSICIONES = 3;

                if (transSensibilizadas.size() < THRESHOLD_TRANSICIONES) {
                    // Ejecución secuencial para pocas transiciones
                    for (Transicion trans : transSensibilizadas) {
                        NodoArbol nuevoNodo = dispararTransicion(trans, marcadoActual);

                        // Si se creó un nuevo nodo (no visitado antes), agregarlo a la cola
                        if (nuevoNodo != null) {
                            cola.add(nuevoNodo.marcado);
                        }
                    }
                } else {
                    // Ejecución paralela para múltiples transiciones
                    List<Future<NodoArbol>> futures = new ArrayList<>();
                    for (Transicion trans : transSensibilizadas) {
                        final Transicion transFinal = trans;
                        final Marcado marcadoFinal = marcadoActual;
                        futures.add(threadPool.submit(() -> {
                            try {
                                // Ejecutar subredes secuencialmente para evitar nested parallelism
                                return dispararTransicionInterno(transFinal, marcadoFinal, false);
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                        }));
                    }

                    // Recolectar resultados
                    for (Future<NodoArbol> future : futures) {
                        NodoArbol nuevoNodo = future.get();
                        if (nuevoNodo != null) {
                            cola.add(nuevoNodo.marcado);
                        }
                    }
                }
            }

            // Limpiar línea de progreso
            System.out.print("\r" + " ".repeat(80) + "\r");

            long tiempoTotal = System.currentTimeMillis() - tiempoInicio;
            System.out.println("\n=== Estadísticas ===");
            System.out.println("Nodos explorados: " + nodosExplorados.get());
            System.out.println("Tiempo de ejecución: " + tiempoTotal + " ms");
            System.out.println("Marcados únicos (por hash): " + visitados.size());

            return nodoRaiz;
        }

        /**
         * Genera el archivo .dot en formato Graphviz.
         *
         * Formato:
         * - Nodos: rectangulares con el vector de marcado como label
         * - Aristas: etiquetadas con la transición disparada
         */
        public void generarDot(String outputFile) throws IOException {
            StringBuilder sb = new StringBuilder();
            sb.append("digraph ReachabilityTree {\n");
            sb.append("  node [shape=box];\n");
            sb.append("\n");

            // Recorrer el árbol en BFS para generar nodos y aristas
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
                // Reemplazar OMEGA con ω en la visualización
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

            // Escribir archivo
            Files.write(Paths.get(outputFile), sb.toString().getBytes());
            System.out.println("\nÁrbol de cobertura generado: " + outputFile);
        }

        /**
         * Cierra el pool de threads
         */
        public void cerrar() {
            threadPool.shutdown();
            try {
                if (!threadPool.awaitTermination(60, TimeUnit.SECONDS)) {
                    threadPool.shutdownNow();
                }
            } catch (InterruptedException e) {
                threadPool.shutdownNow();
            }
        }
    }

    // ==================== MÉTODO PRINCIPAL ====================

    public static void main(String[] args) {
        // Leer archivo de entrada
        String inputFile = args.length > 0 ? args[0] : "nets/net_1.json";
        int numThreads = args.length > 1 ? Integer.parseInt(args[1]) : Runtime.getRuntime().availableProcessors() * 2;

        System.out.println("VERSION 4: Parent Pointer Traversal (UNINSTRUMENTED)");
        System.out.println("Leyendo red de Petri desde: " + inputFile);
        System.out.println("Número de threads: " + numThreads);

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
                gestor.generarDot("reachability_tree.dot");
            } else {
                System.out.println("\n(Generación de DOT omitida para árbol con " + numNodes + " nodos)");
            }

            // Cerrar recursos
            gestor.cerrar();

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
