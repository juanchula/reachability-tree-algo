#include "coverability_tree.h"
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <pthread.h>
#include <sys/time.h>

// Get current time in milliseconds
static int64_t current_time_ms() {
    struct timeval tv;
    gettimeofday(&tv, NULL);
    return (int64_t)tv.tv_sec * 1000 + tv.tv_usec / 1000;
}

algorithm_ctx_t* create_algorithm_context(petri_net_t *net, config_t config) {
    algorithm_ctx_t *ctx = malloc(sizeof(algorithm_ctx_t));
    if (!ctx) return NULL;

    ctx->net = net;
    ctx->config = config;

    // Create data structures
    ctx->queue = create_queue();
    ctx->visited = create_hash_table(100000);  // Large hash table for performance
    ctx->tree = create_tree(10000);  // Initial tree capacity

    if (!ctx->queue || !ctx->visited || !ctx->tree) {
        free_queue(ctx->queue);
        free_hash_table(ctx->visited);
        free_tree(ctx->tree);
        free(ctx);
        return NULL;
    }

    // Initialize statistics
    ctx->stats.nodes_explored = 0;
    ctx->stats.execution_time_ms = 0;
    ctx->stats.unique_markings = 0;
    ctx->stats.total_batches = 0;
    pthread_mutex_init(&ctx->stats.mutex, NULL);

    // Create persistent thread pool
    ctx->thread_pool = thread_pool_create(config.num_threads);
    if (!ctx->thread_pool) {
        free_queue(ctx->queue);
        free_hash_table(ctx->visited);
        free_tree(ctx->tree);
        pthread_mutex_destroy(&ctx->stats.mutex);
        free(ctx);
        return NULL;
    }

    return ctx;
}

void free_algorithm_context(algorithm_ctx_t *ctx) {
    if (!ctx) return;

    // Destroy thread pool first
    if (ctx->thread_pool) {
        thread_pool_destroy(ctx->thread_pool);
    }

    free_queue(ctx->queue);
    free_hash_table(ctx->visited);
    free_tree(ctx->tree);
    pthread_mutex_destroy(&ctx->stats.mutex);

    free(ctx);
}

// Structure for passing work to threads
typedef struct {
    algorithm_ctx_t *ctx;
    tree_node_t *parent_node;
    int transition_id;
    tree_node_t *result;
    bool valid;
} worker_arg_t;

// Worker function for thread pool (void function)
static void worker_fire_transition_pool(void *arg) {
    worker_arg_t *work = (worker_arg_t*)arg;
    algorithm_ctx_t *ctx = work->ctx;
    tree_node_t *parent_node = work->parent_node;
    int transition_id = work->transition_id;

    // Generate new marking ID
    char *new_id = generate_marking_id(parent_node, transition_id);
    if (!new_id) {
        work->valid = false;
        return;
    }

    // Execute firing
    transition_t *trans = &ctx->net->transitions[transition_id];
    int *tokens_after = fire_transition(trans, &parent_node->marking, ctx->net->num_places);

    if (!tokens_after) {
        free(new_id);
        work->valid = false;
        return;
    }

    // Detect omegas
    int *final_tokens = detect_omegas(tokens_after, parent_node, ctx->net->num_places);

    // Create marking
    marking_t new_marking;
    new_marking.id = new_id;
    new_marking.tokens = final_tokens;
    new_marking.hash = compute_hash(final_tokens, ctx->net->num_places);

    // Check if already visited (lock-free check, will verify again in main thread)
    if (hash_table_contains(ctx->visited, new_marking.hash)) {
        free(new_id);
        free(final_tokens);
        work->valid = false;
        return;
    }

    // Create tree node (not inserted yet)
    tree_node_t *new_node = malloc(sizeof(tree_node_t));
    if (!new_node) {
        free(new_id);
        free(final_tokens);
        work->valid = false;
        return;
    }

    new_node->marking = new_marking;
    new_node->parent = parent_node;
    new_node->transition_from_parent = transition_id;

    work->result = new_node;
    work->valid = true;
}

firing_result_t execute_firing(algorithm_ctx_t *ctx, tree_node_t *parent_node, int transition_id) {
    firing_result_t result = {NULL, false};

    // Generate new marking ID
    char *new_id = generate_marking_id(parent_node, transition_id);
    if (!new_id) {
        return result;
    }

    // Execute firing
    transition_t *trans = &ctx->net->transitions[transition_id];
    int *tokens_after = fire_transition(trans, &parent_node->marking, ctx->net->num_places);

    if (!tokens_after) {
        free(new_id);
        return result;
    }

    // Detect omegas
    int *final_tokens = detect_omegas(tokens_after, parent_node, ctx->net->num_places);

    // Create marking
    marking_t new_marking;
    new_marking.id = new_id;
    new_marking.tokens = final_tokens;
    new_marking.hash = compute_hash(final_tokens, ctx->net->num_places);

    // Check if already visited
    if (hash_table_contains(ctx->visited, new_marking.hash)) {
        free(new_id);
        free(final_tokens);
        return result;
    }

    // Create tree node
    tree_node_t *new_node = malloc(sizeof(tree_node_t));
    if (!new_node) {
        free(new_id);
        free(final_tokens);
        return result;
    }

    new_node->marking = new_marking;
    new_node->parent = parent_node;
    new_node->transition_from_parent = transition_id;

    result.new_node = new_node;
    result.valid = true;

    return result;
}

tree_node_t* build_coverability_tree(algorithm_ctx_t *ctx) {
    int64_t start_time = current_time_ms();

    printf("\nConstruyendo árbol de cobertura...\n");

    // Create initial marking
    marking_t initial_marking;
    initial_marking.id = strdup("m0");
    initial_marking.tokens = malloc(ctx->net->num_places * sizeof(int));
    memcpy(initial_marking.tokens, ctx->net->M0, ctx->net->num_places * sizeof(int));
    initial_marking.hash = compute_hash(initial_marking.tokens, ctx->net->num_places);

    // Add to tree
    tree_node_t *root = add_tree_node(ctx->tree, initial_marking, NULL, -1);
    if (!root) {
        fprintf(stderr, "Error: Failed to create root node\n");
        return NULL;
    }

    // Mark as visited and enqueue
    hash_table_insert(ctx->visited, initial_marking.hash, initial_marking.id);
    enqueue(ctx->queue, root);

    ctx->stats.nodes_explored = 1;
    ctx->stats.unique_markings = 1;

    // Main batch processing loop
    while (!queue_empty(ctx->queue)) {
        // Dequeue batch
        batch_t *batch = dequeue_batch(ctx->queue, ctx->config.batch_size);
        if (!batch || batch->count == 0) {
            free_batch(batch);
            break;
        }

        ctx->stats.total_batches++;

        // Collect all firings from batch
        typedef struct {
            tree_node_t *parent;
            int trans_id;
        } firing_t;

        firing_t *firings = malloc(batch->count * ctx->net->num_transitions * sizeof(firing_t));
        int firing_count = 0;

        for (int i = 0; i < batch->count; i++) {
            tree_node_t *current_node = batch->nodes[i];
            if (!current_node) {
                continue;  // Skip if node is NULL
            }

            // Get enabled transitions
            int enabled_count;
            int *enabled = get_enabled_transitions(ctx->net, &current_node->marking, &enabled_count);

            for (int t = 0; t < enabled_count; t++) {
                firings[firing_count].parent = current_node;
                firings[firing_count].trans_id = enabled[t];
                firing_count++;
            }

            free(enabled);
        }

        // Execute all firings in parallel using persistent thread pool
        if (firing_count > 0) {
            // Allocate worker arguments
            worker_arg_t *worker_args = malloc(firing_count * sizeof(worker_arg_t));
            if (!worker_args) {
                free(firings);
                free_batch(batch);
                continue;
            }

            // Initialize and submit all work to thread pool
            for (int f = 0; f < firing_count; f++) {
                worker_args[f].ctx = ctx;
                worker_args[f].parent_node = firings[f].parent;
                worker_args[f].transition_id = firings[f].trans_id;
                worker_args[f].result = NULL;
                worker_args[f].valid = false;

                thread_pool_add_work(ctx->thread_pool, worker_fire_transition_pool, &worker_args[f]);
            }

            // Wait for all work to complete
            thread_pool_wait(ctx->thread_pool);

            // Process results sequentially (thread-safe)
            for (int f = 0; f < firing_count; f++) {
                if (worker_args[f].valid && worker_args[f].result) {
                    tree_node_t *new_node = worker_args[f].result;
                    uint64_t hash = new_node->marking.hash;

                    if (!hash_table_contains(ctx->visited, hash)) {
                        if (hash_table_insert(ctx->visited, hash, new_node->marking.id)) {
                            tree_node_t *added = add_tree_node(ctx->tree, new_node->marking,
                                                              new_node->parent,
                                                              new_node->transition_from_parent);
                            if (added) {
                                enqueue(ctx->queue, added);
                                pthread_mutex_lock(&ctx->stats.mutex);
                                ctx->stats.nodes_explored++;
                                ctx->stats.unique_markings++;
                                pthread_mutex_unlock(&ctx->stats.mutex);
                            }
                            free(new_node);
                        } else {
                            free_marking(&new_node->marking);
                            free(new_node);
                        }
                    } else {
                        free_marking(&new_node->marking);
                        free(new_node);
                    }
                }
            }

            free(worker_args);
        }


        free(firings);
        free_batch(batch);

        // Progress update every 100 batches
        if (ctx->stats.total_batches % 100 == 0) {
            printf("Batches: %d, Nodes: %d, Queue: %d\n",
                   ctx->stats.total_batches,
                   ctx->stats.nodes_explored,
                   queue_size(ctx->queue));
        }
    }

    int64_t end_time = current_time_ms();
    ctx->stats.execution_time_ms = end_time - start_time;

    return root;
}

void print_statistics(const stats_t *stats) {
    printf("\n=== Estadísticas ===\n");
    printf("Nodos explorados: %d\n", stats->nodes_explored);
    printf("Tiempo de ejecución: %lld ms\n", (long long)stats->execution_time_ms);
    printf("Marcados únicos (por hash): %d\n", stats->unique_markings);
    printf("Total batches: %d\n", stats->total_batches);

    if (stats->total_batches > 0) {
        double avg_per_batch = (double)stats->nodes_explored / stats->total_batches;
        printf("Avg markings/batch: %.1f\n", avg_per_batch);
    }
}
