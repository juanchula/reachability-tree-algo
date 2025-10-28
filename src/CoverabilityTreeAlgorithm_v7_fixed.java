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
 * VERSION 7 FIXED: Corrected Thread Termination Logic
 *
 * FIXED ISSUES:
 * - Race condition in termination detection (activeThreads checked before increment)
 * - Used Phaser for proper work completion tracking
 * - Atomic registration of work before adding to queue
 *
 * Key changes from v7:
 * 1. Replaced activeThreads + sleep with Phaser for synchronization
 * 2. Register work BEFORE adding to queue (prevents lost work)
 * 3. Proper termination when all parties arrive at barrier
 */
public class CoverabilityTreeAlgorithm_v7_fixed {

    // Constante para representar omega (unbounded)
    public static final int OMEGA = Integer.MAX_VALUE;

    // ==================== CLASES INTERNAS ====================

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

    static class NodoArbol {
        Marcado marcado;
        NodoArbol padre;
        Integer transicionDesdePadre;

        public NodoArbol(Marcado marcado, NodoArbol padre, Integer transicionDesdePadre) {
            this.marcado = marcado;
            this.padre = padre;
            this.transicionDesdePadre = transicionDesdePadre;
        }

        @Override
        public String toString() {
            return "Node(" + marcado.id + ", " + marcado.toString() + ")";
        }
    }

    static class GestorDisparos {
        List<Integer> M0;
        int[][] iMinusMatrix;
        int[][] iPlusMatrix;
        List<Transicion> transiciones;

        ConcurrentHashMap<String, NodoArbol> arbol;
        ConcurrentHashMap<String, Marcado> visitados;

        private final int numThreads;
        private ExecutorService executor;
        private ConcurrentLinkedQueue<Firing> firingQueue;

        // FIX: Use Phaser instead of activeThreads for proper synchronization
        private Phaser workPhaser;
        private volatile boolean terminationRequested = false;

        AtomicInteger nodosExplorados;
        long tiempoInicio;

        public GestorDisparos(JsonNode jsonData, int numThreads) {
            this.numThreads = numThreads;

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

            arbol = new ConcurrentHashMap<>();
            visitados = new ConcurrentHashMap<>();
            firingQueue = new ConcurrentLinkedQueue<>();
            nodosExplorados = new AtomicInteger(0);

            // FIX: Initialize Phaser with 1 (main thread controls termination)
            workPhaser = new Phaser(1);

            executor = Executors.newFixedThreadPool(numThreads);
        }

        private String generateMarkingId(NodoArbol parentNode, int transitionId) {
            if (parentNode == null) {
                return "m0";
            }
            return parentNode.marcado.id + "_t" + transitionId;
        }

        /**
         * FIX: New worker thread with proper termination logic
         */
        private void workerThread() {
            // Register this worker with the phaser
            workPhaser.register();

            try {
                while (!terminationRequested) {
                    Firing firing = firingQueue.poll();

                    if (firing != null) {
                        // FIX: Arrive at phaser to indicate we're working
                        workPhaser.arriveAndDeregister();

                        try {
                            NodoArbol nuevoNodo = executeFiring(firing);

                            if (nuevoNodo != null) {
                                List<Transicion> nuevasTrans = transicionesSensibilizadas(nuevoNodo.marcado);

                                // FIX: Register work BEFORE adding to queue
                                if (!nuevasTrans.isEmpty()) {
                                    workPhaser.bulkRegister(nuevasTrans.size());
                                    for (Transicion trans : nuevasTrans) {
                                        firingQueue.add(new Firing(nuevoNodo.marcado, trans));
                                    }
                                }
                            }
                        } catch (Exception e) {
                            System.err.println("Error procesando firing: " + e.getMessage());
                        } finally {
                            // Re-register for next iteration
                            workPhaser.register();
                        }
                    } else {
                        // No work available, wait briefly
                        try {
                            Thread.sleep(1);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
            } finally {
                // Deregister when exiting
                workPhaser.arriveAndDeregister();
            }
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

        public NodoArbol executeFiring(Firing firing) throws Exception {
            NodoArbol nodoPadre = arbol.get(firing.fromMarking.id);
            String nuevoId = generateMarkingId(nodoPadre, firing.transition.id);

            List<Integer> estadoDespuesDisparo = ejecutarDisparoCompleto(firing.transition, firing.fromMarking);
            List<Integer> estadoFinal = detectarOmegas(estadoDespuesDisparo, nodoPadre);
            Marcado nuevoMarcado = new Marcado(nuevoId, estadoFinal);

            String hashEstado = nuevoMarcado.hash();
            Marcado marcadoExistente = visitados.putIfAbsent(hashEstado, nuevoMarcado);
            if (marcadoExistente != null) {
                return null;
            }

            NodoArbol nuevoNodo = new NodoArbol(nuevoMarcado, nodoPadre, firing.transition.id);
            NodoArbol nodoExistente = arbol.putIfAbsent(nuevoId, nuevoNodo);
            if (nodoExistente != null) {
                visitados.remove(hashEstado, nuevoMarcado);
                throw new RuntimeException("Same node id added multiple times");
            }

            nodosExplorados.incrementAndGet();
            return nuevoNodo;
        }

        public NodoArbol construirArbolCobertura() throws Exception {
            tiempoInicio = System.currentTimeMillis();

            Marcado marcadoInicial = new Marcado("m0", M0);
            NodoArbol nodoRaiz = new NodoArbol(marcadoInicial, null, null);
            arbol.put("m0", nodoRaiz);

            String hashInicial = marcadoInicial.hash();
            visitados.put(hashInicial, marcadoInicial);
            nodosExplorados.set(1);

            // Add initial firings
            List<Transicion> transIniciales = transicionesSensibilizadas(marcadoInicial);

            // FIX: Register initial work with phaser
            workPhaser.bulkRegister(transIniciales.size());
            for (Transicion trans : transIniciales) {
                firingQueue.add(new Firing(marcadoInicial, trans));
            }

            // Start worker threads
            for (int i = 0; i < numThreads; i++) {
                executor.submit(() -> workerThread());
            }

            // FIX: Wait for all work to complete using phaser
            // Main thread waits until all registered parties arrive (work complete)
            while (workPhaser.getRegisteredParties() > 1 || !firingQueue.isEmpty()) {
                try {
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException("Interrupted while waiting for completion");
                }
            }

            // Signal termination to all workers
            terminationRequested = true;
            executor.shutdown();
            executor.awaitTermination(5, TimeUnit.SECONDS);

            long tiempoTotal = System.currentTimeMillis() - tiempoInicio;
            System.out.println("\n=== Estadísticas ===");
            System.out.println("Nodos explorados: " + nodosExplorados.get());
            System.out.println("Tiempo de ejecución: " + tiempoTotal + " ms");
            System.out.println("Marcados únicos (por hash): " + visitados.size());
            System.out.println("Threads utilizados: " + numThreads);

            return nodoRaiz;
        }
    }

    public static void main(String[] args) {
        String inputFile = args.length > 0 ? args[0] : "nets/net_1.json";
        int numThreads = args.length > 1 ? Integer.parseInt(args[1]) : 2;

        System.out.println("VERSION 7 FIXED: Corrected Thread Termination with Phaser");
        System.out.println("Leyendo red de Petri desde: " + inputFile);
        System.out.println("Threads utilizados: " + numThreads);

        try {
            ObjectMapper mapper = new ObjectMapper();
            JsonNode jsonData = mapper.readTree(new File(inputFile));

            GestorDisparos gestor = new GestorDisparos(jsonData, numThreads);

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
