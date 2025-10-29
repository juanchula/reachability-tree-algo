#include "coverability_tree.h"
#include <stdlib.h>
#include <string.h>
#include <stdio.h>

// MurmurHash3 implementation for 64-bit hash
static uint64_t murmur_hash3(const int *data, int len) {
    const uint64_t m = 0xc6a4a7935bd1e995ULL;
    const int r = 47;
    uint64_t h = 0x8445d61a4e774912ULL ^ (len * 8 * m);

    for (int i = 0; i < len; i++) {
        uint64_t k = (uint64_t)data[i];
        k *= m;
        k ^= k >> r;
        k *= m;
        h ^= k;
        h *= m;
    }

    h ^= h >> r;
    h *= m;
    h ^= h >> r;

    return h;
}

uint64_t compute_hash(const int *tokens, int num_places) {
    return murmur_hash3(tokens, num_places);
}

marking_t* create_marking(const char *id, int *tokens, int num_places) {
    marking_t *m = malloc(sizeof(marking_t));
    if (!m) return NULL;

    m->id = strdup(id);
    if (!m->id) {
        free(m);
        return NULL;
    }

    m->tokens = malloc(num_places * sizeof(int));
    if (!m->tokens) {
        free(m->id);
        free(m);
        return NULL;
    }

    memcpy(m->tokens, tokens, num_places * sizeof(int));
    m->hash = compute_hash(tokens, num_places);

    return m;
}

void free_marking(marking_t *marking) {
    if (!marking) return;
    free(marking->id);
    free(marking->tokens);
    // Don't free the marking itself as it might be part of a larger structure
}

marking_t* copy_marking(const marking_t *marking, int num_places) {
    return create_marking(marking->id, marking->tokens, num_places);
}

char* generate_marking_id(const tree_node_t *parent_node, int transition_id) {
    if (!parent_node) {
        return strdup("m0");
    }

    // Calculate needed size: parent_id + "_t" + transition_id + null
    int parent_len = strlen(parent_node->marking.id);
    int needed = parent_len + 10;  // "_t" + up to 7 digits + null

    char *id = malloc(needed);
    if (!id) return NULL;

    snprintf(id, needed, "%s_t%d", parent_node->marking.id, transition_id);
    return id;
}
