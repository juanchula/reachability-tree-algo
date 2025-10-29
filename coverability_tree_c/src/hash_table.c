#include "coverability_tree.h"
#include <stdlib.h>
#include <string.h>

hash_table_t* create_hash_table(int capacity) {
    hash_table_t *table = malloc(sizeof(hash_table_t));
    if (!table) return NULL;

    table->buckets = calloc(capacity, sizeof(hash_entry_t*));
    if (!table->buckets) {
        free(table);
        return NULL;
    }

    table->capacity = capacity;
    table->size = 0;
    pthread_mutex_init(&table->mutex, NULL);

    return table;
}

void free_hash_table(hash_table_t *table) {
    if (!table) return;

    pthread_mutex_lock(&table->mutex);

    for (int i = 0; i < table->capacity; i++) {
        hash_entry_t *entry = table->buckets[i];
        while (entry) {
            hash_entry_t *next = entry->next;
            free(entry->marking_id);
            free(entry);
            entry = next;
        }
    }

    free(table->buckets);
    pthread_mutex_unlock(&table->mutex);
    pthread_mutex_destroy(&table->mutex);
    free(table);
}

bool hash_table_contains(hash_table_t *table, uint64_t hash) {
    pthread_mutex_lock(&table->mutex);

    int bucket = hash % table->capacity;
    hash_entry_t *entry = table->buckets[bucket];

    while (entry) {
        if (entry->hash == hash) {
            pthread_mutex_unlock(&table->mutex);
            return true;
        }
        entry = entry->next;
    }

    pthread_mutex_unlock(&table->mutex);
    return false;
}

bool hash_table_insert(hash_table_t *table, uint64_t hash, const char *marking_id) {
    pthread_mutex_lock(&table->mutex);

    int bucket = hash % table->capacity;
    hash_entry_t *entry = table->buckets[bucket];

    // Check if already exists
    while (entry) {
        if (entry->hash == hash) {
            pthread_mutex_unlock(&table->mutex);
            return false;  // Already exists
        }
        entry = entry->next;
    }

    // Insert new entry
    hash_entry_t *new_entry = malloc(sizeof(hash_entry_t));
    if (!new_entry) {
        pthread_mutex_unlock(&table->mutex);
        return false;
    }

    new_entry->hash = hash;
    new_entry->marking_id = strdup(marking_id);
    new_entry->next = table->buckets[bucket];
    table->buckets[bucket] = new_entry;
    table->size++;

    pthread_mutex_unlock(&table->mutex);
    return true;
}
