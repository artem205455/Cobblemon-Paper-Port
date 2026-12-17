# Архитектура целевого Paper-плагина

## 1. Цель архитектуры

Нужен один Paper-плагин, который:

* работает на Paper 1.21.11 и JDK 21;
* использует Kotlin и Gradle Kotlin DSL;
* хранит данные в MySQL через HikariCP;
* переносит существующие алгоритмы и данные из `cobblemon-main`;
* не требует установки Fabric, Forge, NeoForge или Cobblemon;
* отделяет игровую логику от Paper API, визуализации и хранилища;
* допускает работу без клиентского мода: визуал — настолько, насколько это возможно через resource pack и серверные Display/частицы/звуки, без ложных обещаний полного рендера Cobblemon.

Главный архитектурный принцип: **`engine` ничего не знает о Paper, Bukkit, NMS, Showdown-графике и MySQL. Он знает только свои модели, порты и правила.**

## 2. Модули

```text
cobblemon-paper/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle/libs.versions.toml
├── engine/
│   └── src/main/kotlin/...
├── showdown/
│   └── src/main/kotlin/...
├── storage-mysql/
│   └── src/main/kotlin/...
├── visual/
│   └── src/main/kotlin/...
└── plugin/
    ├── src/main/kotlin/...
    └── src/main/resources/
        ├── plugin.yml
        ├── config.yml
        └── data/cobblemon/...
```

| Модуль | Зависит от | Не зависит от | Ответственность |
|---|---|---|---|
| `engine` | Kotlin stdlib, Gson, при необходимости DFU/MoLang как изолированные библиотеки | Paper, Bukkit, NMS, MySQL, Graal, клиентский рендер | Домен покемонов, виды/формы, данные, stats, capture, evolution, опыт, спавн-выбор, боевые модели, порты |
| `showdown` | `engine`, Gson, GraalJS/Truffle/ICU4J, ресурс `showdown.zip` | Paper, Bukkit, NMS, JDBC, визуальный рендер | Запуск Showdown, протокол команд/сообщений, интерпретация результата в события движка |
| `storage-mysql` | `engine`, HikariCP, MySQL Connector/J | Paper API, Bukkit, визуальный слой | Репозитории, транзакции, миграции, кэш, импорт старых NBT/JSON |
| `visual` | `engine`, Paper API, Adventure | Игровые формулы, JDBC | Display/Interaction/частицы/звуки, resource-pack tiers, клиентские возможности |
| `plugin` | все модули, Paper API, Paperweight-userdev при необходимости | — | Bootstrap, команды, listeners, config, permissions, API, интеграции, потоки |

Правила зависимостей:

* `engine` не импортирует `org.bukkit.*`, `io.papermc.paper.*`, `net.minecraft.*`.
* `engine` не импортирует `com.cobblemon.mod.common.client.*`, `net.minecraft.client.*`.
* `visual` не меняет состояние покемона и не пишет в MySQL; он только отображает проекцию.
* `storage-mysql` не содержит формул ловли/боя/спавна.
* `showdown` не знает Bukkit-игроков; получает `BattleParticipant`/`BattlePort`.
* Только `plugin` регистрирует команды, слушатели и связывает порты.
* Публичный API плагина — в `plugin.api`; внутренние классы не считаются API.

## 3. Пакеты `engine`

```text
com.cobblemon.paper.engine
├── core/                 Identifier, Text, Hitbox, Vector, RandomSource
├── data/                 DataRegistry, JsonRegistry, DataSource
├── pokemon/              Pokemon, Species, FormData, Gender, Status, Mark
├── stats/                Stat, Stats, IVs, EVs, Nature, StatProvider
├── experience/           ExperienceGroup, ExperienceCalculator
├── capture/              CaptureContext, CaptureCalculator, CatchRateModifier
├── evolution/            Evolution, Requirement, Progress, EvolutionService
├── spawning/             SpawnDetail, SpawnPool, SpawnCondition, Selector, SpawnService
├── moves/                MoveTemplate, MoveSet, Learnset
├── abilities/            AbilityTemplate, AbilityPool, Ability
├── items/                HeldItemDefinition, BagItemDefinition, ItemRef
├── storage/              PokemonStore, PartyStore, PCStore, RepositoryPort
├── battle/               Battle, BattleSide, BattleActor, BattlePokemon, BattleMessage
├── pokedex/              Pokedex, DexRecord, Progress
├── world/                WorldPort, BiomeRef, StructureRef, BlockRef
└── api/                  доменные события и расширения
```

Правило: в `engine` не переносится `net.minecraft.resources.ResourceLocation`; используется `Identifier(namespace, path)`. Адаптер Paper превращает `org.bukkit.NamespacedKey`/NMS `ResourceLocation` в `Identifier` на границе.

## 4. Потоки и владение состоянием

### 4.1. Основной поток сервера

Допустимо:

* Bukkit/Paper events и команды;
* чтение и изменение мира;
* телепортация и изменение display/marker-сущностей;
* отправка сообщений, звуков и ресурспака;
* публикация готовых результатов в домен.

Недопустимо:

* JDBC/Hikari вызовы;
* ожидание Showdown;
* тяжёлая сериализация или генерация моделей;
* длительные циклы по всем игрокам/чанкам;
* изменение домена без перехода в основной поток, если это связано с Bukkit-состоянием.

### 4.2. Асинхронный executor

Используется для:

* всех запросов MySQL;
* батчей сохранения;
* импорта старых данных;
* сериализации/десериализации JSON;
* расчётов, не требующих мира.

Результат передаётся в основной поток через Paper scheduler. Домен и кэш должны быть потокобезопасны: неизменяемые снимки (snapshot) + явная версия (revision), а не разделяемая мутация из двух потоков.

### 4.3. Поток Showdown

Showdown живёт в отдельном потоке/контексте, как в оригинальном `ShowdownThread`. Вход/выход:

```text
Engine BattleService
    -> ShowdownPort.startBattle(...)
    -> Showdown (JS)
    -> BattleMessage (сырой протокол)
    -> ShowdownInterpreter (engine)
    -> BattleEvents (engine)
    -> Paper adapter (сообщения/звук/визуал)
```

Все обращения к Bukkit/миру из результата боя откладываются в основной поток. Ошибка или таймаут Showdown завершает только соответствующий бой, а не сервер.

## 5. Модель сущности покемона

### 5.1. Разделение

```text
engine.PokemonActor
  - uuid, pokemonId, position, rotation, velocity
  - state (idle/moving/flying/battle/fainted)
  - AI intent, target, cooldowns, riding state
  - ссылка на Pokemon
  - тик/команды движения и взаимодействия
        |
        v
Paper.PokemonPresence
  - связь с Interaction/Display/marker
  - hitbox, spectator-видимость, звуки, частицы
  - пакетные обновления
        |
        v
visual.VisualBackend
  - ModernDisplayBackend (>= 1.19.4)
  - LegacyVisualBackend (< 1.19.4)
  - OptionalClientModBackend (если когда-либо появится)
```

`PokemonActor` — источник истины для игры. `PokemonPresence` и display-сущности — только представление и физический якорь. Destruction/reload display-сущностей не должен уничтожать покемона в хранилище.

### 5.2. Почему не Armor Stand и не «декоративная сущность»

Armor Stand не является универсальной заменой: он не даёт нужных пакетных обновлений позы, не масштабируется на десятки частей и исторически используется как костыль. В архитектуре он допустим только как минимальный hitbox/legacy-якорь, если другого варианта нет для старого протокола; основная логика всегда остаётся в `PokemonActor`.

Display-сущности (ItemDisplay/BlockDisplay/TextDisplay) дают ванильный клиентский рендер без мода, но:

* существуют только с 1.19.4;
* не читают Bedrock `.geo.json` и не исполняют Bedrock animation controllers;
* требуют серверного обновления transform;
* дороги при большом числе частей/сущностей.

Поэтому ModernDisplayBackend использует ограниченное число display-частей на покемона и LOD. LegacyVisualBackend для 1.16.5–1.19.3 использует частицы/звуки/actionbar/спрайты в интерфейсе и не обещает 3D-модель.

### 5.3. Движение и ИИ

* Позиция и скорость считаются в `engine` (или в Paper-адаптере движения, если нужна коллизия мира).
* Коллизия/пути используют Paper API только в основном потоке.
* Pathfinding-запросы ставятся в очередь с бюджетом на тик; результаты применяются в основном потоке.
* Для каждого актора — ограничение частоты пересчёта пути и числа попыток.
* Нельзя тикать full Brain каждого покемона каждый серверный тик без бюджета.

## 6. Боевая подсистема

```text
BattleManager (engine)
   ├─ BattleRegistry: battleId -> Battle
   ├─ ShowdownPort -> GraalShowdownService
   ├─ ShowdownInterpreter -> BattleMessage -> Instruction
   ├─ BattleRules (правила, запреты, формат)
   ├─ BattleSide/Actor/BattlePokemon (снимок состояния)
   └─ BattleEventPublisher (engine events)
             |
             +--> BattlePersistence (опционально)
             +--> PaperBattleView (сообщения, звук, частицы, GUI)
```

Что сохраняется:

* интерфейс `ShowdownService` и `ShowdownInterpreter`;
* команды `>startbattle`, `>endbattle`, `>receiveData`, `>afterSpeciesInit` и формат сообщений;
* интерпретатор инструкций `move`, `switch`, `-damage`, `-heal`, `faint`, `-boost`, `-fieldstart`, `-weather`, `win` и др.;
* `BattleFormat`, `BattleRules`, `BattleSide`, `BattleActor`, `BattlePokemon`;
* порядок `dispatch`/`future`/`holds` (или его явный аналог), чтобы не менять очерёдность ходов.

Что меняется:

* сетевые пакеты клиенту заменяются на `BattleViewPort`;
* `runOnServer` заменяется на `ServerScheduler` Paper;
* `MinecraftServer`/`ServerPlayer` заменяются на `BattleParticipant`/`PlayerRef`;
* клиентская анимация и звук — на `VisualPort`.

Нельзя переносить формулы урона в Kotlin вместо Showdown: это создаст вторую реализацию. Основной источник — `showdown.zip`; Kotlin-код отвечает только за обмен и применение результатов.

## 7. Хранилище MySQL

### 7.1. Схема

Минимальные таблицы:

```sql
CREATE TABLE schema_migrations (
    version     INT PRIMARY KEY,
    applied_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE players (
    uuid        BINARY(16) PRIMARY KEY,
    name        VARCHAR(16) NULL,
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE pokemon (
    uuid        BINARY(16) PRIMARY KEY,
    species     VARCHAR(128) NOT NULL,
    form        VARCHAR(128) NOT NULL,
    level       INT NOT NULL,
    payload     JSON NOT NULL,
    payload_version INT NOT NULL,
    revision    BIGINT NOT NULL DEFAULT 1,
    updated_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE stores (
    store_uuid  BINARY(16) PRIMARY KEY,
    owner_uuid  BINARY(16) NOT NULL,
    store_type  VARCHAR(32) NOT NULL,  -- PARTY, PC, CUSTOM
    revision    BIGINT NOT NULL DEFAULT 1,
    updated_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE store_slots (
    store_uuid  BINARY(16) NOT NULL,
    position    VARCHAR(128) NOT NULL,
    slot_index  INT NOT NULL,
    pokemon_uuid BINARY(16) NULL,
    PRIMARY KEY (store_uuid, slot_index)
);

CREATE TABLE player_data (
    uuid        BINARY(16) PRIMARY KEY,
    payload     JSON NOT NULL,
    payload_version INT NOT NULL,
    revision    BIGINT NOT NULL DEFAULT 1
);

CREATE TABLE player_pokedex (
    uuid        BINARY(16) PRIMARY KEY,
    payload     JSON NOT NULL,
    payload_version INT NOT NULL
);

CREATE TABLE player_tm_moves (
    uuid        BINARY(16) PRIMARY KEY,
    payload     JSON NOT NULL,
    payload_version INT NOT NULL
);

CREATE TABLE battle_snapshots (
    battle_uuid BINARY(16) PRIMARY KEY,
    payload     JSON NOT NULL,
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
```

`payload` — каноническая сериализация исходной модели (`Pokemon`/`GeneralPlayerData`/`PokedexManager`/`TMMoveManager`), а не плоский набор полей, который теряет данные. Индексы по `owner_uuid`, `species`, `store_type`, `store_uuid` добавляются после замеров запросов.

### 7.2. Транзакции

* Загрузка — `SELECT` в async executor; кэш получает неизменяемый снимок.
* Сохранение — `BEGIN`; `SELECT ... FOR UPDATE` по `stores`/`players`; upsert слота и покемона; проверка `revision`; `COMMIT`.
* При несовпадении `revision` — конфликт, повторная загрузка или отказ с логом; нельзя молча перезаписывать более новое состояние.
* Все SQL — через `PreparedStatement`; никакой конкатенации пользовательских строк.
* Батч-сохранение по интервалу и при выходе игрока; при остановке сервера — дождаться завершения executor с таймаутом.
* Никаких JDBC-вызовов из main thread; в тестах это проверяется отдельным правилом/тестом.

### 7.3. Импорт старых данных

Первый импорт читает оригинальные NBT/JSON-файлы или Mongo-экспорт, декодирует исходными codec/адаптерами и пишет в MySQL с `payload_version`. Оригинальные файлы не удаляются автоматически. Импорт идемпотентен по UUID/position; повторный запуск не создаёт дубликаты.

## 8. Data Registry и ресурсы

```text
Paper plugin
  -> ResourceSource (jar data/cobblemon + datapack overlay + пользовательский каталог)
  -> DataRegistryLoader (Gson + адаптеры исходной схемы)
  -> engine.PokemonSpecies / Moves / Abilities / SpawnPools / ...
```

Порядок загрузки сохраняется по зависимостям, как в `CobblemonDataProvider`: сначала признаки/скрипты, затем виды/способности/приёмы/спавн-пулы, затем зависимые реестры. Ошибка одного файла логируется с ID и не должна молча подменять данные пустым значением, если оригинал считал это ошибкой.

Для datapack-совместимости `ResourceSource` должен поддерживать переопределение файлов из внешнего каталога/датапака с тем же приоритетом, что и оригинальный `ResourceManager`. В первой версии допустим фиксированный root `plugins/Cobblemon/datapack` с явной документацией, если полноценный серверный datapack-загрузчик слишком дорог.

`showdown.zip` распаковывается в `plugins/Cobblemon/showdown` по версии из `showdown.json`; перед распаковкой проверяются контрольная сумма/версия. Бинарный архив не модифицируется при сборке.

## 9. Визуальный модуль

### 9.1. Интерфейс

```kotlin
interface VisualBackend {
    fun spawn(presence: PokemonPresence, pokemon: PokemonSnapshot): VisualHandle
    fun update(handle: VisualHandle, state: VisualState)
    fun despawn(handle: VisualHandle)
    fun play(handle: VisualHandle, effect: VisualEffect)
}
```

`VisualState` содержит только то, что нужно для отображения: вид/форму/блеск/размер, позицию/поворот, позу/анимацию, видимость, предмет в руке. Логика боя и хранение в `VisualState` не попадают.

### 9.2. Реализации

* `ModernDisplayBackend` — Paper 1.21.11, Display/Interaction, ограниченные модели/частицы/звук.
* `LegacyVisualBackend` — 1.16.5–1.19.3; частицы/звуки/actionbar/UI-спрайты, без обещания 3D-модели.
* `OptionalClientBridge` — только если когда-либо будет отдельный клиентский мод/плагин; в первой версии не является обязательным.

### 9.3. Resource Pack

Плагин отдаёт не один универсальный пак, а как минимум три варианта:

1. `pack-modern` — формат 1.21.11, современные item models/components;
2. `pack-via` — совместимый с 1.20.2–1.21.10 (overlays/поддерживаемые форматы);
3. `pack-legacy` — 1.16.5–1.20.1, старый pack format, без Display-моделей.

Раздача — по HTTPS URL с SHA-1/SHA-256 хэшем и prompt; выбор варианта на join по протоколу ViaVersion. Если HTTP-хостинг недоступен, предусмотреть локальный статический HTTP-сервер на JDK `HttpServer` с явным включением, портом, токеном и предупреждением о firewall. По умолчанию он выключен.

## 10. Конфигурация и права

Конфигурация плагина (`plugins/Cobblemon/config.yml`) содержит:

* `database.host/port/name/username/password` с возможностью переопределить из env (`COBBLEMON_DB_*`); пароль не логируется;
* `database.pool.maximumPoolSize/minimumIdle/connectionTimeout/...`;
* `storage.saveIntervalSeconds`;
* `spawner.*` — лимиты, интервалы, включение;
* `battle.showdown.*` — память/таймауты/логирование;
* `visual.*` — tier, максимальное число display/игрока, дальность, LOD;
* `resourcePack.modernUrl/hash`, `resourcePack.viaUrl/hash`, `resourcePack.legacyUrl/hash`;
* `compatibility.recommendUpdate` и минимально поддерживаемая версия.

Права — Bukkit permission nodes:

```text
cobblemon.command.admin
cobblemon.command.pokemon
cobblemon.command.spawn
cobblemon.command.battle
cobblemon.admin.reload
cobblemon.admin.database
...
```

Проверка через `player.hasPermission(...)`; LuckPerms и другие permission-плагины работают без прямой зависимости. Оригинальный `PermissionValidator` заменяется адаптером.

## 11. Публичный API и интеграции

Внутренние события домена не выдаются как Bukkit-события без стабильного контракта. Для аддонов публикуются:

* `CobblemonPaperApi` — доступ к видам, покемонам, спавну, бою, хранилищу;
* `CobblemonPaperEvent`/`CobblemonPaperEvents` — серверные события;
* read-only DTO, чтобы аддон не менял внутренние коллекции;
* отдельный API-модуль или пакет с явной стабильностью.

Внешние интеграции:

* ViaVersion — определить протокол/версию клиента и выбрать visual tier;
* ViaBackwards — только протокольная совместимость; не считать, что он исправляет RP;
* LuckPerms — совместимые permission nodes;
* placeholder-API — опционально, через softdepend.

## 12. Проверочные инварианты

1. `engine` компилируется без Paper/Bukkit/NMS/MySQL/Graal.
2. Ни один вызов JDBC не выполняется в main thread.
3. Сохранение стора атомарно и проверяет revision.
4. Одинаковые входы stats/capture/exp дают одинаковый результат с оригиналом.
5. Боевые сообщения обрабатываются только через Showdown-протокол.
6. Выключение визуального backend не ломает сохранение/бой/спавн.
7. Старый клиент не блокируется, но получает предупреждение и legacy-tier.
8. Оригинальные данные и лицензии остаются воспроизводимыми в сборке.
