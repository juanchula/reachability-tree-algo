#ifndef COVERABILITY_TREE_H
#define COVERABILITY_TREE_H

#include <stdint.h>
#include <stdbool.h>
#include <pthread.h>

// Omega representation
#define OMEGA INT32_MAX

// Forward declarations
typedef struct marking marking_t;
typedef struct tree_node tree_node_t;
typedef struct transition transition_t;
typedef struct petri_net petri_net_t;
typedef struct thread_pool thread_pool_t;

// Transition structure
struct transition {
    int id;
    int *i_minus;       // Input arcs (size = num_places)
    int *i_plus;        // Output arcs (size = num_places)
};

// Marking (state) structure
struct marking {
    char *id;           // Marking identifier (e.g., "m0_t1_t2")
    int *tokens;        // Token array (size = num_places)
    uint64_t hash;      // Cached hash value
};

// Tree node structure
struct tree_node {
    marking_t marking;
    tree_node_t *parent;
    int transition_from_parent;  // -1 for root
};

// Petri net structure
struct petri_net {
    int num_places;
    int num_transitions;
    int *M0;                    // Initial marking
    int **i_minus;              // Input incidence matrix
    int **i_plus;               // Output incidence matrix
    transition_t *transitions;
};

// Work queue node - stores tree node pointer instead of marking
typedef struct queue_node {
    tree_node_t *tree_node;  // Pointer to tree node (avoids O(n) lookup)
    struct queue_node *next;
} queue_node_t;

// Thread-safe work queue
typedef struct {
    queue_node_t *head;
    queue_node_t *tail;
    int size;
    pthread_mutex_t mutex;
} work_queue_t;

// Hash table entry for visited states
typedef struct hash_entry {
    uint64_t hash;
    char *marking_id;
    struct hash_entry *next;
} hash_entry_t;

// Hash table for visited states
typedef struct {
    hash_entry_t **buckets;
    int capacity;
    int size;
    pthread_mutex_t mutex;
} hash_table_t;

// Tree structure
typedef struct {
    tree_node_t **nodes;        // Array of tree nodes
    int size;
    int capacity;
    pthread_mutex_t mutex;
} tree_t;

// Batch processing structure
typedef struct {
    tree_node_t **nodes;  // Array of tree node pointers
    int count;
} batch_t;

// Worker task for firing
typedef struct {
    tree_node_t *parent_node;
    int transition_id;
    petri_net_t *net;
} firing_task_t;

// Result from firing
typedef struct {
    tree_node_t *new_node;      // NULL if duplicate/invalid
    bool valid;
} firing_result_t;

// Configuration
typedef struct {
    int num_threads;
    int batch_size;
} config_t;

// Statistics
typedef struct {
    int nodes_explored;
    int64_t execution_time_ms;
    int unique_markings;
    int total_batches;
    pthread_mutex_t mutex;
} stats_t;

// Main algorithm context
typedef struct {
    petri_net_t *net;
    work_queue_t *queue;
    hash_table_t *visited;
    tree_t *tree;
    config_t config;
    stats_t stats;
    thread_pool_t *thread_pool;  // Persistent thread pool
} algorithm_ctx_t;

// Function declarations

// Petri net functions
petri_net_t* load_petri_net(const char *filename);
void free_petri_net(petri_net_t *net);

// Marking functions
marking_t* create_marking(const char *id, int *tokens, int num_places);
void free_marking(marking_t *marking);
marking_t* copy_marking(const marking_t *marking, int num_places);
uint64_t compute_hash(const int *tokens, int num_places);

// Tree functions
tree_t* create_tree(int initial_capacity);
void free_tree(tree_t *tree);
tree_node_t* add_tree_node(tree_t *tree, marking_t marking, tree_node_t *parent, int transition_id);
tree_node_t* get_tree_node(tree_t *tree, const char *marking_id);

// Queue functions
work_queue_t* create_queue();
void free_queue(work_queue_t *queue);
void enqueue(work_queue_t *queue, tree_node_t *node);
tree_node_t* dequeue(work_queue_t *queue);
bool queue_empty(work_queue_t *queue);
int queue_size(work_queue_t *queue);
batch_t* dequeue_batch(work_queue_t *queue, int batch_size);
void free_batch(batch_t *batch);

// Hash table functions
hash_table_t* create_hash_table(int capacity);
void free_hash_table(hash_table_t *table);
bool hash_table_contains(hash_table_t *table, uint64_t hash);
bool hash_table_insert(hash_table_t *table, uint64_t hash, const char *marking_id);

// Transition functions
bool is_enabled(const transition_t *trans, const marking_t *marking, int num_places);
int* fire_transition(const transition_t *trans, const marking_t *marking, int num_places);
int* get_enabled_transitions(const petri_net_t *net, const marking_t *marking, int *count);

// Omega detection
int* detect_omegas(int *state, tree_node_t *parent_node, int num_places);

// Algorithm functions
algorithm_ctx_t* create_algorithm_context(petri_net_t *net, config_t config);
void free_algorithm_context(algorithm_ctx_t *ctx);
tree_node_t* build_coverability_tree(algorithm_ctx_t *ctx);
firing_result_t execute_firing(algorithm_ctx_t *ctx, tree_node_t *parent_node, int transition_id);

// Utility functions
char* generate_marking_id(const tree_node_t *parent_node, int transition_id);
void print_statistics(const stats_t *stats);

// Thread pool (persistent threads for parallel execution)
thread_pool_t* thread_pool_create(size_t num_threads);
void thread_pool_add_work(thread_pool_t *pool, void (*func)(void*), void *arg);
void thread_pool_wait(thread_pool_t *pool);
void thread_pool_destroy(thread_pool_t *pool);

#endif // COVERABILITY_TREE_H
