#!/usr/bin/env bash
set -euo pipefail
if (( $# < 1 )); then
    echo "Usage: $0 <Fabric-26.4.jar> [another.jar ...]" >&2
    exit 2
fi
probe=$(cd "$(dirname "$0")" && pwd)
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djava.awt.headless=true -Dapple.awt.UIElement=true"
(
    cd "$probe/../../../../.."
    ./gradlew --offline -p adapters/fabric -PminecraftVersion=26.4 -PrendererScratch="$scratch" -I "$probe/../renderer.gradle" :rendererClasspath
)
jdk=$(cat "$scratch/javaHome")
library=$(cat "$scratch/classpath")
"$jdk/bin/javac" -proc:none -cp "$1:$library" -d "$scratch" "$probe/ReflectionBench.java"
for candidate in "$@"; do
    mod=$(realpath "$candidate")
    echo "Measuring $mod"
    (cd "$scratch"; "$jdk/bin/java" -cp ".:$mod:$library" ReflectionBench "$mod") | tee "$scratch/result"
    awk '/^BENCH / { print $2, $3, $7 }' "$scratch/result" > "$scratch/current"
    [[ $(wc -l < "$scratch/current") == 6 ]]
    if [[ -f "$scratch/expected" ]]; then
        diff -u "$scratch/expected" "$scratch/current"
    else
        cp "$scratch/current" "$scratch/expected"
    fi
done
