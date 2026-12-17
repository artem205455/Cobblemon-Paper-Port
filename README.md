# Cobblemon Paper Port

Standalone Paper 1.21.11 / Java 21 / Kotlin plugin port of Cobblemon server
systems using original Cobblemon JSON data, original formulas and the bundled
Showdown simulator. The repository is a work in progress; see
`docs/FINAL_PORT_STATUS.md` for the exact list of implemented and remaining
features.

## Implemented in the current tree

- **Engine data** — original species and forms (1025 species), Pokédexes and
  dex entries, spawn pools, spawn presets, Cobblemon tags, 334 TMs, 70
  berries, 15 fossils, 48 Poké Rods, 4 NPCs + 1 NPC preset, 5 mechanics
  files, and Showdown `showdown.zip` / `showdown.json`.
- **Stats and Pokémon model** — original stat, IV/EV, nature and experience
  formulas; species/form/ability/moves/evolution progress/defeated snapshots
  and numeric species features; canonical JSON payload codec; held item
  effects for Everstone, Soothe Bell, Macho Brace and Power items.
- **Showdown data and battles** — moves, abilities, held items and the type
  chart are loaded from the real Showdown bundle in GraalJS. Real Showdown
  wild battles, capture during battle, fleeing and forfeiting run through a
  synchronous `BattleStream` bridge (no Node event loop is required); battle
  rewards (experience, EV yields and evolution progress) use Showdown's
  protocol. CI runs real Showdown battles in GraalJS.
- **Wild drops** — original species/form `drops` tables are parsed (amount,
  percentages, quantity ranges); defeating a wild Pokémon rolls its drops and
  gives the items to the winning player.
- **Capture** — the Cobblemon/Gen 9 capture formula with ball condition
  multipliers, status/level/difficulty modifiers, critical capture, and the
  Pokédex seen/caught rules.
- **Evolution** — the original evolution JSON requirements (level, friendship,
  items, held items, time, weather, moon phase, biome, structure, moves,
  move types, abilities, stats, trade, advancements, progress counters,
  negate/any/chance, `property_range`, `attack_defence_ratio`) and their
  application with time-of-day/weather/biome/structure contexts supplied by
  the adapter; Wurmple's `cocoon_species` string property is persisted and
  selects Silcoon or Cascoon.
- **Breeding** — egg-group/Ditto compatibility, undiscovered rules, baby
  species through the original `preEvolution` chain, inherited 3 IVs (5 with
  Destiny Knot), Power items, Everstone nature, hidden/standard ability
  inheritance, egg moves and shared level-up/TM moves, egg step counts and
  Paper egg items that hatch while walking.
- **Pokédex** — original dex and dex-entry loading, aggregate dex resolution
  (`national`), multi-form unlock rules, monotonic seen/caught progress, and
  persistence with the player aggregate.
- **Spawning** — original spawn-pool world details, presets, weight
  multipliers (both `weightMultiplier` and `weightMultipliers` JSON forms),
  bucket weights, spawn selector, fishing/seafloor position types, and Paper
  wild marker entities that can be right-clicked to battle or capture.
  Conditions cover biomes, time, weather, poke snack, sky/block light, Y,
  depth, fluid, sky visibility, lure levels, moon phase, slime chunks, rod
  type, bait, X bounds, blocks, structures and dimensions.
- **Item effects** — out-of-battle use of original TMs (learnable-move check,
  benching when four slots are full), berries (status cures, healing, PP,
  EV-lowering friendship), medicines (potions, status cures, revives,
  revival herb, remedies, ethers/elixirs), mints, vitamins, feathers, mochi,
  experience candies and fossil revival with the original shiny/alpha rolls.
- **Fishing and NPC trainers** — Poké Rod data and `/cobblemon fish` select
  real fishing spawns with lure levels; original NPC/preset parties (simple
  and weighted pools with level ranges and selectable times) are parsed and
  `/cobblemon trainer` starts an AI-controlled trainer battle with real
  Showdown rewards.
- **Generated resource pack** — `/cobblemon resourcepack` builds a ZIP from
  code-generated 16×16 PNG icons, JSON models and `pack.mcmeta` for all
  original game items, prints its SHA1 for the `resourcePack` config, and
  contains no Cobblemon assets.
- **Storage** — MySQL 8/HikariCP persistence of party, PC, PC box
  configuration and Pokédex (`player_pokedex`, `player_data`) with
  revision-checked transactions; Testcontainers integration tests.
- **Paper plugin** — async startup of Showdown/data/MySQL, Paper scheduling of
  Showdown battles, session load/save on join/quit/shutdown, Party/PC
  storage GUI with 30 boxes of 30 slots, battle GUI, Pokédex GUI, wild
  spawner, configured resource pack tier sending on join, and commands
  listed below.

## Commands

- `/pokemon` (`/party`) — open the Party/PC storage GUI (30 PC boxes of 30
  slots, box navigation, rename/wallpaper info, selection/move/swap,
  shift-click between Party/PC, summary/heal/evolve); `/pc` opens the PC GUI.
- `/pokemon list`, `/pokemon info party|pc <slot>` — list or inspect Pokémon.
- `/pokemon heal [slot]` — heal the party (or one slot), restoring HP, PP and
  status.
- `/pokemon evolve <slot> [item]` — check and apply an evolution; time of day
  comes from the server world and an optional item is supplied as an argument.
- `/pokemon dex [dex]` — show Pokédex progress for all dexes or one dex.
- `/pokemon catch <player> <species> [level] [ball]` — admin capture using the
  engine capture calculator and ball catalog.
- `/pokemon battle <slot> <species> [level]` — start a wild Showdown battle;
  `/pokemon flee` and `/pokemon forfeit` end it.
- `/pokemon give <player> <species> [level]` — admin Pokémon creation with a
  level-appropriate moveset.
- `/pokemon reload` — reload configuration (database settings require a
  restart).
- `/battle` — open the battle GUI; `/battle move|switch|catch|forfeit|flee|status`
  choose actions (the GUI also chooses moves/switch/catch).
- `/pokedex` — open the Pokédex GUI; `/pokedex list` shows progress.
- `/cobblemon` — manage abilities, moves, held items, numeric features,
  evolutions/item use, healing, renaming, trades, battles, ball/item giving,
  PC box names/wallpapers, breeding (`breed <slotA> <slotB>`), TMs (`tm
  <slot> <move>`), game items (`usegameitem <slot> <item> [move]`), berries
  (`useberry <slot> <berry>`), fossils (`fossil` with main/off hand),
  fishing (`fish [lure]` holding a Poké Rod), NPC trainer battles (`trainer
  <npc>`), generated resource pack (`resourcepack`) and admin item giving
  (`givegameitem <player> <item> [count]`).

## Modules

- `engine` — Pokémon model, species/form/evolution/Pokédex/spawn/tag loading,
  capture/evolution/spawn logic, Showdown protocol models and the GraalJS
  Showdown service.
- `storage-mysql` — MySQL schema migrations and MySQL/HikariCP repository.
- `plugin` — Paper plugin lifecycle, Showdown/data bootstrapping, commands,
  session saving and Shadow JAR packaging.

## Build requirements

- JDK 21
- Gradle Wrapper 8.14.3
- Docker for `storage-mysql` Testcontainers tests (`mysql:8.4`)
- The original Cobblemon data as a sibling folder:

  ```text
  workspace/
    cobblemon-main/common/src/main/resources/data/cobblemon/
      species/ dexes/ dex_entries/ spawn_pool_world/
      spawn_detail_presets/ spawning/ tms/ berries/ fossils/
      pokerods/ mechanics/ npcs/ npc_presets/ tags/
      showdown.zip showdown.json
    cobblemon-paper/
  ```

  Data is not committed to this repository. CI fetches it from
  `https://gitlab.com/cable-mc/cobblemon.git` at pinned commit
  `5aba9a9c58f657037e336151589ef5fed2e11421`.
- At runtime Paper downloads the GraalJS libraries declared in `plugin.yml`
  (`polyglot`, `js-language`, `truffle-runtime`, `regex`, `shadowed:icu4j`).

## Local verification

```bash
cd cobblemon-paper
./gradlew clean build
bash scripts/verify-jar.sh
python3 scripts/verify-test-results.py
```

Without Docker only part of the checks are possible:

```bash
./gradlew :engine:test
./gradlew :plugin:compileKotlin
```

The expected Shadow JAR path is
`plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar`.

## CI

`.github/workflows/ci.yml` runs on Ubuntu with JDK 21, fetches the pinned
Cobblemon data, builds all modules with the Gradle Wrapper, runs engine tests
(including real Showdown battles in GraalJS), MySQL Testcontainers tests and
plugin tests, verifies that the mandatory suites actually executed, and
verifies the resulting Shadow JAR (relocations, original data resources,
Showdown archive, no Fabric/Forge/NeoForge classes, no server-provided
Paper/SLF4J classes). CI does not upload artifacts or create releases.

Latest green run (95 tests, Shadow JAR and Paper 1.21.11 runtime smoke
test; the smoke log reports 334 TMs, 70 berries, 15 fossils and 4 NPC
trainers): https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50069591727

## Known remaining work

- The generated resource pack is produced by `/cobblemon resourcepack` and
  must be hosted by the server owner; there is no built-in HTTP host and the
  generated item models are not yet bound to Paper item custom model data.
- Client-side in-game verification of GUI/world interactions (the CI smoke
  test boots Paper 1.21.11, MySQL 8.4, the plugin, Showdown, data and
  `/pokemon reload`, but no player client is connected).
- World NPC entities/interaction, riding, cooking/seasonings recipes and
  block mechanics (PC, healing machine, pasture, TM machine) are not
  implemented as world blocks/entities yet.
- WildSpawner still selects surface/submerged/grounded candidates only; cave
  Y candidates and seafloor selection are not generated yet (fishing uses
  fishing position types and `/cobblemon fish`). Fishing bait is parsed and
  checked but not attached through an item/offhand flow.
- PC GUI search/drag-and-drop and a detailed Pokémon summary screen; box
  wallpapers are stored by name without a visual renderer.
- Showdown doubles GUI coverage; some gimmicks/statuses outside Showdown and
  some third-party/moded evolution contexts are not modelled.
- Legacy NBT/JSON/Mongo import is not implemented; third-party notices now
  record Cobblemon (MPL-2.0), Showdown (MIT) and GraalJS (UPL-1.0), and a
  final legal review before redistribution outside CI is still recommended.

## Licensing

See `LICENSE`, `LICENSE-MPL-2.0.txt` and `THIRD_PARTY_NOTICES.md`. Ported files
carrying the MPL header remain MPL-2.0; original project components are
proprietary All Rights Reserved. Cobblemon assets are not included. The
Showdown bundle and GraalJS runtime are not committed to this repository.
