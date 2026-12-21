# Third-Party Notices

This repository contains ported source code and uses third-party build and
runtime dependencies. Third-party binaries are not committed to this repository;
the build downloads them from Maven Central or the PaperMC repository. The CI
workflow builds a Shadow JAR for verification, uploads it as a short-lived
workflow artifact (`cobblemon-paper-jars`) and publishes the verified build to
the `ci-latest` prerelease for the owner's servers; it is not published to
GitHub Packages.

## Source code derived from Cobblemon

- **Cobblemon** — https://gitlab.com/cable-mc/cobblemon
- License: **Mozilla Public License 2.0 (MPL-2.0)**
- Copyright (C) 2023 Cobblemon Contributors
- Files in this repository that carry the MPL header are ported or derived from
  Cobblemon and remain under MPL-2.0. The full license text is in
  `LICENSE-MPL-2.0.txt`.
- The repository does not include Cobblemon model, texture, animation, sound,
  language or other asset files. Cobblemon assets have separate license files
  in the upstream repository (for example, Creative Commons notices next to
  model files) and are not redistributed here.
- Cobblemon species, Pokédex, spawn pool, spawn preset, tag, TM, berry,
  fossil, Poké Rod, NPC, NPC preset and mechanics JSON data is not committed to this
  repository. The Gradle build and the CI workflow fetch the original data
  directories from the upstream Cobblemon GitLab repository at pinned commit
  `5aba9a9c58f657037e336151589ef5fed2e11421` for build and runtime use.
  Those data files remain under Cobblemon's MPL-2.0 license and are not
  uploaded or published as a separate artifact.
- The random-battle and move/ability/item data used by the engine comes from
  `showdown.zip`, also fetched at build time from the same pinned Cobblemon
  commit. Pokémon Showdown itself is distributed under the MIT License:
  Copyright (c) 2011-2026 Guangcong Luo and other contributors
  (http://pokemonshowdown.com/). The MIT permission notice and warranty
  disclaimer are reproduced in the upstream bundle and apply to that
  component; the port does not relicense it.

## Build and runtime dependencies

| Component | Version | License | Usage |
|---|---|---|---|
| Paper API (`io.papermc.paper:paper-api`) | 1.21.11-R0.1-SNAPSHOT | GPL-3.0 (Paper/Bukkit/Spigot lineage; some parts MIT) | `compileOnly`; provided by the Paper server |
| Velocity API (`com.velocitypowered:velocity-api`) | 3.4.0 | MIT | `compileOnly` in the separate `velocity` plugin; provided by the Velocity proxy |
| Gson (`com.google.code.gson:gson`) | 2.13.2 | Apache-2.0 | `engine`/`storage-mysql`/`plugin`; relocated in Shadow JAR |
| HikariCP (`com.zaxxer:HikariCP`) | 6.3.3 | Apache-2.0 | MySQL connection pool; relocated in Shadow JAR |
| MySQL Connector/J (`com.mysql:mysql-connector-j`) | 9.2.0 | GPL-2.0 with Universal FOSS Exception | MySQL JDBC driver; relocated in Shadow JAR |
| Protocol Buffers (`com.google.protobuf:protobuf-java`) | 4.29.0 | BSD-3-Clause | Transitive dependency of MySQL Connector/J |
| SLF4J API (`org.slf4j:slf4j-api`) | 2.0.17 | MIT | Provided by the Paper server / test runtime |
| JUnit Jupiter (`org.junit.jupiter:junit-jupiter`) | 5.11.4 | EPL-2.0 | Test scope only |
| JUnit Platform Launcher (`org.junit.platform:junit-platform-launcher`) | 1.11.4 | EPL-2.0 | Test runtime only |
| Testcontainers (`org.testcontainers:junit-jupiter`, `org.testcontainers:mysql`) | 1.21.4 | MIT | Test scope only |
| Gradle Wrapper (`gradle-wrapper.jar`, `gradlew`, `gradlew.bat`) | 8.14.3 | Apache-2.0 | Build tooling; wrapper files are committed |
| Kotlin Gradle Plugin / Kotlin stdlib | 2.2.20 | Apache-2.0 | Build tooling / runtime |
| Shadow Gradle Plugin (`com.gradleup.shadow`) | 9.2.2 | Apache-2.0 | Build tooling; produces the Shadow JAR |
| GraalVM Polyglot API (`org.graalvm.polyglot:polyglot`) | 25.0.0 | UPL-1.0 (GraalVM Community Edition) | `compileOnly`; downloaded at runtime by the plugin loader into `plugins/Cobblemon/graaljs` |
| GraalJS language (`org.graalvm.js:js-language`) | 25.0.0 | UPL-1.0 (GraalVM Community Edition) | Showdown JS runtime; loaded by the plugin from `plugins/Cobblemon/graaljs`, not bundled in Shadow JAR |
| Truffle API/runtime/compiler (`org.graalvm.truffle:truffle-api`, `truffle-runtime`, `truffle-compiler`) | 25.0.0 | UPL-1.0 (GraalVM Community Edition) | Showdown JS runtime; loaded by the plugin from `plugins/Cobblemon/graaljs`, not bundled |
| Graal SDK (`org.graalvm.sdk:collections`, `nativeimage`, `word`, `jniutils`) | 25.0.0 | UPL-1.0 (GraalVM Community Edition) | GraalJS runtime dependencies; loaded by the plugin from `plugins/Cobblemon/graaljs`, not bundled |
| Graal regex (`org.graalvm.regex:regex`) | 25.0.0 | UPL-1.0 (GraalVM Community Edition) | Showdown JS runtime; loaded by the plugin from `plugins/Cobblemon/graaljs`, not bundled |
| Graal shadowed ICU4J (`org.graalvm.shadowed:icu4j`) | 25.0.0 | UPL-1.0 / Unicode-3.0 (ICU4J) | Showdown JS runtime; loaded by the plugin from `plugins/Cobblemon/graaljs`, not bundled |
| Paper 1.21.11 server JAR (runtime smoke test) | `1.21.11-133` | PaperMC / Mojang EULA | Downloaded only by `scripts/paper-smoke.py` in CI into `/tmp` for the runtime smoke test; not committed, uploaded or redistributed |

## Showdown runtime bundle

The Showdown bundle is MIT licensed; the GraalJS JARs are not committed and
are downloaded by the plugin loader on first start into
`plugins/Cobblemon/graaljs` (or resolved from the Gradle test classpath in
unit tests).

- `data/cobblemon/showdown.zip` is fetched during CI from the Cobblemon
  upstream repository at commit `5aba9a9c58f657037e336151589ef5fed2e11421`.
  It is the unmodified upstream bundle (not committed to this repository) and
  is extracted by the plugin at runtime into `plugins/Cobblemon/showdown`.
- The bundle's own license/provenance files are part of the upstream archive;
  a separate license audit is still required before redistributing this bundle
  outside the CI verification build. The port does not relicense the bundle.
- `data/cobblemon/showdown.json` records `showdownVersion`, which controls
  extraction/update of the runtime bundle.

## Generated resource pack

The optional resource pack produced by `/cobblemon resourcepack` is generated
entirely from code in this repository (`GeneratedResourcePack`: `BufferedImage`
icons, JSON models and `pack.mcmeta`). It contains no Cobblemon textures,
models, animations or sounds. Server owners host the generated ZIP themselves;
the plugin only records its SHA1 for the `resourcePack` configuration.

## Notes

- Paper API is a `compileOnly` dependency and is not included in the Shadow JAR.
- SLF4J is excluded from the Shadow JAR and is expected to be provided by the
  Paper server.
- Fabric, Forge and NeoForge runtime dependencies are not used by the Paper
  port; CI verifies that their packages are absent from the final JAR.
- No Cobblemon assets, passwords, tokens, keys, certificates or private keys
  are committed to this repository.
