#!/usr/bin/env python3
"""Verify Shadow JAR integrity, duplicate-free resources and SHA-256 digests."""

from __future__ import annotations

import hashlib
import sys
import zipfile
from pathlib import Path

JAR = Path(sys.argv[1] if len(sys.argv) > 1 else "plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar")
ORIGINAL_INDEX = "META-INF/cobblemon/paper/original-asset-files.txt"
MODEL_INDEX = "META-INF/cobblemon/paper/pokemon-model-files.txt"
ANIMATION_INDEX = "META-INF/cobblemon/paper/pokemon-animation-files.txt"
PARTICLE_INDEX = "META-INF/cobblemon/paper/pokemon-particle-files.txt"
ACTION_INDEX = "META-INF/cobblemon/paper/action-effect-files.txt"
PORT_ROOT = "data/cobblemon/port-assets/"
ANIMATION_ROOT = "data/cobblemon/animation-assets/"
PARTICLE_ROOT = "data/cobblemon/particle-assets/"
ACTION_ROOT = "data/cobblemon/action_effects/"
CONVERTED_PREFIXES = (
    "assets/cobblemon/bedrock/pokemon/models/",
    "assets/cobblemon/bedrock/npcs/models/",
)
REQUIRED_RAW = (
    "data/cobblemon/port-assets/assets/cobblemon/textures/pokemon/0025_pikachu/pikachu.png",
    "data/cobblemon/port-assets/assets/cobblemon/textures/pokemon/0025_pikachu/pikachu_shiny.png",
    "data/cobblemon/port-assets/assets/cobblemon/bedrock/pokemon/models/0025_pikachu/pikachu_male.geo.json",
    "data/cobblemon/port-assets/assets/cobblemon/textures/npcs/standard/trainer.png",
    "data/cobblemon/port-assets/assets/cobblemon/bedrock/npcs/models/trainer.geo.json",
    "data/cobblemon/port-assets/assets/cobblemon/textures/gui/pc/wallpaper/basic/wallpaper_basic_01.png",
    "data/cobblemon/port-assets/assets/cobblemon/models/item/tm/electric_tm.json",
    "data/cobblemon/port-assets/assets/cobblemon/sounds.json",
    "data/cobblemon/particle-assets/assets/cobblemon/bedrock/particles/activates/protect/protect-block.particle.json",
    "data/cobblemon/particle-assets/assets/cobblemon/bedrock/particles/moves/ember/ember_actor.particle.json",
    "data/cobblemon/port-assets/assets/cobblemon/textures/particle/moves/protect_block.png",
    "data/cobblemon/port-assets/assets/cobblemon/textures/particle/balls/pokeball/ballsparkle.png",
    "data/cobblemon/action_effects/moves/ember.json",
    "data/cobblemon/action_effects/statuses/burn.json",
)


def fail(message: str) -> None:
    print(f"ERROR: {message}", file=sys.stderr)
    raise SystemExit(1)


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> int:
    if not JAR.is_file():
        fail(f"missing JAR: {JAR}")
    jar_sha = sha256_file(JAR)
    print(f"JAR: {JAR} bytes={JAR.stat().st_size} sha256={jar_sha}")
    with zipfile.ZipFile(JAR) as archive:
        bad = archive.testzip()
        if bad is not None:
            fail(f"corrupted JAR entry: {bad}")
        names = archive.namelist()
        if len(names) != len(set(names)):
            fail("JAR contains duplicate entry names")
        name_set = set(names)
        for entry in (ORIGINAL_INDEX, MODEL_INDEX, ANIMATION_INDEX, PARTICLE_INDEX, ACTION_INDEX):
            if entry not in name_set:
                fail(f"missing JAR index: {entry}")
        original_index = [
            line.strip()
            for line in archive.read(ORIGINAL_INDEX).decode("utf-8").splitlines()
            if line.strip()
        ]
        model_index = [
            line.strip()
            for line in archive.read(MODEL_INDEX).decode("utf-8").splitlines()
            if line.strip()
        ]
        animation_index = [
            line.strip()
            for line in archive.read(ANIMATION_INDEX).decode("utf-8").splitlines()
            if line.strip()
        ]
        particle_index = [
            line.strip()
            for line in archive.read(PARTICLE_INDEX).decode("utf-8").splitlines()
            if line.strip()
        ]
        action_index = [
            line.strip()
            for line in archive.read(ACTION_INDEX).decode("utf-8").splitlines()
            if line.strip()
        ]
        if len(original_index) != len(set(original_index)):
            fail("duplicate entries in original-asset-files.txt")
        if len(model_index) != len(set(model_index)):
            fail("duplicate entries in pokemon-model-files.txt")
        if len(animation_index) != len(set(animation_index)):
            fail("duplicate entries in pokemon-animation-files.txt")
        if len(particle_index) != len(set(particle_index)):
            fail("duplicate entries in pokemon-particle-files.txt")
        if len(action_index) != len(set(action_index)):
            fail("duplicate entries in action-effect-files.txt")
        expected_particles = {PARTICLE_ROOT + entry for entry in particle_index}
        actual_particles = {
            name for name in names if name.startswith(PARTICLE_ROOT) and not name.endswith("/")
        }
        particle_missing = sorted(expected_particles - actual_particles)
        particle_unexpected = sorted(actual_particles - expected_particles)
        if particle_missing:
            fail(f"missing original particle assets ({len(particle_missing)}): {particle_missing[:5]}")
        if particle_unexpected:
            fail(f"unexpected unindexed particle assets ({len(particle_unexpected)}): {particle_unexpected[:5]}")
        expected_actions = {ACTION_ROOT + entry for entry in action_index}
        actual_actions = {
            name for name in names if name.startswith(ACTION_ROOT) and not name.endswith("/")
        }
        action_missing = sorted(expected_actions - actual_actions)
        action_unexpected = sorted(actual_actions - expected_actions)
        if action_missing:
            fail(f"missing original action effects ({len(action_missing)}): {action_missing[:5]}")
        if action_unexpected:
            fail(f"unexpected unindexed action effects ({len(action_unexpected)}): {action_unexpected[:5]}")
        particle_jsons = [n for n in particle_index if n.endswith(".particle.json")]
        if len(particle_jsons) < 1000:
            fail(f"too few original particle effects: {len(particle_jsons)}")
        if len(action_index) < 150:
            fail(f"too few original action effects: {len(action_index)}")
        particle_textures = [n for n in original_index if n.startswith("assets/cobblemon/textures/particle/")]
        if len(particle_textures) < 400:
            fail(f"too few original particle textures: {len(particle_textures)}")
        expected_animations = {ANIMATION_ROOT + entry for entry in animation_index}
        actual_animations = {
            name for name in names if name.startswith(ANIMATION_ROOT) and not name.endswith("/")
        }
        animation_missing = sorted(expected_animations - actual_animations)
        animation_unexpected = sorted(actual_animations - expected_animations)
        if animation_missing:
            fail(f"missing original animation assets ({len(animation_missing)}): {animation_missing[:5]}")
        if animation_unexpected:
            fail(f"unexpected unindexed animation assets ({len(animation_unexpected)}): {animation_unexpected[:5]}")
        animation_clips = [n for n in animation_index if "/animations/" in n and n.endswith(".animation.json")]
        animation_posers = [n for n in animation_index if "/posers/" in n and n.endswith(".json")]
        if len(animation_clips) < 1000 or len(animation_posers) < 750:
            fail(
                f"too few original animation files: clips={len(animation_clips)} "
                f"posers={len(animation_posers)}"
            )
        expected_assets = {PORT_ROOT + entry for entry in original_index} | {
            PORT_ROOT + entry for entry in model_index
        }
        actual_assets = {
            name for name in names if name.startswith(PORT_ROOT) and not name.endswith("/")
        }
        missing = sorted(expected_assets - actual_assets)
        unexpected = sorted(actual_assets - expected_assets)
        if missing:
            fail(f"missing original assets ({len(missing)}): {missing[:5]}")
        if unexpected:
            fail(f"unexpected unindexed port assets ({len(unexpected)}): {unexpected[:5]}")
        for entry in original_index:
            if entry.startswith(CONVERTED_PREFIXES):
                fail(f"raw converted geometry leaked into pack index: {entry}")
        for entry in REQUIRED_RAW:
            if entry not in name_set:
                fail(f"missing required raw asset: {entry}")
        item_models = [n for n in original_index if n.startswith("assets/cobblemon/models/item/")]
        block_models = [n for n in original_index if n.startswith("assets/cobblemon/models/block/")]
        item_textures = [n for n in original_index if n.startswith("assets/cobblemon/textures/item/")]
        block_textures = [n for n in original_index if n.startswith("assets/cobblemon/textures/block/")]
        pokemon_textures = [n for n in original_index if n.startswith("assets/cobblemon/textures/pokemon/")]
        sounds = [n for n in original_index if n.startswith("assets/cobblemon/sounds/")]
        pokemon_models = [n for n in model_index if n.startswith(CONVERTED_PREFIXES[0])]
        npc_models = [n for n in model_index if n.startswith(CONVERTED_PREFIXES[1])]
        if len(item_models) < 200 or len(block_models) < 50:
            fail("too few original item/block models")
        if len(item_textures) < 100 or len(block_textures) < 50:
            fail("too few original item/block textures")
        if len(pokemon_textures) < 1000 or len(sounds) < 50:
            fail("too few Pokémon textures or sounds")
        if len(pokemon_models) < 1000 or len(npc_models) < 4:
            fail("too few converted Pokémon or NPC geometry files")
        digest = hashlib.sha256()
        for name in sorted(actual_assets):
            digest.update(name.encode("utf-8"))
            digest.update(b"\0")
            digest.update(archive.read(name))
        assets_sha = digest.hexdigest()
        index_sha = hashlib.sha256(
            (
                "\n".join(original_index)
                + "\n---\n"
                + "\n".join(model_index)
                + "\n---\n"
                + "\n".join(animation_index)
                + "\n---\n"
                + "\n".join(particle_index)
                + "\n---\n"
                + "\n".join(action_index)
            ).encode("utf-8")
        ).hexdigest()
        print(
            "Index: "
            f"original={len(original_index)} models={len(item_models)}/{len(block_models)} "
            f"textures={len(item_textures)}/{len(block_textures)}/{len(pokemon_textures)} "
            f"particle_textures={len(particle_textures)} "
            f"sounds={len(sounds)} pokemon_models={len(pokemon_models)} npc_models={len(npc_models)} "
            f"animation_clips={len(animation_clips)} animation_posers={len(animation_posers)} "
            f"particle_effects={len(particle_jsons)} action_effects={len(action_index)} "
            f"sha256={index_sha}"
        )
        print(f"PORT_ASSETS_SHA256: {assets_sha} files={len(actual_assets)}")
    print("INTEGRITY_OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
