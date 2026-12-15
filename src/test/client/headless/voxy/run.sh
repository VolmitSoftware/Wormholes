#!/usr/bin/env bash
set -euo pipefail

if (( $# != 4 )); then
    echo "Usage: $0 <version> <Wormholes.jar> <Voxy.jar> <Sodium.jar>" >&2
    exit 2
fi
for jar in "$2" "$3" "$4"; do
    [[ -f "$jar" ]] || { echo "Missing jar $jar" >&2; exit 2; }
done
probe=$(cd "$(dirname "$0")" && pwd)
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
mods="$(realpath "$2"):$(realpath "$3"):$(realpath "$4")"
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djava.awt.headless=true -Dapple.awt.UIElement=true"
cd "$probe/../../../../.."
./gradlew --offline -p adapters/fabric -PminecraftVersion="$1" -PrendererScratch="$scratch" -I "$probe/../renderer.gradle" :rendererClasspath
cd "$scratch"
jdk="$(cat javaHome)"
cp="$mods:$(cat classpath)"
"$jdk/bin/javac" -proc:none -cp "$cp" -d . "$probe/../RendererMixinProbe.java" "$probe"/*.java
"$jdk/bin/java" -cp ".:$cp" VoxyProbe
