# Benchmark Script

## Overview

The `benchmark.sh` script measures the performance of the Coverability Tree Algorithm with different thread pool sizes. It runs multiple iterations for each configuration and calculates average execution time and standard deviation.

## Usage

```bash
./benchmark.sh <net_file.json> [iterations] [max_threads]
```

### Arguments

- `net_file.json`: Path to the Petri net JSON file (required)
- `iterations`: Number of runs per thread configuration (default: 10)
- `max_threads`: Maximum number of threads to test (default: 16)

### Examples

```bash
# Basic usage with defaults (10 iterations, up to 16 threads)
./benchmark.sh nets/net_2.json

# Custom iterations
./benchmark.sh nets/net_2.json 20

# Custom iterations and max threads
./benchmark.sh nets/net_3_omega.json 15 8
```

## Output

The script tests thread counts: 1, 2, 4, 8, 12, 16 (up to max_threads) and displays:

- **Threads**: Number of threads in the pool
- **Avg Time (ms)**: Mean execution time across all iterations
- **Std Dev (ms)**: Standard deviation of execution times

### Example Output

```
==========================================
Benchmark: nets/net_2.json
Iterations per configuration: 10
Max threads: 16
==========================================

Threads    Avg Time (ms)   Std Dev (ms)
-------    --------------  -------------
1          1205.40         15.23
2          687.80          8.95
4          412.30          12.47
8          398.60          18.92
12         405.20          21.34
16         410.50          19.87

Benchmark completed successfully!
```

## Thread Count Modification

The Java implementation now accepts an optional second argument for thread count:

```bash
# Run with specific thread count
java -cp "bin:lib/*" CoverabilityTreeAlgorithm nets/net_1.json 4

# Run with default (cores × 2)
java -cp "bin:lib/*" CoverabilityTreeAlgorithm nets/net_1.json
```

## Requirements

- `bc` - Command-line calculator (for statistics)
- `grep` with PCRE support (`-P` flag)
- Compiled Java classes in `bin/` directory
- Jackson JARs in `lib/` directory

## Notes

- The script automatically compiles the Java code before running
- Each iteration runs with a fresh JVM instance
- Times are extracted from console output ("Tiempo de ejecución: X ms")
- Standard deviation helps identify performance consistency
