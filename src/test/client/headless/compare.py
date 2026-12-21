"""Compare two Fabric 26.4.1 jars without launching a game, graphics API or server."""
import argparse
import os
from pathlib import Path
from statistics import median
import subprocess
import tempfile


def sample(jar, dependencies):
    command = ["java", "-Djava.awt.headless=true", "-Dapple.awt.UIElement=true",
               "-cp", os.pathsep.join(map(str, [jar, *dependencies])), "ProjectionBench"]
    rows = {"ffff": [], "a5a5": []}
    edges = {}
    for line in subprocess.check_output(command, text=True).splitlines():
        label, first, second, checksum = line.split()
        if label == "edge":
            edges[first] = (int(second), int(checksum))
        else:
            rows[label].append((int(first), int(second), int(checksum)))
    return rows, edges


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    parser.add_argument("--libraries", type=Path,
                        default=Path.home() / "Library/Application Support/PrismLauncher/libraries")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as classes:
        dependencies = [classes, args.libraries / "org/joml/joml/1.10.9/joml-1.10.9.jar",
                        args.libraries / "it/unimi/dsi/fastutil/8.5.19/fastutil-8.5.19.jar"]
        # The Camera constructor references Frustum. Only javac needs the Minecraft jar.
        game = args.libraries / "com/mojang/minecraft/26.4.1/minecraft-26.4.1-client.jar"
        classpath = os.pathsep.join(map(str, [args.after, game, *dependencies]))
        subprocess.run(["javac", "-proc:none", "-cp", classpath, "-d", classes,
                        Path(__file__).with_name("ProjectionBench.java")], check=True)
        before, old_edges = sample(args.before, dependencies)
        after, new_edges = sample(args.after, dependencies)
    if len(old_edges) != 6 or old_edges != new_edges or any(n in (0, 1536) for n, _ in old_edges.values()):
        raise SystemExit(f"Eye-plane regression {old_edges} vs {new_edges}")
    print("9,216 eye-plane and world-border checks matched across six directions")
    for mask, original in before.items():
        updated = after[mask]
        hashes = {row[2] for row in original + updated}
        if len(original) != 8 or len(updated) != 8 or len(hashes) != 1:
            raise SystemExit(f"{mask} incomplete samples or inconsistent projected bounds")
        print(f"{mask}   median per three portals   checksum {hashes.pop()}")
        for label, rows in (("before", original), ("after", updated)):
            print(f"  {label:6} {median(row[0] for row in rows):7.1f} ns   "
                  f"{median(row[1] for row in rows):7.1f} bytes")


if __name__ == "__main__":
    main()
