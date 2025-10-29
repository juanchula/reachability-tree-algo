#include "coverability_tree.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

void print_usage(const char *program_name) {
    printf("Usage: %s <input_file> [num_threads] [batch_size]\n", program_name);
    printf("\n");
    printf("Arguments:\n");
    printf("  input_file   - Path to Petri net JSON file\n");
    printf("  num_threads  - Number of threads (default: 4)\n");
    printf("  batch_size   - Batch size for processing (default: 100)\n");
    printf("\n");
    printf("Example:\n");
    printf("  %s ../nets/net_3_omega.json 8 100\n", program_name);
}

int main(int argc, char *argv[]) {
    printf("VERSION 10: Batch-Based Parallel Implementation (C)\n");

    // Parse command line arguments
    if (argc < 2) {
        print_usage(argv[0]);
        return 1;
    }

    const char *input_file = argv[1];
    int num_threads = (argc > 2) ? atoi(argv[2]) : 4;
    int batch_size = (argc > 3) ? atoi(argv[3]) : 100;

    printf("Leyendo red de Petri desde: %s\n", input_file);
    printf("Threads utilizados: %d\n", num_threads);
    printf("Batch size: %d\n", batch_size);

    // Load Petri net
    petri_net_t *net = load_petri_net(input_file);
    if (!net) {
        fprintf(stderr, "Error: Failed to load Petri net from '%s'\n", input_file);
        return 1;
    }

    printf("Red cargada: %d plazas, %d transiciones\n",
           net->num_places, net->num_transitions);

    // Create algorithm context
    config_t config = {num_threads, batch_size};
    algorithm_ctx_t *ctx = create_algorithm_context(net, config);

    if (!ctx) {
        fprintf(stderr, "Error: Failed to create algorithm context\n");
        free_petri_net(net);
        return 1;
    }

    // Build coverability tree
    tree_node_t *root = build_coverability_tree(ctx);

    if (!root) {
        fprintf(stderr, "Error: Failed to build coverability tree\n");
        free_algorithm_context(ctx);
        free_petri_net(net);
        return 1;
    }

    // Print statistics
    print_statistics(&ctx->stats);

    printf("\n¡Proceso completado exitosamente!\n");

    // Cleanup
    free_algorithm_context(ctx);
    free_petri_net(net);

    return 0;
}
