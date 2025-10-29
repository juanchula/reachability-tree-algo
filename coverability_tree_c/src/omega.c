#include "coverability_tree.h"
#include <stdlib.h>
#include <stdbool.h>

int* detect_omegas(int *state, tree_node_t *parent_node, int num_places) {
    // Check if all places are already omega
    bool all_omega = true;
    for (int p = 0; p < num_places; p++) {
        if (state[p] != OMEGA) {
            all_omega = false;
            break;
        }
    }

    if (all_omega) {
        return state;  // Nothing to do
    }

    // Track which places should be marked omega
    bool *mark_omega = calloc(num_places, sizeof(bool));
    if (!mark_omega) return state;

    // Traverse ancestors via parent pointers
    tree_node_t *ancestor = parent_node;

    while (ancestor != NULL) {
        marking_t *ancestor_marking = &ancestor->marking;

        bool is_covering = true;
        bool has_strictly_greater = false;

        // Check covering condition
        for (int p = 0; p < num_places; p++) {
            int current_tokens = state[p];
            int ancestor_tokens = ancestor_marking->tokens[p];

            if (ancestor_tokens == OMEGA) {
                if (current_tokens != OMEGA) {
                    is_covering = false;
                    break;
                }
            } else if (current_tokens == OMEGA) {
                has_strictly_greater = true;
            } else {
                if (current_tokens < ancestor_tokens) {
                    is_covering = false;
                    break;
                } else if (current_tokens > ancestor_tokens) {
                    has_strictly_greater = true;
                }
            }
        }

        // If covering and strictly greater, mark omega places
        if (is_covering && has_strictly_greater) {
            for (int p = 0; p < num_places; p++) {
                int current_tokens = state[p];
                int ancestor_tokens = ancestor_marking->tokens[p];

                if (current_tokens != OMEGA && ancestor_tokens != OMEGA &&
                    current_tokens > ancestor_tokens) {
                    mark_omega[p] = true;
                }
            }
        }

        ancestor = ancestor->parent;
    }

    // Apply omega markings
    for (int p = 0; p < num_places; p++) {
        if (mark_omega[p]) {
            state[p] = OMEGA;
        }
    }

    free(mark_omega);
    return state;
}
