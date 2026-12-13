#!/bin/sh
# Compiles the whole program (every .java file under src) into the "out" folder (needs JDK 17 or newer)
mkdir -p out
javac -d out $(find src -name "*.java") && echo "Build complete."
