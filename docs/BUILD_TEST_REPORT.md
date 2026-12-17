# BUILD_TEST_REPORT — Cobblemon Paper

## Статус

**РЕАЛЬНАЯ СБОРКА, 110 ТЕСТОВ, SHADOW JAR, PAPER 1.21.11 + MYSQL 8.4,
ВСТРОЕННЫЙ PACK HOST И РЕАЛЬНЫЙ КЛИЕНТСКИЙ БОТ ВЫПОЛНЕНЫ В GITHUB
ACTIONS И УСПЕШНО ПРОШЛИ.**

- Репозиторий: `https://github.com/artem205455/Cobblemon-Paper-Port`
- Workflow: `.github/workflows/ci.yml`
- Успешный запуск: https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50156110171
- Коммит проверки: `321dc0829f114c73ee50ca46f92509d94400c714`
- Job: `Build, test and verify JAR` (`154666353359`)
- Результат: **success** за 3m 18s (сборка/тесты, проверка результатов,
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
| Cobblemon data | GitLab commit `5aba9a9c58f657037e336151589ef5fed2e11421`, 1025 JSON видов + `ride_settings`/`seasonings`/`recipe/campfire_pot` + оригинальные `assets/cobblemon/{models/item,models/block,textures/item,textures/block,sounds,sounds.json}` |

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
  в `plugins/`, создан `eula.txt`, `server.properties` (flat world,
  `online-mode=false`, `enforce-secure-profile=false`,
  `view-distance=2`, `simulation-distance=2`, без NPC/животных/монстров) и
  `config.yml` с `database` и `resourcePack.host.enabled: true`
  (`bind: 127.0.0.1`, `port: 8123`);
- сервер запущен на JDK 21 с `COBBLEMON_DB_*` переменными;
- в логе подтверждены `Done (`, `Cobblemon engine ready:`, `Showdown
  ready:`, `Built-in resource pack host started at
  http://127.0.0.1:8123/cobblemon-paper-generated.zip` (8 254 файла,
  SHA1 `be89e44e4874cc488d4ee0dc245b6d42d9e78ffe`) и после консольной
  команды `/pokemon reload` — `Configuration reloaded.`;
- после этого запущен реальный клиентский бот `node scripts/client-smoke.mjs`
  (mineflayer 4.39.1, Minecraft 1.21.11, offline-режим, бот `CobbleBot`);
- при входе бота скрипт выдал ему `op CobbleBot` через консоль сервера;
- бот прошёл шаги (каждый печатается как `STEP`/`PASS`):
  1. **Встроенный pack host**: оффер
     `http://127.0.0.1:8123/cobblemon-paper-generated.zip`, принятие,
     скачивание ZIP 50 299 103 байта с `X-Pack-SHA1`, проверка записей
     `COBBLEMON_PAPER_PORT_NOTICE.txt`,
     `assets/cobblemon/models/item/tm/electric_tm.json`,
     `assets/cobblemon/textures/item/berries/cheri_berry.png`,
     `assets/cobblemon/sounds.json`, `assets/cobblemon/sounds/use_item.ogg`,
     `assets/cobblemon/models/block/pc.json`,
     `assets/cobblemonpaper/items/tm_thunderbolt.json`,
     `assets/cobblemonpaper/items/block_pc.json`.
  2. `/pokemon info party 1` — `Party slot 1:` и `IVs:`.
  3. `/pokedex`: список dex → клик по dex (`Pokédex`) → клик по виду
     (`Types:`) + звук `cobblemon:gui.click`.
  4. `/cobblemon ability/move/item/feature/rename/box ...`: `now has
     ability static`, `can now use Quick Attack`, `now holding Light Ball`,
     `feature gimmighoul_coins set to 5`, `Renamed to`, `Box 1 renamed to
     'Smoke Box'`, `wallpaper set to forest`.
  5. `/cobblemon cook red_aprijuice cheri_berry cheri_berry` →
     `Cooked aprijuice_red x1`, `riding boosts acceleration 3, stamina
     -1`; `/cobblemon usecooked 1` → `Applied riding boosts to Pikachu
     Lv.10`, звук `cobblemon:block.campfire_pot.take_item`.
  6. `/pokemon give CobbleBot garchomp 50` → `/cobblemon ride 2` →
     `Now riding Garchomp Lv.50`, `(LAND)`, `The mount is a real horse
     entity.`, маунт-сущность `horse` с именем `Garchomp ... (LAND)`;
     24 пакета `vehicle_move` по 0.125 блока (3 блока) → позиция лошади
     через `/data get entity @e[type=horse,limit=1] Pos` меняется с
     `4.5` на `7.5` по x; `/cobblemon dismount` → `Dismounted Garchomp
     Lv.50`, маунт удаляется; Garchomp shift-click переносится в PC
     slot 1.
  7. **Party/PC GUI** `/pokemon`: заголовок `Pokémon Storage`, звук
     `pc.on`; выбор Garchomp (PC slot 1) → `Selected Garchomp Lv.50`,
     звук `pc.grab`; клик по party slot 1 → `Swapped Garchomp Lv.50`,
     новый GUI, звук `pc.drop`; обратный swap; drag через QUICK_CRAFT
     (slots 1+2) → `Moved Garchomp Lv.50`; shift-click обратно в PC;
     чат-поиск `pikachu` → `Pokémon Search: pikachu (1/1)`, выбор,
     `Details` → `Pokémon Details: Pikachu` (HP, ability, move1, Back);
     возврат в поиск и закрытие (звук `pc.off`).
  8. **Мировые блоки**: PC (`ender_chest`) → `Pokémon Storage`; Healing
     Machine (`blast_furnace`) → `Healing Machine restored 1 party
     Pokémon`, звук `block.healing_machine.active`; Pasture (`barrel`) →
     GUI `Pasture (`, депозит (`to the Pasture`, `Pasture (1/16)`, маркер
     `Pasture:`), вывод (`Withdrew Pikachu Lv.10`); TM Machine (`furnace`)
     → GUI `TM Machine`, клик без ингредиентов → `Missing for TM:`,
     выдача `blank_tm`/`electric_gem` x9/`magnet`, листание `Next page`
     до `Thunderbolt`, крафт → `Crafted TM: Thunderbolt` (звук
     `block.tm_machine.craft`), `/cobblemon tm 1 thunderbolt` →
     `Taught thunderbolt to Pikachu` (звук `item.tm.use`); Campfire Pot
     (`campfire`) → `Added cobblemon:medicinalbrew ...`,
     `Added seasoning Oranberry ...`, приготовление крадучись → `Cooked
     potion x1`, звуки `set`/`cook`.
  9. `/cobblemon npc spawn standard` → ArmorStand `Trainer`, телепорт,
     правый клик (`activateEntityAt`) → `challenged you with 6 Pokémon!`,
     `/battle status`, `/battle forfeit`, `npc list`, `npc remove
     standard` → `Removed trainer`, маркер удалён.
  10. `/pokemon battle 1 pidgey 5` → `A wild Pidgey Lv.5 appeared!`,
      боевой GUI `Battle`, `/battle catch master_ball` → `You caught
      Pidgey ...`, звук `poke_ball.throw`, GUI закрывается.
  11. `/pokemon catch CobbleBot pikachu 5 master_ball` → `caught.`,
      `Caught Pikachu Lv.5 ...`.
  12. Ожидание wild-маркера (ArmorStand с `Lv.`), телепорт, правый клик →
      wild-бой (`Battle `), forfeit.
  13. Выдача/экипировка Master Ball, ожидание wild-маркера, телепорт,
      правый клик → `Gotcha! ... was caught (Party slot 4)`, звук
      `poke_ball.capture_succeeded`, маркер удалён.
  14. **Миграция**: `/cobblemon migrate world <tmp>/world` (party JSON
      Bulbasaur Lv.7, PC JSON Charmander Lv.10, бинарный `legacy.dat`) →
      `Migration finished: 3 files, 2 Pokémon found, 2 imported, 1 players,
      1 skipped, errors: legacy.dat: binary NBT is not supported, export
      the store as JSON/SNBT`; повторный запуск → `0 imported`, `1 skipped`;
      `/cobblemon migrate db CobbleBot <mongo-export.jsonl>` → `Migration
      finished: 1 files, 1 Pokémon found, 1 imported`; `/pokemon info party
      5` → `Charmander Lv.10`, party 6 → `Bulbasaur Lv.7`; в `/pokemon` PC
      slot 2 (GUI slot 19) — Squirtle, party slot 6 (GUI slot 5) —
      Bulbasaur.
  15. **Doubles trainer battle**: `/pokemon heal` → `Healed 6 party
      Pokémon.`; `/cobblemon trainer standard doubles` → `Trainer Red
      challenged you with 6 Pokémon in a doubles battle!`; боевой GUI с
      `(Doubles)`, два активных ряда (слоты 0 и 9), иконки Active 1/2
      (8/17), партия 18–23, цели 27–30; клик по `+2` (Foe 2) → новый GUI
      с `+2` в именах приёмов; выбор приёма active 1 → `Choose a move for
      active Pokémon 2.`; выбор приёма active 2 → Showdown принимает оба
      выбора без `[Invalid choice]` и разрешает ход (`Turn 2` / следующий
      `Your turn!`); forfeit, GUI закрывается.
- бот напечатал `CLIENT_SMOKE_RESULT PASSED` и отключился, после чего
  скрипт отправил `/stop`, сервер штатно завершился, контейнер MySQL
  удалён.

Результат smoke test: **PASSED** (job `154666353359` — 3m 18s).
Артефакты при этом не загружались и не публиковались.

## Результаты тестов

CI-скрипт `scripts/verify-test-results.py` проверил JUnit XML, отсутствие
пропущенных/упавших обязательных тестов и минимальные количества.

| Модуль | Тестовых методов | Результат |
|---|---:|---|
| `engine` | 86 | Все прошли |
| `storage-mysql` | 12 | Все прошли, MySQL 8.4 Testcontainers |
| `plugin` | 12 | Все прошли |
| **Итого** | **110** | **0 failed, 0 errors, 0 skipped** |

Проверенные наборы:

- `engine`: `StatsTest` (3), `PokemonJsonCodecTest` (8),
  `PlayerStoresTest` (7), `PokemonProgressTest` (3), `HeldItemEffectsTest`
  (3), `DropTableTest` (2), `MoveTemplatesTest` (4), `EvolutionTest` (7),
  `PokedexTest` (3), `SpawnerTest` (5), `TagRegistryTest` (2),
  `CaptureCalculatorTest` (4), `BattleRequestTest` (3),
  `ShowdownBattleTest` (5: wild battle до победы, захват Master Ball,
  doubles-запрос с двумя активными и посадкой активных до switch-строк +
  forfeit, побег с лечением wild-покемона, загрузка данных/типов),
  `BreedingTest` (5), `GameItemsTest` (7), `NpcTest` (2), `RidingTest`
  (2), `CookingTest` (3), `LegacyPokemonImportTest` (4),
  `LegacyStoreImporterTest` (4: старый party JSON, старый PC store,
  SNBT + NDJSON Mongo, Mongo-документ с party+pc массивами).
- `storage-mysql`: `MysqlPokemonStoreRepositoryTest` (12).
- `plugin`: `PlayerSessionTest` (4), `GameplayServiceTest` (5),
  `GeneratedResourcePackTest` (3: оригинальные ассеты и привязка
  tm/berry/sounds/block; fallback-иконки и `block_<id>` модели;
  оригинальные модели PC/TM Machine/Pasture/Campfire Pot).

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
- оригинальные ассеты Cobblemon в JAR под
  `data/cobblemon/port-assets/assets/cobblemon/...` и индекс
  `META-INF/cobblemon/paper/original-asset-files.txt` (`>=500` записей,
  `>=200` item-моделей, `>=50` block-моделей, `>=100` item-текстур,
  `>=50` block-текстур, `>=50` звуков, есть `sounds.json`,
  `models/item/tm/electric_tm.json`, `models/item/cheri_berry.json`,
  `textures/item/berries/cheri_berry.png`, `sounds/use_item.ogg`,
  `sounds/ride/loop/wind_loop_stereo.ogg`);
- Gson, HikariCP и MySQL Connector/J перенесены в
  `com/cobblemon/paper/libs/...`;
- `plugin.yml` содержит раскрытую версию `0.1.0-SNAPSHOT`;
- `META-INF/services/java.sql.Driver` указывает на перенесённый класс
  драйвера;
- в JAR отсутствуют Fabric/Forge/NeoForge, Bukkit/Paper API, Brigadier,
  SpongePowered и SLF4J;
- GraalJS не бандлится в JAR (Paper скачивает `libraries` из
  `plugin.yml`);
- артефакты не загружались и не публиковались.

## Найденные и исправленные ошибки

В этой итерации реальные сборки/тесты/клиентский бот CI нашли и
исправили:

- `PokemonGui`: `event.cursor = null` не компилировался в Kotlin, потому
  что Paper API `InventoryClickEvent.getCursor()` помечен `@NotNull`;
  заменено на `event.setCursor(null)` (4 места) — `:plugin:compileKotlin`
  прошёл.
- Клиентский бот, riding: пакет `move_vehicle` в 1.21.11 называется
  `vehicle_move`; неизвестное имя сериализовалось как packet id 0
  (`accept_teleportation`) с пустым телом, сервер кикнул бота с
  `Failed to decode packet 'serverbound/minecraft:accept_teleportation'`.
  Имя исправлено; движение теперь отправляется 24 пакетами по 0.125 блока
  (по одному на тик), а не одним прыжком на 3 блока, потому что Paper
  отклоняет одиночный `MoveVehicle` дальше 0.25 блока как «moved wrongly»
  при свободной старой позиции. Лошадь реально прошла 3 блока на сервере.
- Клиентский бот, dismount: mineflayer 4.39.1 не очищает `bot.vehicle`
  при пустом `set_passengers` (проверяет только `passengers.includes(bot)`)
  и вешает внутренний `entityGone`-слушатель на `bot._client`, тогда как
  событие эмитится на `bot`. Бот теперь, как ванильный клиент, очищает
  `bot.vehicle` по сырым `set_passengers` (игрока нет в списке пассажиров)
  и `entity_destroy` (маунт удалён).
- Showdown присылает первый `|request|` раньше switch-строк того же
  батча: GUI открывался без активных покемонов (в doubles пустые слоты
  Active 1/2 — 8/17). В `PokemonBattle.handleRequest` добавлен
  `seatActivesFromRequest`: пока ни один активный слот не занят, активные
  берутся из `side.pokemon` с `active=true` (до switch-строк); позже
  switch-строки уточняют слоты. Добавлен тест
  `ShowdownBattleTest.doubles request seats both active Pokemon before
  switch lines` (5-й тест в наборе).
- Doubles GUI: цели Showdown — положительные слоты для противников
  (`+1` Foe 1, `+2` Foe 2), отрицательные — своя сторона (`-1` Ally a =
  сам пользователь, `-2` Ally b). Кнопки GUI были неверными (`-1` для
  Foe 2, буквы `a`/`b`), и Showdown отклонял выбор с
  `[Invalid choice] Can't move: Invalid target for Quick Attack`.
  `TARGET_LABELS` исправлены на `+1/+2/-1/-2`, `TARGET_PATTERN` принимает
  только `[+-]?[1-3]`, авто-выбор и AI для `adjacentAlly`/
  `adjacentAllyOrSelf` возвращают `-1`/`-2`; клиентский бот теперь
  проверяет цель `+2` и что Showdown принимает оба выбора и разрешает ход
  без `[Invalid choice]`.
- Клиентский бот, doubles: второй активный — Pidgey Lv.5 с двумя приёмами,
  а не 4; проверка GUI требовала все слоты 0–3/9–12. Теперь требуется
  первый приём каждого активного ряда (0 и 9), иконки Active 1/2, партия
  18–23 и цели 27–30.
- `PokemonGui.handleDrag`: Paper при отменённом `InventoryDragEvent`
  восстанавливает старое carried-состояние, поэтому `event.cursor = null`
  игнорировался на DENY и иконка могла вернуться в инвентарь при
  открытии нового окна. Перерисовка на следующем тике теперь очищает
  курсор через `player.setItemOnCursor(ItemStack(Material.AIR))` перед
  новым окном.
- Ранее исправлены (сохранено): `RidingTest` legacy `stats` +
  `behaviour.key`; `CookingTest`/`seasoningFor` без namespace; сброс
  выбора GUI при `OPEN_NEW`/перерисовке; `TmRegistry.isRecipeIngredient`
  без namespace; двойное `TM:` в сообщении/названии; привязка item model
  к исходному id (`cheri_berry`, `aprijuice_red`, `tm_thunderbolt`);
  `PaperBattleListener` авто-выбор через 60 тиков; `client-smoke.mjs`
  (`entity.metadata`, `compact`, `activateEntityAt` = mouse 2,
  `enforce-secure-profile=false`, листание TM Machine, радиус
  `placeBlock`, no-op rejection `waitForWindow`); `AbilityPool.isHidden`,
  Showdown `BattleStream` sync bridge, `Obtainable/+Past/+Unobtainable`,
  `CaptureCalculator` in-battle, EV order в `BattleRequestTest`, Tyrogue
  nature в `EvolutionTest`, `has_move_type`/`property_range`/
  `attack_defence_ratio`, revisions Pokédex/PC-боксов, `CaptureResolution`/
  `NamespacedKey`, `PcBoxes.defaults()` mutable revision,
  `HeldItemEffectsTest`, Everstone/Soothe Bell/Macho Brace/Power items,
  drops, `ExperienceGroup.pow`, `Stats.byKey`, MySQL upsert revision,
  Testcontainers 1.21.4, Hikari JDBC URL, volatile `acceptingTasks`,
  quit-save, `Natures`, JSON helpers и незакрытые комментарии.

## Что остаётся не проверенным в игровом клиенте/мире

- Оригинальный (vanilla) графический Minecraft-клиент и визуальный рендер:
  проверка выполнена через mineflayer-бота (протокол 1.21.11), а не через
  графический клиент; оригинальные модели/текстуры/звуки проверены как
  записи ZIP и sound-пакеты, но их отображение/воспроизведение на экране
  не проверялось. Блоки-машины в мире — ванильные материалы с PDC, без
  собственных блочных моделей; покемоны не имеют моделей/анимаций в мире;
  NPC/wild/pasture-маркеры — невидимые ArmorStand; обои боксов хранятся
  как имя без рендера.
- Реальные маунты: riding использует реальные управляемые сущности
  `Horse`/`OakBoat`/`HappyGhast`, проверены посадка, движение лошади на
  сервере (`vehicle_move`), смена стиля и снятие; невидимые маунты, их
  визуальная модель не проверялась.
- PC GUI: выбор/обмен/drag/shift-click/поиск/детальный экран проверены
  протокольным ботом; визуальный рендер инвентарей и обои без рендера.
- Doubles GUI проверен (оба активных, цель `+2`, принятие Showdown и
  разрешение хода); часть гиммиков/статусов вне Showdown и некоторые
  модовые/внешние контексты эволюции не моделируются.
- Миграция: старые JSON/SNBT/Mongo-экспорты импортируются командами
  (`migrate world|db|file`) и авто-миграцией при заданных `migration.*`
  путях; бинарный NBT (`.dat`/`.nbt`) не поддерживается и пропускается с
  сообщением `binary NBT is not supported`.
- Встроенный хостинг resource pack: JDK `HttpServer` отдаёт пак по
  `resourcePack.host.bind:port` или `publicUrl`; выключен по умолчанию,
  без CDN и HTTPS.
- Длительная работа под нагрузкой и утечки потоков/соединений (проверены
  запуск, reload, клиентский сценарий и остановка).
