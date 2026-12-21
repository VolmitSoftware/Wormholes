#!/usr/bin/env bash
set -euo pipefail
if (( $# < 1 )); then
    echo "Usage: $0 [--layers|--timing] <Fabric-26.4.1.jar> [another.jar ...]" >&2
    exit 2
fi
probe=$(cd "$(dirname "$0")" && pwd)
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djava.awt.headless=true -Dapple.awt.UIElement=true"
(
    cd "$probe/../../../../.."
    ./gradlew --offline -p adapters/fabric -PminecraftVersion=26.4.1 -PrendererScratch="$scratch" -I "$probe/../renderer.gradle" :rendererClasspath
)
jdk=$(cat "$scratch/javaHome")
library=$(cat "$scratch/classpath")
if [[ $1 == --layers || $1 == --timing ]]; then
    [[ $# == 2 ]] || { echo "Supply a packaged Fabric 26.4.1 jar" >&2; exit 2; }
    mod=$(realpath "$2")
    "$jdk/bin/javac" -proc:none -cp "$mod:$library" -d "$scratch" "$probe/../opengl/OffscreenGl.java" "$probe/GlReflections.java"
    (cd "$scratch"; "$jdk/bin/java" --enable-native-access=ALL-UNNAMED -cp ".:$mod:$library" art.arcane.wormholes.modded.client.render.stencil.GlReflections "$1")
    exit
fi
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
