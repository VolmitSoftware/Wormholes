#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 1 || ! -f "$1" ]]; then
    echo "Usage: $0 /path/to/metal-2.0.3-alpha+mc26.4.jar" >&2
    exit 2
fi
jar=$(realpath "$1")
probe=$(cd "$(dirname "$0")" && pwd)
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djava.awt.headless=true -Dapple.awt.UIElement=true"
cd "$probe/../../../../.."
./gradlew --offline -p adapters/fabric -PminecraftVersion=26.4.1 -PmetalJar="$jar" -PmetalScratch="$scratch" -I "$probe/compile.gradle" :portalMetalSources
for test in Pipelines Raster; do
    swiftc -O "$probe/$test.swift" -o "$scratch/$test"
    "$scratch/$test" "$scratch"
done
"$scratch/Raster" "$scratch" --large
