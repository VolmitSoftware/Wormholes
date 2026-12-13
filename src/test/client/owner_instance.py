"""The owner's Prism instance, copied read-only into a client run's game directory.

Everything comes from the instance at run time: the enabled mod jars, config directory, options.txt, resource packs and
shader packs with their settings. The installed Wormholes jar is left out because the build under test replaces it. Every
change the harness makes to the copy is returned as a deviation and written to the run's evidence.
"""
import hashlib
import json
from pathlib import Path
import re
import shutil
import zipfile


PRISM: Path = Path.home() / "Library/Application Support/PrismLauncher"
OWNER_INSTANCE: Path = PRISM / "instances/Fabulously Optimized"
LABEL: str = "full owner list"
REPLACED_BY_BUILD: str = "wormholes"
# Mods that cannot start in the Loom dev runtime (gametest.py), by mod id, with the reason. They only get coverage in the
# production playtest client.
DEV_RUNTIME_EXCLUSIONS: dict[str, str] = {}
# Private keys the owner's servers keep in config. They stay in his instance.
SECRET_FILES: tuple[str, ...] = ("animus/state/editor/identity.json", "react/web/server.key", "react/web/server.pub")
COPIED_DIRECTORIES: tuple[str, ...] = ("config", "resourcepacks", "shaderpacks", "data")
# CrashAssistant starts a separate JVM that watches the game and opens a Swing window with log upload buttons after a
# crash. This variable stops only that process; the mod's in-game parts still load.
CRASH_ASSISTANT_ENVIRONMENT: dict[str, str] = {"DisableEntirelyCrashAssistantModOnSystem": "true"}


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def fabric_metadata(jar: Path) -> dict:
    with zipfile.ZipFile(jar) as archive:
        return json.loads(archive.read("fabric.mod.json"), strict=False)


def instance_versions(instance: Path) -> dict[str, str]:
    pack: dict = json.loads((instance / "mmc-pack.json").read_text())
    return {component["uid"]: component["version"] for component in pack["components"]}


def game_directory(instance: Path) -> Path:
    return instance / "minecraft"


def set_toml_key(text: str, key: str, value: str, table: str = "") -> str:
    # The key inside one table: top level (before the first header) or after [table] up to the next header.
    if table:
        opening: re.Match | None = re.search(r"^\[" + re.escape(table) + r"\]\s*$", text, re.MULTILINE)
        if opening is None:
            raise ValueError("Table [" + table + "] not found")
        start: int = opening.end()
    else:
        start = 0
    following: re.Match | None = re.compile(r"^\[", re.MULTILINE).search(text, start)
    end: int = len(text) if following is None else following.start()
    pattern: re.Pattern = re.compile(r"^" + re.escape(key) + r"\s*=.*$", re.MULTILINE)
    if pattern.search(text[start:end]) is None:
        raise ValueError("Key " + key + " not found in " + ("[" + table + "]" if table else "the top level"))
    return text[:start] + pattern.sub(key + " = " + value, text[start:end], count=1) + text[end:]


def set_property(text: str, key: str, value: str) -> str:
    pattern: re.Pattern = re.compile(r"^" + re.escape(key) + r"=.*$", re.MULTILINE)
    if pattern.search(text) is not None:
        return pattern.sub(key + "=" + value, text, count=1)
    return text.rstrip("\n") + "\n" + key + "=" + value + "\n"


def apply_options(text: str, overrides: dict[str, str]) -> tuple[str, list[str]]:
    lines: list[str] = []
    deviations: list[str] = []
    remaining: dict[str, str] = dict(overrides)
    for line in text.splitlines():
        key, separator, value = line.partition(":")
        if separator and key in remaining:
            wanted: str = remaining.pop(key)
            if value != wanted:
                deviations.append("options.txt " + key + ": " + value + " -> " + wanted)
            line = key + ":" + wanted
        lines.append(line)
    for key, wanted in remaining.items():
        lines.append(key + ":" + wanted)
        deviations.append("options.txt " + key + ": absent -> " + wanted)
    return "\n".join(lines) + "\n", deviations


def edit_json(path: Path, edit) -> None:
    document: dict = json.loads(path.read_text())
    edit(document)
    path.write_text(json.dumps(document, indent=2) + "\n")


def required(path: Path, mod: str) -> Path:
    if not path.is_file():
        raise ValueError("The owner list loads " + mod + " but its config " + str(path) + " is missing; the harness cannot apply its required setting")
    return path


def configure_mods(game: Path, ids: set[str]) -> tuple[list[str], dict[str, str]]:
    """Apply the settings a hidden, offline test client needs to the copied configs; return deviations and environment."""
    deviations: list[str] = []
    environment: dict[str, str] = {}
    config: Path = game / "config"
    if "dynamic_fps" in ids:
        def unthrottled(document: dict) -> None:
            states: dict = document.setdefault("states", {})
            for state in ("unfocused", "invisible"):
                states[state] = {"frame_rate_target": -1, "run_garbage_collector": False}
        edit_json(required(config / "dynamic_fps.json", "dynamic_fps"), unthrottled)
        deviations.append("dynamic_fps: unfocused and invisible states set to no frame limit and no forced GC "
                          "(the harness window is hidden and unfocused; the owner plays focused and visible)")
    if "crash_assistant" in ids:
        environment.update(CRASH_ASSISTANT_ENVIRONMENT)
        deviations.append("crash_assistant: environment DisableEntirelyCrashAssistantModOnSystem=true stops its watcher app "
                          "(a separate JVM that opens a window with log upload buttons after a crash); the mod itself loads")
    if "cape-provider" in ids:
        def offline(document: dict) -> None:
            document["activeProviderIds"] = []
            document["remoteCustomProviders"] = []
            document["loadProvidersFromMods"] = False
            document["activateExternalProvidersOnInitialLoad"] = False
        edit_json(required(config / "cape-provider/config.json", "cape-provider"), offline)
        deviations.append("cape-provider: external cape providers off (minecraftcapes, cosmetica, optifine and mod-supplied "
                          "providers would send every player's name and UUID to outside servers)")
    if "controlify" in ids:
        path: Path = required(config / "controlify/controlify.json", "controlify")
        document: dict = json.loads(path.read_text())
        if document.get("global", {}).get("out_of_focus_input") is not False:
            edit_json(path, lambda value: value.setdefault("global", {}).update({"out_of_focus_input": False}))
            deviations.append("controlify: out_of_focus_input set to false so controllers cannot drive the unfocused harness window")
    toml_edits: tuple[tuple[str, str, str, str, str], ...] = (
        ("adapt", "adapt/adapt.toml", "", "metrics", "bStats usage reporting"),
        ("adapt", "adapt/adapt.toml", "", "autoUpdateCheck", "GitHub release update check"),
        ("animus", "animus/config.toml", "", "metrics", "bStats usage reporting"),
        ("animus", "animus/config.toml", "editor", "listenerEnabled", "web editor listener on 127.0.0.1:9797, taken by other servers on this machine"),
        ("animus", "animus/config.toml", "editor", "relayEnabled", "outbound connection to the Volmit editor relay"),
        ("react", "react/web.toml", "", "listenerEnabled", "web panel listener on port 9696, all interfaces, which clashes with the owner's game and concurrent runs"),
    )
    for mod, relative, table, key, what in toml_edits:
        if mod not in ids:
            continue
        path = required(config / relative, mod)
        path.write_text(set_toml_key(path.read_text(), key, "false", table))
        deviations.append(mod + ": " + relative + " " + ("[" + table + "] " if table else "") + key + " = false (" + what + ")")
    # The build under test reads the owner's Wormholes config too; it is present whenever he has run Wormholes.
    wormholes: Path = config / "wormholes/wormholes.toml"
    if wormholes.is_file():
        wormholes.write_text(set_toml_key(wormholes.read_text(), "metrics", "false"))
        deviations.append("wormholes: wormholes/wormholes.toml metrics = false (bStats usage reporting)")
    return deviations, environment


def select_shader_pack(game: Path, instance: Path, pack: Path | None) -> list[str]:
    iris: Path = game / "config/iris.properties"
    text: str = iris.read_text() if iris.is_file() else ""
    if pack is None:
        iris.write_text(set_property(text, "enableShaders", "false"))
        return ["iris.properties enableShaders=false (run without --shader-pack; the owner plays with "
                + (re.search(r"^shaderPack=(.*)$", text, re.MULTILINE).group(1) if "shaderPack=" in text else "no pack") + ")"]
    deviations: list[str] = []
    if pack.parent.resolve() != (game_directory(instance) / "shaderpacks").resolve():
        destination: Path = game / "shaderpacks" / pack.name
        if pack.is_dir():
            shutil.copytree(pack, destination)
        else:
            shutil.copy2(pack, destination)
        deviations.append("shader pack " + pack.name + " added from " + str(pack) + " (not in the instance)")
    owner_pack: re.Match | None = re.search(r"^shaderPack=(.*)$", text, re.MULTILINE)
    if owner_pack is None or owner_pack.group(1) != pack.name:
        deviations.append("iris.properties shaderPack=" + pack.name + " (owner: " + (owner_pack.group(1) if owner_pack else "none") + ")")
    if not re.search(r"^enableShaders=true$", text, re.MULTILINE):
        deviations.append("iris.properties enableShaders=true")
    iris.write_text(set_property(set_property(text, "shaderPack", pack.name), "enableShaders", "true"))
    return deviations


def mod_entry(jar: Path, metadata: dict) -> dict:
    return {"file": jar.name, "id": metadata.get("id"), "version": metadata.get("version"), "sha256": sha256(jar)}


def prepare(game: Path, mods: Path, option_overrides: dict[str, str], shader_pack: Path | None,
            exclusions: dict[str, str], instance: Path = OWNER_INSTANCE) -> tuple[list[Path], dict]:
    """Copy the instance into game and its jars, less the excluded mod ids (id -> reason), into mods; return those jars and the run's manifest."""
    source: Path = game_directory(instance)
    mods.mkdir(parents=True)
    loaded: list[Path] = []
    entries: list[dict] = []
    excluded: list[dict] = []
    installed_wormholes: list[dict] = []
    disabled: list[str] = sorted(path.name for path in (source / "mods").glob("*.disabled"))
    for jar in sorted((source / "mods").glob("*.jar"), key=lambda path: path.name.lower()):
        metadata: dict = fabric_metadata(jar)
        entry: dict = mod_entry(jar, metadata)
        if metadata.get("id") == REPLACED_BY_BUILD:
            installed_wormholes.append(entry)
            excluded.append(entry | {"reason": "installed Wormholes; the build under test replaces it"})
            continue
        if metadata.get("id") in exclusions:
            excluded.append(entry | {"reason": exclusions[metadata["id"]]})
            continue
        copy: Path = mods / jar.name
        shutil.copy2(jar, copy)
        loaded.append(copy)
        entries.append(entry)
    secrets: set[Path] = {source / "config" / relative for relative in SECRET_FILES}

    def without_secrets(directory: str, names: list[str]) -> set[str]:
        return {name for name in names if Path(directory) / name in secrets}
    for name in COPIED_DIRECTORIES:
        if (source / name).is_dir():
            shutil.copytree(source / name, game / name, ignore=without_secrets, dirs_exist_ok=True)
    options, deviations = apply_options((source / "options.txt").read_text(), option_overrides)
    deviations += ["config/" + str(path.relative_to(source / "config")) + " not copied (server identity key; the mod creates a fresh one)"
                   for path in sorted(secrets) if path.is_file()]
    (game / "options.txt").write_text(options)
    mod_deviations, environment = configure_mods(game, {entry["id"] for entry in entries})
    deviations += mod_deviations + select_shader_pack(game, instance, shader_pack)
    versions: dict[str, str] = instance_versions(instance)
    manifest: dict = {
        "label": LABEL,
        "instance": str(instance),
        "minecraft": versions.get("net.minecraft"),
        "fabricLoader": versions.get("net.fabricmc.fabric-loader"),
        "components": versions,
        "mods": entries,
        "excluded": excluded,
        "disabledInInstance": disabled,
        "installedWormholes": installed_wormholes[0] if installed_wormholes else None,
        "copied": [name for name in COPIED_DIRECTORIES if (source / name).is_dir()] + ["options.txt"],
        "deviations": deviations,
        "environment": environment,
    }
    return loaded, manifest


def loaded_versions(log: str) -> dict[str, str]:
    """Top-level mods from Fabric Loader's 'Loading N mods:' list."""
    match: re.Match | None = re.search(r"Loading \d+ mods:\n((?:[ \t]+.*\n)+)", log)
    if match is None:
        return {}
    versions: dict[str, str] = {}
    for line in match.group(1).splitlines():
        top: re.Match | None = re.fullmatch(r"\t- (\S+) (\S+)(?: via \S+)?", line)
        if top is not None:
            versions[top.group(1)] = top.group(2)
    return versions


def load_mismatches(manifest: dict, log: str) -> list[str]:
    versions: dict[str, str] = loaded_versions(log)
    if not versions:
        return ["Fabric Loader's mod list is missing from runtime.log"]
    problems: list[str] = []
    for entry in manifest["mods"]:
        actual: str | None = versions.get(entry["id"])
        if actual != entry["version"]:
            problems.append(entry["id"] + " " + entry["version"] + " from " + entry["file"] + ": loaded " + (actual or "not at all"))
    return problems
