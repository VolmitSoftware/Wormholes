#!/usr/bin/env bash
set -euo pipefail

if (( $# != 3 )) || [[ ! -f "$2" || ! -f "$3" ]]; then
    echo "Usage: $0 <loader-version> <Minecraft client.jar> <Wormholes.jar>" >&2
    exit 2
fi
probe=$(cd "$(dirname "$0")" && pwd)
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
jars="$(realpath "$3"):$(realpath "$2")"
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djava.awt.headless=true -Dapple.awt.UIElement=true"
cd "$probe/../../../../.."
# Resolve Mixin and ASM once. The supplied client jar must precede the development game classes.
./gradlew --offline -p adapters/fabric -PminecraftVersion=26.4.1 -PrendererScratch="$scratch" -I "$probe/../renderer.gradle" :rendererClasspath
cd "$scratch"
jdk="$(cat javaHome)"
cp="$jars:$(cat classpath)"
"$jdk/bin/javac" -proc:none -cp "$cp" -d . "$probe/../RendererMixinProbe.java" "$probe/PortalGrabProbe.java"
"$jdk/bin/java" -cp ".:$cp" PortalGrabProbe "$1"
