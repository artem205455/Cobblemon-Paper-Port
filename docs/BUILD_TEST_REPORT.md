# BUILD_TEST_REPORT — Cobblemon Paper

## Статус

**РЕАЛЬНАЯ СБОРКА, 253 ТЕСТА, SHADOW JAR, VELOCITY JAR, PAPER 1.21.11 +
MYSQL 8.4, ФОНОВАЯ ГЕНЕРАЦИЯ RESOURCE PACK (БЕЗ БЛОКИРОВКИ MAIN THREAD),
ВСТРОЕННЫЙ PACK HOST, РЕАЛЬНЫЙ КЛИЕНТСКИЙ БОТ (ВКЛЮЧАЯ ПРИГЛАШЕНИЕ, ДВА
КЛИКА, ЭКРАН ОЖИДАНИЯ И ОТСЧЁТ /duel, WILD-ПОВЕДЕНИЕ) И ПЕРЕЗАПУСК
СЕРВЕРА ВЫПОЛНЕНЫ В GITHUB ACTIONS И УСПЕШНО ПРОШЛИ.**

MySQL-хранилище переведено с локального fallback на реальную базу
`db.plugged.host:3306` (`s90c21cb8_cobblemon_port`, пользователь
`u90c21cb8_eowpKv2qnl`; пароль только в `config.yml` с правами
`-rw-------` (600, owner-only) и панели, не в репозитории/логах/отчётах): добавлены проверка соединения и
schema-миграций при старте, пул с `connectionTimeout=10000`,
`socketTimeout=30000`, `validationTimeout=5000`, `keepaliveTime=300000`,
`maxLifetime=1800000`, `idleTimeout=600000`, `startupAttempts=3`,
`startupRetryDelay=2000` и JDBC `connectTimeout`/`socketTimeout`/
`tcpKeepAlive=true`, повтор transient-ошибок (SQLState `08`, connect/socket/
DNS), безопасный перенос локальных JSON в MySQL с read-back проверкой и
сохранением исходных файлов. Live PokeLand: `storage.type: auto` →
миграция `copied 1 player(s) to MySQL` (2 Pokémon), затем
`storage.type: mysql` и рестарт → `MySQL already has data ... database
data kept and local file left untouched`, `MySQL storage connected`, 0
fallback-предупреждений; PokeDuel подключён к MySQL без локальных данных.
В MySQL подтверждены schema-миграции 1–3, 1 player, 2 Pokémon
(PARTY slot 0 Pikachu Lv.100, PC slot 0 Pikachu Lv.1), player_data и
player_pokedex; исходный локальный JSON (`2935` байт) и backup сохранены.
Исправлен smoke-выбор маунта: вместо произвольного `@e[type=horse,limit=1]`
выбирается ближайшая лошадь под всадником (`sort=nearest,distance=..8`),
поэтому wild-лошадь в мире не мешает проверке движения.

Встроенный Resource Pack Host открыт на PokeLand (`0.0.0.0:20005`,
`http://66.51.120.246:20005/cobblemon-paper-generated.zip`) и PokeDuel
(`0.0.0.0:20004`, `http://66.51.120.246:20004/cobblemon-paper-generated.zip`)
на выделенных Network Allocation; `20003` не занят. Внешняя загрузка обоих
ZIP с PokeVelo (`fr2`) через panel `files/pull` подтвердила `169237450`
байт и SHA-1 `492181cf8ecd0771144388a0ec52d4bb71b640`; временные файлы
на PokeVelo удалены. URL и SHA-1 передаются Minecraft-клиентам через
`PlayerConnectionListener.sendResourcePack`.

Исправлена блокировка main-thread генерацией resource pack: подготовка,
генерация моделей/ZIP, подсчёт SHA-1, запись fingerprint и публикация
вынесены в фоновый `ResourcePackBuildService`; ZIP пишется в staging-файл
и публикуется атомарно, fingerprint пишется только после успешной
генерации, кэш переиспользуется по SHA-1, дублирующая сборка отклоняется,
`/cobblemon resourcepack` работает в фоне, HTTP-хост стартует только после
готовности архива. Live-сервер PokeDuel прошёл fresh-cache тест на build
`62c4d31` с `timeout-time: 60` (фоновая генерация 22:23:16–22:24:58, 0 строк
`Watchdog` / `The server has not responded`). Дополнительно исправлена
синхронизация статичных fallback-дисплеев wild/pasture/follower-маркеров
без оригинального poser (например Combee) с движущимся ArmorStand, а
`paper-smoke.py` теперь ждёт настоящую строку `Built-in resource pack host
started at ...` (а не информационное `wait for ...`) перед запуском
клиентского бота. Предыдущий JAR `fedc46c` (`105774114` байт, SHA-256
`e3381246a3120378ae941f12a953fa1ac348128afae1085c2df090f8a99dff9a`) и
его local-file deployment сохранены как история; текущий JAR `dbfa595`
(`105785330` байт, SHA-256
`d74b5ec2d81c7fa95cb147b6256105bf98e94fdb25b2b53e9d832c65e3e69286`)
развёрнут на PokeLand и PokeDuel.

Финальный этап добавил полный Kotlin MoLang runtime, generic
`BehaviourBrain` с исполнением оригинальных конфигурационных/onAdd/
onRemove/undo/script-скриптов и memory/activity/task dispatch, подключение
brain к Pasture/Wild/Follower runtime и полный жизненный цикл покемона
(fullness, metabolism, interaction cooldowns, feeding, faint/sleep/heal,
`canDropHeldItem`, persistence).

- Репозиторий: `https://github.com/artem205455/Cobblemon-Paper-Port`
- Workflow: `.github/workflows/ci.yml`
- Успешный запуск: https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50979728732
- Коммит проверки: `dbfa595`
- Job: `Build, test and verify JAR` (`157384659482`)
- Результат: **success** за 4m 0s (сборка/253 теста, проверка результатов,
  Shadow JAR, Velocity JAR, проверка целостности ресурсов и SHA-256,
  Paper 1.21.11 runtime smoke test на JDK 25 с GraalJS 25.0.0 и MySQL 8.4:
  пул/HikariCP, schema-миграции, `MySQL storage connected`,
  фоновая генерация resource pack без блокировки main-thread, синхронизация
  статичных fallback-дисплеев маркеров, запуск клиентского бота только
  после настоящей строки `Built-in resource pack host started at ...`,
  выбор ближайшей лошади под всадником в riding-шаге, финальный
  MoLang/BehaviourBrain/lifecycle, Stage 5 owned/pasture/follower AI,
  slathered saccharine logs, environment-тики saccharine leaves и wool
  visibility, shearing/eats-grass/fox berry harvest/bee pollination/Alpha
  level matching, follower send/follow/recall с маркером и ItemDisplay,
  wild-маркер `cobblemonpaper_wild`, сгенерированный pack с моделями блоков
  `saccharine_leaves`/`saccharine_log`/`saccharine_log_slathered`,
  переиспользование кэша при перезапуске; в логе 0 `Watchdog` /
  `The server has not responded`; `CLIENT_SMOKE_RESULT PASSED` и
  `RESTART_SMOKE_RESULT PASSED`)
- Live MySQL: `db.plugged.host:3306` (`s90c21cb8_cobblemon_port`,
  пользователь `u90c21cb8_eowpKv2qnl`); PokeLand/PokeDuel переведены на
  `storage.type: mysql`, миграция PokeLand `copied 1 player(s) to MySQL`
  (2 Pokémon), в MySQL `schema_migrations` 1–3, 1 player, 2 Pokémon
  (PARTY Lv.100 / PC Lv.1 Pikachu), `player_data`, `player_pokedex`;
  исходный JSON `2935` байт сохранён; 0 MySQL fallback-предупреждений.

Локально на телефоне нет shell/JDK/Docker, поэтому проверка выполнялась
в CI на Ubuntu runner с JDK 21, Node.js 22 и Docker. CI загружает проверенные
JAR как workflow artifact `cobblemon-paper-jars` (7 дней) и на push в `main`
публикует их в prerelease `ci-latest`; live-развёртывание на
`panel.plugged.host` выполнено через panel API `files/pull`
(подробности — в `FINAL_PORT_STATUS.md`).

## Среда CI

| Компонент | Версия / значение |
|---|---|
| Runner | `ubuntu-latest` |
| JDK (сборка) | Eclipse Temurin `21.0.13.1+2-LTS` |
| JDK (Paper runtime smoke) | Eclipse Temurin `25.0.5.1+2-LTS` |
| Gradle Wrapper | `8.14.3` |
| Kotlin | `2.2.20` |
| Paper API | `1.21.11-R0.1-SNAPSHOT` |
| Shadow | `9.2.2` |
| Gson | `2.13.2` |
| HikariCP | `6.3.3` |
| MySQL Connector/J | `9.2.0` |
| GraalVM Polyglot/JS/Truffle/Regex/ICU4J | `25.0.0` |
| JUnit Jupiter | `5.11.4` |
| JUnit Platform Launcher | `1.11.4` |
| Testcontainers | `1.21.4` |
| Тестовая MySQL | `mysql:8.4` (Testcontainers и Docker smoke) |
| Node.js | `22` |
| Клиентский бот | `mineflayer` `4.39.1`, `minecraft-protocol` `1.68.0` |
| Cobblemon data | GitLab commit `5aba9a9c58f657037e336151589ef5fed2e11421`, 1025 JSON видов + `ride_settings`/`seasonings`/`recipe/campfire_pot` + оригинальные `assets/cobblemon/{models/item,models/block,textures/item,textures/block,textures/pokemon,textures/npcs,textures/gui/pc/wallpaper,sounds,sounds.json}` и `bedrock/pokemon/models` + `bedrock/npcs/models` для конвертации |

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
- сервер запущен на JDK 25 с `COBBLEMON_DB_*` переменными;
- в логе подтверждены `Done (`, отправленный после `Done`
  `/pokemon reload` — `Configuration reloaded.` (во время фоновой генерации),
  `CobblemonPaper-MySQL - Start completed.`, `Showdown ready:`,
  `Cobblemon engine ready: 1025 species loaded, MySQL storage connected,
  Showdown ready=true.`, `Resource pack: scheduled background build ...`,
  `published cobblemon-paper-generated.zip (248817 files, SHA1
  492181cf8ecd0771144388a0ec52d4bb71bcd640)` и `Built-in resource pack
  host started at http://127.0.0.1:8123/cobblemon-paper-generated.zip`;
  клиентский бот запущен только после настоящей строки `Built-in resource
  pack host started at ...`, а не после информационного сообщения
  `wait for 'Built-in resource pack host started'`; в smoke-логе 0 строк
  `Watchdog` / `The server has not responded`;
- pack host переиспользовал ZIP по fingerprint при перезапуске
  (`Reusing generated resource pack ...`);
- после этого запущен реальный клиентский бот `node scripts/client-smoke.mjs`
  (mineflayer 4.39.1, Minecraft 1.21.11, offline-режим, бот `CobbleBot`);
- при входе бота скрипт выдал ему `op CobbleBot` через консоль сервера;
- бот прошёл шаги (каждый печатается как `STEP`/`PASS`):
  1. **Встроенный pack host**: оффер
     `http://127.0.0.1:8123/cobblemon-paper-generated.zip`, принятие,
     скачивание ZIP > 100 КБ с `X-Pack-SHA1`, проверка записей
     `COBBLEMON_PAPER_PORT_NOTICE.txt`,
     `assets/cobblemon/models/item/tm/electric_tm.json`,
     `assets/cobblemon/textures/item/berries/cheri_berry.png`,
     `assets/cobblemon/sounds.json`, `assets/cobblemon/sounds/use_item.ogg`,
     `assets/cobblemon/models/block/pc.json`,
     `assets/cobblemon/textures/pokemon/0025_pikachu/pikachu.png` и
     `pikachu_shiny.png`, `assets/cobblemon/textures/npcs/standard/trainer.png`,
     `assets/cobblemon/textures/gui/pc/wallpaper/basic/wallpaper_basic_01.png`,
     `assets/cobblemonpaper/items/tm_thunderbolt.json`,
     `assets/cobblemonpaper/items/block_pc.json`,
     `assets/cobblemonpaper/items/poke_pikachu_male.json`,
     `..._male__shiny.json`, `assets/cobblemonpaper/models/poke/
     pikachu_male.json` и `pikachu_male__shiny.json`,
     `assets/cobblemonpaper/items/poke_pikachu_cap_male__cap_partner.json`,
     `assets/cobblemonpaper/items/poke_pikachu_male__gigantamax.json`,
     `assets/cobblemonpaper/items/npc_trainer.json`,
     `assets/cobblemonpaper/models/npc/trainer.json`,
     `assets/cobblemonpaper/items/wallpaper_basic_wallpaper_basic_01.json` и
     `assets/cobblemonpaper/models/item/wallpaper_basic_wallpaper_basic_01.json`;
     проверяется отсутствие сырой bedrock-геометрии покемонов и NPC.
  2. `/pokemon info party 1` — `Party slot 1:` и `IVs:`; `/pokemon send 1`
     → `was sent out and will follow you`, маркер `cobblemonpaper_follower`
     и видимая `ItemDisplay`-модель рядом с ним; телепорт владельца на 10
     блоков по flat-миру → маркер-носитель перемещается к владельцу;
     `/pokemon recall` → `was returned to its Poké Ball`, маркер удалён;
     `/pokedex`: список dex → клик по dex (`Pokédex`) → клик по виду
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
     entity.`, маунт-сущность `horse` с именем `Garchomp ... (LAND)` и
     видимой `ItemDisplay`-моделью покемона рядом с маунтом; проверка
     выбирает ближайшую лошадь под всадником
     (`@e[type=horse,limit=1,sort=nearest,distance=..8]`), потому что в
     smoke-мире может быть wild-лошадь; серверная позиция лошади
     подтверждается через `/data get entity ... Pos`, затем отправляются
     `vehicle_move` по 0.125 блока от подтверждённой позиции (17 пакетов
     в зелёном прогоне, `5.5` → `7.625` по x); `/cobblemon dismount` →
     `Dismounted Garchomp Lv.50`, маунт и его `ItemDisplay` удаляются;
     Garchomp shift-click переносится в PC slot 1.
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
     `Pasture:` с видимым `ItemDisplay`), вывод (`Withdrew Pikachu Lv.10`);
     TM Machine (`furnace`) → GUI `TM Machine`, клик без ингредиентов →
     `Missing for TM:`, выдача `blank_tm`/`electric_gem` x9/`magnet`,
     листание `Next page` до `Thunderbolt`, крафт → `Crafted TM:
     Thunderbolt` (звук `block.tm_machine.craft`), `/cobblemon tm 1
     thunderbolt` → `Taught thunderbolt to Pikachu` (звук `item.tm.use`);
     Campfire Pot (`campfire`) → `Added cobblemon:medicinalbrew ...`,
     `Added seasoning Oranberry ...`, приготовление крадучись → `Cooked
     potion x1`, звуки `set`/`cook`; над размещёнными блоками-машинами
     есть `ItemDisplay` с оригинальной блочной моделью.
  9. `/cobblemon npc spawn standard` → ArmorStand `Trainer` с видимой
     `ItemDisplay`-моделью тренера рядом с ним, телепорт, правый клик
     (`activateEntityAt`) → `challenged you with 6 Pokémon!`, `/battle
     status`, `/battle forfeit`, `npc list`, `npc remove standard` →
     `Removed trainer`, маркер удалён.
  10. `/pokemon battle 1 pidgey 5` → `A wild Pidgey Lv.5 appeared!`,
      боевой GUI `Battle`, `/battle catch master_ball` → `You caught
      Pidgey ...`, звук `poke_ball.throw`, GUI закрывается.
  11. `/pokemon catch CobbleBot pikachu 5 master_ball` → `caught.`,
      `Caught Pikachu Lv.5 ...`.
  12. Ожидание wild-маркера (ArmorStand с `Lv.`), проверка видимой
      `ItemDisplay`-модели покемона рядом с маркером, телепорт, правый
      клик → wild-бой (`Battle `), forfeit.
  13. Выдача/экипировка Master Ball, ожидание wild-маркера, телепорт,
      правый клик → `Gotcha! ... was caught (Party slot 4)`, звук
      `poke_ball.capture_succeeded`, маркер удалён.
  14. **Миграция**: `/cobblemon migrate world <tmp>/world` (party JSON
      Bulbasaur Lv.7, PC JSON Charmander Lv.10, бинарный gzip-NBT
      `.dat` в `playerpartystore` с UUID игрока и тем же UUID, что у
      Bulbasaur) → `Migration finished: 3 files, 3 Pokémon found, 2
      imported, 1 players, 0 skipped`; повторный запуск → `Migration
      finished: 3 files, 3 Pokémon found, 0 imported`; `/cobblemon migrate
      db CobbleBot <mongo-export.jsonl>` → `Migration finished: 1 files,
      1 Pokémon found, 1 imported`; `/pokemon info party 5` →
      `Charmander Lv.10`, party 6 → `Bulbasaur Lv.7`; в `/pokemon` PC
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
  16. **Дуэль**: второй mineflayer-бот `DuelBot` подключается к тому же
      Paper; `/pokemon heal` → `Healed 6 party Pokémon.`; основному боту
      выдаётся `Pikachu Lv.10` для DuelBot; `/duel DuelBot` → основной бот
      получает `Duel invitation sent to DuelBot`, DuelBot — экран
      приглашения `Duel invitation from CobbleBot` и сообщение
      `challenged you to a duel`; DuelBot нажимает Accept, оба бота
      открывают существующий GUI `Pokémon Storage — Box ...` (не новое
      меню), чат `Duel accepted! Choose a Pokémon: first click highlights,
      second click confirms.`; каждый бот дважды кликает по слоту партии:
      первый клик подсвечивает и перерисовывает GUI, второй подтверждает
      (`Selection confirmed ...`); подтвердивший сначала видит
      `Duel — Waiting`, пока второй выбирает, затем оба видят общий
      заголовок `Duel — Starting in Ns`, `Both players confirmed!` и после
      отсчёта `Teleporting both players to Duels...`; экраны закрываются,
      DuelBot отключается. Отправка `cobblemonpaper:duel` с обоими
      выборами, приглашение, два клика, экран ожидания и отсчёт
      подтверждены в реальном Paper; Velocity-маршрутизация, дубликаты и
      ошибки покрыты `DuelCoordinatorTest`, полный сценарий до реального
      боя Showdown — `DuelFlowTest`, проверка Velocity JAR — отдельным
      шагом CI.
  17. **Перезапуск**: Paper останавливается и запускается снова на тех же
      мире и MySQL; в логе `Reusing generated resource pack`, затем скрипт
      проверяет сгенерированный ZIP (`testzip`, уникальность имён,
      обязательные записи, модели/родители/текстуры всех
      `cobblemonpaper:` item-определений, отсутствие сырой bedrock-геометрии)
      и печатает `Generated pack: bytes=169237450 sha256=18d24e70ba9c025048cabb14df25061a4f4af24403fdcd71e3cce5d3f3fdc563`;
      второй бот `scripts/restart-smoke.mjs` проверяет `/pokemon list` →
      `Party (6/6)`, `/pokemon info pc 2` → `Squirtle Lv.9`, `/pokemon
      info party 1` → `Pikachu Lv.10` и `Nickname: Sparky`, `/pokemon dex`
      → `kanto: 5/151 seen, 5/151 caught`, `/pokemon heal` → `Healed 6
      party Pokémon.`, печатает `RESTART_SMOKE_RESULT PASSED`; ошибок
      загрузки сохранённых данных в логе нет.
- бот напечатал `CLIENT_SMOKE_RESULT PASSED` и отключился, после чего
  скрипт отправил `/stop`, сервер штатно завершился, контейнер MySQL
  удалён.

Результат smoke test: **PASSED** (job `157384659482`, run `50979728732` —
4m 0s; smoke-шаг 2m 44s, MySQL 8.4 ready в 05:19:35, клиентский бот
получил `CLIENT_SMOKE_RESULT PASSED` в 05:21:36, после перезапуска —
`RESTART_SMOKE_RESULT PASSED` в 05:21:54, pack host переиспользовал ZIP в
05:21:49; клиент запущен после настоящей строки `Built-in resource pack
host started at ...`, 0 строк `Watchdog` / `The server has not responded`).
JAR опубликованы в workflow artifact `cobblemon-paper-jars` и prerelease
`ci-latest`; live-развёртывание выполнено через panel API `files/pull`.
Paper JAR: `105785330` байт, SHA-256
`d74b5ec2d81c7fa95cb147b6256105bf98e94fdb25b2b53e9d832c65e3e69286`;
Velocity JAR SHA-256
`ff6658eb1d4895f121495e88820bf99704d6ed4fa7f8c44f18c52d6a4f2ab0c0`.
Размер и SHA-256
сгенерированного пака: `169237450` байт,
`18d24e70ba9c025048cabb14df25061a4f4af24403fdcd71e3cce5d3f3fdc563`;
`Resource pack integrity verified: files=248817 item_definitions=118189
models=117637`.

## Результаты тестов

CI-скрипт `scripts/verify-test-results.py` проверил JUnit XML, отсутствие
пропущенных/упавших обязательных тестов и минимальные количества.

| Модуль | Тестовых методов | Результат |
|---|---:|---|
| `engine` | 182 | Все прошли |
| `storage-mysql` | 19 | Все прошли, MySQL 8.4 Testcontainers |
| `plugin` | 30 | Все прошли |
| `duel-protocol` | 14 | Все прошли |
| `velocity` | 8 | Все прошли |
| **Итого** | **253** | **0 failed, 0 errors, 0 skipped** |

Проверенные наборы:

- `engine`: `StatsTest` (3), `PokemonJsonCodecTest` (12, включая
  восстановление legacy payload без `health` в полное HP, отказ при
  `health > maxHealth` и round-trip flag species features `sheared`/
  `has_nectar` в `flags` без изменения числовых `features`, а также
  persistence/validation fullness, interactionCooldowns и
  canDropHeldItem),
  `PlayerStoresTest` (7), `PokemonProgressTest` (3),
  `FilePokemonStoreRepositoryTest` (4: пустое хранилище с revision 0,
  round-trip party/PC/покедекса/PC-боксов через локальные JSON-файлы,
  отклонение устаревших revision без записи, ошибка при повреждённом файле),
  `HeldItemEffectsTest`
  (3), `DropTableTest` (2), `MoveTemplatesTest` (4), `EvolutionTest` (7),
  `PokedexTest` (3), `SpawnerTest` (5), `TagRegistryTest` (2),
  `CaptureCalculatorTest` (4), `BattleRequestTest` (3),
  `ShowdownBattleTest` (5: wild battle до победы, захват Master Ball,
  doubles-запрос с двумя активными и посадкой активных до switch-строк +
  forfeit, побег с лечением wild-покемона, загрузка данных/типов),
  `BreedingTest` (5), `GameItemsTest` (7), `NpcTest` (2), `RidingTest`
  (2), `FollowerNavigationTest` (7: обход стены и остановка рядом с
  владельцем, подъём на 1 блок и отказ от стены 2 блока, обход воды
  `avoidsWater` против пересечения воды пловцом и отказа от воды
  не-пловцом, полёт к владельцу в воздухе, гистерезис 5/3 блока и
  телепорт дальше 32 блоков с cooldown, оригинальная формула скорости
  и условные Molang-выражения `walkSpeed`), `FollowerDataTest` (1:
  реальные `behaviour.moving` Pikachu/Yanma/Noctowl/Haxorus и профиль
  скорости), `WildDataTest` (4: оригинальные combat/resting/herd Pikachu и
  Crobat, hate-правила Zangoose/Seviper, target-правило Pidgeotto/Magikarp,
  hover-высоты Combee/Ninjask, `pokemon_eats_grass` Mareep и
  `point_to_spawn` Nosepass), `WildControllerTest` (6: автономный wander по
  поверхности, побег пассивного вида и возврат после 600 тиков, ответ
  агрессивного вида с 20-тиковым cooldown и остановкой при потере цели,
  нейтральный вид и полёт Yanma, выбор Seviper-цели Zangoose, сон ночью/
  пробуждение от игрока), `WildForagingTest` (9: species `features`/
  `sheared` и стрижка с цветной шерстью, поедание grass_block после
  40-тикового таймера с очисткой `sheared`, запрет еды без стрижки,
  fox harvest sweet berry bush с дропом/held item/AGE=1, bee pollination
  цветка с `has_nectar`, hive-депозит с occupancy/honey, saccharine
  leaves `AGE 0→1` с `has_nectar`, оригинальные Molang walkSpeed
  `q.has_aspect('sheared')`/`q.is_standing_on_blocks(...)` для Mareep/
  Sandile и 600-тиковая `angry_at` память после Poké Ball),
  `AlphaLevelMatchingTest` (3: диапазоны силы партии, минимальный
  уровень эволюции Butterfree из Metapod и сохранение доли здоровья),
  `OwnedBehaviourTest` (12: 32-блочный tether box, фильтр owner-attacker
  без игроков, условия will_defend_owner/willSleepOnBed/pasture conflict,
  peaceful switch, hostile-фильтр Creeper/Slime/Piglin, pickup/eat/return/
  drop, лисы и `itemInteract`, safe move/rolls slathered-лога, wool-
  видимость), `BehaviourDataTest` (7: загрузка оригинальных behaviours/
  MoLang, парсинг конфигураций/условных задач, resolved owned/wild/fox/bee
  графы, auto-детект, Molang ternary/сравнения/`q.length`),
  `BehaviourBrainTest` (5: rich `q.entity` условия owned-поведений,
  исполнение оригинального fox-скрипта и его задач, оригинальный
  `wander_around_hive` через memory-функции, истечение memories,
  onAdd/activity_change/memory_aspect/run_script/onRemove/undo, реальные
  vulpix `apply_species_properties`+`apply_fox_properties` → pickup
  config), `MolangEngineTest` (5: реальные `apply_species_properties`/
  `apply_fox_properties`/`stepsound_standard_large`/`home_walk_task`,
  loop/break/continue/array/string/standard functions и legacy aliases),
  `PokemonLifecycleTest` (8: grass-knot fullness, feeding, metabolism
  rate/ticks, interaction cooldowns, faint/recovery, sleep/PP, heal,
  held-item droppable),
  `SaccharineLeafRulesTest` (3: drip/destroy вероятности, waterlogging
  reset, перенос мёда вниз), `CookingTest` (3), `LegacyPokemonImportTest` (4),
  `LegacyStoreImporterTest` (5: старый party JSON, старый PC store,
  SNBT + NDJSON Mongo, Mongo-документ с party+pc массивами, бинарный
  gzip-NBT Pokémon-файл).
- `storage-mysql`: `MysqlPokemonStoreRepositoryTest` (12),
  `MysqlConfigTest` (7: host из букв/цифр/точек/дефиса/подчёркивания,
  `sslMode=PREFERRED` и `allowPublicKeyRetrieval` в JDBC URL, разбор
  `host:port` и `jdbc:mysql://...`, отказ при недопустимом host/port;
  новые проверки пула по умолчанию с `connectTimeout`/`socketTimeout`/
  `tcpKeepAlive=true`, валидации timeout/keepalive/maxLifetime/idleTimeout/
  startupAttempts/startupRetryDelay и классификации transient-ошибок
  запуска против ошибок аутентификации).
- `plugin`: `PlayerSessionTest` (6, включая party second tick:
  пробуждение/лечение/fullness/cooldowns вне боя и sleep-heal партии),
  `GameplayServiceTest` (5),
  `ConfigTextTest` (4: парсинг database при незакрытой кавычке в строке
  выше, host из букв/цифр с `:port`, экранированные символы, лишние
  отступы/табы/комментарии и отсутствующие ключи),
  `GeneratedResourcePackTest` (5: оригинальные ассеты и привязка
  tm/berry/sounds/block; fallback-иконки, `block_<id>` модели и
  детерминированный ZIP; сконвертированные `poke_*` модели/текстуры
  покемонов и выбор male/female/shiny, Partner и Gigantamax формы,
  `__shiny`-модели, NPC-модель тренера, оригинальные модели PC/TM
  Machine/Pasture/Campfire Pot; Snowstorm-модели регионов частиц с
  оригинальной текстурой/UV/`tintindex` и `custom_model_data`, extra-cube
  модели для не-представимых поворотов кубов и запечённые зеркальные
  геометрия/UV; отмена подготовленной сборки сохраняет старый архив,
  удаляет staging `.tmp`, нормализует id и сообщает финальный прогресс),
  `ResourcePackBuildServiceTest` (6: фоновая генерация на executor без
  блокировки вызывающего потока и стадии PREPARING/CHECKING_CACHE/
  GENERATING/PUBLISHING, отказ дубликата во время активной сборки,
  переиспользование fingerprint + ZIP с проверкой SHA-1 без запуска
  генератора, публикация fingerprint только после успешной генерации,
  ошибка генератора сохраняет старый архив/fingerprint и вызывает
  onFailed, отмена вызывает onCancelled и сохраняет старый архив),
  `DuelPayloadsTest` (3: канонический
  JSON выбранного и целевого покемона и summary в `REQUEST`, round-trip
  протокола, сохранение PC-слота 899, декодирование обоих выборов, отказ
  при невалидном JSON любого из них, финальный `REQUEST` из состояния
  машины), `DuelFlowTest` (1: интеграционный сценарий приглашение →
  принятие → два клика → общий отсчёт → REQUEST/START через реальный
  протокол и `PokemonJsonCodec` → реальный бой Showdown с точными
  выбранными покемонами обоих игроков и защитой от дубликата).
- `duel-protocol`: `DuelProtocolTest` (4: round-trip REQUEST/START с
  обоими выборами, UTF-8 имена и payload обоих, отказ
  пустых/обрезанных/неизвестных сообщений, проверка слотов, UUID и
  пустых полей обоих выборов), `DuelStateTest` (10: принятие/отказ/истечение
  приглашения, одновременный выбор и два клика, ожидание одного при
  выборе другим и блокировка подтверждения, подтверждение только
  подсвеченного слота, общий отсчёт только после обоих подтверждений и
  одинаковые секунды/головы/статусы для обоих, отмена при выходе,
  detach при редиректе, отклонение дубликатов/устаревших сессий,
  таймаут редиректа, одноразовый claim старта боя).
- `velocity`: `DuelCoordinatorTest` (8: перенаправление обоих игроков и
  передача `START` с обоими выборами после `ServerPostConnectEvent`,
  игрок уже на Duels, отказ без Duels/неверный источник/неизвестный
  игрок, отказ без обоих выборов/неверные слоты, дубликат запроса/дуэль
  с собой, повторный запрос после доставки не пересылает второй START,
  disconnect-отмена, `/duels`-подключение).

## Проверка JAR

`scripts/verify-jar.sh` успешно проверил:

- файл `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar` существует;
- внутри есть `CobblemonPaperPlugin.class`, классы `duel/DuelService`,
  `duel/DuelPayloads`, `duel/DuelScreens`, `duel/DuelGuiListener`,
  `duel/DuelGuiHolder`, `command/DuelCommands`,
  `duel/protocol/DuelProtocol`, `duel/state/DuelStateMachine`,
  `duel/state/DuelSession`, `duel/state/DuelBattleStarts`,
  `plugin.yml`, `config.yml`,
  index видов и все **1025** JSON видов;
- dex/dex entry/spawn pool/preset/tag/TM/berry/fossil/poké rod/NPC/
  NPC preset/mechanics/ride settings/seasonings/cooking recipe индексы и
  `showdown.zip`/`showdown.json`, а также данные TMs (334), ягод (70),
  ископаемых (15), поке-родов (48), NPC (4), NPC preset (1), mechanics
  (5), `ride_settings` (13), `seasonings` (84), `recipe/campfire_pot`
  (116) в ресурсах JAR;
- оригинальные ассеты Cobblemon в JAR под
  `data/cobblemon/port-assets/assets/cobblemon/...` и индексы
  `META-INF/cobblemon/paper/original-asset-files.txt` (`>=500` записей,
  `>=200` item-моделей, `>=50` block-моделей, `>=100` item-текстур,
  `>=50` block-текстур, `>=50` звуков, есть `sounds.json`,
  `models/item/tm/electric_tm.json`, `models/item/cheri_berry.json`,
  `textures/item/berries/cheri_berry.png`, `sounds/use_item.ogg`,
  `sounds/ride/loop/wind_loop_stereo.ogg`, `textures/pokemon/0025_pikachu/
  pikachu.png`, `textures/npcs/standard/trainer.png`,
  `textures/gui/pc/wallpaper/basic/wallpaper_basic_01.png`) и
  `META-INF/cobblemon/paper/pokemon-model-files.txt` с исходными
  `bedrock/pokemon/models/.../0025_pikachu/pikachu_male.geo.json` и
  `bedrock/npcs/models/trainer.geo.json` (CI требует `>=1000` моделей,
  `>=1000` текстур покемонов и `>=4` NPC-моделей);
- `scripts/verify-integrity.py` проверил JAR (`testzip`, отсутствие
  дублирующихся записей, точное совпадение файлов port-assets с обоими
  индексами, наличие обязательных исходных файлов, пороги количеств,
  `Index: ... sha256=...`) и напечатал размер и SHA-256 JAR, а также
  `PORT_ASSETS_SHA256` (`JAR: ... sha256=d74b5ec2d81c7fa95cb147b6256105bf98e94fdb25b2b53e9d832c65e3e69286`;
  `PORT_ASSETS_SHA256` напечатан в логе проверки);
- `scripts/verify-velocity-jar.sh` проверил
  `velocity/build/libs/CobblemonPaperVelocity-0.1.0-SNAPSHOT.jar`
  (SHA-256
  `ff6658eb1d4895f121495e88820bf99704d6ed4fa7f8c44f18c52d6a4f2ab0c0`):
  `velocity-plugin.json` с id/main/version, классы
  `CobblemonVelocityPlugin`/`DuelCoordinator`/`DuelsCommand`/`DuelProtocol`/
  `duel/state/DuelBattleStarts`,
  отсутствие `com/velocitypowered/`, `io/papermc/`, `org/bukkit/`,
  `org/slf4j/` и корректный ZIP;
- Gson, HikariCP и MySQL Connector/J перенесены в
  `com/cobblemon/paper/libs/...`;
- `plugin.yml` содержит раскрытую версию `0.1.0-SNAPSHOT`;
- `META-INF/services/java.sql.Driver` указывает на перенесённый класс
  драйвера;
- в JAR отсутствуют Fabric/Forge/NeoForge, Bukkit/Paper API, Brigadier,
  SpongePowered и SLF4J;
- GraalJS не бандлится в JAR: плагин загружает `plugins/Cobblemon/graaljs`
  через `GraalVmRuntimeLoader` (скачивает закреплённые JAR с Maven Central
  при отсутствии; в тестах использует classpath), `plugin.yml` `libraries`
  не используется;
- проверенные JAR загружаются как workflow artifact `cobblemon-paper-jars`
  и публикуются в prerelease `ci-latest`; live-серверы получили их через
  panel API `files/pull`.

## Найденные и исправленные ошибки

В этой итерации реальные сборки/тесты/клиентский бот CI нашли и
исправили:

- **MySQL startup/retry и перенос локальных данных**: старый плагин падал
  на недоступной MySQL или молча уходил в local file; добавлены
  `MysqlConfig` timeouts/keepalive/maxLifetime/idleTimeout и
  `startupAttempts`/`startupRetryDelay`, повтор только transient-ошибок
  (SQLState `08`, connect/socket/DNS), проверка `connection.isValid` и
  schema-миграций в `openChecked`, а `PluginConfig` читает новые ключи
  `database.pool.*`. `LocalStorageMigrator` переносит
  `plugins/Cobblemon/playerdata/*.json` в MySQL: пропускает уже
  существующих игроков, сбрасывает revision новых строк в 0, сохраняет
  через MySQL-репозиторий, читает обратно и сравнивает store slots/
  payloads/Покедекс/PC-боксы (revision игнорируется), не изменяет и не
  удаляет исходные файлы. Добавлены 3 теста `MysqlConfigTest` (всего 19
  тестов `storage-mysql`). Live PokeLand мигрировал 1 игрока (2 Pokémon),
  после рестарта `MySQL already has data ... database data kept and local
  file left untouched`.
- **Smoke не двигал маунта из-за wild-лошади**: CI `9f837c1` выбирал
  `@e[type=horse,limit=1]`, а `@e` вернул другую (wild) лошадь в
  `-48.05, -60, -7.006`, тогда как управляемый Garchomp был под
  всадником в `7.5, -60, 2.5`; сервер отклонял `vehicle_move` с
  `moved too quickly` (67 пакетов), хотя маунт был исправен. В `dbfa595`
  селектор стал `@e[type=horse,limit=1,sort=nearest,distance=..8]` (плюс
  лог позиций бота и маунта); зелёный прогон сдвинул маунт с `5.5` на
  `7.625` за 17 пакетов и прошёл `PASS riding`.
- **Блокировка main-thread генерацией resource pack / Leaf Watchdog**:
  `GeneratedResourcePack.generate` и `ResourcePackHost.start()`
  выполнялись в основном потоке Paper: 169237450-байтный ZIP с 248817
  файлами писался десятки секунд/минуты (в старом логе — ~4m25s), Leaf
  Watchdog печатал thread dump каждые 10 секунд (`The server has not
  responded for 10 seconds!`) и перезапускал сервер на `timeout-time: 60`.
  Добавлены `PreparedPack` + `GeneratedResourcePack.prepare/prepareForItems/
  fingerprint(prepared)/generatePrepared`: ZIP пишется потоково в
  уникальный sibling staging-файл `.<zip>.<uuid>.tmp`, прогресс
  сообщается каждые 4096 записей, отмена проверяется между записями и
  чтением, SHA-1 считается после закрытия, публикация — атомарным
  `Files.move` (`ATOMIC_MOVE` + fallback `REPLACE_EXISTING`), при
  ошибке/отмене staging удаляется, а старый архив не заменяется;
  fingerprint пишется атомарно только после успешной генерации.
  `ResourcePackBuildService` выполняет prepare/fingerprint/проверку кэша
  (с проверкой SHA-1)/генерацию/публикацию на одном фоновом executor'е
  `CobblemonPaper-PackBuild`, не использует Bukkit/Paper API, отклоняет
  дублирующую сборку, поддерживает `cancel/close` и стадии
  `PREPARING/CHECKING_CACHE/GENERATING/PUBLISHING`. `ResourcePackHost`
  теперь только планирует сборку и сразу возвращается, привязывает/запускает
  `HttpServer` после готового архива, защищает callback'и
  lifecycle-generation, сохраняет активную сборку при `/pokemon reload` с
  теми же настройками и перезапускает только при их изменении, а
  online-игроки получают свежий пак через main-thread задачу.
  `/cobblemon resourcepack` запускает сборку в фоне и печатает итог через
  `runMain`; `scripts/paper-smoke.py` ждёт настоящую строку `Built-in
  resource pack host started at ...` перед запуском клиентского бота.
  Добавлены 6 тестов `ResourcePackBuildServiceTest` и 5-й тест
  `GeneratedResourcePackTest` (staging/отмена/`.tmp`). CI (run 50922379152)
  подтвердил фоновую генерацию за 34 секунды (23:13:44–23:14:18) без
  Watchdog; live PokeDuel с `timeout-time: 60` и удалённым кэшем
  сгенерировал 248817 файлов за 22:23:16–22:24:58 без Watchdog и
  опубликовал ZIP/fingerprint, после чего хост начал отдавать пак;
  `/pokemon reload` и `/cobblemon resourcepack` переиспользовали кэш,
  PokeLand развёрнут с переиспользованием кэша, `timeout-time` возвращён
  на 60.
- **Статичные fallback-дисплеи движущихся маркеров**: у видов без
  оригинального poser/rig (например Combee) `PokemonDisplay.attach`
  создавал статичный `ItemDisplay`, но при движении wild/pasture/follower
  ArmorStand он оставался на месте спавна, и client-smoke падал с
  `Wild Pokémon marker has no visible ItemDisplay model`. Добавлена
  карта `staticDisplays` (stand UUID → display UUID): `attach` снимает
  её при rig-модели/отсутствии модели и регистрирует fallback-дисплей,
  `remove` очищает запись, а `PokemonDisplay.animate` каждый серверный
  тик вызывает `syncStaticDisplays`, который телепортирует/поворачивает
  дисплей к текущему ArmorStand и удаляет его, если стойка исчезла.
  `scripts/client-smoke.mjs` проверяет дисплей у текущей позиции маркера
  (`() => wild.position`). CI `fedc46c` прошёл wild-маркер Combee.
- **`paper-smoke.py` запускал клиента до готовности pack host**: проверка
  `"Built-in resource pack host started" in line` срабатывала на
  информационном сообщении `Resource pack generation continues in the
  background; wait for 'Built-in resource pack host started' ...`, поэтому
  бот подключался до публикации ZIP и иногда получал таймаут загрузки
  пака (169 МБ). Теперь первая и restart-петли и финальная проверка ждут
  настоящую строку `Built-in resource pack host started at ...`; CI
  `fedc46c` запустил бота в 23:14:18 после старта хоста, и
  `CLIENT_SMOKE_RESULT PASSED` + `RESTART_SMOKE_RESULT PASSED` прошли.
- `PokemonModels`: неразрешённая ссылка `safeId` (добавлена обёртка над
  `GeneratedResourcePack.safeId`); коллизия имён shiny-моделей
  (`slugma_shiny.json`) устранена суффиксом `__shiny`; `modelFor` терял
  префикс `poke/` в `modelPath` (исправлено на `poke/<model>`), из-за чего
  падал `GeneratedResourcePackTest`; добавлены выбор формы/shiny по
  токенам геометрии/текстур (алиасы `alolan`→`alola`, `galarian`→`galar`,
  `hisuian`→`hisui`, `paldean`→`paldea`, `gigantamax`→`gmax`), pruning
  неиспользуемых пар геометрия/текстура, конвертация NPC-моделей
  (`trainer`/`alex`/`steve`/`sacchi`) и исходных обоев ПК.
- `PokemonDisplay`, `RidingService`, `WorldNpcService`: над реальным
  маунтом и NPC-тренером добавлены видимые `ItemDisplay`-модели
  (`spawnVisual`/`syncVisual`/`removeById` для маунта,
  `attachNpc`/`removeNpc` для NPC), которые следуют за сущностью,
  обновляются/удаляются при смене стиля, снятии и удалении; `ArmorStand`
  остаётся невидимым hitbox/payload.
- `PokemonGui`/`GeneratedResourcePack`: слот информации о боксе показывает
  оригинальную текстуру обоев через сгенерированную модель
  (`wallpaperModelKey`), а не книгу-заглушку.
- `LegacyBinaryNbt`/`LegacyPokemonImporter`/`LegacyStoreImporter`/
  `LegacyMigrationService`: добавлен импорт бинарного NBT (gzip и raw) для
  PartyStore/PCStore/отдельных покемонов; клиентский сценарий миграции
  записывает `.dat` в `playerpartystore` с UUID игрока, и файл сортируется
  после JSON, чтобы импорт сначала разместил PC/party JSON, а бинарный
  покемон с совпадающим UUID был пропущен (`3 files, 3 found, 2 imported`,
  повторно `0 imported`).
- `engine/build.gradle.kts`/`scripts/verify-integrity.py`: индекс
  сконвертированной геометрии теперь включает все файлы (включая
  лицензии), проверка целостности игнорирует каталоги JAR и сверяет
  точный набор port-assets с индексами; печатаются SHA-256 JAR и
  `PORT_ASSETS_SHA256`.
- `scripts/client-smoke.mjs`/`scripts/paper-smoke.py`: добавлены проверки
  новых записей пака (формы, Gmax, shiny `__shiny`, NPC, обои), видимых
  моделей маунта/NPC и целостности сгенерированного ZIP после перезапуска;
  ожидания миграции обновлены на `3 files, 3 found, 2 imported`.
- `GameCommands.fishCommand`: удерживаемая во второй руке bait/snack теперь
  передаётся в условие рыбалки (`isPokeSnack`, `bait`).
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
- `PokemonJsonCodec`: legacy payload без `health` декодировался как 0 HP
  (мигрированные Charmander/Bulbasaur были «fainted»); теперь отсутствие
  `health` восстанавливает полное HP, а `health > maxHealth` отклоняется;
  добавлены 2 теста (10 в `PokemonJsonCodecTest`).
- `CampfirePotService`: ингредиенты и сезонности хранятся вместе (как в
  оригинальном котле; иначе рецепт `potion`, требующий `oran_berry` как
  ингредиент, переставал совпадать), неподходящие предметы отклоняются,
  `pot_seasonings` читается/очищается для совместимости; приготовленный
  предмет получает Paper components `FOOD`/`CONSUMABLE`, а `mobEffects`
  применяются через `PlayerItemConsumeEvent` (раньше предметы нельзя было
  есть).
- `/pokemon battle` теперь идёт через `GameService.startWildBattle`
  (отметка seen, регистрация wild entity, единый путь с GUI), а
  `/pokemon forfeit|flee` — через `GameService.forfeit/flee` (закрывает
  боевой GUI); в PvP победа/поражение теперь персональные
  (`You won the battle!` / `You lost the battle!`).
- `WorldBlockService`: проверка `hand == HAND` (нет двойной обработки
  правого клика), `onChunkLoad` откладывается на следующий тик (сущности
  ещё не загружены во время `ChunkLoadEvent`), над машинами создаётся
  `ItemDisplay` с оригинальной блочной моделью, display удаляется при
  ломании; NPC-маркеры видимы и persistent, `spawnInChunk` также отложен
  на следующий тик; удалена утечка `WildSpawner.wildCounts`, маркеры
  persistent; клики по `ItemDisplay` разрешаются в их ArmorStand.
- Resource pack: сырая `bedrock/pokemon/models` больше не попадает в пак
  (конвертируется `PokemonModels` в Java-модели с box/per-face UV и
  оригинальными текстурами, включая shiny), `textures/pokemon`
  копируются; ZIP собирается потоково с фиксированными timestamp
  (детерминированный SHA1), `Deflater.BEST_SPEED`; `ResourcePackHost`
  переиспользует ZIP по fingerprint (reload/перезапуск), `stop()`
  очищает SHA1; в лог добавлено `Reusing generated resource pack`.
- `GameCommands.fishCommand`: спавн и проверки воды/лавы используют
  поверхностный блок колонки и `surfaceY + 1`, а не позицию ног игрока
  (раньше покемон мог заспавниться в земле/воде).
- В CI добавлена проверка перезапуска сервера (`restart-smoke.mjs`):
  Party/PC/никнейм/Покедекс/лечение и переиспользование pack host
  подтверждены после остановки и повторного запуска Paper на тех же
  мире и MySQL; `difficulty=peaceful` в smoke-сервере исключает гибель
  бота от случайных мобов.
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
  графический клиент; оригинальные текстуры/звуки и сконвертированные
  модели (включая формы, shiny, Gmax, NPC и обои) проверены как записи ZIP
  с проверкой ссылок, наличие `ItemDisplay`-сущностей и sound-пакеты, но
  экранный рендер и точное позиционирование/масштаб не проверялись
  вручную. Для покемонов с оригинальными poser/клипами сервер теперь
  создаёт скелетный rig: по одному `ItemDisplay` на каждую кость с кубами
  плюс отдельные `ItemDisplay` для кубов с поворотом по нескольким осям или
  больше ±45°, отдельные сгенерированные модели/определения костей и
  extra-cube моделей, а каждый тик вычисляет матрицу преобразования из
  оригинального poser (IDLE/WALK/RUN/SWIM/FLOAT/FLY/HOVER/SLEEP/ATTACK/FAINT,
  `q.look`, условия isTouchingWater/isBattle/sand/dusk и pose-specific
  namedAnimations), resolve-first именованных анимаций
  (`PosableState.addFirstAnimation`, длительность по клипу) и
  Bedrock-клипов с Molang (keyframes, `pre`/`post`, `lerp_mode`,
  `q.anim_time`) по иерархии костей. Перемещения display-матриц
  переведены в блоки, а масштаб mesh — в 16× item-model единицы;
  оригинальные geometry locators разбираются и вычисляются из текущих
  матриц анимированных костей для Snowstorm-эффектов (height-fallback
  только при отсутствии locator'а). Оригинальные Snowstorm-частицы,
  action effect таймлайны и текстуры частиц копируются в JAR; `SnowstormEffects`
  серверно воспроизводит move/status/damage action effects, send-out и
  capture-эффекты покеболов, эмиттеры/частицы (lifetime, instant/steady
  rate, формы, направления, dynamic/parametric motion, вращение, flipbook
  и random/age UV, tint, точечная коллизия, события частиц/эмиттеров) и
  рисует оригинальные текстуры через сгенерированные billboard-модели на
  `ItemDisplay` с лимитами (64 action effect, 192 эмиттера, 512 частиц,
  160 на эмиттер), обновлением transformation только при изменении и
  остановкой тика при простое. Ограничения без клиентского мода:
  alpha-смешивание `ADD`/`BLEND` и пиксельные шейдеры, alpha в tint
  (ванильный item tint только RGB), позиции locator'ов точные, но их
  ориентация не выдаётся ванильными командами, полная AABB/voxel-коллизия
  (используется точечная проверка с bounce/friction/expire), перенос
  скорости источника для `particle_with_velocity`, события travel-distance
  движущихся эмиттеров (эмиттеры привязаны к позиции-якорю), две
  отсутствующие в закреплённых данных текстуры (`textures/particle/flash`,
  `cobblemon:textures/particle/charge_orb`) и пять устаревших ссылок
  action effect без JSON частиц (`anger`, `anger_steaming`,
  `bubble_target`, `intestation_targetsmallhits`,
  `leechlife_targetdrain`) пропускаются так же, как в оригинале;
  quirk-анимации (`q.bedrock_quirk`, например blink) разбираются и
  планируются сервером отдельным таймлайном (первый запуск через 3 с, далее
  интервал ~7 с) и приостанавливаются во время named/one-shot анимаций;
  vanilla Java-модель не выражает
  поворот одного куба более чем по одной оси или больше ±45°, поэтому в
  статичном GUI-fallback такие повороты приближаются (кратные 90°
  запекаются в геометрию), а в rig отображаются точно отдельными
  `ItemDisplay`; зеркальные флаги bedrock запекаются в зеркальную
  геометрию/UV; иерархическая bind-поза применяется в rig, но не
  запекается в статичный fallback; выбор формы/shiny основан на
  сопоставлении токенов имён геометрии/текстур и может выбрать ближайшую
  оригинальную модель или fallback; виды без оригинального
  poser/анимации используют статичную bind-pose модель; блоки-машины
  остаются ванильными блоками с PDC и коллизией, поверх которых показан
  `ItemDisplay` с оригинальной блочной моделью; обои боксов показываются
  иконкой-превью в слоте информации о боксе PC GUI, а не полным фоном.
- Follower-покемоны: `/pokemon send <slot>`/`follow`/`recall` и
  `/cobblemon send`/`recall`, носитель-маркер `cobblemonpaper_follower` с
  видимой `ItemDisplay`-моделью, серверное движение к владельцу после
  телепорта на 10 блоков и удаление носителя при возврате проверяются
  реальным Paper smoke; движение/препятствия/вода/полёт/телепорт/скорости
  покрыты `FollowerNavigationTest` (7) и `FollowerDataTest` (1). Это
  серверный A* контроллер по сетке блоков, а не полная физика
  `OmniPathNavigation`: точные hitbox-коллизии, отбрасывание, плавучесть,
  дуга прыжка, дробные высоты плит/ступеней и автономный wild AI не
  воспроизводятся; полёт — управляемое перемещение по пути, а не полный
  оригинальный flight controller; каждый активный follower использует один
  постоянный невидимый ArmorStand плюс rig-дисплеи, возврат удаляет оба;
  бой/riding автоматически возвращают follower, fainted/PC-перемещение
  также возвращает его; плавность и внешний вид движения ещё нужно
  проверить в графическом клиенте.
- Реальные маунты: riding использует реальные управляемые сущности
  `Horse`/`OakBoat`/`HappyGhast`, проверены посадка, движение лошади на
  сервере (`vehicle_move`), смена стиля и снятие; сами сущности невидимы,
  поверх них показывается отдельный `ItemDisplay` с моделью покемона
  (наличие и удаление проверены ботом, визуальный рендер — нет). NPC-
  тренеры показывают сконвертированную модель `trainer`/`sacchi`/`steve`/
  `alex` через `ItemDisplay` поверх невидимого ArmorStand, но не имеют
  диалогов и тренировочного UI.
- PC GUI: выбор/обмен/drag/shift-click/поиск/детальный экран проверены
  протокольным ботом; визуальный рендер инвентарей и превью обоев не
  проверялись вручную.
- Doubles GUI проверен (оба активных, цель `+2`, принятие Showdown и
  разрешение хода); часть гиммиков/статусов вне Showdown и некоторые
  модовые/внешние контексты эволюции не моделируются.
- Миграция: старые JSON/SNBT/Mongo-экспорты и бинарный NBT
  (`.dat`/`.nbt`, gzip/raw) импортируются командами (`migrate world|db|file`)
  и авто-миграцией при заданных `migration.*` путях; файлы без UUID
  игрока в имени/пути требуют `migrate file <player>` или override.
- Встроенный хостинг resource pack: JDK `HttpServer` отдаёт пак по
  `resourcePack.host.bind:port` или `publicUrl`; генерация/публикация идёт
  в фоновом executor'е и хост стартует только после готового архива. На
  live PokeLand/PokeDuel он включён и слушает `0.0.0.0:20005`/`0.0.0.0:20004`
  с публичными URL выше; внешняя загрузка обоих ZIP подтверждена по размеру
  и SHA-1. Ограничения: нет CDN и HTTPS termination; на других
  серверах/конфигах по умолчанию хост всё ещё требует `publicUrl` или
  доступного bind и открытого firewall-порта.
- Длительная работа под нагрузкой и утечки потоков/соединений (проверены
  запуск, reload, клиентский сценарий и остановка).
- **Duels через Velocity**: живой Velocity-прокси в CI не поднимался;
  Paper-часть, приглашение/принятие/отказ, два клика, экран ожидания,
  отсчёт, отправка `cobblemonpaper:duel` с обоими выборами и сообщения
  обоим игрокам проверены реальным Paper smoke, а машина состояний,
  валидация протокола, маршрутизация/дубликаты/передача `START` в
  `Duels` и реальный бой Showdown с точными покемонами — Unit и
  интеграционными тестами (`DuelStateTest`, `DuelCoordinatorTest`,
  `DuelFlowTest`) и проверкой Velocity JAR. Для Duels-сервера без
  Paper-плагина нужен собственный слушатель канала. Авто-старт дуэли
  использует точных выбранных покемонов обоих игроков (старый API с
  одним выбором по-прежнему подставляет первого боеспособного покемона
  партии соперника).
- Wild-покемоны: оригинальные `behaviour.combat`/`herd`/`resting` и
  species `ai` разбираются в `WildBehaviour`/`SpeciesAi`; `WildController`
  и `WildBehaviourService` выполняют автономный wander (земля/вода/полёт),
  скорости вида, поворот по движению, сон/пробуждение, herd-лидеров,
  побег/ответную агрессию, melee-damage/cooldown, оригинальные правила
  Zangoose/Seviper и Pidgeotto/Magikarp; wild-маркер помечается
  `cobblemonpaper_wild` и ставится на паузу в Showdown-бою с возвратом
  после него. Дополнительно реализованы species `features`/`sheared`/
  `has_nectar`, стрижка с цветной шерстью, `pokemon_eats_grass` (уничтожение
  травы/замена на dirt и отращивание шерсти), fox berry harvesting, bee
  pollination/hive/saccharine leaves, Alpha level matching с партией игрока
  и `minEvolutionLevel`, `hit_by_pokeball` anger-memory и блок
  `saccharine_leaves` с PDC `AGE`. Это серверный A* контроллер по сетке,
  а не полная физика `OmniPathNavigation`; hive occupancy истекает по
  таймерам и повышает honey level, но не пересоздаёт сохранённых wild
  покемонов; `saccharine_leaves` не симулирует waterlogging/random-tick/
  ambient drip в старом описании (новый `SaccharineLeavesService` делает
  random-tick перенос мёда, waterlogging и ambient drip). Движение
  wild/owned/follower всё ещё использует серверный A* по маркерам, а не
  полную `OmniPathNavigation`/Mob физику; оригинальные behaviours/MoLang
  теперь исполняются `BehaviourBrain` и полным Kotlin MoLang runtime
  (конфигурационные/onAdd/onRemove/undo/script-скрипты, memories,
  activities, built-in и host task handlers), но часть world-задач и
  sensors по-прежнему реализована в существующих Paper-контроллерах, а
  неизвестные задачи записываются в `unknownTasks`; Java pose-кастомизации
  моделей (скрытие wool-костей при `sheared`) не применяются к JSON rig;
  внешний вид анимаций wild-покемонов не проверялся в графическом клиенте.

## Графическая проверка в реальном клиенте Minecraft 1.21.11

- Добавлен workflow `Visual client verification`
  (`.github/workflows/visual-verify.yml`) и скрипты `scripts/visual/`:
  `launch.mjs` запускает настоящий клиент Minecraft 1.21.11 через
  `minecraft-launcher-core` (offline-аккаунт `VisualCheck`, окно 960x540,
  Java из `JAVA_HOME`, лог клиента в `/tmp/cobblemon-visual/minecraft.log`),
  `run.sh` работает под `xvfb-run` с Mesa llvmpipe, подключается к
  PokeVelo (`51.159.221.195:30014`, `/duels` → PokeDuel), принимает
  ресурспак-промпт (нажатия останавливаются, как только в логе клиента
  появляется `Reloading ResourceManager: .*server/`), ждёт второй
  `minecraft:textures/atlas/items.png-atlas` (атлас серверного пака) и
  делает скриншоты 1280x800, которые вместе с `launcher.log`,
  `minecraft.log` и `minecraft-tail.log` публикуются в prerelease
  `visual-verify` (workflow `51039686217`/run 3 на `f102b58` и
  `51049336117`/run 4 на `918de33`, оба зелёные; CI на `918de33` тоже
  зелёный).
- **Run 1** (`f102b58`): подтверждены запуск реального клиента под
  Xvfb/llvmpipe, вход через PokeVelo (`/duels` → PokeDuel, `VisualCheck
  joined the game`), установка и загрузка серверного пака (265992 файла,
  SHA1 `f37dcb9c6237a52471d93efc934f52f35dbe25e5`, `Existing file ...
  not found`, `Reloading ResourceManager: vanilla, server/...`, атлас
  `16384x8192` `items.png-atlas`), `/cobblemon ball poke_ball|great_ball|
  ultra_ball|master_ball 10` (реальные предметы, оригинальные спрайты в
  хотбаре/инвентаре/руке и меню `/pokemon creative` — «Creative Inventory
  — Poké Balls (1/2)», 46 шаров), стартовый шар (случайно открытый
  левым кликом в старом цикле промпта: `Opened the Poké Ball: Inkay Lv.5
  ... joined your Party slot 1`), NPC-тренер `Red (standard)`
  (`/cobblemon npc spawn standard`/`remove standard`) и отправка/возврат
  follower-ов (`/cobblemon send`/`recall`). Из-за стены спавна в run 1
  follower-ы были видны лишь частично, поэтому был добавлен чистый
  платформенный сценарий.
- **Run 2** (`918de33`, workflow `51049336117`, job `157617159789`):
  скрипт строит площадку `/fill 8 115 8 28 115 28
  minecraft:light_gray_concrete`, телепортирует игрока на `18.5 116 18.5`
  (yaw 0, pitch 24), отправляет и возвращает каждого из 6 follower-ов и
  снимает first-person и third-person-front кадры. Серверный лог PokeDuel
  подтверждает все команды (`Successfully filled 441 block(s)`,
  `Teleported VisualCheck to 18.5, 116, 18.5`, `/cobblemon send 1..6`,
  `/cobblemon recall`, возврат на спавн и `/fill ... minecraft:air`), лог
  клиента — загрузку пака и атлас `16384x8192`, без ошибок моделей.
  Для проверки формы/shiny данные тестового игрока `VisualCheck` в MySQL
  были изменены (Pikachu `shiny=true`, Slowpoke `form='Galar'` в колонке и
  payload, Sealeo из PC slot 1 в Party slot 6, Slaking в PC slot 1,
  revision стора +1); изменения применялись через database explorer
  панели (PokeVelo, MariaDB; explorer работает в read-only транзакции,
  поэтому каждый UPDATE выполнялся как `COMMIT; SET TRANSACTION READ
  WRITE; UPDATE ...`), итоговый SELECT подтвердил состав Party: Inkay,
  shiny Pikachu, Garchomp, Bulbasaur, Slowpoke (Galar), Sealeo и Slaking
  в PC.
- **Что видно на скриншотах run 2** (файлы в release `visual-verify`:
  `40-platform.png`, `50-follower-slot1..6-firstperson.png`,
  `51-follower-slot1..6-thirdperson-front.png`, `60-final.png`):
  чистая серая платформа под голубым небом, в хотбаре 4 стека по 10
  оригинальных шаров (Poké/Great/Ultra/Master Ball); Garchomp
  (`50-follower-slot3-firstperson.png`) — собранная оригинальная модель с
  сине-фиолетовой текстурой, красной грудью и плавниками; Bulbasaur
  (`slot4`) — бирюзовое тело с пятнами и зелёной луковицей; Sealeo
  (`slot6`) — синее тело с кремовым животом/головой и ластами; shiny
  Pikachu (`slot2`) — оранжевая shiny-текстура с ушами/хвостом; Slowpoke
  (Galar) (`slot5`) — розовая текстура с жёлтым (галарская форма
  выбрана); Inkay (`slot1`) — небольшой сине-голубой силуэт. Текстуры
  оригинальные, «развалившихся» кубов нет.
- **Ограничения графической проверки run 2**: кадры
  `51-...-thirdperson-front.png` сняты камерой, оказавшейся внутри/вплотную
  за follower-ом (в кадре огромные фрагменты Bulbasaur/Pikachu/Garchomp/
  Slowpoke/Sealeo), поэтому как крупные планы они непригодны; кадр
  Slowpoke (Galar) в first-person занял почти весь экран (модель вплотную к
  камере; причина — расстояние release-spot или масштаб формы — требует
  отдельной проверки); Pikachu и Inkay на дистанции прицела слишком
  мелкие; сбоку от платформы виден nametag далёкого wild Lechonk. Для
  точной проверки масштаба/позы/анимаций каждой формы и shiny нужны
  дополнительные ракурсы (например, камера сбоку/сзади).
- **Что ещё не проверено**: звук в графическом клиенте не слушался
  (только sound-пакеты ботом), PC GUI/поиск/детальный экран, частицы и
  плавность анимаций в реальном клиенте ещё не проверялись; ванильный
  Creative inventory не показывает кастомные ID Cobblemon (в Paper
  1.21.11 нет writable item registry в `RegistryEvents` — без клиентского
  мода их не добавить), поэтому источник шаров в игре — меню
  `/pokemon creative` (`/pokemon balls`) и команды `/cobblemon ball` /
  `/cobblemon giveball`.
