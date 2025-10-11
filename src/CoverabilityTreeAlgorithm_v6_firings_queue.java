import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.google.common.hash.Hashing;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

/**
 * VERSION 6: Sequential Implementation with Firings Queue
 *
 * Algoritmo de Árbol de Cobertura para Redes de Petri - Versión con Cola de Disparos
 *
 * Esta versión implementa un nuevo enfoque donde el trabajo se gestiona como una cola
 * de "Firings" (marcado + transición) en lugar de una cola de marcados.
 *
 * Cambios arquitectónicos:
 * - Cola de Firings en lugar de cola de Marcados
 * - Cada item de trabajo representa explícitamente qué transición disparar desde qué marcado
 * - Computación lazy de transiciones sensibilizadas (solo cuando se necesita)
 * - Mejor granularidad de trabajo y flujo más explícito
 *
 * OPTIMIZACIONES MANTENIDAS:
 * - Parent pointer traversal para omega detection
 * - MurmurHash3 para hashing rápido
 * - SIN instrumentación de timing
 * - Ejecución 100% secuencial
 */
public class CoverabilityTreeAlgorithm_v6_firings_queue {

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
            // Lista simple (no concurrente)
            this.hijos = new ArrayList<>();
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

        // Árbol de cobertura (estructuras secuenciales)
        Map<String, NodoArbol> arbol; // id_marcado -> NodoArbol
        Map<String, Marcado> visitados; // hash_estado -> Marcado

        // Contador para generar IDs únicos de marcados
        int nextMarkingId = 1;

        // Estadísticas
        int nodosExplorados;
        long tiempoInicio;

        public GestorDisparos(JsonNode jsonData) {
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

            // Inicializar estructuras secuenciales
            arbol = new HashMap<>();
            visitados = new HashMap<>();

            nodosExplorados = 0;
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

            // Obtener subredes afectadas por esta transición
            List<Subred> subredesAfectadas = mapeoTransSubredes.get(firing.transition.id);

            if (subredesAfectadas == null || subredesAfectadas.isEmpty()) {
                // Transición no pertenece a ninguna subred (no debería pasar)
                return null;
            }

            // EJECUCIÓN SECUENCIAL de subdisparos
            List<Map<Integer, Integer>> resultados = new ArrayList<>();
            for (Subred subred : subredesAfectadas) {
                resultados.add(ejecutarSubdisparo(subred, firing.transition, firing.fromMarking));
            }

            // Fusionar resultados parciales
            List<Integer> estadoFusionado = fusionarResultados(resultados, firing.fromMarking);

            // Detectar omegas comparando con ancestros
            List<Integer> estadoFinal = detectarOmegas(estadoFusionado, nodoPadre);

            // Crear nuevo marcado
            Marcado nuevoMarcado = new Marcado(nuevoId, estadoFinal);

            // Verificar si ya fue visitado (usando hash del estado, no del id)
            String hashEstado = nuevoMarcado.hash();

            if (visitados.containsKey(hashEstado)) {
                // Ya visitado, no agregar al árbol
                return null;
            }

            // Agregar a visitados
            visitados.put(hashEstado, nuevoMarcado);

            // Crear nodo y agregarlo al árbol
            NodoArbol nuevoNodo = new NodoArbol(nuevoMarcado, nodoPadre, firing.transition.id);
            nodoPadre.hijos.add(nuevoNodo);
            arbol.put(nuevoId, nuevoNodo);

            nodosExplorados++;

            return nuevoNodo;
        }

        /**
         * Algoritmo principal: construye el árbol de cobertura usando una cola de disparos.
         *
         * Flujo:
         * 1. Inicializar con M0
         * 2. Crear disparos iniciales (transiciones sensibilizadas desde M0)
         * 3. Mientras haya disparos en la cola:
         *    a. Sacar disparo
         *    b. Ejecutar la transición específica
         *    c. Si el nuevo marcado no fue visitado:
         *       - Agregarlo al árbol
         *       - Encontrar sus transiciones sensibilizadas
         *       - Crear y encolar nuevos disparos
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
            nodosExplorados = 1;

            // Cola de disparos (NUEVO ENFOQUE)
            Queue<Firing> firingQueue = new LinkedList<>();

            // Crear y encolar disparos iniciales desde M0
            List<Transicion> transIniciales = transicionesSensibilizadas(marcadoInicial);
            for (Transicion trans : transIniciales) {
                firingQueue.add(new Firing(marcadoInicial, trans));
            }

            // Variables para feedback de progreso
            long lastProgressTime = System.currentTimeMillis();
            final long PROGRESS_INTERVAL_MS = 2000; // Mostrar progreso cada 2 segundos
            int lastReportedNodes = 0;

            while (!firingQueue.isEmpty()) {
                Firing firing = firingQueue.poll();

                // Mostrar progreso periódicamente
                long currentTime = System.currentTimeMillis();
                if (currentTime - lastProgressTime >= PROGRESS_INTERVAL_MS) {
                    int currentNodes = nodosExplorados;
                    int queueSize = firingQueue.size();
                    long elapsedSeconds = (currentTime - tiempoInicio) / 1000;
                    int nodesPerSecond = lastReportedNodes > 0
                        ? (currentNodes - lastReportedNodes) * 1000 / (int)(currentTime - lastProgressTime)
                        : 0;

                    System.out.printf("\r[%ds] Nodos explorados: %d | Cola de disparos: %d | Velocidad: %d nodos/s",
                        elapsedSeconds, currentNodes, queueSize, nodesPerSecond);
                    System.out.flush();

                    lastProgressTime = currentTime;
                    lastReportedNodes = currentNodes;
                }

                // Ejecutar el disparo específico
                NodoArbol nuevoNodo = executeFiring(firing);

                if (nuevoNodo != null) {
                    // El disparo fue exitoso (marcado no visitado)
                    // Encontrar transiciones sensibilizadas desde el nuevo marcado
                    List<Transicion> nuevasTrans = transicionesSensibilizadas(nuevoNodo.marcado);

                    // Crear y encolar nuevos disparos
                    for (Transicion trans : nuevasTrans) {
                        firingQueue.add(new Firing(nuevoNodo.marcado, trans));
                    }
                }
            }

            // Limpiar línea de progreso
            System.out.print("\r" + " ".repeat(80) + "\r");

            long tiempoTotal = System.currentTimeMillis() - tiempoInicio;
            System.out.println("\n=== Estadísticas ===");
            System.out.println("Nodos explorados: " + nodosExplorados);
            System.out.println("Tiempo de ejecución: " + tiempoTotal + " ms");
            System.out.println("Marcados únicos (por hash): " + visitados.size());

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
    }

    // ==================== MÉTODO PRINCIPAL ====================

    public static void main(String[] args) {
        // Leer archivo de entrada
        String inputFile = args.length > 0 ? args[0] : "nets/net_1.json";

        System.out.println("VERSION 6: Sequential Implementation with Firings Queue");
        System.out.println("Leyendo red de Petri desde: " + inputFile);
        System.out.println("Enfoque: Cola de disparos (marcado + transición)");

        try {
            // Parsear JSON
            ObjectMapper mapper = new ObjectMapper();
            JsonNode jsonData = mapper.readTree(new File(inputFile));

            // Crear gestor y construir árbol
            GestorDisparos gestor = new GestorDisparos(jsonData);

            System.out.println("\nConstruyendo árbol de cobertura...");
            NodoArbol raiz = gestor.construirArbolCobertura();

            // Generar archivo DOT (skip para árboles muy grandes para evitar OOM)
            int numNodes = gestor.nodosExplorados;
            if (numNodes <= 10000) {
                gestor.generarDot("reachability_tree.dot");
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