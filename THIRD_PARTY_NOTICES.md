# Third-Party Notices

This repository contains ported source code and uses third-party build and
runtime dependencies. Third-party binaries are not committed to this repository;
the build downloads them from Maven Central or the PaperMC repository. The CI
workflow builds a Shadow JAR for verification and does not upload or publish it.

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
- Cobblemon species JSON data is not committed to this repository. The CI
  workflow fetches `common/src/main/resources/data/cobblemon/species/` from the
  upstream Cobblemon GitLab repository at a pinned commit for build and test
  verification only; it is not uploaded as an artifact.

## Build and runtime dependencies

| Component | Version | License | Usage |
|---|---|---|---|
| Paper API (`io.papermc.paper:paper-api`) | 1.21.11-R0.1-SNAPSHOT | GPL-3.0 (Paper/Bukkit/Spigot lineage; some parts MIT) | `compileOnly`; provided by the Paper server |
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
| GraalVM Polyglot API (`org.graalvm.polyglot:polyglot`) | 23.1.2 | UPL-1.0 (GraalVM Community Edition) | `compileOnly`; downloaded at runtime by Paper `plugin.yml` `libraries` |
| GraalJS language (`org.graalvm.js:js-language`) | 23.1.2 | UPL-1.0 (GraalVM Community Edition) | Showdown JS runtime; Paper library, not bundled in Shadow JAR |
| Truffle API/runtime (`org.graalvm.truffle:truffle-api`, `truffle-runtime`) | 23.1.2 | UPL-1.0 (GraalVM Community Edition) | Showdown JS runtime; Paper libraries, not bundled |
| Graal SDK (`org.graalvm.sdk:collections`, `nativeimage`) | 23.1.2 | UPL-1.0 (GraalVM Community Edition) | GraalJS runtime dependencies; Paper libraries, not bundled |
| Graal regex (`org.graalvm.regex:regex`) | 23.1.2 | UPL-1.0 (GraalVM Community Edition) | Showdown JS runtime; Paper library, not bundled |
| Graal shadowed ICU4J (`org.graalvm.shadowed:icu4j`) | 23.1.2 | UPL-1.0 / Unicode-3.0 (ICU4J) | Showdown JS runtime; Paper library, not bundled |
| Paper 1.21.11 server JAR (runtime smoke test) | `1.21.11-133` | PaperMC / Mojang EULA | Downloaded only by `scripts/paper-smoke.py` in CI into `/tmp` for the runtime smoke test; not committed, uploaded or redistributed |

## Showdown runtime bundle

- `data/cobblemon/showdown.zip` is fetched during CI from the Cobblemon
  upstream repository at commit `5aba9a9c58f657037e336151589ef5fed2e11421`.
  It is the unmodified upstream bundle (not committed to this repository) and
  is extracted by the plugin at runtime into `plugins/Cobblemon/showdown`.
- The bundle's own license/provenance files are part of the upstream archive;
  a separate license audit is still required before redistributing this bundle
  outside the CI verification build. The port does not relicense the bundle.
- `data/cobblemon/showdown.json` records `showdownVersion`, which controls
  extraction/update of the runtime bundle.

## Notes

- Paper API is a `compileOnly` dependency and is not included in the Shadow JAR.
- SLF4J is excluded from the Shadow JAR and is expected to be provided by the
  Paper server.
- Fabric, Forge and NeoForge runtime dependencies are not used by the Paper
  port; CI verifies that their packages are absent from the final JAR.
- No Cobblemon assets, passwords, tokens, keys, certificates or private keys
  are committed to this repository.
