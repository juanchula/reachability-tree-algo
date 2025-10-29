#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <ctype.h>
#include "coverability_tree.h"

// Simple JSON parser for Petri net format
// This is a minimal parser that handles only our specific JSON structure

static char* read_file(const char *filename, long *size) {
    FILE *file = fopen(filename, "r");
    if (!file) return NULL;

    fseek(file, 0, SEEK_END);
    *size = ftell(file);
    fseek(file, 0, SEEK_SET);

    char *buffer = malloc(*size + 1);
    if (!buffer) {
        fclose(file);
        return NULL;
    }

    fread(buffer, 1, *size, file);
    buffer[*size] = '\0';
    fclose(file);

    return buffer;
}

static char* skip_whitespace(char *p) {
    while (*p && isspace(*p)) p++;
    return p;
}

static char* find_key(char *json, const char *key) {
    char search[256];
    snprintf(search, sizeof(search), "\"%s\"", key);

    char *p = strstr(json, search);
    if (!p) return NULL;

    p += strlen(search);
    p = skip_whitespace(p);

    if (*p == ':') {
        p++;
        p = skip_whitespace(p);
    }

    return p;
}

static int parse_array_size(char *p) {
    if (*p != '[') return 0;

    int count = 0;
    int depth = 0;

    while (*p) {
        if (*p == '[') {
            depth++;
            if (depth == 1) count++;
        } else if (*p == ']') {
            depth--;
            if (depth == 0) break;
        } else if (*p == ',' && depth == 1) {
            count++;
        }
        p++;
    }

    return count;
}

static int* parse_int_array(char *p, int *size) {
    if (*p != '[') return NULL;
    p++;

    *size = 0;
    int capacity = 16;
    int *array = malloc(capacity * sizeof(int));
    if (!array) return NULL;

    while (*p) {
        p = skip_whitespace(p);

        if (*p == ']') break;
        if (*p == ',') {
            p++;
            continue;
        }

        if (isdigit(*p) || *p == '-') {
            array[*size] = atoi(p);
            (*size)++;

            if (*size >= capacity) {
                capacity *= 2;
                int *new_array = realloc(array, capacity * sizeof(int));
                if (!new_array) {
                    free(array);
                    return NULL;
                }
                array = new_array;
            }

            // Skip number
            if (*p == '-') p++;
            while (isdigit(*p)) p++;
        } else {
            p++;
        }
    }

    return array;
}

static int** parse_2d_array(char *p, int *rows, int *cols) {
    if (*p != '[') return NULL;
    p++;

    *rows = 0;
    int capacity = 16;
    int **matrix = malloc(capacity * sizeof(int*));
    if (!matrix) return NULL;

    *cols = 0;

    while (*p) {
        p = skip_whitespace(p);

        if (*p == ']') break;
        if (*p == ',') {
            p++;
            continue;
        }

        if (*p == '[') {
            int row_size;
            int *row = parse_int_array(p, &row_size);
            if (!row) {
                for (int i = 0; i < *rows; i++) free(matrix[i]);
                free(matrix);
                return NULL;
            }

            if (*cols == 0) *cols = row_size;

            matrix[*rows] = row;
            (*rows)++;

            if (*rows >= capacity) {
                capacity *= 2;
                int **new_matrix = realloc(matrix, capacity * sizeof(int*));
                if (!new_matrix) {
                    for (int i = 0; i < *rows; i++) free(matrix[i]);
                    free(matrix);
                    return NULL;
                }
                matrix = new_matrix;
            }

            // Skip to end of array
            int depth = 1;
            p++;
            while (*p && depth > 0) {
                if (*p == '[') depth++;
                if (*p == ']') depth--;
                p++;
            }
        } else {
            p++;
        }
    }

    return matrix;
}

petri_net_t* load_petri_net(const char *filename) {
    long size;
    char *json = read_file(filename, &size);
    if (!json) {
        fprintf(stderr, "Error: Cannot read file '%s'\n", filename);
        return NULL;
    }

    petri_net_t *net = malloc(sizeof(petri_net_t));
    if (!net) {
        free(json);
        return NULL;
    }

    // Parse M0
    char *m0_start = find_key(json, "M0");
    if (!m0_start) {
        fprintf(stderr, "Error: M0 not found\n");
        free(json);
        free(net);
        return NULL;
    }

    int m0_size;
    net->M0 = parse_int_array(m0_start, &m0_size);
    if (!net->M0) {
        fprintf(stderr, "Error: Failed to parse M0\n");
        free(json);
        free(net);
        return NULL;
    }
    net->num_places = m0_size;

    // Parse I_minus
    char *i_minus_start = find_key(json, "I_minus");
    if (!i_minus_start) {
        fprintf(stderr, "Error: I_minus not found\n");
        free(net->M0);
        free(json);
        free(net);
        return NULL;
    }

    int rows, cols;
    net->i_minus = parse_2d_array(i_minus_start, &rows, &cols);
    if (!net->i_minus) {
        fprintf(stderr, "Error: Failed to parse I_minus\n");
        free(net->M0);
        free(json);
        free(net);
        return NULL;
    }
    net->num_transitions = cols;

    // Parse I_plus
    char *i_plus_start = find_key(json, "I_plus");
    if (!i_plus_start) {
        fprintf(stderr, "Error: I_plus not found\n");
        for (int i = 0; i < rows; i++) free(net->i_minus[i]);
        free(net->i_minus);
        free(net->M0);
        free(json);
        free(net);
        return NULL;
    }

    net->i_plus = parse_2d_array(i_plus_start, &rows, &cols);
    if (!net->i_plus) {
        fprintf(stderr, "Error: Failed to parse I_plus\n");
        for (int i = 0; i < rows; i++) free(net->i_minus[i]);
        free(net->i_minus);
        free(net->M0);
        free(json);
        free(net);
        return NULL;
    }

    // Create transition structures
    net->transitions = malloc(net->num_transitions * sizeof(transition_t));
    if (!net->transitions) {
        for (int i = 0; i < rows; i++) {
            free(net->i_minus[i]);
            free(net->i_plus[i]);
        }
        free(net->i_minus);
        free(net->i_plus);
        free(net->M0);
        free(json);
        free(net);
        return NULL;
    }

    for (int t = 0; t < net->num_transitions; t++) {
        net->transitions[t].id = t;
        net->transitions[t].i_minus = malloc(net->num_places * sizeof(int));
        net->transitions[t].i_plus = malloc(net->num_places * sizeof(int));

        if (!net->transitions[t].i_minus || !net->transitions[t].i_plus) {
            for (int i = 0; i < t; i++) {
                free(net->transitions[i].i_minus);
                free(net->transitions[i].i_plus);
            }
            free(net->transitions);
            for (int i = 0; i < rows; i++) {
                free(net->i_minus[i]);
                free(net->i_plus[i]);
            }
            free(net->i_minus);
            free(net->i_plus);
            free(net->M0);
            free(json);
            free(net);
            return NULL;
        }

        // Copy column t from matrices to transition
        for (int p = 0; p < net->num_places; p++) {
            net->transitions[t].i_minus[p] = net->i_minus[p][t];
            net->transitions[t].i_plus[p] = net->i_plus[p][t];
        }
    }

    free(json);
    return net;
}

void free_petri_net(petri_net_t *net) {
    if (!net) return;

    free(net->M0);

    for (int i = 0; i < net->num_places; i++) {
        free(net->i_minus[i]);
        free(net->i_plus[i]);
    }
    free(net->i_minus);
    free(net->i_plus);

    for (int t = 0; t < net->num_transitions; t++) {
        free(net->transitions[t].i_minus);
        free(net->transitions[t].i_plus);
    }
    free(net->transitions);

    free(net);
}

bool is_enabled(const transition_t *trans, const marking_t *marking, int num_places) {
    for (int p = 0; p < num_places; p++) {
        int required = trans->i_minus[p];
        int available = marking->tokens[p];

        if (required > 0) {
            if (available == OMEGA) {
                continue;  // Omega has infinite tokens
            }
            if (available < required) {
                return false;
            }
        }
    }
    return true;
}

int* fire_transition(const transition_t *trans, const marking_t *marking, int num_places) {
    int *new_tokens = malloc(num_places * sizeof(int));
    if (!new_tokens) return NULL;

    for (int p = 0; p < num_places; p++) {
        int current = marking->tokens[p];
        int consumed = trans->i_minus[p];
        int produced = trans->i_plus[p];

        if (current == OMEGA) {
            new_tokens[p] = OMEGA;
        } else {
            new_tokens[p] = current - consumed + produced;
        }
    }

    return new_tokens;
}

int* get_enabled_transitions(const petri_net_t *net, const marking_t *marking, int *count) {
    int *enabled = malloc(net->num_transitions * sizeof(int));
    if (!enabled) {
        *count = 0;
        return NULL;
    }

    *count = 0;
    for (int t = 0; t < net->num_transitions; t++) {
        if (is_enabled(&net->transitions[t], marking, net->num_places)) {
            enabled[(*count)++] = t;
        }
    }

    return enabled;
}
