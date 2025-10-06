#!/bin/bash

# Benchmark script for Coverability Tree Algorithm
# Tests different thread counts and reports average execution time and standard deviation

set -e

# Check arguments
if [ $# -lt 1 ]; then
    echo "Usage: $0 <net_file.json> [iterations] [max_threads]"
    echo "Example: $0 nets/net_2.json 10 16"
    exit 1
fi

NET_FILE="$1"
ITERATIONS="${2:-10}"
MAX_THREADS="${3:-16}"

# Validate net file exists
if [ ! -f "$NET_FILE" ]; then
    echo "Error: File '$NET_FILE' not found"
    exit 1
fi

# Ensure compilation
echo "Compiling CoverabilityTreeAlgorithm..."
mkdir -p bin
javac -cp "lib/*" -d bin src/CoverabilityTreeAlgorithm.java 2>/dev/null || {
    echo "Compilation failed"
    exit 1
}

echo "=========================================="
echo "Benchmark: $NET_FILE"
echo "Iterations per configuration: $ITERATIONS"
echo "Max threads: $MAX_THREADS"
echo "=========================================="
echo ""

# Calculate statistics
calculate_stats() {
    local times=("$@")
    local sum=0
    local count=${#times[@]}

    # Calculate mean
    for time in "${times[@]}"; do
        sum=$(echo "$sum + $time" | bc -l)
    done
    local mean=$(echo "scale=2; $sum / $count" | bc -l)

    # Calculate variance and std dev
    local variance=0
    for time in "${times[@]}"; do
        local diff=$(echo "$time - $mean" | bc -l)
        local sq=$(echo "$diff * $diff" | bc -l)
        variance=$(echo "$variance + $sq" | bc -l)
    done
    variance=$(echo "scale=4; $variance / $count" | bc -l)
    local stddev=$(echo "scale=2; sqrt($variance)" | bc -l)

    echo "$mean $stddev"
}

# Header
printf "%-10s %-15s %-15s\n" "Threads" "Avg Time (ms)" "Std Dev (ms)"
printf "%-10s %-15s %-15s\n" "-------" "--------------" "-------------"

# Test different thread counts
for num_threads in 1 2 4 8 12 16; do
    if [ $num_threads -gt $MAX_THREADS ]; then
        break
    fi

    times=()

    # Run iterations
    for i in $(seq 1 $ITERATIONS); do
        # Capture output and extract execution time
        output=$(java -cp "bin:lib/*" CoverabilityTreeAlgorithm "$NET_FILE" $num_threads 2>&1)

        # Extract time in milliseconds from "Tiempo de ejecución: X ms"
        time=$(echo "$output" | grep -oP 'Tiempo de ejecución: \K[0-9]+' || echo "0")

        if [ "$time" == "0" ]; then
            echo "Error extracting execution time for iteration $i with $num_threads threads"
            exit 1
        fi

        times+=($time)
    done

    # Calculate statistics
    stats=$(calculate_stats "${times[@]}")
    avg=$(echo $stats | cut -d' ' -f1)
    stddev=$(echo $stats | cut -d' ' -f2)

    printf "%-10s %-15s %-15s\n" "$num_threads" "$avg" "$stddev"
done

echo ""
echo "Benchmark completed successfully!"
