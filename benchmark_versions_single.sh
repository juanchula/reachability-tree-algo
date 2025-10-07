#!/bin/bash

# Benchmark all algorithm versions with net_3_omega.json
# Tests each version with 1, 2, and 4 threads, 1 run each

NET="nets/net_3_omega.json"
VERSIONS=("v1_Od2_string" "v2_Od_string" "v3_parent_pointer_instrumented" "v4_parent_pointer_uninstrumented")
THREADS=(1 2 4)

echo "=== Benchmark Results for net_3_omega.json (146,930 nodes) ==="
echo "Date: $(date)"
echo ""

for version in "${VERSIONS[@]}"; do
    echo "======================================"
    echo "Version: $version"
    echo "======================================"

    for threads in "${THREADS[@]}"; do
        echo -n "$threads threads: "
        
        # Run and extract time
        time_ms=$(java -Xmx4g -cp "bin:lib/*" "CoverabilityTreeAlgorithm_$version" "$NET" "$threads" 2>&1 | grep "Tiempo de ejecución:" | awk '{print $4}')
        
        echo "$time_ms ms"
        
        # Sleep between runs
        sleep 3
    done
    
    echo ""
done

echo "Benchmark complete!"
