# Cobblemon Paper Port

Standalone Paper 1.21.11 Kotlin plugin port of selected Cobblemon systems using
original species JSON and formulas. This repository is a work in progress: the
current foundation, MySQL storage and server-side Party/PC GUI build and pass CI
(31 tests), while abilities, moves, items, spawning, capture, Pokédex, evolution
and Showdown battles are not yet implemented. See `docs/FINAL_PORT_STATUS.md` for
the exact status.

## Modules

- `engine` — Pokémon model, species/form loading, stats, IV/EV, natures, JSON
  codec, storage domain model.
- `storage-mysql` — MySQL schema migrations and MySQL/HikariCP repository.
- `plugin` — Paper plugin lifecycle, filesystem configuration, commands,
  player sessions and Shadow JAR packaging.

## Build requirements

- JDK 21
- Gradle Wrapper 8.14.3
- Docker for `storage-mysql` Testcontainers tests (`mysql:8.4`)
- Cobblemon species data available as a sibling folder:

  ```text
  workspace/
    cobblemon-main/common/src/main/resources/data/cobblemon/species/
    cobblemon-paper/
  ```

  Species data is not committed to this repository. CI fetches it from
  `https://gitlab.com/cable-mc/cobblemon.git` at a pinned commit.

## Local verification

```bash
cd cobblemon-paper
./gradlew clean build
bash scripts/verify-jar.sh
python3 scripts/verify-test-results.py
```

Without Docker only partial checks are possible:

```bash
./gradlew :engine:test
./gradlew :plugin:compileKotlin
```

The expected Shadow JAR path is
`plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar`.

## CI

`.github/workflows/ci.yml` runs on Ubuntu with JDK 21, builds all modules with
the project Gradle Wrapper, executes unit and MySQL Testcontainers tests,
verifies that the expected test suites actually ran, and verifies the resulting
Shadow JAR (relocations, species resources, no Fabric/Forge/NeoForge classes,
no server-provided Paper/SLF4J classes). CI does not upload artifacts or create
releases.

## Licensing

See `LICENSE`, `LICENSE-MPL-2.0.txt` and `THIRD_PARTY_NOTICES.md`. Ported files
carrying the MPL header remain MPL-2.0; original project components are
proprietary All Rights Reserved. Cobblemon assets are not included.
