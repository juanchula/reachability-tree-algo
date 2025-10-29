#include "coverability_tree.h"
#include <stdlib.h>
#include <string.h>

tree_t* create_tree(int initial_capacity) {
    tree_t *tree = malloc(sizeof(tree_t));
    if (!tree) return NULL;

    tree->nodes = malloc(initial_capacity * sizeof(tree_node_t*));
    if (!tree->nodes) {
        free(tree);
        return NULL;
    }

    tree->size = 0;
    tree->capacity = initial_capacity;
    pthread_mutex_init(&tree->mutex, NULL);

    return tree;
}

void free_tree(tree_t *tree) {
    if (!tree) return;

    pthread_mutex_lock(&tree->mutex);

    for (int i = 0; i < tree->size; i++) {
        if (tree->nodes[i]) {
            free_marking(&tree->nodes[i]->marking);
            free(tree->nodes[i]);
        }
    }

    free(tree->nodes);
    pthread_mutex_unlock(&tree->mutex);
    pthread_mutex_destroy(&tree->mutex);
    free(tree);
}

tree_node_t* add_tree_node(tree_t *tree, marking_t marking, tree_node_t *parent, int transition_id) {
    pthread_mutex_lock(&tree->mutex);

    // Expand capacity if needed
    if (tree->size >= tree->capacity) {
        int new_capacity = tree->capacity * 2;
        tree_node_t **new_nodes = realloc(tree->nodes, new_capacity * sizeof(tree_node_t*));
        if (!new_nodes) {
            pthread_mutex_unlock(&tree->mutex);
            return NULL;
        }
        tree->nodes = new_nodes;
        tree->capacity = new_capacity;
    }

    // Create new node
    tree_node_t *node = malloc(sizeof(tree_node_t));
    if (!node) {
        pthread_mutex_unlock(&tree->mutex);
        return NULL;
    }

    node->marking = marking;
    node->parent = parent;
    node->transition_from_parent = transition_id;

    tree->nodes[tree->size] = node;
    tree->size++;

    pthread_mutex_unlock(&tree->mutex);
    return node;
}

tree_node_t* get_tree_node(tree_t *tree, const char *marking_id) {
    pthread_mutex_lock(&tree->mutex);

    for (int i = 0; i < tree->size; i++) {
        if (strcmp(tree->nodes[i]->marking.id, marking_id) == 0) {
            tree_node_t *node = tree->nodes[i];
            pthread_mutex_unlock(&tree->mutex);
            return node;
        }
    }

    pthread_mutex_unlock(&tree->mutex);
    return NULL;
}
