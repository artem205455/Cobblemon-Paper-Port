# Cobblemon Paper Port

Standalone Paper 1.21.11 / Java 21 / Kotlin plugin port of Cobblemon server
systems using original Cobblemon JSON data, original formulas and the bundled
Showdown simulator. The repository is a work in progress; see
`docs/FINAL_PORT_STATUS.md` for the exact list of implemented and remaining
features.

## Implemented in the current tree

- **Engine data** — original species and forms (1025 species), Pokédexes and
  dex entries, spawn pools, spawn presets, Cobblemon tags, and Showdown
  `showdown.zip` / `showdown.json`.
- **Stats and Pokémon model** — original stat, IV/EV, nature and experience
  formulas; species/form/ability/moves/evolution progress/defeated snapshots;
  canonical JSON payload codec.
- **Showdown data and battles** — moves, abilities, held items and the type
  chart are loaded from the real Showdown bundle in GraalJS. Wild battles,
  capture during battle, fleeing, forfeiting, battle rewards (experience, EV
  yields and evolution progress) use Showdown's protocol.
- **Capture** — the Cobblemon/Gen 9 capture formula with ball condition
  multipliers, status/level/difficulty modifiers, critical capture, and the
  Pokédex seen/caught rules.
- **Evolution** — the original evolution JSON requirements (level, friendship,
  items, held items, time, weather, moon phase, biome, structure, moves,
  abilities, stats, trade, advancements, progress counters, negate/any/chance)
  and their application with time-of-day/weather contexts supplied by the
  adapter.
- **Pokédex** — original dex and dex-entry loading, aggregate dex resolution
  (`national`), multi-form unlock rules, monotonic seen/caught progress, and
  persistence with the player aggregate.
- **Spawning** — original spawn-pool world details, presets, weight
  multipliers, bucket weights and spawn selector.
- **Storage** — MySQL 8/HikariCP persistence of party, PC and Pokédex with
  revision-checked transactions; Testcontainers integration tests.
- **Paper plugin** — async startup of Showdown/data/MySQL, Paper scheduling of
  Showdown battles, session load/save on join/quit/shutdown, Party/PC
  server-side storage GUI, and commands listed below.

## Commands

- `/pokemon` (`/party`) — open the Party storage GUI; `/pc` opens the PC GUI.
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
      spawn_detail_presets/ spawning/ tags/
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

## Known remaining work

- Visual tier/resource packs for vanilla clients; no client mod is included.
- PC boxes beyond the current single 30-slot PC, full Pokédex/detail GUIs and
  interactive battle choice GUI (the battle command currently auto-chooses
  moves on the next tick).
- Paper 1.21.11 runtime smoke test in CI and real in-game verification.
- Block/NPC/riding/cooking/fossil mechanics and full out-of-battle item effects.
- Some evolution and spawn condition variants that are not interpreted yet are
  reported by the loaders instead of being silently guessed.

## Licensing

See `LICENSE`, `LICENSE-MPL-2.0.txt` and `THIRD_PARTY_NOTICES.md`. Ported files
carrying the MPL header remain MPL-2.0; original project components are
proprietary All Rights Reserved. Cobblemon assets are not included. The
Showdown bundle and GraalJS runtime are not committed to this repository.
