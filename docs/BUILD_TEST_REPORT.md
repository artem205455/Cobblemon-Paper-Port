# BUILD_TEST_REPORT — Cobblemon Paper

## Статус

**РЕАЛЬНАЯ СБОРКА, ТЕСТЫ, SHADOW JAR, PAPER 1.21.11 + MYSQL 8.4 И РЕАЛЬНЫЙ
КЛИЕНТСКИЙ БОТ ВЫПОЛНЕНЫ В GITHUB ACTIONS И УСПЕШНО ПРОШЛИ.**

- Репозиторий: `https://github.com/artem205455/Cobblemon-Paper-Port`
- Workflow: `.github/workflows/ci.yml`
- Успешный запуск: https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50111679475
- Коммит проверки: `6b1d594b7a11bf93ab88a913ae8af7ce1023767d`
- Job: `Build, test and verify JAR` (`154510034128`)
- Результат: **success** за 3m 2s (сборка/тесты, проверка результатов,
  Shadow JAR, Paper 1.21.11 runtime smoke test с реальным клиентским
  ботом)

Локально на телефоне нет shell/JDK/Docker, поэтому проверка выполнялась
в CI на Ubuntu runner с JDK 21, Node.js 22 и Docker. Артефакты CI
намеренно не загружаются и не публикуются (нет `upload-artifact`,
Releases, Packages).

## Среда CI

| Компонент | Версия / значение |
|---|---|
| Runner | `ubuntu-latest` |
| JDK | Eclipse Temurin `21.0.13.1+2-LTS` |
| Gradle Wrapper | `8.14.3` |
| Kotlin | `2.2.20` |
| Paper API | `1.21.11-R0.1-SNAPSHOT` |
| Shadow | `9.2.2` |
| Gson | `2.13.2` |
| HikariCP | `6.3.3` |
| MySQL Connector/J | `9.2.0` |
| GraalVM Polyglot/JS/Truffle/Regex/ICU4J | `23.1.2` |
| JUnit Jupiter | `5.11.4` |
| JUnit Platform Launcher | `1.11.4` |
| Testcontainers | `1.21.4` |
| Тестовая MySQL | `mysql:8.4` (Testcontainers и Docker smoke) |
| Node.js | `22` |
| Клиентский бот | `mineflayer` `4.39.1`, `minecraft-protocol` `1.68.0` |
| Cobblemon data | GitLab commit `5aba9a9c58f657037e336151589ef5fed2e11421`, 1025 JSON видов + `ride_settings`/`seasonings`/`recipe/campfire_pot` |

## Сборка

Выполнено в CI:

```bash
npm install --prefix scripts --no-audit --no-fund
bash ./gradlew clean build --console=plain
```

Результат: **BUILD SUCCESSFUL**. Все модули `engine`, `storage-mysql`,
`plugin` скомпилированы; Shadow JAR собран; Docker-контейнер MySQL 8.4
поднялся; Testcontainers-тесты выполнены, включая реальные
Showdown-бои в GraalJS. После сборки прошли verify-test-results,
verify-jar и Paper runtime smoke с реальным клиентским ботом.

## Paper runtime smoke test и реальный клиентский бот

`scripts/paper-smoke.py` реально выполнен в CI после проверки JAR:

- скачан `paper-1.21.11-133.jar` (Paper 1.21.11 build 133);
- поднят MySQL 8.4 в Docker (`cobblemon-smoke-mysql`, порт 3307) с базой
  `cobblemon` и пользователем `cobblemon`;
- Shadow JAR `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar` скопирован
  в `plugins/`, создан `eula.txt` и `server.properties` (flat world,
  `online-mode=false`, `enforce-secure-profile=false`,
  `view-distance=2`, `simulation-distance=2`, без NPC/животных/монстров);
- сервер запущен на JDK 21 с `COBBLEMON_DB_*` переменными;
- в логе подтверждены `Done (`, `Cobblemon engine ready:`, `Showdown
  ready:` и после консольной команды `/pokemon reload` —
  `Configuration reloaded.`;
- после этого запущен реальный клиентский бот `node scripts/client-smoke.mjs`
  (mineflayer 4.39.1, Minecraft 1.21.11, offline-режим, бот `CobbleBot`);
- при входе бота скрипт выдал ему `op CobbleBot` через консоль сервера;
- бот прошёл шаги (каждый печатается как `STEP`/`PASS`):
  - `/pokemon info party 1` — `Party slot 1:` и `IVs:`;
  - Party/PC GUI `/pokemon`: заголовок `Pokémon Storage`, клик по кнопке
    `Pokédex` открывает Pokédex GUI; shift-click по слоту 1 переносит
    Pikachu в PC (`Moved Pikachu`); выбор PC-слота (`Selected Pikachu`),
    снятие выбора (`Selection cleared.`), выбор и клик по пустому слоту
    пати возвращает Pikachu (`Moved Pikachu`, пати занята, PC пуст);
  - `/pc` — заголовок `Pokémon Storage`, кнопка бокса;
  - `/pokedex` — список dex, клик открывает список видов (`Pokédex`),
    клик по виду печатает `Types:`;
  - `/cobblemon ability 1 static`, `move 1 1 quick_attack`, `item 1
    light_ball`, `feature 1 gimmighoul_coins 5`, `rename 1 Sparky`,
    `box 1 Smoke Box`, `box 1 wallpaper forest`;
  - `/cobblemon cook red_aprijuice cheri_berry cheri_berry` →
    `Cooked aprijuice_red x1` и `riding boosts acceleration 3, stamina
    -1`; предмет в инвентаре; `/cobblemon usecooked 1` →
    `Applied riding boosts to Pikachu Lv.10`;
  - `/pokemon give CobbleBot garchomp 50`, `/cobblemon ride 2` →
    `Now riding Garchomp Lv.50`, стиль `LAND`, маркер ArmorStand
    `(LAND)`; `/cobblemon dismount` → `Dismounted Garchomp Lv.50`, маркер
    удалён; Garchomp shift-click'ом переносится в PC;
  - блок PC (`giveblock pc`) в мире открывает GUI `Pokémon Storage`;
  - Healing Machine (`giveblock healing_machine`) → `Healing Machine
    restored 1 party Pokémon`;
  - Pasture (`giveblock pasture`): GUI `Pasture (`, депозит
    (`to the Pasture`, `Pasture (1/16)`), маркер `Pasture:`, вывод
    (`Withdrew Pikachu Lv.10`);
  - TM Machine (`giveblock tm_machine`): GUI `TM Machine`, клик без
    ингредиентов → `Missing for TM:`, выдача `blank_tm`/`electric_gem`
    x9/`magnet`, листание страниц кнопкой `Next page` до `Thunderbolt`,
    крафт → `Crafted TM: Thunderbolt`, `/cobblemon tm 1 thunderbolt` →
    `Taught thunderbolt to Pikachu`;
  - Campfire Pot (`giveblock campfire_pot`): добавление
    `medicinal_brew` (`Added cobblemon:medicinalbrew to the Campfire
    Pot`) и `oran_berry` (`Added seasoning Oranberry to the Campfire
    Pot`), приготовление крадучись → `Cooked potion x1`, зелье в
    инвентаре;
  - `/cobblemon npc spawn standard`: ArmorStand `Trainer`, телепорт к
    NPC, правый клик по сущности → `challenged you with`, `/battle
    status` → `Battle `, `/battle forfeit` → `forfeited`, `npc list`,
    `npc remove standard` → `Removed trainer`, маркер удалён;
  - `/pokemon battle 1 pidgey 5` → `A wild Pidgey Lv.5 appeared!`,
    `/battle status` → `Battle `, `/battle` → боевой GUI `Battle`,
    forfeit;
  - `/pokemon catch CobbleBot pikachu 5 master_ball` → `caught.`,
    `Caught Pikachu Lv.5`;
  - ожидание wild-маркера (ArmorStand с `Lv.`), телепорт, правый клик →
    wild-бой, forfeit;
- бот напечатал `CLIENT_SMOKE_RESULT PASSED` и отключился, после чего
  скрипт отправил `/stop`, сервер штатно завершился, контейнер MySQL
  удалён.

Результат smoke test: **PASSED** (клиентский бот завершился за ~30 секунд,
job целиком — 3m 2s). Артефакты при этом не загружались и не
публиковались.

## Результаты тестов

CI-скрипт `scripts/verify-test-results.py` проверил JUnit XML, отсутствие
пропущенных/упавших обязательных тестов и минимальные количества.

| Модуль | Тестовых методов | Результат |
|---|---:|---|
| `engine` | 81 | Все прошли |
| `storage-mysql` | 12 | Все прошли, MySQL 8.4 Testcontainers |
| `plugin` | 12 | Все прошли |
| **Итого** | **105** | **0 failed, 0 errors, 0 skipped** |

Проверенные наборы:

- `engine`: `StatsTest` (3), `PokemonJsonCodecTest` (8),
  `PlayerStoresTest` (7), `PokemonProgressTest` (3),
  `HeldItemEffectsTest` (3), `DropTableTest` (2), `MoveTemplatesTest` (4),
  `EvolutionTest` (7), `PokedexTest` (3), `SpawnerTest` (5),
  `TagRegistryTest` (2), `CaptureCalculatorTest` (4), `BattleRequestTest`
  (3), `ShowdownBattleTest` (4, реальный Showdown в GraalJS),
  `BreedingTest` (5), `GameItemsTest` (7: TMs/ягоды/ископаемые, включая
  `isRecipeIngredient("electric_gem")`, `isRecipeIngredient(
  "cobblemon:magnet")` и `isKnownItem("medicinal_brew")`),
  `NpcTest` (2), `RidingTest` (2: 13 `ride_settings`, jet/glider
  поведения, выражение `q.get_ride_stats` со статами и boost'ами,
  legacy `stats` + singular `behaviour`), `CookingTest` (3: 84 сезонности
  + 70 ягод + 116 рецептов, поиск сезонности без namespace, shaped/
  shapeless сетка, процессоры и `aprijuices.json`),
  `LegacyPokemonImportTest` (4: JSON, NBT/SNBT, MongoDB Extended JSON,
  UUID и конвертация старых полей).
- `storage-mysql`: `MysqlPokemonStoreRepositoryTest` (12).
- `plugin`: `PlayerSessionTest` (4), `GameplayServiceTest` (5),
  `GeneratedResourcePackTest` (3: модели/PNG/`pack.mcmeta`, item model
  definitions `assets/cobblemonpaper/items/<id>.json`,
  детерминированность без оригинальных ассетов, `block_<id>` модели для
  PC/Healing Machine/Pasture/TM Machine/Campfire Pot).

## Проверка JAR

`scripts/verify-jar.sh` успешно проверил:

- файл `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar` существует;
- внутри есть `CobblemonPaperPlugin.class`, `plugin.yml`, `config.yml`,
  index видов и все **1025** JSON видов;
- dex/dex entry/spawn pool/preset/tag/TM/berry/fossil/poké rod/NPC/
  NPC preset/mechanics/ride settings/seasonings/cooking recipe индексы и
  `showdown.zip`/`showdown.json`, а также данные TMs (334), ягод (70),
  ископаемых (15), поке-родов (48), NPC (4), NPC preset (1), mechanics
  (5), `ride_settings` (13), `seasonings` (84), `recipe/campfire_pot`
  (116) в ресурсах JAR;
- Gson, HikariCP и MySQL Connector/J перенесены в
  `com/cobblemon/paper/libs/...`;
- `plugin.yml` содержит раскрытую версию `0.1.0-SNAPSHOT`;
- `META-INF/services/java.sql.Driver` указывает на перенесённый класс драйвера;
- в JAR отсутствуют Fabric/Forge/NeoForge, Bukkit/Paper API, Brigadier,
  SpongePowered и SLF4J;
- GraalJS не бандлится в JAR (Paper скачивает `libraries` из `plugin.yml`);
- артефакты не загружались и не публиковались.

## Найденные и исправленные ошибки

В этой итерации реальные сборки/тесты/клиентский бот CI нашли и исправили:

- `RidingTest`: legacy-вид с `"stats"` + `"behaviour": {"key":
  "cobblemon:air/glider"}` (Beedrill) не получал статы, потому что
  `parseLegacyStats` складывал плоские `ranges` в LAND; теперь legacy
  статы привязываются к стилю из `behaviour.key` (AIR) — `RidingTest`
  прошёл.
- `CookingTest`/`/cobblemon cook`: сезонность искалась по ключу с
  namespace (`toShowdownId("cobblemon:cheri_berry")` =
  `cobblemoncheriberry`), а команда передавала `cheri_berry` без
  namespace; `CookingRegistry.seasoningFor` теперь ищет и по полному id, и
  по пути без namespace, а `cookCommand` передаёт канонический
  `definition.ingredient`.
- `PokemonGui`: выбор покемона сбрасывался при перерисовке GUI, потому что
  `player.openInventory` закрывает старый контейнер и Paper шлёт
  `InventoryCloseEvent` с причиной `OPEN_NEW`, а слушатель очищал выбор;
  теперь закрытие с `OPEN_NEW` и внутренняя перерисовка (`reopening`) не
  сбрасывают выбор — клиентские клики `Selected`/`Selection cleared.`
  работают.
- TM Machine: `TmRegistry.isRecipeIngredient` не находил `electric_gem` и
  `magnet` (namespace в `cobblemon:electric_gem` не совпадал с
  `electric_gem`); теперь сравниваются и полный id, и путь без namespace;
  `GameItemStacks.normalize` отбрасывает namespace, `countItem`/
  `consumeItem`/`missingForTm`/`craftTm` находят ингредиенты и крафтят TM.
- TM Machine сообщение: крафт печатал `Crafted TM: TM: Thunderbolt.`
  (двойное `TM:`), а запись GUI называлась `TM: TM: Thunderbolt`; теперь
  `Crafted TM: Thunderbolt.` и `TM: Thunderbolt`.
- Resource pack binding: `GameItemStacks.create` привязывал item model к
  нормализованному id без подчёркиваний (`cheriberry`), а генератор
  писал `cheri_berry.json`; теперь модель берётся из исходного id
  (`cheri_berry`, `aprijuice_red`, `tm_thunderbolt`), а генератор включает
  TM-ингредиенты и `medicinal_brew`/`medicinal_leek`.
- `PaperBattleListener`: ожидающие выбора боя авто-отвечались на
  следующем тике, из-за чего игрок не успевал воспользоваться боевым GUI
  или `/battle move`, а бой завершался до проверки; теперь авто-выбор
  откладывается на 60 тиков (3 с), и только если игрок не ответил.
- Клиентский бот `scripts/client-smoke.mjs`: `for...of` по объекту
  `entity.metadata` бросал TypeError; `compact` удалял `é` в `Pokédex`;
  `bot.activateEntity` шлёт `mouse: 0` вместо `INTERACT_AT`
  (`activateEntityAt`), а серверный `PlayerInteractAtEntityEvent` — это
  `mouse: 2`; `enforce-secure-profile=true` мешал чату offline-бота; бот
  не находил `Thunderbolt` на первой странице TM Machine (334 TM, 45 на
  страницу) — теперь листает `Next page`; `bot.placeBlock` требовал
  смещения в пределах досягаемости (были `dx=6`/`8`, стали `2`/`2`);
  `waitForWindow` мог уронить процесс unhandled rejection — добавлен
  no-op `catch`.
- Ранее исправлены: `AbilityPool.isHidden` рекурсия, Showdown
  `BattleStream` sync bridge, `Obtainable/+Past/+Unobtainable`,
  `CaptureCalculator` in-battle контекст, порядок EV в `BattleRequestTest`,
  Tyrogue nature в `EvolutionTest`, `has_move_type`/`property_range`/
  `attack_defence_ratio`, revisions Pokédex/PC-боксов в `PlayerStores`,
  `CaptureResolution`/`NamespacedKey`, `PcBoxes.defaults()` mutable
  revision, `HeldItemEffectsTest` типы, Everstone/Soothe Bell/Macho
  Brace/Power items, drops, `ExperienceGroup.pow`, `Stats.byKey`,
  MySQL upsert revision, Testcontainers 1.21.4, Hikari JDBC URL,
  volatile `acceptingTasks`, quit-save, `Natures`, JSON helpers и
  unclosed comments.

## Что остаётся не проверенным в игровом клиенте/мире

- Оригинальный (vanilla) Minecraft-клиент и визуальный рендер: проверка
  выполнена через mineflayer-бота (протокол 1.21.11), а не через
  графический клиент; модели/текстуры/анимации/звуки Cobblemon не
  включены, блоки-машины и NPC в мире не имеют собственных моделей
  (TileState + невидимые ArmorStand).
- Реальный маунт-сущность: riding проверен через серверное движение
  игрока (`speedExpr`, `walkSpeed`/`flySpeed`), маркер ArmorStand и
  снятие; визуальная модель маунта не проверялась.
- PC GUI: поиск, drag-and-drop, отдельный экран детального покемона и
  визуальные обои не проверялись.
- Doubles-режим боевого GUI, часть гиммиков/статусов вне Showdown и
  некоторые модовые/внешние контексты эволюции.
- Автоматическая миграция старого мира/БД (импорт инкапсулирован в
  `LegacyPokemonImporter`, но не запускается как фоновая задача).
- Встроенный хостинг resource pack (пакет создаётся командой и
  раздаётся по внешним URL).
- Длительная работа под нагрузкой и утечки потоков/соединений (проверены
  запуск, reload, клиентский сценарий и остановка).
