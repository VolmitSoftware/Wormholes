"""Resolve the local Apple Silicon client runtime from Prism's installed components."""
import json
from pathlib import Path

from owner_instance import PRISM

OS_NAMES: frozenset[str] = frozenset({"osx-arm64"})


def allowed(entry: dict) -> bool:
    rules: list[dict] | None = entry.get("rules")
    if not rules:
        return True
    result: bool = False
    for rule in rules:
        name: str | None = rule.get("os", {}).get("name")
        if name is None or name in OS_NAMES:
            result = rule["action"] == "allow"
    return result


def library_path(entry: dict) -> Path:
    # Prism stores every library under its own Maven coordinate, natives included.
    parts: list[str] = entry["name"].split(":")
    group, artifact, version = parts[:3]
    suffix: str = "-" + parts[3] if len(parts) == 4 else ""
    return PRISM / "libraries" / group.replace(".", "/") / artifact / version / (artifact + "-" + version + suffix + ".jar")


def classpath(components: dict[str, str]) -> tuple[list[Path], dict]:
    entries: list[Path] = []
    game: dict = {}
    for component, version in components.items():
        document: dict = json.loads((PRISM / "meta" / component / (version + ".json")).read_text())
        if component == "net.minecraft":
            game = document
        for entry in document.get("libraries", []):
            if not allowed(entry):
                continue
            name: str = entry["name"]
            if "-natives-" in name and "macos-arm64" not in name:
                continue
            path: Path = library_path(entry)
            if not path.is_file() and name.startswith("com.mojang:jtracy-natives-"):
                # Prism does not download the Tracy profiler natives either; the profiler stays off without them.
                continue
            if not path.is_file():
                raise FileNotFoundError("Missing library " + name + ": " + str(path))
            if path not in entries:
                entries.append(path)
    main_jar = library_path(game["mainJar"])
    entries.append(main_jar)
    return entries, game
