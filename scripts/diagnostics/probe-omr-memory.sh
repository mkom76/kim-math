#!/usr/bin/env bash
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
baseline_ref="${1:-origin/main}"
java_bin="${JAVA_HOME:+$JAVA_HOME/bin/}java"
javac_bin="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
bash ./gradlew -q --no-daemon --console=plain -I scripts/diagnostics/omr-memory.gradle writeOmrMemoryClasspath
runtime_cp="$(cat build/omr-memory-classpath.txt)"
processors="$(cat build/omr-memory-processors.txt)"
mkdir -p build/omr-memory
run_dir="$(mktemp -d "$PWD/build/omr-memory/run-XXXXXX")"
mkdir -p "$run_dir/baseline-src" "$run_dir/baseline-classes" "$run_dir/probe-classes"
git show "${baseline_ref}:src/main/java/com/example/service/omr/OmrService.java" > "$run_dir/baseline-src/OmrService.java"
"$javac_bin" --release 21 -cp "$runtime_cp:$processors" -processorpath "$processors" -d "$run_dir/baseline-classes" "$run_dir/baseline-src/OmrService.java"
"$javac_bin" --release 21 -cp "$runtime_cp" -d "$run_dir/probe-classes" scripts/diagnostics/OmrMemoryProbe.java
probe=com.example.service.omr.OmrMemoryProbe
flags=(-Djava.awt.headless=true -XX:+UseSerialGC -Xms32m -Xmx492m)
"$java_bin" "${flags[@]}" -cp "$run_dir/probe-classes:$runtime_cp" "$probe" generate src/test/resources/omr/2026omr.pdf "$run_dir/scanned-30-pages.pdf" > "$run_dir/input.txt"
git rev-parse "$baseline_ref" > "$run_dir/baseline-commit.txt"
"$java_bin" -version > "$run_dir/java-version.txt" 2>&1
git rev-parse HEAD > "$run_dir/candidate-commit.txt"
git diff "$baseline_ref" -- src/main/java/com/example/service/omr/OmrService.java > "$run_dir/candidate.diff"
if [[ "$(uname)" == Darwin ]]; then time_flags=(-l); else time_flags=(-v); fi
for round in 1 2 3; do
    for variant in baseline candidate; do
        variant_cp="$runtime_cp"
        if [[ "$variant" == baseline ]]; then variant_cp="$run_dir/baseline-classes:$runtime_cp"; fi
        /usr/bin/time "${time_flags[@]}" "$java_bin" "${flags[@]}" -cp "$run_dir/probe-classes:$variant_cp" "$probe" scan "$run_dir/scanned-30-pages.pdf" > "$run_dir/$variant-$round.txt" 2>&1
        rg '^\{' "$run_dir/$variant-$round.txt"
    done
done
printf 'Artifacts: %s\n' "$run_dir"
