#!/usr/bin/env bash
set -euo pipefail

if (( $# != 3 )); then
    echo "Usage: $0 <version> <Wormholes.jar> <Sodium.jar>" >&2
    exit 2
fi
for jar in "$2" "$3"; do
    [[ -f "$jar" ]] || { echo "Missing jar $jar" >&2; exit 2; }
done
probe=$(cd "$(dirname "$0")" && pwd)
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
mods="$(realpath "$2"):$(realpath "$3")"
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djava.awt.headless=true -Dapple.awt.UIElement=true"
cd "$probe/../../../../.."
./gradlew --offline -p adapters/fabric -PminecraftVersion="$1" -PrendererScratch="$scratch" -I "$probe/../renderer.gradle" :rendererClasspath
cd "$scratch"
jdk="$(cat javaHome)"
cp="$mods:$(cat classpath)"
"$jdk/bin/javac" -proc:none -cp "$cp" -d . "$probe/../RendererMixinProbe.java" "$probe"/*.java
"$jdk/bin/java" -cp ".:$cp" SodiumProbe
