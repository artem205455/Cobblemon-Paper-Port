# FINAL_PORT_STATUS — Cobblemon Paper Port

Дата: 2026-12-17

## 0. Итог

**СТАТУС: НЕ ЗАВЕРШЕНО.**

Фундамент, Party/PC GUI (серверная часть), MySQL-хранилище и CI доведены до
реальной сборки и успешных тестов. Однако это ещё **не полный автономный порт
Cobblemon**: способности, приёмы, предметы, спавн/экосистема, захват, Pokédex,
эволюция, полноценные бои Showdown, PC-боксы и часть Paper-runtime проверок
остаются нереализованными. Поэтому условия завершения из задания пока не
выполнены, и работа не заявляется как завершённая.

- GitHub-репозиторий: https://github.com/artem205455/Cobblemon-Paper-Port
- Видимость: репозиторий был публичным для временной проверки CI; перевод в
  Private выполняется отдельно после подтверждения sudo-режима GitHub.
- CI: **успешно**, запуск
  https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50004757185
  (коммит `c11e3b3c5a48cb63cbfdf16ee979d1aa4d2d30ff`).
- Итоговый JAR в CI:
  `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar` (собран и проверен в CI,
  но не загружен как artifact и не опубликован).
- Обязательные проверки CI: 31 тест (engine 18, storage-mysql 9, plugin 4),
  все прошли; 0 failed/errors/skipped; Shadow JAR проверен.

## 1. Что уже реализовано и проверено CI

### Gradle и сборка

- Многомодульный Gradle: `engine`, `storage-mysql`, `plugin`.
- Kotlin JVM `2.2.20`, JVM target 21, Gradle Wrapper `8.14.3`, Shadow
  `9.2.2`, Java 21.
- `gradle/libs.versions.toml`: Paper API `1.21.11-R0.1-SNAPSHOT`, Gson
  `2.13.2`, HikariCP `6.3.3`, MySQL Connector/J `9.2.0`, JUnit `5.11.4`,
  JUnit Platform Launcher `1.11.4`, Testcontainers `1.21.4`, SLF4J `2.0.17`.
- `./gradlew clean build` реально выполнен в GitHub Actions: все модули
  скомпилированы, unit/интеграционные тесты прошли, Shadow JAR собран.
- В `plugin/build.gradle.kts` Shadow JAR: Gson/Hikari/MySQL перенесены,
  SLF4J исключён (предоставляется Paper-сервером), `mergeServiceFiles()`.
- Species JSON не хранятся в репозитории; CI получает их из
  `https://gitlab.com/cable-mc/cobblemon.git` на закреплённом коммите
  `5aba9a9c58f657037e336151589ef5fed2e11421` (1025 файлов).

### `engine`

- `Identifier` — namespace/path, parse/tryParse.
- `Stats`, `Stat` — все статы, Showdown ID, identifier path,
  `defence`/`defense`, `special_defence`/`special_defense`, `PERMANENT`,
  `BATTLE_ONLY`.
- `PokemonStats`, `IVs`, `EVs` — значения, диапазоны, сумма EV 510,
  hyper-training, `copy`.
- `Nature`, `Natures` — все 25 природ, поиск по identifier/строке, случайная
  природа.
- `StatProvider`, `CobblemonStatProvider` — формулы HP и остальных статов,
  Shedinja HP = 1, создание IV/EV.
- `ExperienceGroup`, `CachedLevelThresholds`, `ExperienceCalculator` — шесть
  кривых опыта и формула получения опыта.
- `Species`, `FormData`, `Pokemon`, `PokemonFactory` — виды, формы,
  fallback-правила, производные статы, лечение, уровень/опыт, природы, IV/EV,
  moves, original trainer, ball, alpha, scale.
- `SpeciesJsonParser`, `SpeciesRegistry` — загрузка оригинального JSON всех
  1025 видов и форм; стандартная форма, baseStats, evYield и fallback.
- `PokemonJsonCodec` — собственный канонический JSON v1: encode/decode всех
  полей текущей модели, проверки диапазонов, `payloadVersion`, `StoredPokemon`
  и Party/PC.
- `StorageModels`, `PlayerStores` — снимки, инварианты слотов, одна копия
  Pokémon в одном месте, уникальные UUID, ревизии.

### `storage-mysql`

- `MysqlConfig` — валидация host/port/database/username/pool/timeout/ioThreads.
- `Uuids` — UUID ↔ `BINARY(16)`.
- `SchemaMigrations` — `players`, `pokemon`, `stores`, `store_slots`,
  `schema_migrations`; уникальный индекс `store_slots.pokemon_uuid`; повтор
  миграции 2 проверяется через `information_schema.statistics`.
- `MysqlPokemonStoreRepository`:
  - HikariCP, отдельный executor, `load`/`save` не блокируют main thread;
  - `load` в транзакции читает Party/PC и слоты;
  - `save` одной транзакцией: `SELECT ... FOR UPDATE` в детерминированном
    порядке, проверка revision, upsert `pokemon`, замена `store_slots`,
    удаление осиротевших `pokemon`, revision store + 1;
  - `StorageConflictException`, `StorageException`,
    `StorageUnavailableException`;
  - запись `players.name`, `allowPublicKeyRetrieval`, `useSSL=false`;
  - `close()` с ограниченным ожиданием executor и закрытием Hikari.

### `plugin`

- `CobblemonPaperPlugin`: загрузка конфигурации, асинхронная загрузка видов
  и открытие MySQL, установка движка на main thread, периодические сохранения,
  финальные сохранения, корректное закрытие при disable, защита от гонок.
- `PluginConfig`: чтение `plugins/Cobblemon/config.yml`, env-переопределения
  `COBBLEMON_DB_*`, валидация интервала сохранений.
- `PlayerConnectionListener`, `PlayerSession`, `PlayerSessionService`:
  join/quit, ожидание pending quit-save при реконнекте, dirty/mutationVersion,
  in-flight сохранения, rebase revision, shutdown с ограниченным ожиданием,
  обработка load/save ошибок без падения сервера.
- Команды Brigadier: `/pokemon` (GUI Party), `/pokemon list`,
  `/pokemon info party|pc <slot>`, `/pokemon give <player> <species> [level]`,
  `/pokemon reload`, `/pc [slot]` (GUI PC); permission nodes в `plugin.yml`.
- **Party/PC GUI**: серверные инвентари Paper для Party и PC:
  - `/pokemon` и `/pc` открывают GUI (для игрока; для консоли — текстовый вывод);
  - отображение Pokémon: имя, форма, тип, природа, пол, shiny/alpha, IV/EV,
    приёмы;
  - клик по Pokémon выбирает его; клик по пустому слоту перемещает; клик по
    занятому слоту меняет местами; повторный клик снимает выбор;
  - shift-click перемещает в первый свободный слот другого стора;
  - изменения помечают сессию dirty и запускают сохранение;
  - `PlayerSession.move` и `moveToFirstFree` проверяют границы и инварианты;
  - GUI-события `InventoryClickEvent`, `InventoryDragEvent`,
    `InventoryCloseEvent` обрабатываются в `PokemonGuiListener`.
- Тесты: `PlayerSessionTest` (4) проверяет place/move/swap/перемещение между
  сторами/некорректные операции.

### CI

- `.github/workflows/ci.yml`: Ubuntu, JDK 21, Gradle Wrapper, получение
  Cobblemon species JSON, `clean build`, проверка JUnit XML, проверка Shadow
  JAR, проверка отсутствия секретов.
- `scripts/verify-test-results.py` требует реального выполнения всех
  обязательных тестов и отсутствия failed/errors/skipped.
- `scripts/verify-jar.sh` проверяет наличие всех 1025 видов, relocated
  зависимости, service-файл MySQL, версию `plugin.yml`, отсутствие
  Fabric/Forge/NeoForge/Bukkit/Paper/SLF4J в JAR.
- CI не использует `upload-artifact`, GitHub Releases, Packages и не публикует
  JAR.

## 2. Что реализовано частично

- **Party/PC GUI**: есть серверные инвентари, выбор/перемещение/обмен и
  shift-click между Party/PC. Пока нет PC-боксов (30×N), обоев, переименования,
  поиска, окна подробностей Pokémon, редактирования приёмов/способности/
  предметов, drag-and-drop и защиты от всех возможных дюпов GUI. GUI не
  проверялся в реальном Paper-клиенте.
- **Pokémon**: модель — подмножество оригинала. Нет `ability`, полноценного
  `MoveSet`/benchedMoves, `teraType`, `dmaxLevel`, `gmaxFactor`, `tradeable`,
  marks/markings, `cosmeticItem`, `heldItemVisible`, fullness, rideStamina,
  статусов с таймерами и других полей оригинала.
- **Хранилище**: PC — один стор на 30 слотов, без боксов; `players.name`
  записывается, но нет `player_data`, `player_pokedex`, `player_tm_moves`,
  `battle_snapshots`.
- **Опыт**: формулы и кривые перенесены, но боевая выдача опыта, повышение
  уровня с изучением приёмов и эволюцией не подключены.
- **Формы**: загрузка форм, aspect-fallback и standardForm реализованы;
  условные формы/фичи, `features`, `battleOnly`, `dynamaxBlocked`,
  `requiredMove`/`requiredItem` не интерпретируются.

## 3. Что ещё не реализовано

- **Способности, приёмы и предметы**: нет полноценных реестров
  `Abilities`, `Moves`, `Items`, их данных из Showdown, типов урона, категорий,
  PP/приоритетов, эффектов, удержания предметов и способностей в модели.
- **Спавн и экосистема**: нет `spawn_pool_world`, `spawn_rules`, habitat pools,
  биомов, времени/погоды/блоков, весов спавна, NPC, спавн-байта и т.д.
- **Захват покемонов**: нет мячей/броска, формулы catch rate, статусов,
  анимаций, расхода мячей, регистрации caught/seen.
- **Pokédex**: нет загрузки `dexes`/`dex_entries`, прогресса seen/caught,
  GUI/dex command, dex additions, вариантов/форм, evolution display.
- **Эволюция**: нет загрузки `evolutions`/`preEvolution`, требований
  (level/item/trade/friendship/conditions), выполнения эволюции и событий.
- **Бои Pokémon Showdown**: нет интеграции с Showdown (GraalJS/JS-раннер,
  `showdown.zip`, протокол, выбор команд, очередь, исходы, смена Pokémon,
  статусы, способности, приёмы, погода, терра/динамакс и т.д.).
- **Paper-события и игровые механики**: нет реального запуска на Paper
  1.21.11, проверки GUI в клиенте, команд/permissions в сервере, сохранения
  при остановке сервера, мира, сущностей, спавна, захвата и боёв.
- **Визуальные тиры, resource pack, ViaVersion-совместимость, конфиг-секции
  `spawner`, `battle.showdown`, `visual`, `resourcePack`, `compatibility`**
  зарезервированы, но не используются.
- **Импорт старых NBT/JSON Cobblemon**; текущий формат — собственный JSON v1.
- **Полноценная Paper-интеграционная проверка** (реальный сервер и клиент).

## 4. Результаты CI и тестов

Успешный запуск:
https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50004757185

| Проверка | Результат |
|---|---|
| `bash ./gradlew clean build` в CI | **PASSED** |
| Компиляция `engine` | **PASSED** |
| Компиляция `storage-mysql` | **PASSED** |
| Компиляция `plugin` | **PASSED** |
| Unit-тесты `engine` | **18 passed** |
| MySQL Testcontainers-тесты `storage-mysql` | **9 passed** (MySQL 8.4) |
| Тесты `plugin` | **4 passed** |
| Всего тестов | **31 passed, 0 failed, 0 skipped** |
| Shadow JAR | **PASSED** |
| Проверка JAR | **PASSED**, 1025 species JSON |

Подробный отчёт: `docs/BUILD_TEST_REPORT.md`.

## 5. Исправленные ошибки

- `Stats.fromKey("defence")` — раньше DEFENCE загружался как 1 у всех 1025
  видов; исправлено.
- Paper `Commands.register` — исправлена сигнатура под 1.21.11.
- Paper API — закреплена версия `1.21.11-R0.1-SNAPSHOT`.
- `Species.forms` — стандартная форма добавляется первой.
- `acceptingTasks` — volatile вместо чтения `JavaPlugin.isEnabled`.
- Уникальный ключ `store_slots.pokemon_uuid` — один Pokémon в одном слоте.
- `players.name` — записывается при сохранении.
- Ошибка quit-сохранения — логируется даже после реконнекта.
- `Natures.getNature(String)` — порядок поиска как в оригинале.
- Регистрация команд — ошибка конфликта не ломает `onEnable`.
- `ExperienceGroup.pow` — исправлена видимость (private member extension не
  был виден в enum-entry телах).
- `Stats.byKey` — `buildMap` перекрывал enum `entries`; исправлено.
- `Pokemon` — устранён JVM clash `experience`/`setExperience`.
- `StoredStore` — добавлен `get(slot)`.
- MySQL upsert — устранена неоднозначность `revision` с row alias.
- Testcontainers — обновлён до `1.21.4`; добавлена диагностика Docker.
- Hikari JDBC URL — `useSSL=false&allowPublicKeyRetrieval=true` для MySQL 8.4.
- `IVs.copy`/`EVs.copy` — исправлена потеря значений.
- Миграция 2 — проверка существования индекса для повторного запуска.
- Batch-нарушения целостности — классифицируются как `StorageException`.
- Pending quit-save и shutdown — исправлены гонки жизненного цикла.
- JUnit Platform Launcher — закреплён `1.11.4`.

## 6. Лицензии и приватность

- Исходники порта, перенесённые из Cobblemon с MPL-заголовками, остаются под
  MPL-2.0 (`LICENSE-MPL-2.0.txt`, `THIRD_PARTY_NOTICES.md`).
- Оригинальные компоненты порта (без MPL-заголовков) — проприетарная лицензия
  All Rights Reserved (`LICENSE`).
- Модели, текстуры, звуки, языки и прочие ассеты Cobblemon в репозиторий не
  включены; их отдельные лицензии не нарушаются.
- Species JSON не публикуются в репозитории, а загружаются CI из публичного
  GitLab Cobblemon на закреплённом коммите только для сборки/проверки; CI не
  загружает и не публикует JAR.
- Проверено отсутствие паролей, токенов, ключей и сертификатов в репозитории.
- Репозиторий был публичным на время CI-проверки. Для перевода в Private
  требуется sudo-подтверждение GitHub; после подтверждения приватность нужно
  проверить фактически.

## 7. Условия завершения

- [x] Модули компилируются в реальном CI.
- [x] Обязательные написанные тесты реально выполняются и проходят.
- [x] CI успешно завершён.
- [x] Shadow JAR собирается и проверяется в CI.
- [x] Нет Fabric/Forge/NeoForge runtime dependencies в JAR.
- [ ] Реализованы все запланированные игровые системы (способности, приёмы,
      предметы, спавн, захват, Pokédex, эволюция, Showdown-бои, полный GUI).
- [ ] Нет незавершённых обязательных функций/заглушек.
- [ ] Проверена реальная работа на Paper 1.21.11 и в игровом клиенте.
- [ ] Репозиторий переведён в Private и приватность проверена.

**Вывод:** порт находится в состоянии рабочего фундамента с проверенной
сборкой, тестами и JAR, но **не завершён** как полноценный автономный
Cobblemon Paper Port.
