# Makefile for Coverability Tree Algorithm (C Implementation)

CC = gcc
CFLAGS = -Wall -Wextra -O3 -pthread -I./include -I/usr/include
LDFLAGS = -pthread -lm

# Directories
SRC_DIR = src
INC_DIR = include
BUILD_DIR = build

# Source files
SOURCES = $(wildcard $(SRC_DIR)/*.c)
OBJECTS = $(SOURCES:$(SRC_DIR)/%.c=$(BUILD_DIR)/%.o)

# Target executable
TARGET = coverability_tree

# Default target
all: $(BUILD_DIR) $(TARGET)

# Create build directory
$(BUILD_DIR):
	mkdir -p $(BUILD_DIR)

# Link object files
$(TARGET): $(OBJECTS)
	$(CC) $(OBJECTS) -o $@ $(LDFLAGS)
	@echo "Build complete: $(TARGET)"

# Compile source files
$(BUILD_DIR)/%.o: $(SRC_DIR)/%.c
	$(CC) $(CFLAGS) -c $< -o $@

# Sonda que imprime el árbol completo (mismo algoritmo, sin main.c)
ARBOL = v4c_arbol
arbol: $(BUILD_DIR) $(filter-out $(BUILD_DIR)/main.o,$(OBJECTS))
	$(CC) $(CFLAGS) $(filter-out $(BUILD_DIR)/main.o,$(OBJECTS)) tools/v4c_arbol.c -o $(ARBOL) $(LDFLAGS)
	@echo "Build complete: $(ARBOL)"

# Clean build artifacts
clean:
	rm -rf $(BUILD_DIR) $(TARGET) $(ARBOL)
	@echo "Clean complete"

# Run with default network
run: $(TARGET)
	./$(TARGET) ../nets/net_3_omega.json 4 100

# Run with small network
test-small: $(TARGET)
	./$(TARGET) ../nets/net_2.json 4 100

# Run with large network (M0=[3,0,...])
test-large: $(TARGET)
	@echo "Note: Ensure net_3_omega.json has M0[0]=3 for large tree test"
	./$(TARGET) ../nets/net_3_omega.json 8 100

# Benchmark comparison
benchmark: $(TARGET)
	@echo "=== Sequential Baseline (1 thread, batch=1) ==="
	./$(TARGET) ../nets/net_3_omega.json 1 1
	@echo ""
	@echo "=== Batch=10, 4 threads ==="
	./$(TARGET) ../nets/net_3_omega.json 4 10
	@echo ""
	@echo "=== Batch=50, 4 threads ==="
	./$(TARGET) ../nets/net_3_omega.json 4 50
	@echo ""
	@echo "=== Batch=100, 4 threads ==="
	./$(TARGET) ../nets/net_3_omega.json 4 100
	@echo ""
	@echo "=== Batch=100, 8 threads ==="
	./$(TARGET) ../nets/net_3_omega.json 8 100

# Debug build
debug: CFLAGS += -g -O0 -DDEBUG
debug: clean all

# Help
help:
	@echo "Makefile targets:"
	@echo "  all          - Build the project (default)"
	@echo "  clean        - Remove build artifacts"
	@echo "  arbol        - Build tools/v4c_arbol (prints every tree node)"
	@echo "  run          - Build and run with default network"
	@echo "  test-small   - Run with small test network"
	@echo "  test-large   - Run with large test network"
	@echo "  benchmark    - Run performance benchmarks"
	@echo "  debug        - Build with debug symbols"
	@echo "  help         - Show this help message"

.PHONY: all clean arbol run test-small test-large benchmark debug help
