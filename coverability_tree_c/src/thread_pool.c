#include "coverability_tree.h"
#include <stdlib.h>
#include <pthread.h>
#include <stdbool.h>

// Work item in queue
typedef struct work_item {
    void (*func)(void*);
    void *arg;
    struct work_item *next;
} work_item_t;

// Thread pool structure
struct thread_pool {
    work_item_t *work_first;
    work_item_t *work_last;
    pthread_t *threads;
    pthread_mutex_t work_mutex;
    pthread_cond_t work_cond;
    pthread_cond_t working_cond;
    size_t working_cnt;
    size_t thread_cnt;
    bool stop;
};

static void* thread_pool_worker(void *arg) {
    thread_pool_t *pool = (thread_pool_t*)arg;

    while (true) {
        pthread_mutex_lock(&pool->work_mutex);

        // Wait for work to become available
        while (pool->work_first == NULL && !pool->stop) {
            pthread_cond_wait(&pool->work_cond, &pool->work_mutex);
        }

        // Exit if pool is stopping and no work remains
        if (pool->stop && pool->work_first == NULL) {
            pthread_mutex_unlock(&pool->work_mutex);
            break;
        }

        // Get work item
        work_item_t *item = pool->work_first;
        if (item != NULL) {
            pool->work_first = item->next;
            if (pool->work_first == NULL) {
                pool->work_last = NULL;
            }
            pool->working_cnt++;
        }

        pthread_mutex_unlock(&pool->work_mutex);

        // Execute work
        if (item != NULL) {
            item->func(item->arg);
            free(item);

            pthread_mutex_lock(&pool->work_mutex);
            pool->working_cnt--;
            if (pool->working_cnt == 0) {
                pthread_cond_signal(&pool->working_cond);
            }
            pthread_mutex_unlock(&pool->work_mutex);
        }
    }

    return NULL;
}

thread_pool_t* thread_pool_create(size_t num_threads) {
    if (num_threads == 0) {
        num_threads = 1;
    }

    thread_pool_t *pool = malloc(sizeof(thread_pool_t));
    if (pool == NULL) {
        return NULL;
    }

    pool->work_first = NULL;
    pool->work_last = NULL;
    pool->threads = calloc(num_threads, sizeof(pthread_t));
    pool->working_cnt = 0;
    pool->thread_cnt = num_threads;
    pool->stop = false;

    if (pool->threads == NULL) {
        free(pool);
        return NULL;
    }

    pthread_mutex_init(&pool->work_mutex, NULL);
    pthread_cond_init(&pool->work_cond, NULL);
    pthread_cond_init(&pool->working_cond, NULL);

    // Create worker threads
    for (size_t i = 0; i < num_threads; i++) {
        if (pthread_create(&pool->threads[i], NULL, thread_pool_worker, pool) != 0) {
            pthread_mutex_lock(&pool->work_mutex);
            pool->stop = true;
            pthread_cond_broadcast(&pool->work_cond);
            pthread_mutex_unlock(&pool->work_mutex);

            for (size_t j = 0; j < i; j++) {
                pthread_join(pool->threads[j], NULL);
            }

            pthread_mutex_destroy(&pool->work_mutex);
            pthread_cond_destroy(&pool->work_cond);
            pthread_cond_destroy(&pool->working_cond);
            free(pool->threads);
            free(pool);
            return NULL;
        }
    }

    return pool;
}

void thread_pool_add_work(thread_pool_t *pool, void (*func)(void*), void *arg) {
    if (pool == NULL || func == NULL) {
        return;
    }

    work_item_t *item = malloc(sizeof(work_item_t));
    if (item == NULL) {
        return;
    }

    item->func = func;
    item->arg = arg;
    item->next = NULL;

    pthread_mutex_lock(&pool->work_mutex);

    if (pool->work_last == NULL) {
        pool->work_first = item;
        pool->work_last = item;
    } else {
        pool->work_last->next = item;
        pool->work_last = item;
    }

    pthread_cond_broadcast(&pool->work_cond);
    pthread_mutex_unlock(&pool->work_mutex);
}

void thread_pool_wait(thread_pool_t *pool) {
    if (pool == NULL) {
        return;
    }

    pthread_mutex_lock(&pool->work_mutex);

    while (pool->work_first != NULL || pool->working_cnt != 0) {
        pthread_cond_wait(&pool->working_cond, &pool->work_mutex);
    }

    pthread_mutex_unlock(&pool->work_mutex);
}

void thread_pool_destroy(thread_pool_t *pool) {
    if (pool == NULL) {
        return;
    }

    pthread_mutex_lock(&pool->work_mutex);
    pool->stop = true;
    pthread_cond_broadcast(&pool->work_cond);
    pthread_mutex_unlock(&pool->work_mutex);

    thread_pool_wait(pool);

    for (size_t i = 0; i < pool->thread_cnt; i++) {
        pthread_join(pool->threads[i], NULL);
    }

    // Clean up remaining work
    work_item_t *item = pool->work_first;
    while (item != NULL) {
        work_item_t *next = item->next;
        free(item);
        item = next;
    }

    pthread_mutex_destroy(&pool->work_mutex);
    pthread_cond_destroy(&pool->work_cond);
    pthread_cond_destroy(&pool->working_cond);

    free(pool->threads);
    free(pool);
}
