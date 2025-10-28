import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.google.common.hash.Hashing;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.stream.Collectors;

/**
 * VERSION 10: Batch-Based Parallel Implementation
 *
 * KEY INSIGHT: Amortize executor overhead by processing batches of markings!
 *
 * Architecture:
 * - Main thread dequeues BATCH_SIZE markings at once
 * - Submit ALL firings from batch in parallel (better work granularity)
 * - Wait for entire batch to complete
 * - Deduplicate results and add new markings
 * - NO complex termination logic
 * - NO race conditions
 *
 * Goal: Test if batch processing reduces overhead enough to beat sequential.
 */
public class CoverabilityTreeAlgorithm_v10_batch_parallel {

    public static final int OMEGA = Integer.MAX_VALUE;

    static class Transicion {
        int id;
        Map<Integer, Integer> iMinus;
        Map<Integer, Integer> iPlus;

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

    static class Marcado {
        String id;
        List<Integer> estado;

        public Marcado(String id, List<Integer> estado) {
            this.id = id;
            this.estado = new ArrayList<>(estado);
        }

        public String hash() {
            return Hashing.murmur3_128().hashString(estado.toString(), StandardCharsets.UTF_8).toString();
        }

        @Override
        public String toString() {
            List<String> estadoStr = estado.stream()
                .map(t -> t == OMEGA ? "ω" : String.valueOf(t))
                .collect(Collectors.toList());
            return id + ": " + estadoStr;
        }
    }

    static class NodoArbol {
        Marcado marcado;
        NodoArbol padre;
        Integer transicionDesdePadre;

        public NodoArbol(Marcado marcado, NodoArbol padre, Integer transicionDesdePadre) {
            this.marcado = marcado;
            this.padre = padre;
            this.transicionDesdePadre = transicionDesdePadre;
        }
    }

    static class GestorDisparos {
        List<Integer> M0;
        int[][] iMinusMatrix;
        int[][] iPlusMatrix;
        List<Transicion> transiciones;

        Map<String, NodoArbol> arbol; // Sequential access only
        Set<String> visitados; // Hash set for visited states
        Queue<Marcado> workQueue; // Sequential access only

        private final int numThreads;
        private final int batchSize;
        private ExecutorService executor;

        AtomicInteger nodosExplorados;
        long tiempoInicio;

        public GestorDisparos(JsonNode jsonData, int numThreads, int batchSize) {
            this.numThreads = numThreads;
            this.batchSize = batchSize;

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

            // Simple non-concurrent structures (main thread only)
            arbol = new HashMap<>();
            visitados = new HashSet<>();
            workQueue = new LinkedList<>();
            nodosExplorados = new AtomicInteger(0);

            executor = Executors.newFixedThreadPool(numThreads);
        }

        private String generateMarkingId(NodoArbol parentNode, int transitionId) {
            if (parentNode == null) {
                return "m0";
            }
            return parentNode.marcado.id + "_t" + transitionId;
        }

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

        public List<Integer> detectarOmegas(List<Integer> estadoParcial, NodoArbol nodoPadre) {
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
         * Execute a single firing (can be parallelized)
         */
        public NodoArbol executeFiring(NodoArbol nodoPadre, Transicion trans) {
            String nuevoId = generateMarkingId(nodoPadre, trans.id);

            List<Integer> estadoDespuesDisparo = ejecutarDisparoCompleto(trans, nodoPadre.marcado);
            List<Integer> estadoFinal = detectarOmegas(estadoDespuesDisparo, nodoPadre);
            Marcado nuevoMarcado = new Marcado(nuevoId, estadoFinal);

            String hashEstado = nuevoMarcado.hash();

            // This check is done by main thread, so no race condition
            if (visitados.contains(hashEstado)) {
                return null;
            }

            NodoArbol nuevoNodo = new NodoArbol(nuevoMarcado, nodoPadre, trans.id);
            return nuevoNodo;
        }

        /**
         * BATCH PROCESSING PATTERN: Process multiple markings at once to reduce overhead
         */
        public NodoArbol construirArbolCobertura() throws Exception {
            tiempoInicio = System.currentTimeMillis();

            Marcado marcadoInicial = new Marcado("m0", M0);
            NodoArbol nodoRaiz = new NodoArbol(marcadoInicial, null, null);
            arbol.put("m0", nodoRaiz);
            visitados.add(marcadoInicial.hash());
            workQueue.add(marcadoInicial);
            nodosExplorados.set(1);

            int totalBatches = 0;

            // Main thread processes work queue in BATCHES
            while (!workQueue.isEmpty()) {
                // Dequeue up to BATCH_SIZE markings
                List<Marcado> batch = new ArrayList<>();
                for (int i = 0; i < batchSize && !workQueue.isEmpty(); i++) {
                    batch.add(workQueue.poll());
                }

                totalBatches++;

                // Submit ALL firings from batch in parallel
                List<Future<NodoArbol>> futures = new ArrayList<>();

                for (Marcado marcadoActual : batch) {
                    NodoArbol nodoActual = arbol.get(marcadoActual.id);
                    List<Transicion> sensibilizadas = transicionesSensibilizadas(marcadoActual);

                    for (Transicion trans : sensibilizadas) {
                        final NodoArbol nodo = nodoActual;
                        futures.add(executor.submit(() -> executeFiring(nodo, trans)));
                    }
                }

                // Wait for entire batch to complete
                for (Future<NodoArbol> future : futures) {
                    NodoArbol nuevoNodo = future.get();

                    if (nuevoNodo != null) {
                        String hashEstado = nuevoNodo.marcado.hash();

                        // Main thread does the deduplication - no race!
                        if (!visitados.contains(hashEstado)) {
                            visitados.add(hashEstado);
                            arbol.put(nuevoNodo.marcado.id, nuevoNodo);
                            workQueue.add(nuevoNodo.marcado);
                            nodosExplorados.incrementAndGet();
                        }
                    }
                }
            }

            executor.shutdown();

            long tiempoTotal = System.currentTimeMillis() - tiempoInicio;
            System.out.println("\n=== Estadísticas ===");
            System.out.println("Nodos explorados: " + nodosExplorados.get());
            System.out.println("Tiempo de ejecución: " + tiempoTotal + " ms");
            System.out.println("Marcados únicos (por hash): " + visitados.size());
            System.out.println("Threads utilizados: " + numThreads);
            System.out.println("Batch size: " + batchSize);
            System.out.println("Total batches: " + totalBatches);
            System.out.println("Avg markings/batch: " + (double) nodosExplorados.get() / totalBatches);

            return nodoRaiz;
        }
    }

    public static void main(String[] args) {
        String inputFile = args.length > 0 ? args[0] : "nets/net_1.json";
        int numThreads = args.length > 1 ? Integer.parseInt(args[1]) : 2;
        int batchSize = args.length > 2 ? Integer.parseInt(args[2]) : 10;

        System.out.println("VERSION 10: Batch-Based Parallel Implementation");
        System.out.println("Leyendo red de Petri desde: " + inputFile);
        System.out.println("Threads utilizados: " + numThreads);
        System.out.println("Batch size: " + batchSize);

        try {
            ObjectMapper mapper = new ObjectMapper();
            JsonNode jsonData = mapper.readTree(new File(inputFile));

            GestorDisparos gestor = new GestorDisparos(jsonData, numThreads, batchSize);

            System.out.println("\nConstruyendo árbol de cobertura...");
            NodoArbol raiz = gestor.construirArbolCobertura();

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
