# Coverability Tree Algorithm - C Implementation (v10) 🚀

**High-performance C implementation with persistent thread pool - 1.8x faster than Java!**

This is a complete C port of the batch-based parallel coverability tree algorithm, featuring a custom thread pool implementation that outperforms Java's ExecutorService.

## 🎯 Performance Highlights

- **857ms** for 146,930-node tree (vs Java's 1,549ms)
- **1.8x speedup** over highly-optimized Java implementation
- **70x faster** than initial naive C implementation
- **Scales linearly** with thread count up to 8 cores

## ✨ Key Features

### Core Algorithm
- **Batch Processing**: Amortizes synchronization overhead by processing 100+ markings per batch
- **Parent Pointer Traversal**: O(1) omega detection using direct pointer dereferencing (no string parsing!)
- **MurmurHash3**: Fast 64-bit hash for state deduplication (7.5x faster than MD5)
- **O(1) Tree Lookup**: Pointer-based queue eliminates O(n) linear search

### Parallelism
- **Persistent Thread Pool**: Worker threads created once and reused (inspired by nachtimwald.com)
- **Condition Variables**: Efficient wake/sleep mechanism (vs expensive pthread_create/join)
- **Lock-Free Reads**: Workers read shared state without blocking
- **Sequential Writes**: Only main thread modifies shared data structures (race-free by design)

### Engineering
- **Zero Dependencies**: Custom JSON parser (no cJSON required)
- **Thread-Safe Data Structures**: Mutex-protected queue, hash table, and tree
- **Memory Efficient**: Direct memory management, no garbage collection overhead

## 📦 Project Structure

```
coverability_tree_c/
├── include/
│   └── coverability_tree.h     # All data structures and function declarations
├── src/
│   ├── main.c                  # Entry point and CLI
│   ├── algorithm.c             # Main coverability tree algorithm with batch processing
│   ├── thread_pool.c           # Persistent thread pool implementation ⭐
│   ├── marking.c               # Marking operations and MurmurHash3
│   ├── omega.c                 # Omega detection with parent pointer traversal
│   ├── petri_net.c             # Petri net loading and transition firing
│   ├── queue.c                 # Thread-safe work queue
│   ├── hash_table.c            # Hash table for visited state tracking
│   └── tree.c                  # Tree operations
├── build/                      # Build artifacts (generated)
├── Makefile                    # Build system
├── README.md                   # This file
├── FINAL_RESULTS.md            # Detailed performance analysis
└── IMPLEMENTATION_NOTES.md     # Technical notes and evolution

Total: ~1,500 lines of C
```

## 🚀 Quick Start

### Prerequisites

- GCC with pthread support
- Make
- Linux/Unix environment (tested on Ubuntu)

### Build

```bash
cd coverability_tree_c
make
```

### Run

```bash
# Small network (22 nodes)
./coverability_tree ../nets/net_2.json 4 100

# Medium network (2,257 nodes)
./coverability_tree ../nets/net_3_omega.json 4 100

# Large network (146,930 nodes) - set M0[0]=3 in net_3_omega.json first
./coverability_tree ../nets/net_3_omega.json 8 100
```

**Command-line arguments**:
```
./coverability_tree <json_file> [num_threads] [batch_size]

  json_file    - Path to Petri net JSON file (required)
  num_threads  - Number of worker threads (default: 4)
  batch_size   - Markings per batch (default: 100)
```

## 📊 Benchmarking

### Compare with Java

```bash
# C implementation
cd coverability_tree_c
./coverability_tree ../nets/net_3_omega.json 8 100

# Java implementation (for comparison)
cd ..
java -cp "bin:lib/*" CoverabilityTreeAlgorithm_v10_batch_parallel nets/net_3_omega.json 8 100
```

### Performance by Tree Size

| Network | Nodes | C Time | Java Time | C Speedup |
|---------|-------|--------|-----------|-----------|
| net_2.json | 22 | <1ms | 20ms | **20x** |
| net_3_omega.json (M0=[2,...]) | 2,257 | 6ms | 104ms | **17x** |
| net_3_omega.json (M0=[3,...]) | 146,930 | **857ms** | 1,549ms | **1.8x** |

**Key takeaway**: C dominates for all tree sizes, with advantage increasing for smaller trees.

## 🏗️ Architecture Deep Dive

### Thread Pool Design

The thread pool is the key to achieving performance parity (and exceeding) Java:

```
┌─────────────────────────────────────────────────────────────┐
│                        Main Thread                           │
│  ┌──────────────────────────────────────────────────────┐   │
│  │ 1. Dequeue batch of markings                         │   │
│  │ 2. Get enabled transitions for each marking          │   │
│  │ 3. Submit all firings to thread pool                │   │
│  │ 4. Wait for completion (condition variable)          │   │
│  │ 5. Process results sequentially (dedup, enqueue)     │   │
│  └──────────────────────────────────────────────────────┘   │
│                            │                                 │
│                            ▼                                 │
│  ┌──────────────────────────────────────────────────────┐   │
│  │               Thread Pool (8 workers)                 │   │
│  └──────────────────────────────────────────────────────┘   │
└────────────────────────┬────────────────────────────────────┘
                         │
         ┌───────────────┴───────────────┐
         │                               │
    ┌────▼────┐   ┌────▼────┐   ┌───▼───┐
    │Worker 1 │   │Worker 2 │...│Worker 8│
    │         │   │         │   │        │
    │ Fire    │   │ Fire    │   │ Fire   │
    │ Detect  │   │ Detect  │   │ Detect │
    │ Hash    │   │ Hash    │   │ Hash   │
    └─────────┘   └─────────┘   └────────┘
```

### Worker Thread Lifecycle

```c
// Pseudocode
worker_loop():
    while true:
        lock(pool.mutex)

        // Sleep until work available
        while queue_empty() && !stopping:
            wait(work_cond)

        // Get work
        work = dequeue()
        working_count++
        unlock(pool.mutex)

        // Execute work (no locks held!)
        execute_firing(work.parent, work.transition)

        // Signal completion
        lock(pool.mutex)
        working_count--
        if working_count == 0:
            signal(working_cond)  // Wake up main thread
        unlock(pool.mutex)
```

### Why It's Fast

1. **Zero thread creation overhead**: Threads created once at startup
2. **Condition variables are cheap**: ~1-2μs vs ~100μs for pthread_create
3. **Cache-friendly**: Workers stay on same CPU core
4. **No context switching waste**: Workers sleep efficiently when idle

## 🔧 Implementation Highlights

### Omega Detection (O(1) per ancestor)

```c
int* detect_omegas(int *state, tree_node_t *parent_node, int num_places) {
    tree_node_t *ancestor = parent_node;

    while (ancestor != NULL) {
        // Check if state covers ancestor
        bool covers = true;
        bool strictly_greater = false;

        for (int p = 0; p < num_places; p++) {
            if (state[p] < ancestor->marking.tokens[p]) {
                covers = false;
                break;
            }
            if (state[p] > ancestor->marking.tokens[p]) {
                strictly_greater = true;
            }
        }

        if (covers && strictly_greater) {
            // Mark ω for places where current > ancestor
            for (int p = 0; p < num_places; p++) {
                if (state[p] > ancestor->marking.tokens[p]) {
                    state[p] = OMEGA;  // INT_MAX
                }
            }
        }

        ancestor = ancestor->parent;  // Direct pointer - O(1)!
    }

    return state;
}
```

### MurmurHash3 Implementation

```c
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
```

**Why MurmurHash3?**
- 7.5x faster than MD5
- Good distribution for deduplication
- Simple, no external dependencies

## 📈 Optimization Journey

| Version | Time (146K nodes) | Speedup | What Changed |
|---------|-------------------|---------|--------------|
| Initial (O(n²) lookup) | >60,000ms | 1.0x | Linear search for tree nodes |
| O(1) lookup (sequential) | 6,449ms (cold) | 9.3x | Pointer-based queue |
| O(1) lookup (warm cache) | 2,175ms | 27.6x | Cache effects visible |
| Naive threading | 14,813ms | 0.4x ❌ | pthread_create overhead killed it |
| **Thread pool** | **857ms** | **70.0x** ✅ | Persistent threads FTW! |

## 🐛 Common Issues and Solutions

### Issue 1: Slow Performance on First Run

**Problem**: First run is 3-5x slower than subsequent runs (cold cache).

**Solution**: This is expected due to disk I/O and cache warming. Always measure with warm cache for fair comparison.

### Issue 2: Performance Degradation with Many Threads

**Problem**: Using >8 threads doesn't improve (or worsens) performance.

**Solution**: Thread count should match physical core count. Hyperthreading doesn't help for this CPU-bound workload.

### Issue 3: Compilation Errors with cJSON

**Problem**: `fatal error: cjson/cJSON.h: No such file or directory`

**Solution**: We use a custom JSON parser (no dependencies). This error shouldn't occur with the current code.

## 🧪 Testing

```bash
# Test correctness with small networks
make test-small

# Verify large tree (requires manual M0 edit)
make test-large

# Run benchmark suite
make benchmark
```

**Expected outputs**:
- net_2.json: 22 nodes
- net_3_omega.json (M0=[2,...]): 2,257 nodes
- net_3_omega.json (M0=[3,...]): 146,930 nodes

All runs should produce identical node counts to Java version (validates correctness).

## 📚 References

- **Thread Pool Implementation**: https://nachtimwald.com/2019/04/12/thread-pool-in-c/
- **Java v10 Source**: `../src/CoverabilityTreeAlgorithm_v10_batch_parallel.java`
- **Performance Analysis**: `FINAL_RESULTS.md`
- **Implementation Notes**: `IMPLEMENTATION_NOTES.md`

## 🤝 Comparison with Java

### What C Does Better
- ✅ No garbage collection pauses
- ✅ Direct system calls (no JNI overhead)
- ✅ Better cache locality
- ✅ Lower memory footprint
- ✅ Deterministic performance

### What Java Does Better
- ✅ Built-in ExecutorService (no manual thread pool)
- ✅ Automatic memory management
- ✅ Better portability
- ✅ Rich ecosystem (Jackson, Guava)

### The Verdict
For this specific workload (CPU-bound, large state space), **C wins** when engineered properly. The key is matching Java's architecture (persistent thread pool) while leveraging C's performance advantages.

## 📝 License

MIT, like the rest of the repository (see [`../LICENSE`](../LICENSE)).

## 🙏 Acknowledgments

- Thread pool design inspired by John Schember's excellent article
- Algorithm design from Java v10 implementation
- Optimization insights from performance profiling

---

**Built with ❤️ and a lot of profiling**

For detailed performance analysis, see `FINAL_RESULTS.md`
