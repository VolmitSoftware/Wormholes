#!/usr/bin/env bash
set -euo pipefail

if (( $# != 1 )) || [[ ! -f "$1" ]]; then
    echo "Usage: $0 <Wormholes-Fabric-26.4.1.jar>" >&2
    exit 2
fi
probe=$(cd "$(dirname "$0")" && pwd)
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
mod=$(realpath "$1")
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djava.awt.headless=true -Dapple.awt.UIElement=true"
cd "$probe/../../../../.."
./gradlew --offline -p adapters/fabric -PminecraftVersion=26.4.1 -PrendererScratch="$scratch" -I "$probe/../renderer.gradle" :rendererClasspath
cd "$scratch"
jdk="$(cat javaHome)"
cp="$mod:$(cat classpath)"
"$jdk/bin/javac" -proc:none -cp "$cp" -d . "$probe/../RendererMixinProbe.java" "$probe"/*.java
"$jdk/bin/java" -cp ".:$cp" ArrivalTerrainProbe
"$jdk/bin/java" -cp ".:$cp" ArrivalColumnProbe
