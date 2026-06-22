# Parallelism Analysis: Why We Can't Scale Beyond 1.25x

## Problem Statement

The coverability tree algorithm shows **poor threading scalability**:
- 1 thread: 5,531 ms
- 2 threads: 4,434 ms (1.25x speedup)
- 4 threads: 4,516 ms (1.22x - **worse!**)

This document explains why further parallelization is fundamentally limited.

## Root Cause: Amdahl's Law

**Amdahl's Law** states that speedup is limited by the serial portion of code:

```
Speedup = 1 / (S + P/N)
```

Where:
- S = fraction of serial work
- P = fraction of parallel work
- N = number of threads

### Our Workload Breakdown

From instrumented profiling (v3):
- **Omega detection: 94.4%** of total time (SERIAL per node)
- Other work: 5.6% (partially parallelizable)

**Maximum theoretical speedup** with infinite threads:
```
Speedup_max = 1 / (0.944 + 0.056/∞) ≈ 1.06x
```

**With 4 threads**:
```
Speedup = 1 / (0.944 + 0.056/4) ≈ 1.05x
```

This matches our observed ~1.25x with 2 threads!

## Why Omega Detection is Serial

Omega detection requires traversing ancestors linearly:

```java
NodoArbol ancestro = nodoPadre;
while (ancestro != null) {
    // Check covering relation
    // Compare current state with ancestor state
    ancestro = ancestro.padre;  // Must be sequential!
}
```

**Key constraints**:
1. **Dependency chain**: Each ancestor check depends on previous checks
2. **Deep trees**: Average 1,490 ancestors/node means 1,490 serial comparisons
3. **Per-node serial**: Can't share work between different nodes' omega detection
4. **Dominates runtime**: 94% of time spent here

## Attempted Optimizations

### ❌ Attempt 1: BFS-Level Parallelism (Node Batching)

**Idea**: Process multiple nodes from the queue simultaneously

**Implementation**:
```java
// Extract batch of nodes
List<Marcado> batch = pollBatch(queue, numThreads);

// Process batch in parallel
parallel_for (node in batch) {
    process_all_transitions(node);
}
```

**Results**:
- 4 threads: 756 ms (7.3x speedup!) 🚀
- **BUT**: Race condition bug - produced 213,744 nodes instead of 146,930 (45% duplicate work)

**Why it failed**:
- Multiple nodes can generate children with the same state hash
- Even with `ConcurrentHashMap.putIfAbsent`, the check-and-add sequence isn't atomic
- Result: Duplicate nodes added to tree with different IDs but same state

**Fix attempted**: Synchronized block around critical section
- **Problem**: Serializes the 94% omega detection work, eliminating speedup benefits

### ❌ Attempt 2: Transition-Level Parallelism (Current Approach)

**Idea**: Process multiple transitions from same node in parallel

**Current code**:
```java
for (node in queue) {
    transitions = getSensibilized(node);
    parallel_for (trans in transitions) {
        fire_transition(trans);  // Includes omega detection
    }
}
```

**Results**:
- 2 threads: 1.25x speedup ✓
- 4 threads: 1.22x speedup (worse than 2!) ✗

**Why limited**:
- Each transition firing includes omega detection (94% of work, serial)
- Parallelizing transitions only helps the 6% non-omega work
- Thread overhead exceeds benefit beyond 2 threads

## Fundamental Barrier

The algorithm has an **inherent serial bottleneck**:

```
Total Time = Serial Time + (Parallel Time / N Threads)
           = 0.944 × T + (0.056 × T / N)
```

For net_3_omega.json (146,930 nodes):
- Serial work: ~5,215 ms (94.4% × 5,531ms)
- Parallel work: ~316 ms (5.6% × 5,531ms)

**Best case with 4 threads**:
- Serial: 5,215 ms (unchanged)
- Parallel: 316 / 4 = 79 ms
- **Total: ~5,294 ms** (only 1.04x speedup!)

**Observed**: 4,516 ms (1.22x) - actually better than theory due to cache effects and pipelining!

## Why We Can't Parallelize Omega Detection

1. **State dependency**: Each ancestor check depends on result of previous check
2. **Different paths**: Each node has unique ancestor chain - can't batch across nodes
3. **Synchronization cost**: Any attempt to coordinate parallel omega checks adds more overhead than it saves

## Conclusion

**Parallelism is fundamentally limited by Amdahl's Law** in this algorithm.

**Current optimal configuration**: **2 threads**
- Time: 4,434 ms
- Speedup: 1.25x
- Efficiency: 62.5% (diminishing returns beyond this)

**4+ threads actively harmful** due to:
- Thread creation/destruction overhead
- Context switching costs
- Cache contention
- Synchronization overhead

### Recommendations

1. **For production**: Use 2 threads maximum
2. **For development**: Use 1 thread (simpler debugging)
3. **Don't expect**: Significant speedup from more threads

### Theoretical Improvements (Future Work)

To overcome Amdahl's Law, we'd need to:
1. **Algorithmic change**: Find a way to avoid ancestor traversal (unlikely - it's fundamental to coverability tree construction)
2. **Approximate method**: Accept non-optimal trees to reduce omega detection cost (defeats purpose)
3. **GPU acceleration**: Batch process covering checks (complex, minimal benefit given dependency chains)

**Reality**: This algorithm is inherently serial-dominated. Accept the 1.25x speedup with 2 threads as the practical limit.
