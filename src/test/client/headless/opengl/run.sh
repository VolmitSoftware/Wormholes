#!/usr/bin/env bash
set -euo pipefail

if (( $# == 0 || $# % 3 != 0 )); then
    echo "Usage: $0 <version> <Minecraft client.jar> <Wormholes.jar> [additional triples...]" >&2
    exit 2
fi
probe=$(cd "$(dirname "$0")" && pwd)
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
while (( $# )); do
    [[ -f "$2" && -f "$3" ]] || { echo "Missing client or mod jar for $1" >&2; exit 2; }
    printf '%s\n' "$1" "$(realpath "$2")" "$(realpath "$3")" >> "$scratch/targets"
    shift 3
done
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djava.awt.headless=true -Dapple.awt.UIElement=true"
cd "$probe/../../../../.."
./gradlew --offline -p adapters/fabric -PminecraftVersion=26.4.1 -PglScratch="$scratch" -I "$probe/compile.gradle" :portalGlCheck
