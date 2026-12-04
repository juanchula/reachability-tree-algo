/* Sonda del árbol: corre el mismo algoritmo que coverability_tree y, al terminar, imprime cada nodo del árbol
   con su padre, la transición que lo generó y su marcado (w = ω). La usa la demo de la defensa para dibujar el
   árbol. Uso: v4c_arbol red.json hilos lote [max_nodos]. Si el árbol supera max_nodos solo imprime TREE_SIZE. */
#include "coverability_tree.h"
#include <stdio.h>
#include <stdlib.h>

/* Observes retained tree nodes; it does not reconstruct discarded arcs. */
int main(int argc, char **argv) {
    if (argc < 4 || argc > 5) return 2;
    int max_nodos = argc == 5 ? atoi(argv[4]) : -1;
    petri_net_t *net = load_petri_net(argv[1]);
    if (!net) return 1;
    config_t config = {atoi(argv[2]), atoi(argv[3])};
    algorithm_ctx_t *ctx = create_algorithm_context(net, config);
    if (!ctx) { free_petri_net(net); return 1; }
    if (!build_coverability_tree(ctx)) {
        free_algorithm_context(ctx); free_petri_net(net); return 1;
    }
    print_statistics(&ctx->stats);
    if (max_nodos >= 0 && ctx->tree->size > max_nodos) {
        printf("TREE_SIZE %d\n", ctx->tree->size);
        free_algorithm_context(ctx);
        free_petri_net(net);
        return 0;
    }
    for (int i = 0; i < ctx->tree->size; ++i) {
        tree_node_t *n = ctx->tree->nodes[i];
        printf("TREE_NODE id=%s parent=%s transition=", n->marking.id,
               n->parent ? n->parent->marking.id : "-");
        if (n->parent) printf("%d", n->transition_from_parent); else printf("-");
        printf(" marking=[");
        for (int j = 0; j < net->num_places; ++j) {
            if (j) putchar(',');
            if (n->marking.tokens[j] == OMEGA) printf("w");
            else printf("%d", n->marking.tokens[j]);
        }
        printf("]\n");
    }
    free_algorithm_context(ctx);
    free_petri_net(net);
    return 0;
}
