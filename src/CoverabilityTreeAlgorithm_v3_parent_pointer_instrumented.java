import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.google.common.hash.Hashing;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Algoritmo de Árbol de Cobertura para Redes de Petri con Disparos Concurrentes
 *
 * Este algoritmo construye el árbol de cobertura de una red de Petri particionada
 * en subredes, ejecutando los disparos de manera concurrente para maximizar el rendimiento.
 *
 * Omega (ω) se representa como Integer.MAX_VALUE en los vectores de marcado.
 */
public class CoverabilityTreeAlgorithm_v3_parent_pointer_instrumented {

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

        // Performance metrics (in nanoseconds)
        AtomicLong timeThreadSubmit = new AtomicLong(0);
        AtomicLong timeThreadSync = new AtomicLong(0);
        AtomicLong timeSubfiring = new AtomicLong(0);
        AtomicLong timeMerge = new AtomicLong(0);
        AtomicLong timeOmega = new AtomicLong(0);
        AtomicLong timeHash = new AtomicLong(0);
        AtomicLong timeVisitCheck = new AtomicLong(0);

        // Granular omega detection metrics
        AtomicLong timeOmegaEarlyCheck = new AtomicLong(0);
        AtomicLong timeOmegaLoopOverhead = new AtomicLong(0);  // Loop iteration, pointer deref, etc.
        AtomicLong timeOmegaCoveringCheck = new AtomicLong(0);
        AtomicLong timeOmegaMarkOmega = new AtomicLong(0);
        AtomicLong timeOmegaApplyMarks = new AtomicLong(0);
        AtomicInteger omegaAncestorCount = new AtomicInteger(0);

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
            long t0 = System.nanoTime();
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

            timeSubfiring.addAndGet(System.nanoTime() - t0);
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
            long tFunctionStart = System.nanoTime();

            // Early termination: si todas las plazas ya son omega, no hay nada que hacer
            long t0 = System.nanoTime();
            boolean allOmega = true;
            for (int tokens : estadoParcial) {
                if (tokens != OMEGA) {
                    allOmega = false;
                    break;
                }
            }
            timeOmegaEarlyCheck.addAndGet(System.nanoTime() - t0);
            if (allOmega) {
                return new ArrayList<>(estadoParcial);
            }

            // Marcar qué plazas deben ser omega (sin modificar estadoParcial durante el loop)
            boolean[] marcarOmega = new boolean[estadoParcial.size()];

            // Atravesar ancestros usando parent pointers (no string parsing ni hash lookups!)
            NodoArbol ancestro = nodoPadre;
            int ancestorCount = 0;

            while (ancestro != null) {
                long tLoop = System.nanoTime();
                ancestorCount++;

                Marcado ancestroMarcado = ancestro.marcado;
                timeOmegaLoopOverhead.addAndGet(System.nanoTime() - tLoop);

                // Paso 1: Verificar si estadoParcial >= ancestroMarcado (componente a componente)
                long t3 = System.nanoTime();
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
                timeOmegaCoveringCheck.addAndGet(System.nanoTime() - t3);

                // Paso 2: Si hay covering + strictly greater, marcar omegas
                if (isCovering && hasStrictlyGreater) {
                    long t4 = System.nanoTime();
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
                    timeOmegaMarkOmega.addAndGet(System.nanoTime() - t4);
                }

                // Avanzar al siguiente ancestro (parent pointer!)
                ancestro = ancestro.padre;
            }

            omegaAncestorCount.addAndGet(ancestorCount);

            // Aplicar las marcas de omega
            long t5 = System.nanoTime();
            List<Integer> estadoFinal = new ArrayList<>(estadoParcial);
            for (int pId = 0; pId < estadoFinal.size(); pId++) {
                if (marcarOmega[pId]) {
                    estadoFinal.set(pId, OMEGA);
                }
            }
            timeOmegaApplyMarks.addAndGet(System.nanoTime() - t5);

            // Track total function time for sanity checking
            long tFunctionEnd = System.nanoTime();
            long functionTotal = tFunctionEnd - tFunctionStart;
            // Note: We don't track this separately, we'll compute it in metrics as
            // omegaMs - (early + loop + covering + mark + apply)

            return estadoFinal;
        }

        /**
         * Helper optimizado para obtener ancestros desde el ID del marcado.
         * Usa construcción incremental (O(d)) en lugar de split+join (O(d²))
         */
        private List<String> computeAncestorsFromId(String marcadoId) {
            if (marcadoId.equals("m0")) {
                return Collections.emptyList();
            }

            List<String> ancestors = new ArrayList<>();
            int lastUnderscore = 0;
            while ((lastUnderscore = marcadoId.indexOf('_', lastUnderscore + 1)) != -1) {
                ancestors.add(marcadoId.substring(0, lastUnderscore));
            }
            return ancestors;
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
                long t0 = System.nanoTime();
                for (Subred subred : subredesAfectadas) {
                    resultados.add(ejecutarSubdisparo(subred, trans, marcado));
                }
                timeSubfiring.addAndGet(System.nanoTime() - t0);
            } else {
                // Ejecución paralela para trabajo grande
                long t0 = System.nanoTime();
                List<Future<Map<Integer, Integer>>> futures = new ArrayList<>();
                for (Subred subred : subredesAfectadas) {
                    Future<Map<Integer, Integer>> future = threadPool.submit(() ->
                        ejecutarSubdisparo(subred, trans, marcado)
                    );
                    futures.add(future);
                }
                timeThreadSubmit.addAndGet(System.nanoTime() - t0);

                // Sincronizar: esperar a que todos los subdisparos terminen
                long t1 = System.nanoTime();
                for (Future<Map<Integer, Integer>> future : futures) {
                    resultados.add(future.get());
                }
                timeThreadSync.addAndGet(System.nanoTime() - t1);
            }

            // Fusionar resultados parciales
            long t2 = System.nanoTime();
            List<Integer> estadoFusionado = fusionarResultados(resultados, marcado);
            timeMerge.addAndGet(System.nanoTime() - t2);

            // Obtener nodo padre para omega detection
            NodoArbol nodoPadre = arbol.get(marcado.id);

            // Detectar omegas comparando con ancestros
            long t3 = System.nanoTime();
            List<Integer> estadoFinal = detectarOmegas(estadoFusionado, nodoPadre);
            timeOmega.addAndGet(System.nanoTime() - t3);

            // Crear nuevo marcado
            Marcado nuevoMarcado = new Marcado(nuevoId, estadoFinal);

            // Verificar si ya fue visitado (usando hash del estado, no del id)
            long t4 = System.nanoTime();
            String hashEstado = nuevoMarcado.hash();
            timeHash.addAndGet(System.nanoTime() - t4);

            // Operación atómica: putIfAbsent
            long t5 = System.nanoTime();
            Marcado anterior = visitados.putIfAbsent(hashEstado, nuevoMarcado);
            timeVisitCheck.addAndGet(System.nanoTime() - t5);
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
         * Imprime métricas de rendimiento detalladas
         *
         * NOTA: Los tiempos individuales son acumulativos entre todos los threads,
         * por lo que pueden exceder el tiempo total (wall-clock) cuando hay paralelismo.
         */
        public void imprimirMetricas() {
            long totalTime = System.currentTimeMillis() - tiempoInicio;
            long totalTimeNs = totalTime * 1_000_000;

            System.out.println("\n=== Métricas de Rendimiento ===");
            System.out.printf("Tiempo total (wall-clock): %d ms\n", totalTime);
            System.out.printf("Nodos explorados: %d\n", nodosExplorados.get());
            System.out.println("\nDesglose de tiempo acumulado por operación (ms):");
            System.out.println("(Los tiempos pueden exceder el total debido al paralelismo)");

            double submitMs = timeThreadSubmit.get() / 1_000_000.0;
            double syncMs = timeThreadSync.get() / 1_000_000.0;
            double subfiringMs = timeSubfiring.get() / 1_000_000.0;
            double mergeMs = timeMerge.get() / 1_000_000.0;
            double omegaMs = timeOmega.get() / 1_000_000.0;
            double hashMs = timeHash.get() / 1_000_000.0;
            double visitMs = timeVisitCheck.get() / 1_000_000.0;

            double totalAccumulated = submitMs + syncMs + subfiringMs + mergeMs + omegaMs + hashMs + visitMs;

            System.out.printf("  Thread submit:    %6.2f ms (%.1f%% del acumulado)\n",
                submitMs, 100.0 * submitMs / totalAccumulated);
            System.out.printf("  Thread sync:      %6.2f ms (%.1f%% del acumulado)\n",
                syncMs, 100.0 * syncMs / totalAccumulated);
            System.out.printf("  Subfiring work:   %6.2f ms (%.1f%% del acumulado)\n",
                subfiringMs, 100.0 * subfiringMs / totalAccumulated);
            System.out.printf("  Merge:            %6.2f ms (%.1f%% del acumulado)\n",
                mergeMs, 100.0 * mergeMs / totalAccumulated);
            System.out.printf("  Omega detection:  %6.2f ms (%.1f%% del acumulado)\n",
                omegaMs, 100.0 * omegaMs / totalAccumulated);

            // Granular omega detection metrics
            double omegaEarlyMs = timeOmegaEarlyCheck.get() / 1_000_000.0;
            double omegaLoopMs = timeOmegaLoopOverhead.get() / 1_000_000.0;
            double omegaCoveringMs = timeOmegaCoveringCheck.get() / 1_000_000.0;
            double omegaMarkMs = timeOmegaMarkOmega.get() / 1_000_000.0;
            double omegaApplyMs = timeOmegaApplyMarks.get() / 1_000_000.0;
            double omegaMeasured = omegaEarlyMs + omegaLoopMs + omegaCoveringMs + omegaMarkMs + omegaApplyMs;
            double omegaUnmeasured = omegaMs - omegaMeasured;
            int avgAncestors = nodosExplorados.get() > 0 ?
                omegaAncestorCount.get() / nodosExplorados.get() : 0;

            System.out.printf("    └─ Early check:       %6.2f ms (%.1f%% del omega)\n",
                omegaEarlyMs, 100.0 * omegaEarlyMs / omegaMs);
            System.out.printf("    └─ Loop overhead:     %6.2f ms (%.1f%% del omega, avg %.1f ancestors/node)\n",
                omegaLoopMs, 100.0 * omegaLoopMs / omegaMs, (double)avgAncestors);
            System.out.printf("    └─ Covering check:    %6.2f ms (%.1f%% del omega)\n",
                omegaCoveringMs, 100.0 * omegaCoveringMs / omegaMs);
            System.out.printf("    └─ Mark omega:        %6.2f ms (%.1f%% del omega)\n",
                omegaMarkMs, 100.0 * omegaMarkMs / omegaMs);
            System.out.printf("    └─ Apply marks:       %6.2f ms (%.1f%% del omega)\n",
                omegaApplyMs, 100.0 * omegaApplyMs / omegaMs);
            System.out.printf("    └─ Unmeasured:        %6.2f ms (%.1f%% del omega) [timing overhead, misc]\n",
                omegaUnmeasured, 100.0 * omegaUnmeasured / omegaMs);

            System.out.printf("  Hash:             %6.2f ms (%.1f%% del acumulado)\n",
                hashMs, 100.0 * hashMs / totalAccumulated);
            System.out.printf("  Visit check:      %6.2f ms (%.1f%% del acumulado)\n",
                visitMs, 100.0 * visitMs / totalAccumulated);

            System.out.printf("\nResumen:\n");
            System.out.printf("  Tiempo acumulado total:  %6.2f ms\n", totalAccumulated);
            System.out.printf("  Tiempo wall-clock:       %6.2f ms\n", (double)totalTime);
            System.out.printf("  Factor de paralelismo:   %.2fx (acumulado/wall-clock)\n",
                totalAccumulated / totalTime);

            double overhead = submitMs + syncMs;
            double actualWork = subfiringMs + mergeMs + omegaMs + hashMs + visitMs;
            System.out.printf("\n  Overhead de threads:     %6.2f ms (%.1f%% del acumulado)\n",
                overhead, 100.0 * overhead / totalAccumulated);
            System.out.printf("  Trabajo real:            %6.2f ms (%.1f%% del acumulado)\n",
                actualWork, 100.0 * actualWork / totalAccumulated);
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

            // Imprimir métricas de rendimiento
            gestor.imprimirMetricas();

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
