# FINAL_PORT_STATUS — Cobblemon Paper Port

Дата: 2026-12-16

## 0. Итоговый статус

**Фундамент порта реализован в исходниках, но реальная сборка и тесты не выполнялись.**
В этой среде нет shell, JDK 21 и Docker, а Revyl MCP не предоставляет терминал,
workspace или запуск Gradle. Поэтому:

- `./gradlew clean build` не запускался;
- компиляция Kotlin не подтверждена;
- unit-тесты не запускались;
- MySQL/Testcontainers-тесты не запускались;
- JAR не собран;
- новых игровых систем (GUI, Pokédex, бой, спавн, эволюции) не начиналось.

Всё ниже — состояние исходников и статической проверки, а не подтверждённый результат запуска.

## 1. Что реально реализовано (в исходниках)

### Gradle-каркас

- `settings.gradle.kts`: модули `engine`, `storage-mysql`, `plugin`.
- Корневой `build.gradle.kts`: Kotlin JVM 2.2.20, Shadow 9.2.2, JVM target 21, JUnit Platform.
- `gradle/libs.versions.toml`: Paper API `1.21.11-R0.1-SNAPSHOT`, Gson `2.13.2`,
  HikariCP `6.3.3`, MySQL Connector/J `9.2.0`, JUnit `5.11.4`,
  Testcontainers `1.21.3`, SLF4J `2.0.17`.
- Gradle Wrapper `8.14.3` (`gradlew`, `gradlew.bat`, `gradle-wrapper.jar`).
- `engine` копирует оригинальные `data/cobblemon/species` из
  `../cobblemon-main` во время сборки и генерирует
  `META-INF/cobblemon/paper/species-files.txt`; исходники `cobblemon-main`
  не изменялись.
- `plugin` собирает shadow JAR с переносом Gson, HikariCP и MySQL Connector/J
  и исключением SLF4J.

### `engine`

- `Identifier` — namespace/path идентификаторы с парсингом и `tryParse`.
- `Stat`, `Stats` — все статы, Showdown ID, identifier path, `defence`/`defense`,
  `special_defence`/`special_defense`; `PERMANENT`/`BATTLE_ONLY`.
- `PokemonStats`, `IVs`, `EVs` — значения, диапазоны, сумма EV 510, `add`,
  hyper-training, `copy`.
- `Nature`, `Natures` — все 25 природ.
- `StatProvider`, `CobblemonStatProvider` — формулы HP и остальных статов,
  Shedinja HP = 1, создание IV/EV.
- `ExperienceGroup`, `CachedLevelThresholds`, `ExperienceCalculator` — шесть
  кривых опыта и формула получения опыта.
- `Species`, `FormData`, `Pokemon`, `PokemonFactory` — серверная модель
  Pokémon, формы, fallback-правила, производные статы, лечение, уровень/опыт.
- `SpeciesJsonParser` — чтение оригинального JSON-формата видов и форм.
- `SpeciesRegistry` — загрузка индекса и всех видов с classpath.
- `PokemonJsonCodec` — канонический JSON v1: encode/decode всех полей текущей
  модели, проверки диапазонов, версии payload, колонок `StoredPokemon`, Party/PC.
- `StorageModels`, `PlayerStores`, `PokemonStoreRepository`,
  `StorageExceptions` — снимки, инварианты слотов, ревизии, интерфейс хранилища.

### `storage-mysql`

- `MysqlConfig` — валидация host/port/database/pool/timeout/ioThreads.
- `Uuids` — преобразование UUID в/из `BINARY(16)`.
- `SchemaMigrations` — таблицы `players`, `pokemon`, `stores`, `store_slots`,
  `schema_migrations`; уникальный индекс `store_slots.pokemon_uuid`;
  проверка существования индекса при повторе миграции 2.
- `MysqlPokemonStoreRepository`:
  - HikariCP + отдельный executor;
  - `load` — транзакционное чтение Party/PC и слотов;
  - `save` — одна транзакция на Party+PC, `SELECT ... FOR UPDATE` в
    детерминированном порядке, проверка revision, upsert `pokemon`,
    перезапись `store_slots`, удаление осиротевших `pokemon`,
    вставка/обновление `stores` с revision + 1;
  - `StorageConflictException` при устаревшем revision;
  - запись `players.name` без затирания пустым именем;
  - классификация SQL-ошибок, включая batch-нарушения целостности;
  - `close()` с ограниченным ожиданием executor и закрытием Hikari.

### `plugin`

- `CobblemonPaperPlugin`: `onEnable`/`onDisable`, загрузка конфигурации,
  асинхронная загрузка видов и открытие MySQL, установка движка на main thread,
  периодические сохранения, финальные сохранения при выключении.
- `PluginConfig`: чтение `config.yml`, env-overrides `COBBLEMON_DB_*`,
  валидация `saveIntervalSeconds`.
- `PlayerConnectionListener`: join/quit → `PlayerSessionService`.
- `PlayerSession`, `PlayerSessionService`: загрузка, кэш, dirty-флаги,
  очередь сохранений, rebase revision, ожидание quit-save при реконнекте,
  bounded shutdown, обработка ошибок загрузки/сохранения.
- Команды Brigadier: `/pokemon`, `/pokemon list`, `/pokemon info party <slot>`,
  `/pokemon info pc <slot>`, `/pokemon give <player> <species> [level]`,
  `/pokemon reload`, `/pc [slot]`; permission nodes в `plugin.yml`.
- `plugin.yml` (`name: Cobblemon`, main class, softdepend, permissions) и
  `config.yml` с зарезервированными секциями следующих этапов.

### Тесты и документация

- `engine`: `StatsTest`, `PokemonJsonCodecTest`, `PlayerStoresTest`.
- `storage-mysql`: `MysqlPokemonStoreRepositoryTest`.
- Документы: `ARCHITECTURE.md`, `MIGRATION_PLAN.md`, `DEPENDENCY_MAP.md`,
  `RESOURCE_MAP.md`, `REMOVAL_PLAN.md`, `TECHNICAL_REPORT.md`,
  `FOUNDATION_AUDIT.md`, `BUILD_TEST_REPORT.md`, этот файл.

## 2. Что осталось нереализованным

- Party/PC GUI и инвентарные интерфейсы; клики, защита от дюпа/потери данных.
- Pokédex, команда `/pokedex`, загрузка `dexes` и таблица `player_pokedex`.
- Боевая система, Showdown, способности, moveSet/боевые PP, статусы с таймерами.
- Спавн, захват, эволюции, разведение, торговля, обучение/яйца.
- Визуальные тиры, resource pack, ViaVersion-совместимость, конфиг-секции
  `spawner`, `battle.showdown`, `visual`, `resourcePack`, `compatibility`
  пока только зарезервированы.
- Полная модель оригинала: `ability`, `moveSet`/`benchedMoves`, `teraType`,
  `dmaxLevel`, `gmaxFactor`, `tradeable`, marks/aspects, cosmeticItem,
  `heldItemVisible`, fullness, rideStamina, persistentData, originalTrainerType,
  таймеры статусов и т.д.
- PC-боксы (30 × N), позиции/обои/имена боксов; сейчас один PC-стор на 30 слотов.
- Таблицы `player_data`, `player_pokedex`, `player_tm_moves`, `battle_snapshots`
  (есть только в плане архитектуры).
- Импорт старых NBT/JSON Cobblemon; текущий формат — собственный JSON v1.
- Повторное подключение к MySQL после ошибки на старте без рестарта сервера
  (`/pokemon reload` перечитывает конфиг, но не открывает новое подключение).
- Paper-интеграционные тесты и запуск на настоящем сервере Paper 1.21.11.
- Unit-тесты для `plugin`-модуля (жизненный цикл, команды, permissions,
  join/quit/autosave/shutdown) отсутствуют.

## 3. Результат компиляции

**Компиляция не выполнялась.** Нет подтверждённых compiler warnings, ошибок
компиляции или успешного `compileKotlin`.

Статически проверены и исправлены потенциальные проблемы:

- `IVs.copy()` / `EVs.copy()` — устранён shadowing `apply`, из-за которого
  копия теряла значения и hyper-training.
- `SchemaMigrations` — миграция 2 теперь проверяет наличие индекса через
  `information_schema.statistics` и переживает повтор после сбоя.
- `MysqlPokemonStoreRepository` — batch-нарушения уникальности теперь
  распознаются через `BatchUpdateException`/`nextException`/SQLState 23
  и превращаются в `StorageException`, а не в `StorageUnavailableException`.
- `PlayerStoresTest` — локальная переменная `pokemon` переименована в `member`,
  чтобы не перекрывать helper `pokemon(index)` в initializer.
- Hikari получил `driverClassName = "com.mysql.cj.jdbc.Driver"` (Shadow
  переносит строку при relocation); `plugin` получил `compileOnly`
  Hikari/MySQL/SLF4J для разрешения metadata `storage-mysql`.
- JUnit Platform Launcher закреплён на `1.11.4`; `plugin` получил test-dependencies
  для JUnit, чтобы общий `useJUnitPlatform()` не зависел от транзитивного BOM.
- `reloadRuntimeConfig()` теперь перехватывает не только `ConfigException`,
  но и `RuntimeException` при перезагрузке конфигурации.
- `onJoin` больше не удаляет pending quit-save до его завершения: повторный
  реконнект с последующим выходом ждёт сохранение, и `shutdown` видит его.
- `onDisable` перехватывает ошибку `sessionService.shutdown()`, а shutdown
  продолжает финальные сохранения, если сериализация одной сессии упала.
- Устранена возможная гонка двойного закрытия repository при `onDisable`
  во время асинхронного открытия хранилища.
- Ранее (аудит фундамента): `Stats.fromKey("defence")`, сигнатура
  `Commands.register` для Paper 1.21.11, версия Paper API, `standardForm`
  в `Species.forms`, volatile `acceptingTasks`, уникальный ключ слота,
  запись `players.name`, логирование ошибки quit-save, порядок поиска
  `Natures`, безопасная регистрация команд.

Это статическая проверка, а не подтверждение компилятора.

Ожидаемый путь JAR после успешной сборки:
`plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar`.
**Сейчас JAR не собран и не подтверждён.**

### Команды для локальной проверки

```bash
cd cobblemon-paper
java -version                    # нужен JDK 21
./gradlew --version
./gradlew clean build            # нужны JDK 21 и Docker для Testcontainers
```

Если Docker пока нет, можно отдельно проверить компиляцию и unit-тесты:

```bash
./gradlew :engine:test
./gradlew :plugin:compileKotlin
./gradlew :storage-mysql:test     # только при запущенном Docker
```

Но полный `build` без Docker не сможет выполнить
`storage-mysql:test`; это не считается полноценной проверкой.

После запуска `./gradlew clean build` проверить JAR:

```bash
ls -l plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar
```

## 4. Результаты unit-тестов

**Не выполнялись.** Подтверждённых passed/failed нет.

| Файл | Тестовых методов | Статус |
|---|---:|---|
| `engine/.../stats/StatsTest.kt` | 3 | Не запускались |
| `engine/.../data/PokemonJsonCodecTest.kt` | 8 | Не запускались |
| `engine/.../storage/PlayerStoresTest.kt` | 7 | Не запускались |
| `storage-mysql/.../MysqlPokemonStoreRepositoryTest.kt` | 9 | Не запускались |

Итого: **27 тестовых методов** (18 в `engine`, 9 в `storage-mysql`),
из них 0 подтверждённо пройдено и 0 подтверждённо упало, потому что запуск
не выполнялся. В `plugin` unit-тестов нет.

Что покрывают тесты (по исходникам):

- `StatsTest`: все статы, showdown/identifier/namespaced/legacy-ключи,
  `defence`/`defense`, `special_defence`/`special_defense`, копирование IV/EV.
- `PokemonJsonCodecTest`: загрузка всех 1025 видов и форм, проверка baseStats
  и standardForm, точные данные Pikachu, round trip всех полей, payload без
  опциональных полей, отказ некорректных payload, проверка колонок
  `StoredPokemon`, round trip Party/PC.
- `PlayerStoresTest`: детерминированные UUID, заполнение слотов и overflow,
  перенос вместо дубликата, запрет Party+PC дубликата, границы слотов,
  соответствие capacity типу, rebase revision.
- `MysqlPokemonStoreRepositoryTest`: запись/замена/сохранение `players.name`,
  повтор миграции, пустая загрузка revision 0, save/load round trip,
  устаревший revision без записи, атомарный перенос Party↔PC и очистка
  сирот, повторные сохранения без изменений, запрет одного Pokémon UUID
  в двух сторах, конкурентные сохранения одного revision.

## 5. Результаты интеграционных тестов

**Не выполнялись.** Docker не запускался, Testcontainers-контейнер
`mysql:8.4` не поднимался, реальных результатов миграций/транзакций нет.

Все 9 тестов `MysqlPokemonStoreRepositoryTest` требуют Docker и MySQL 8.4.
Непроверенными остаются:

- применение миграций на реальной MySQL 8.4 и повторное применение;
- `SELECT ... FOR UPDATE` и optimistic revision;
- откат транзакции при конфликте/нарушении уникальности;
- удаление осиротевших строк `pokemon`;
- конкурентные `save` с одинаковым revision;
- `save` без изменений и монотонный рост revision;
- реальная работа HikariCP после Shadow-relocation;
- обработка недоступной MySQL на старте и во время работы.

## 6. Что ещё не проверено на настоящем Paper 1.21.11

- Компиляция против Paper API `1.21.11-R0.1-SNAPSHOT`.
- Загрузка плагина `Cobblemon` на Paper 1.21.11 и Java 21.
- Регистрация Brigadier-команд через `LifecycleEvents.COMMANDS`, alias `/party`.
- Permission-проверки и поведение `/pokemon give`, `/pokemon reload`, `/pc`.
- Слушатель join/quit и работа `PlayerSessionService` с реальными игроками.
- Периодические сохранения и финальные сохранения при остановке сервера.
- Поведение при недоступной MySQL на старте и в рантайме.
- Shadow JAR в рантайме Paper: relocated Gson/Hikari/MySQL, загрузка JDBC-драйвера,
  SLF4J от сервера, чтение сгенерированного индекса видов из JAR.
- Реальная загрузка 1025 видов и форм из ресурсов внутри JAR.
- Реальная сериализация/десериализация Party/PC и сохранение в MySQL.
- Отсутствие утечек потоков/соединений при выключении плагина.
- Отсутствие конфликтов с другими плагинами и версиями библиотек.

## 7. Незакоммиченные и незавершённые изменения

Проект **не является git-репозиторием**: в корне нет `.git`, истории коммитов,
веток и remote нет. Поэтому все файлы проекта — незакоммиченные изменения
на диске; коммитов и push не было.

В этой попытке изменены/добавлены:

- `engine/.../stats/IVs.kt`, `EVs.kt` — исправлено копирование;
- `engine/.../stats/StatsTest.kt` — тест копирования;
- `engine/.../storage/PlayerStoresTest.kt` — переименована локальная переменная;
- `storage-mysql/.../SchemaMigrations.kt` — идемпотентность миграции 2;
- `storage-mysql/.../MysqlPokemonStoreRepository.kt` — классификация
  constraint-ошибок, `driverClassName`;
- `storage-mysql/.../MysqlPokemonStoreRepositoryTest.kt` — тест повтора миграции;
- `plugin/.../CobblemonPaperPlugin.kt` — устранена гонка закрытия repository;
- `plugin/build.gradle.kts` — `compileOnly` Hikari/MySQL/SLF4J;
- `docs/BUILD_TEST_REPORT.md` — обновлён отчёт об ограничении;
- `docs/FINAL_PORT_STATUS.md` — этот файл.

Сборка не создавала артефактов; каталог `plugin/build/libs` с JAR не подтверждён.

## 8. Следующий шаг

1. На машине с JDK 21 и Docker выполнить `./gradlew clean build` в
   `cobblemon-paper` (или в CI с GitHub Actions и MySQL/Docker).
2. При ошибке прочитать полный лог, найти первопричину, исправить минимальный
   участок и повторить соответствующий тест.
3. После успешной сборки заменить `docs/BUILD_TEST_REPORT.md` реальными
   результатами и обновить этот файл (JAR, passed/failed, warnings).
4. Только после подтверждённой сборки и тестов переходить к Party/PC GUI и
   Pokédex; до этого не расширять архитектуру и не добавлять новые системы.

## 9. Связанные документы

- `docs/FOUNDATION_AUDIT.md` — аудит фундамента и список исправленных проблем.
- `docs/BUILD_TEST_REPORT.md` — отчёт о попытке реальной сборки (сейчас BLOCKED).
- `docs/ARCHITECTURE.md` — целевая архитектура и схема MySQL.
- `docs/MIGRATION_PLAN.md` — план миграции.
- `docs/TECHNICAL_REPORT.md` — технический отчёт и ответы на вопросы Stage 1.
