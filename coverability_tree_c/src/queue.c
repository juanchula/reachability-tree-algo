#include "coverability_tree.h"
#include <stdlib.h>
#include <string.h>

work_queue_t* create_queue() {
    work_queue_t *q = malloc(sizeof(work_queue_t));
    if (!q) return NULL;

    q->head = NULL;
    q->tail = NULL;
    q->size = 0;
    pthread_mutex_init(&q->mutex, NULL);

    return q;
}

void free_queue(work_queue_t *queue) {
    if (!queue) return;

    pthread_mutex_lock(&queue->mutex);

    queue_node_t *current = queue->head;
    while (current) {
        queue_node_t *next = current->next;
        // Don't free tree_node - it's owned by the tree
        free(current);
        current = next;
    }

    pthread_mutex_unlock(&queue->mutex);
    pthread_mutex_destroy(&queue->mutex);
    free(queue);
}

void enqueue(work_queue_t *queue, tree_node_t *tree_node) {
    queue_node_t *node = malloc(sizeof(queue_node_t));
    if (!node) return;

    node->tree_node = tree_node;
    node->next = NULL;

    pthread_mutex_lock(&queue->mutex);

    if (queue->tail) {
        queue->tail->next = node;
    } else {
        queue->head = node;
    }
    queue->tail = node;
    queue->size++;

    pthread_mutex_unlock(&queue->mutex);
}

tree_node_t* dequeue(work_queue_t *queue) {
    tree_node_t *result = NULL;

    pthread_mutex_lock(&queue->mutex);

    if (!queue->head) {
        pthread_mutex_unlock(&queue->mutex);
        return result;
    }

    queue_node_t *node = queue->head;
    result = node->tree_node;
    queue->head = node->next;

    if (!queue->head) {
        queue->tail = NULL;
    }

    queue->size--;
    free(node);

    pthread_mutex_unlock(&queue->mutex);
    return result;
}

bool queue_empty(work_queue_t *queue) {
    pthread_mutex_lock(&queue->mutex);
    bool empty = (queue->head == NULL);
    pthread_mutex_unlock(&queue->mutex);
    return empty;
}

int queue_size(work_queue_t *queue) {
    pthread_mutex_lock(&queue->mutex);
    int size = queue->size;
    pthread_mutex_unlock(&queue->mutex);
    return size;
}

batch_t* dequeue_batch(work_queue_t *queue, int batch_size) {
    batch_t *batch = malloc(sizeof(batch_t));
    if (!batch) return NULL;

    batch->nodes = malloc(batch_size * sizeof(tree_node_t*));
    if (!batch->nodes) {
        free(batch);
        return NULL;
    }

    batch->count = 0;

    pthread_mutex_lock(&queue->mutex);

    while (batch->count < batch_size && queue->head) {
        queue_node_t *node = queue->head;
        batch->nodes[batch->count] = node->tree_node;
        batch->count++;

        queue->head = node->next;
        if (!queue->head) {
            queue->tail = NULL;
        }
        queue->size--;
        free(node);
    }

    pthread_mutex_unlock(&queue->mutex);

    return batch;
}

void free_batch(batch_t *batch) {
    if (!batch) return;
    free(batch->nodes);
    free(batch);
}
