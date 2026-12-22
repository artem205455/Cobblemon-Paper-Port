# FINAL_PORT_STATUS — Cobblemon Paper Port

## 0. Итог

**СТАТУС: ВСЕ 6 ДОПОЛНИТЕЛЬНЫХ СИСТЕМ (модели/текстуры/звуки и
отображение покемонов/блоков, реальные маунты, PC GUI
поиск/drag/detail, doubles GUI, миграция старых миров/БД, встроенный
хостинг resource pack), STAGE 5 (owned/pasture/follower AI, slathered
saccharine logs, environment-тики saccharine leaves, wool visibility) И
ФИНАЛЬНЫЙ ЭТАП (полный Kotlin MoLang runtime, generic BehaviourBrain с
реальным исполнением оригинальных скриптов, полный жизненный цикл
покемонов) РЕАЛИЗОВАНЫ И ПОДТВЕРЖДЕНЫ ЗЕЛЁНЫМ CI С РЕАЛЬНЫМ
КЛИЕНТСКИМ БОТОМ, ВКЛЮЧАЯ ПЕРЕЗАПУСК СЕРВЕРА. MySQL-ХРАНИЛИЩЕ
ПЕРЕВЕДЕНО С ЛОКАЛЬНОГО FALLBACK НА РЕАЛЬНУЮ БАЗУ PANEL.PLUGGED.HOST.**

MySQL-хранилище переведено на реальную базу `db.plugged.host:3306`
(`s90c21cb8_cobblemon_port`, пользователь `u90c21cb8_eowpKv2qnl`; пароль
только в `config.yml` с правами `-rw-------` (600, owner-only) и панели, не в
репозитории/логах/отчётах):
добавлены проверка соединения и schema-миграций при старте, пул с
`connectionTimeout=10000`, `socketTimeout=30000`, `validationTimeout=5000`,
`keepaliveTime=300000`, `maxLifetime=1800000`, `idleTimeout=600000`,
`startupAttempts=3`, `startupRetryDelay=2000`, `connectTimeout`/
`socketTimeout`/`tcpKeepAlive=true` в JDBC URL, повтор transient-ошибок
(SQLState `08`, connect/socket/DNS), безопасный перенос локальных JSON в
MySQL с read-back проверкой и сохранением исходных файлов. Live PokeLand:
`storage.type: auto` → миграция `copied 1 player(s) to MySQL` (2 Pokémon),
затем `storage.type: mysql` и рестарт → `MySQL already has data ...
database data kept and local file left untouched`, `MySQL storage connected`,
0 fallback-предупреждений; PokeDuel подключён к MySQL без локальных данных.
В MySQL подтверждены `schema_migrations` 1–3, 1 player, 2 Pokémon
(PARTY slot 0 Pikachu Lv.100, PC slot 0 Pikachu Lv.1), `player_data` и
`player_pokedex`; исходный локальный JSON (`2935` байт) и backup сохранены.
Исправлен smoke-выбор маунта: выбирается ближайшая лошадь под всадником
(`sort=nearest,distance=..8`) вместо произвольного `@e[type=horse,limit=1]`,
поэтому wild-лошадь в мире не мешает проверке движения.

Встроенный Resource Pack Host открыт для PokeLand (`0.0.0.0:20005`,
`http://66.51.120.246:20005/cobblemon-paper-generated.zip`) и PokeDuel
(`0.0.0.0:20004`, `http://66.51.120.246:20004/cobblemon-paper-generated.zip`)
на выделенных Network Allocation; `20003` не занят. Внешняя загрузка обоих
ZIP с отдельного хоста `fr2` (PokeVelo) подтвердила размер `169237450`
байт и SHA-1 `492181cf8ecd0771144388a0ec52d4bb71bcd640`; временные файлы
на PokeVelo удалены. Minecraft-клиентам URL и SHA-1 отправляются
существующим механизмом `PlayerConnectionListener.sendResourcePack`.

Дополнительно устранена блокировка main-thread при генерации resource
pack: подготовка, генерация моделей/ZIP, публикация и fingerprint теперь
выполняются в фоновом `ResourcePackBuildService` (staging-файл и атомарный
перенос, fingerprint только после успешной генерации, переиспользование
кэша по SHA-1, защита от дублирующей сборки, `/cobblemon resourcepack` в
фоне, HTTP-хост стартует только после готовности архива). Live-сервер
**PokeDuel** прошёл тест со свежим кэшем и `timeout-time: 60`: 248817
файлов сгенерированы в фоне за 22:23:16–22:24:58 без Watchdog, после чего
хост начал отдавать ZIP; `/pokemon reload` и `/cobblemon resourcepack`
переиспользовали кэш. Дополнительно статичные fallback-дисплеи видов без
оригинального poser (например Combee) синхронизируются с движущимся
wild/pasture/follower-маркером каждый тик, а smoke-скрипт ждёт реальную
строку `Built-in resource pack host started at ...` перед запуском
клиентского бота. Предыдущий JAR `fedc46c` (`105774114` байт, SHA-256
`e3381246a3120378ae941f12a953fa1ac348128afae1085c2df090f8a99dff9a`) и
его local-file deployment — история; текущий JAR `dbfa595` (`105785330`
байт, SHA-256
`d74b5ec2d81c7fa95cb147b6256105bf98e94fdb25b2b53e9d832c65e3e69286`)
развёрнут на **PokeLand** и **PokeDuel** с MySQL; **PokeHub** (лобби без
Cobblemon) и **PokeVelo** (Velocity, `Duel router ready`, backend `Duels`)
продолжают работать.

Текущее дерево содержит серверный движок с оригинальными видами (1025),
Pokédex-данными, спавн-пулами, тегами, настоящими боями Showdown в GraalJS,
захватом, эволюцией, разведением, рыбалкой, TMs (334), ягодами (70),
ископаемыми (15), NPC-тренерами, riding (`ride_settings` 13 файлов),
кулинарией (84 сезонности + 70 ягод + 116 рецептов campfire pot),
импортом старых NBT/JSON/Mongo и бинарного NBT (`.dat`/`.nbt`, gzip/raw)
с командами миграции, мировыми блоками
(PC, Healing Machine, Pasture, TM Machine, Campfire Pot, Saccharine Leaves,
Saccharine Log/Slathered Log) с оригинальными
блочными моделями через ItemDisplay, мировыми NPC-сущностями с видимыми
моделями, реальными управляемыми маунтами (лошадь/лодка/гаст),
реальными follower-покемонами (выпуск из шара/возврат в
шар, следование за владельцем, защита владельца, сон у кровати,
обход препятствий, шаг/прыжок/спуск,
плавание/полёт по данным вида, телепорт только на большом расстоянии,
сохранение в PDC носителя и восстановление после перезапуска), wild-покемонами
(автономный wander/сон/herd/побег/агрессия, shearing, eats-grass, fox
berry harvest, bee pollination/hive/saccharine leaves и Alpha level
matching по оригинальным combat/herd/resting, features и species ai данным),
pasture/owned AI (tether, rescue, conflict attacks, item pickup/eating,
fox pickup items, mobGriefing, PDC persistence), slathered saccharine log
influence и environment-тиками листьев, PC GUI с
поиском/drag-and-drop/детальным экраном и
превью обоев, doubles GUI, оригинальными моделями/текстурами/звуками
Cobblemon в resource pack (геометрия покемонов, форм, shiny, Gmax и NPC
конвертируется в Java-модели и отображается ItemDisplay) и встроенным
HTTP-хостингом этого пака с переиспользованием по fingerprint.

Всё это подтверждено зелёным CI (сборка, **253 теста**, включая
`MysqlConfigTest` на пул/timeouts/retry, `ResourcePackBuildServiceTest`
на фоновую сборку/кэш/отмену, Shadow JAR,
проверка целостности ресурсов и SHA-256, smoke-запуск на реальном Paper
1.21.11 build 133 с MySQL 8.4, Showdown, `/pokemon reload`, фоновая
генерация пака без блокировки main-thread, встроенный pack host и
подключённый клиентский бот, который прошёл загрузку пака, GUI,
поиск/drag/detail, doubles, приглашение/принятие/два клика/экран
ожидания/отсчёт `/duel`, мировые блоки, NPC, riding, кулинарию,
захват, спавны с wild-маркером `cobblemonpaper_wild` и миграцию),
проверкой целостности сгенерированного пака и повторным запуском Paper
на тех же мире и MySQL с проверкой `RESTART_SMOKE_RESULT PASSED`
(с переиспользованием кэша пака); в логе 0 `Watchdog` / `The server has
not responded`.

### Stage 3 — follower-покемоны и паритет визуального движка

- Реализован `FollowerService` + engine `FollowerController`/
  `FollowerPathfinder`/`FollowerPlacement`/`MoveBehaviour`: разбирается
  оригинальный `behaviour.moving` (скорости, `canWalk`, `avoidsLand`,
  `avoidsWater`, вода/лава/полёт, `stepHeight`, размер хитбокса); формула
  скорости повторяет `0.7 * 0.4 * mediumSpeed * 2.5 * sqrt(scale)`.
  `/pokemon send <slot>` (`/pokemon follow <slot>`,
  `/cobblemon send <slot>`) выпускает не-ослабевшего покемона партии в
  безопасную точку перед владельцем с оригинальными send-out частицами/
  звуком и rig; `/pokemon recall` (`/cobblemon recall`) возвращает его и
  удаляет носитель и дисплеи. Носитель — один невидимый постоянный
  `ArmorStand` с PDC-состоянием; `ItemDisplay` rig только отображают
  результат и не навигируют. A* контроллер обходит стены/опасные блоки,
  поднимается на 1 блок, спускается не более чем на 3, плавает/летает по
  способностям вида, поворачивается по движению, стартует за 5 блоков,
  останавливается в 3, телепортируется только за 32 блока (или после
  длительного застревания), восстанавливается при загрузке чанка/рестарте,
  переносится при смене мира владельца, ставится на паузу/возвращается в
  бою и при riding, автоматически возвращается при fainted/перемещении в PC.
- Визуальный движок: исправлен масштаб display-матриц (перемещения костей
  в блоках, масштаб mesh в 16× item-model единицах), разбираются и
  применяются оригинальные geometry locators из матриц анимированных костей
  для Snowstorm-эффектов (height-fallback только если locator отсутствует),
  добавлены pose states `SWIM`/`FLOAT`/`FLY`/`HOVER`, условия
  `isTouchingWater`/`isBattle`/sand/dusk/`conditions`, pose-specific
  `namedAnimations`, приоритет именованных анимаций и длительность по
  клипу, пауза quirks во время named/one-shot анимаций, переменные
  окружения и флаг боя wild-marker; `Pikachu`/`Smoochum` проверяются
  тестами poser-условий и locator'ов.

### Stage 4 — дикое поведение, агрессия и взаимодействие с игроком

- Разобраны оригинальные species/form блоки `behaviour.combat`
  (`willDefendSelf`, `willFlee`, `willDefendOwner`, `fightsMelee`),
  `behaviour.herd` (`maxSize`, `followDistance`, `toleratedLeaders` с
  tier/ignoresLevel/followDistance) и `behaviour.resting` (`canSleep`,
  `times`, `blocks`/`biomes`/`fluids`, `light`, `skyLight`, `canSeeSky`,
  `depth`, `drowsyChance`, `rouseChance`, `willSleepOnBed`), а также
  species `ai` задачи (`apply_behaviours`, `set_variables`,
  `hate_entity`, `target_entity`, `add_tasks_to_activity`/
  `point_to_spawn`).
- `WildController`/`WildBehaviourService` реализуют автономное поведение
  wild-маркеров: случайный wander по земле/воде/воздуху в оригинальных
  пределах 10/5 блоков, hover-высоты `hover_wander_minimum_height`/
  `maximum_height` (Combee 1–3, Ninjask 2–10), оригинальные скорости
  `0.7 * speedModifier * mediumSpeed * 2.5 * sqrt(scale)` (wander 0.35,
  flee 0.5–0.7, chase 0.5, rest 0.3, herd 0.4), A* обход препятствий/
  шаг/спуск/воду/полёт, поворот к цели движения, удержание на
  поверхности и восстановление при попадании внутрь блока/под карту.
  Позы rig: WALK/RUN/SWIM/FLY/HOVER/SLEEP/ATTACK; взгляд на ближайшего
  игрока и `point_to_spawn` Nosepass; сон в оригинальное время с
  `canSleepAt`/`SleepDepth.normal|comatose`, поиск места сна и
  пробуждение от не-крадущегося игрока; следование за допустимым
  herd-лидером (tier, Alpha +9001, `followDistance`, maxSize followers);
  пауза и возврат после Showdown-боя; пропуск AI у wild-маркеров без
  игрока в 48 блоках.
- Система агрессии: пассивные (`willFlee=true`, `willDefendSelf=false`,
  по умолчанию у Pikachu) убегают от атакующего/ближайшего hostile в
  течение 600 тиков и возвращаются в idle; агрессивные
  (`willDefendSelf=true` или Alpha, например Crobat/Zangoose) отвечают
  и преследуют цель с оригинальным melee cooldown 20 тиков, уроном
  `attackToDamageCurve` и здоровьем `maxHpToMaxHealthCurve`; нейтральные
  игнорируют атаки; при потере/смерти цели преследование прекращается,
  а после боя поведение сбрасывается. Удар игрока по агрессивному
  wild-покемону запускает существующий Showdown-бой, если у игрока есть
  боеспособная партия и он не в бою/не spectator; мирная сложность
  отключает ответную агрессию. Оригинальные species `ai` правила дают
  взаимную вражду Zangoose↔Seviper (`hate_entity`, chance 1.0) и
  Pidgeotto→Magikarp только при воздухе над целью (`target_entity`);
  значения по умолчанию (0.05 predation chance, 24 блока) сохранены.
- Wild-маркер остаётся невидимым `ArmorStand`-носителем с PDC и видимым
  оригинальным rig; он помечается `cobblemonpaper_wild`, защищён от
  damage-событий (левый клик перенаправляется в AI), восстанавливается
  при загрузке чанков/рестарте и удаляется при capture/поражении.
  Follower-система не изменена и продолжает работать независимо.
- Оригинальные species `features` (`sheared`, `has_nectar` и др.) теперь
  разбираются, а flag-признаки сохраняются в каноническом payload
  (`flags`) и попадают в `Pokemon.activeAspects`/Molang-переменные.
  Правый клик ножницами по wild-покемону с `sheared` включает флаг,
  проигрывает оригинальный звук стрижки и дропает 2–4 шерсти по
  `color` feature; поедание травы сбрасывает `sheared`, отращивая шерсть.
- `pokemon_eats_grass`: только при включённом `sheared`, с оригинальной
  вероятностью `1/(20*20)` за тик, 40-тиковым таймером, проверкой
  `grass_block` под ногами/под блоком, `mobGriefing`, разрушением блока
  или заменой на `dirt` со звуком, 400-тиковой памятью и анимацией
  `eat`; работает и в idle, и в herd-активности.
- `pokemon_fox`: сенсор каждые 40 тиков ищет mature sweet berry bush
  (`AGE >= 2`) или cave vines с glow berries в радиусе 10, ведёт к кусту
  со скоростью 0.6, ждёт 40 тиков, дропает оригинальное число ягод
  (1–4, уменьшается на одну при складывании в пустой held-item слот),
  ставит возраст куста 1, проигрывает звук сбора; таймеры остановки
  100 тиков и отключения 300 тиков сохранены.
- `pokemon_bee`: сенсоры цветов (`120` тиков, радиус `5/±2`), hive
  (`300` тиков, радиус `20`, occupancy/blacklist/open side) и saccharine
  leaves (`120` тиков, `7/-2..+7`); переход в `POLLINATION`, ход к
  цветку/улью/листьям, pollinate flower `600–625` тиков (не менее 400
  валидных даёт `has_nectar`), звуки `BEE_POLLINATE`/`BEEHIVE_DRIP`,
  размещение мёда в улье (таймер occupancy 2400/600 тиков и увеличение
  honey level) и в saccharine leaves (`AGE 0→1→2` после 300–400 тиков и
  >250 валидных), ночь/дождь, cooldown/blacklist и оригинальные скорости.
- Alpha level matching: сенсор каждые 20 тиков ищет ближайшего игрока в
  32 блоках, при смене игрока проигрывает cry вида и `statup_actor`
  particle, а уровень меняет по оригинальным диапазонам силы партии
  (`<21 +4`, `21–30 +8`, `31–45 +12`, `46–65 +16`, иначе `+20`) с
  ограничением `minEvolutionLevel` из pre-evolution и потолком 100,
  сохраняя долю здоровья. Попадание брошенного Poké Ball записывает
  `angry_at` на 600 тиков.
- `saccharine_leaves` добавлен как мировой блок-предмет с оригинальной
  моделью, PDC `AGE` и взаимодействиями: стеклянная бутылка при `AGE=2`
  даёт honey bottle и сбрасывает возраст, honey bottle повышает возраст
  до 2, bone meal растит на 1; поддерживаются сбор/установка блока.
- Ограничения Stage 4: wild-движение — серверный A* по сетке, а не полная
  `OmniPathNavigation`/Mob-физика; hive хранит occupancy с истечением
  таймеров и повышает honey level, но не пересоздаёт сохранённых wild
  покемонов как release-сущности; графический рендер анимаций
  wild-покемонов не проверялся (только протокольный бот/тесты).

### Stage 5 — owned/pasture AI, среда, slathered logs и визуальные детали

- Оригинальные `behaviours/**` и `molang/**` теперь копируются в JAR и
  индексируются (`behaviour-files.txt`, `molang-files.txt` вместе с
  `species_features`/`species_feature_assignments`/
  `global_species_features`). `BehaviourData`/`BehaviourRegistry`
  разбирают каждое оригинальное поведение: `apply_behaviours`,
  `add_tasks_to_activity`, `add_memories_and_sensors`, `script`,
  `add_variables`, inline-задачи с условиями/полями и вычисляют
  auto/owned граф задач через Molang-условия; `MolangScripts` загружает
  оригинальные MoLang-скрипты. `GameService` загружает реестр поведений
  при старте.
- Реализован owned/pasture AI в `PastureService` поверх общего
  `FollowerController`/A*: оригинальный tether-box 32 блока, спасение
  (телепорт за блоком пастбища при выходе из box), поиск и melee-атака
  hostile-мобов (кроме Creeper/Slime/Piglin/PiglinBrute) с 20-тиковым
  cooldown и `willDefendOwner`/`pasture_conflict_enabled`, подбор
  предметов и поедание held-item (включая оригинальный fox
  `pickup_items`: fox-food priority 5, обычная еда priority 4, generic
  item priority 1; `onUseEffect` heal, returnItem, drop предметов с
  `FOX_SPIT` звуком и pickup delay 40), `mobGriefing`, cooldown еды
  120 тиков, позы/анимации, сохранение через block/marker PDC и
  восстановление после перезапуска. Pasture marker теперь имеет тег
  `cobblemonpaper_pasture`.
- Party follower-поведения добавлены в `FollowerService`: защита
  владельца от моба, который его ранил (`DefendOwnerSensor`-фильтр
  non-player living attacker, `willDefendOwner`, 20-тиковый melee
  cooldown), поход к кровати владельца и сон (`willSleepOnBed`, владелец
  спит в 12 блоках, поза `SLEEP` у кровати), с сохранением обычного
  следования/телепорта/возврата.
- `saccharine_log` и `saccharine_log_slathered` добавлены как block items
  с оригинальными моделями (vertical/horizontal, 6 honey-типов), PDC
  axis/facing/honey и `SaccharineLogService`: детектор в 32 блоках даёт
  `honey_drenched` aspect, 5% hidden-ability roll, 1-в-4000 shiny и
  1-в-100 alpha, безопасный телепорт с оригинальными block/honey/poof
  частицами и `PLAYER_BURP` звуком, превращает slathered-лог обратно в
  обычный с тем же axis; соседняя вода/лава с facing-стороны возвращает
  обычный лог. Правый клик honey bottle по вертикальному логу делает
  slathered-лог (facing = кликнутая грань, honey type 0–5), water bottle
  по facing-грани снимает slathering; используется оригинальная модель
  предмета/блока.
- `SaccharineLeavesService` добавил настоящие environment-тики: случайный
  тик переносит один уровень мёда вниз по цепочке saccharine leaves (до 10
  блоков), вода водалоггирует листья и сбрасывает мёд с destroy-
  частицами (10/30), старые медовые листья испускают `DRIPPING_HONEY` с
  оригинальными вероятностями 0.025/0.05; состояние waterlogged/age
  хранится в PDC. Частицы/блок-состояния/сохранение — реальные Paper
  вызовы, не заглушки.
- Визуальный rig: `PokemonRigRuntime` скрывает/возвращает оригинальные
  wool-кости Mareep (`wool`), Wooloo (`wool_shearable`) и Dubwool
  (`wool_shearable`/`neck_wool_shearable`) при `sheared`, проигрывает
  named `eat` для Wooloo/Dubwool и fallback `sleep`/`faint` named-клипы
  Dubwool, если poser не дал клип; остальные оригинальные poser-условия
  и клипы сохранены.
- Тесты Stage 5: `OwnedBehaviourTest` (12 — tether box, owner attacker
  filter, bed/peaceful fight switch, hostile filter, pickup/eat/return,
  fox pickup items, species `itemInteract`, slathered safe move/rolls,
  wool visibility), `BehaviourDataTest` (7 — загрузка оригинальных
  behaviours/MoLang, парсинг конфигураций/задач, resolved owned/wild/fox/
  bee графы, Molang), `SaccharineLeafRulesTest` (3 — drip/destroy,
  waterlogging, honey transfer), плюс проверки оригинальных моделей
  `saccharine_log`/`saccharine_log_slathered` в
  `GeneratedResourcePackTest`.

Ограничения Stage 5 (часть закрыта финальным этапом ниже): owned/pasture/
follower AI использует серверный A* по маркерам, а не полный оригинальный
Mob brain/`OmniPathNavigation`; на момент Stage 5 `behaviours/**` и
`molang/**` только разбирались/резолвились, а финальный этап добавил
полный Kotlin MoLang VM, исполнение оригинальных скриптов, generic
`BehaviourBrain` и отдельный persisted fullness meter. Остаются:
wander-цель пастбища ограничена 9 блоками от текущей позиции внутри
tether 32, редкий `move_to_owner` для pastured non-party не исполняется;
slathered reversion проверяет прямую воду/лаву раз в секунду, а не fluid
amount >3, частицы — ванильные (не оригинальный пакет), dispenser-
поведение не реализовано; графический рендер новых анимаций/скрытия
шерсти всё ещё требует проверки в Minecraft-клиенте (бот проверяет
сущности/пак/механику, не пиксели).

### Финальный этап — полный MoLang, BehaviourBrain и жизненный цикл покемонов

- Полный Kotlin MoLang runtime: `MolangValue.kt` (`MoNumber`, `MoString`,
  `MoNull`, `MoArray` с `append`/`insert`/`delete`, `MoObject` с
  properties/methods/zero-arg getters, `MolangScope` с `q`/`query`,
  `c`/`context`, `v`/`variable`, `t`/`temp` и legacy flat-map bridge) и
  `Molang.kt` (лексер строк/escape/комментариев/чисел с экспонентой,
  полный приоритет операторов, ternary-блоки, присваивания и compound/
  member/index assignments, `loop`, `for_each`, `return`, `break`/
  `continue`, dotted method calls, math/string/array/variable функции,
  `run_script`, `run_molang`, даты, звуки, `create_pickup_item`, лимиты
  операций/рекурсии/итераций/вложенности). Legacy API `eval`/`tryEval`/
  `boolean`/`execute` сохранён и использует тот же интерпретатор.
- `BehaviourData`/`BehaviourRegistry` резолвят условия и задачи с полным
  `MolangScope` (`resolve(..., MolangScope)`, `resolveAuto(..., scope)`),
  учитывают `executeEarly`, отдельные `earlyScripts`/`lateScripts`,
  находят оригинальные скрипты по namespace/имени файла и исполняют
  inline-скрипты; `MolangScripts.execute` исполняет настоящие скрипты из
  `molang/**` с аргументами `context.arg_N`. Это подтверждено
  `MolangEngineTest`: реальные `apply_species_properties`,
  `apply_fox_properties`, `stepsound_standard_large` и `home_walk_task`
  исполняются в тестах, а не только парсятся.
- Generic `BehaviourBrain`: резолвит auto и species behaviours, исполняет
  конфигурационные скрипты и `onAdd`/`onRemove`/`undo`, хранит memories с
  истечением и оригинальными query-функциями (`has_memory_value`,
  `lacks_memory_value`, `set_uuid_memory`, `erase_memory`,
  `get_position_memory`, `get_wander_control_memory`, `is_doing_activity`),
  поддерживает activity switching, core/current priorities, встроенные
  `activity_change`, `run_script`/`script`, `memory_aspect`, host
  `taskHandler`, `unknownTasks` и диагностику `scriptErrors`.
  `PokemonBehaviourQuery` строит реальный `q.entity` с config/data/
  behaviour/moving/resting/combat/herd/blockInteract/world/biome/owner,
  `heal`/`walk_to`/pathfinding malus/`set_can_float` и конвертирует
  `config.pickup_items` обратно в `ObtainableItem`.
- Paper runtime: `PastureService`, `WildBehaviourService` и
  `FollowerService` создают и тикают `BehaviourBrain` для pastured, wild и
  released party follower покемонов, обновляют живое состояние мира/владельца/
  боя, перерезолвят поведение при смене состояния, сохраняют aspect-
  изменения и останавливают brain при удалении/выгрузке. `PastureService`
  использует script-produced pickup items (с fallback на
  `PickupRules.effectiveItems`), а `WildBehaviour` разбирает оригинальный
  `behaviour.blockInteract` (`immuneToSweetBerryBushBlock`,
  `immuneToCobwebBlock`, `canStandOnPowderSnow`,
  `canPathThroughSaccLeaves`).
- Жизненный цикл: `Pokemon` получил `currentFullness` (clamp по
  grass-knot `getMaxFullness`), `metabolismCycle`, `interactionCooldowns`,
  `canDropHeldItem`/`swapHeldItem`, `faintedTimer`/`healTimer`,
  `feedPokemon`/`loseFullness`/`isFull`, оригинальный metabolism rate,
  `tickMetabolism`/`tickInteractionCooldown`, faint-переход (сброс статуса,
  friendship, recoil/damage_taken progress, таймеры), `heal`, `didSleep`
  (половина HP, лечение статуса, половина PP), `canBeHealed`.
  `PokemonJsonCodec` сохраняет/проверяет `fullness`,
  `interactionCooldowns` и `canDropHeldItem`; `PlayerSessionService`
  выполняет party second tick вне боя (пробуждение, passive heal, fullness/
  cooldowns), `PlayerBedLeaveEvent` на рассвете лечит партию, а
  `PastureService` тикает metabolism/cooldowns и использует
  `feedPokemon`/`swapHeldItem`/`canDropHeldItem` при еде и подборе.
- Тесты финального этапа: `PokemonLifecycleTest` (8 — fullness/grass-knot,
  feeding, metabolism rate/ticks, cooldowns, faint/recovery, sleep/PP,
  heal, held item droppable), `BehaviourBrainTest` (5 — rich owned query
  conditions, original fox script/tasks, `wander_around_hive` memory
  script, expiry, `onAdd`/`activity_change`/`memory_aspect`/`run_script`/
  `onRemove`/`undo`, реальные vulpix scripts → pickup config),
  `MolangEngineTest` (5), плюс обновлённые `PokemonJsonCodecTest` и
  `PlayerSessionTest` (party tick/sleep heal).
- Остаточные ограничения финального этапа: движение wild/owned/follower
  всё ещё использует серверный A* по маркерам, а не полную
  `OmniPathNavigation`/Minecraft Mob физику; сенсоры и часть world-задач
  остаются реализованными в существующих Paper-контроллерах, а не один-в-
  один перенесёнными классами Minecraft Brain; неизвестные задачи
  записываются в `unknownTasks`; графическая проверка анимаций/рендера
  в реальном Minecraft-клиенте не выполнялась в этом окружении.

Это всё ещё **не полный автономный порт Cobblemon**: для покемонов с
оригинальными poser/клипами реализован серверный скелетный rig (по одному
`ItemDisplay` на кость с кубами плюс отдельные `ItemDisplay` для кубов с
поворотом по нескольким осям/>45°, оригинальные per-bone/extra-cube модели,
оригинальные Bedrock-клипы с Molang и иерархией костей, состояния
IDLE/WALK/RUN/SWIM/FLOAT/FLY/HOVER/SLEEP/ATTACK/FAINT, `q.look`, условия
`isTouchingWater`/`isBattle`/sand/dusk, pose-specific namedAnimations и
resolve-first именованные анимации); виды без оригинального rig используют статичную bind-pose модель
(с представимыми поворотами кубов и mirror-флагами). Оригинальные
Snowstorm-частицы и action effect таймлайны (`data/cobblemon/particle-assets`,
`data/cobblemon/action_effects`) загружаются и воспроизводятся серверно
(`SnowstormEffects`): эмиттеры, lifetime/rate, формы, направления,
dynamic/parametric motion, вращение, flipbook UV, tint, коллизия и события
частиц/эмиттеров; оригинальные текстуры частиц рисуются через
сгенерированные billboard item-модели на `ItemDisplay` (move/status/damage
action effects, send-out и capture-эффекты покеболов, звуки `q.sound` и
`q.particle`). Ограничения без клиентского мода: alpha-смешивание
`ADD`/`BLEND` и пиксельные шейдеры, alpha в tint (ванильный item tint только
RGB), позиции locator'ов модели вычисляются из текущих матриц
анимированных костей, но ориентация locator'ов не выдаётся ванильными
командами (height-fallback только при отсутствии locator'а), полная AABB/voxel-коллизия (используется точечная проверка с
bounce/friction/expire), перенос скорости источника для
`particle_with_velocity`, события travel-distance движущихся эмиттеров
(эмиттеры привязаны к позиции-якорю), две отсутствующие в закреплённых данных
текстуры
(`textures/particle/flash`, `cobblemon:textures/particle/charge_orb`) и пять
устаревших ссылок action effect без JSON частиц (`anger`, `anger_steaming`,
`bubble_target`, `intestation_targetsmallhits`, `leechlife_targetdrain`)
пропускаются так же, как в оригинале; quirk-анимации (blink и т.п.)
разбираются и планируются отдельным таймлайном (первый запуск через 3 с, далее
~7 с) и приостанавливаются во время named/one-shot анимаций; в статичных Java-моделях возможен только один поворот элемента (одна
ось в пределах ±45°, кратные 90° запекаются в геометрию), поэтому
не-представимые повороты кубов в статичном GUI-fallback приближаются, а в
rig отображаются точно отдельными `ItemDisplay`; иерархическая bind-поза
применяется в rig, но не запекается в статичный fallback; выбор формы/shiny
основан на сопоставлении токенов и может использовать ближайшую модель
или fallback; маунты — невидимые
реальные сущности с отдельной видимой моделью покемона, NPC — невидимый
hitbox с видимой моделью `trainer`/`sacchi`/`steve`/`alex`, но без
диалогов и тренировочного UI, обои боксов показываются превью-иконкой в
PC GUI, а не полным фоном; часть условий спавна/эволюции остаётся
неполной. Репозиторий остаётся публичным.

- GitHub-репозиторий: https://github.com/artem205455/Cobblemon-Paper-Port
- Видимость: публичный; перевод в Private не выполнялся (нужно отдельное
  подтверждение владельца GitHub).
- **CI (зелёный, проверенное дерево):**
  https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50979728732
  (job `157384659482`, коммит `dbfa595`, 253 теста, Shadow JAR,
  Velocity JAR, проверка целостности/SHA-256, Paper 1.21.11 runtime smoke
  test на JDK 25 с GraalJS 25.0.0 и MySQL 8.4: пул/HikariCP,
  schema-миграции, `MySQL storage connected`, фоновая генерация resource
  pack без блокировки main-thread, синхронизация статичных fallback-дисплеев
  движущихся wild/pasture/follower маркеров, реальный клиентский бот,
  запускаемый только после настоящей строки `Built-in resource pack host
  started at ...`, включая стартовый покебол, меню яиц призыва, модели
  покеболов, follower `send/follow/recall` с носителем и видимым
  ItemDisplay, движение маркера к владельцу после телепорта на 10 блоков,
  wild-поведение (shearing/eats-grass/fox/bee/Alpha), сгенерированный
  pack с моделями блоков `saccharine_leaves`/`saccharine_log`/
  `saccharine_log_slathered`, wild-маркер `cobblemonpaper_wild`,
  оригинальные скелетные rig-анимации с исправленным масштабом,
  locator-позициями, pose-условиями и quirk-клипами, throttling дальних
  rig, Snowstorm-частицы/action effects, extra-cube модели и зеркальные
  кубы, riding-шаг с выбором ближайшей лошади под всадником
  (`sort=nearest,distance=..8`; в зелёном прогоне маунт сдвинулся с `5.5`
  на `7.625` за 17 `vehicle_move`-пакетов), приглашение/два клика/экран
  ожидания/отсчёт `/duel` и проверка перезапуска с переиспользованием
  кэша — success, 4m 0s; smoke-шаг 2m 44s, MySQL 8.4 ready в 05:19:35,
  `CLIENT_SMOKE_RESULT PASSED` в 05:21:36, `RESTART_SMOKE_RESULT PASSED`
  в 05:21:54, pack host переиспользовал ZIP в 05:21:49; 0 строк
  `Watchdog` / `The server has not responded`).
- Итоговый Paper JAR в CI: `plugin/build/libs/CobblemonPaper-0.1.0-SNAPSHOT.jar`
  (SHA-256
  `d74b5ec2d81c7fa95cb147b6256105bf98e94fdb25b2b53e9d832c65e3e69286`;
  собран и проверен `scripts/verify-jar.sh` и `scripts/verify-integrity.py`;
  `105785330` байт; загружается как workflow artifact
  `cobblemon-paper-jars` (7 дней) и публикуется в prerelease `ci-latest`;
  live-серверы получили его через panel `files/pull`).
- Итоговый Velocity JAR в CI:
  `velocity/build/libs/CobblemonPaperVelocity-0.1.0-SNAPSHOT.jar` (SHA-256
  `ff6658eb1d4895f121495e88820bf99704d6ed4fa7f8c44f18c52d6a4f2ab0c0`;
  проверен `scripts/verify-velocity-jar.sh`).
- Сгенерированный resource pack в CI: `169237450` байт, SHA-256
  `18d24e70ba9c025048cabb14df25061a4f4af24403fdcd71e3cce5d3f3fdc563`
  (`Resource pack integrity verified: files=248817 item_definitions=118189
  models=117637`; SHA1 `492181cf8ecd0771144388a0ec52d4bb71bcd640`;
  fingerprint `49d2202f888899a7ab30d579ae8e405529f0c70cbb601a65b44e106d5a21396d`;
  проверены `testzip`, уникальность имён, обязательные записи
  и ссылки моделей/родителей/текстур).
- Обязательные проверки CI: **253 теста** (engine 182, storage-mysql 19,
  plugin 30, duel-protocol 14, velocity 8), 0 failed/errors/skipped;
  `MysqlConfigTest` (7: пул/timeouts/retry и transient-ошибки),
  `ResourcePackBuildServiceTest` (6: фоновая отправка без блокировки
  вызывающего потока, отказ дублирующей отправки, переиспользование кэша
  без генератора, публикация fingerprint только после успеха,
  сохранение старого архива/fingerprint при ошибке и отмене),
  `GeneratedResourcePackTest` (5: добавлена staging/атомарная публикация и
  отмена с очисткой `.tmp`); Shadow JAR проверен, 1025 species
  JSON, dex/dex entry/spawn pool/preset/tag/TM/berry/fossil/poké rod/
  NPC/NPC preset/mechanics/ride settings/seasonings/cooking recipe
  индексы, `showdown.zip`/`showdown.json`, оригинальные ассеты в JAR и
  `META-INF/cobblemon/paper/original-asset-files.txt`, индекс геометрии
  покемонов и NPC `META-INF/cobblemon/paper/pokemon-model-files.txt`,
  relocated Gson/Hikari/MySQL, отсутствие Fabric/Forge/NeoForge/Paper/
  Bukkit/Brigadier/SLF4J; `verify-integrity.py` подтвердил точный набор
  port-assets, отсутствие дубликатов и напечатал `PORT_ASSETS_SHA256`;
  Paper 1.21.11 (build 133) с MySQL 8.4 поднялся,
  плагин загрузил Showdown, `/pokemon reload` выполнился во время фоновой
  генерации, main-thread не блокировался, встроенный pack host начал
  отдавать `cobblemon-paper-generated.zip` после публикации архива,
  реальный клиентский бот (mineflayer 4.39.1 / `minecraft-protocol` 1.68.0,
  Node 22) подключился после старта хоста, скачал пак, увидел
  ItemDisplay-модели покемонов (включая статичный fallback wild-маркера
  Combee, синхронизированный с движущимся ArmorStand), маунта, NPC и
  блоков и напечатал `CLIENT_SMOKE_RESULT PASSED`; затем сервер был
  остановлен и запущен снова на тех же мире и MySQL, pack host
  переиспользовал ZIP по fingerprint, сгенерированный ZIP прошёл проверку
  целостности, а второй бот напечатал `RESTART_SMOKE_RESULT PASSED`.

### Live-развёртывание

Текущий проверенный билд —
https://github.com/artem205455/Cobblemon-Paper-Port/actions/runs/50979728732
(job `157384659482`, коммит `dbfa595`, Paper JAR `105785330` байт, SHA-256
`d74b5ec2d81c7fa95cb147b6256105bf98e94fdb25b2b53e9d832c65e3e69286`);
все четыре сервера `running`, а **PokeLand** и **PokeDuel** используют
MySQL вместо локального fallback:

- **MySQL-база**: создана через панель под PokeVelo (только у PokeVelo
  был доступен database host): `db.plugged.host:3306`, база
  `s90c21cb8_cobblemon_port`, пользователь `u90c21cb8_eowpKv2qnl` (UUID
  `4ab4dfe7-4c92-4094-a4a4-0e5f51cd7a5a`, host UUID
  `96ba1fce-d6fc-4fe3-9721-bf7e3d1714ee`, DNS `45.90.98.181`). Пароль
  хранится только в `config.yml` на PokeLand и PokeDuel (mode `-rw-------`,
  `600`, owner-only) и в панели; в репозитории/логах/отчётах его нет. Оба
  игровых сервера успешно подключились к `db.plugged.host:3306`.
- **PokeLand** (main, `gb1:20002`) и **PokeDuel** (duels, `gb1:20001`):
  `/plugins/CobblemonPaper-0.1.0-SNAPSHOT.jar` `105785330` байт (SHA-256
  `d74b5ec2d81c7fa95cb147b6256105bf98e94fdb25b2b53e9d832c65e3e69286`);
  предыдущие JAR сохранены на обоих как
  `/plugins/CobblemonPaper-0.1.0-SNAPSHOT.jar.before-mysql.bak`
  (`105774114` байт), `...jar.before-async.bak` (`105741130` байт) и
  `...jar.before-display-sync.bak` (`105773181` байт); конфигурация до
  MySQL сохранена как `/plugins/Cobblemon/config.yml.before-mysql.bak`.
  `spigot.yml` `timeout-time` остаётся `60`.
- **Настройки подключения и миграции** на обоих серверах: host
  `db.plugged.host`, port `3306`, name `s90c21cb8_cobblemon_port`,
  username `u90c21cb8_eowpKv2qnl`; `database.pool`: `maximumPoolSize: 10`,
  `minimumIdle: 2`, `connectionTimeout: 10000`, `socketTimeout: 30000`,
  `validationTimeout: 5000`, `keepaliveTime: 300000`,
  `maxLifetime: 1800000`, `idleTimeout: 600000`, `startupAttempts: 3`,
  `startupRetryDelay: 2000`; `storage.type` переключён с `auto` на `mysql`
  после миграции. Настройки публичного Resource Pack Host перечислены ниже;
  остальные секции не менялись.
- **PokeDuel** (`storage.type: auto`, затем `mysql`):
  `CobblemonPaper-MySQL - Starting...` в 05:29:00, `Start completed.` в
  05:29:05, schema-миграции `1`, `2`, `3` применены в 05:29:05, engine
  ready в 05:29:27 с `MySQL storage connected` и Showdown ready=true, без
  local-fallback предупреждения, кэш пака переиспользован. После
  переключения на `storage.type: mysql` и рестарта MySQL подключился в
  05:31:56, engine ready в 05:32:17 с `MySQL storage connected`;
  миграция не требовалась — локальных данных на PokeDuel не было.
- **PokeLand** (`storage.type: auto` сначала): MySQL подключился в
  05:30:15; в 05:30:16 мигратор записал
  `Local storage migration: copied 96ffa7af-23e2-33a4-accf-129b1c8e78bc to MySQL (2 Pokémon); source file kept`
  и `Local storage migration: copied 1 player(s) to MySQL; original JSON files kept`;
  engine ready в 05:30:22 с `MySQL storage connected`. После переключения
  на `storage.type: mysql` и рестарта MySQL подключился в 05:31:31, в
  05:31:32 мигратор записал
  `MySQL already has data for 96ffa7af-23e2-33a4-accf-129b1c8e78bc; database data kept and local file left untouched`,
  engine ready в 05:31:38 с `MySQL storage connected`. Исходный локальный
  файл
  `/plugins/Cobblemon/playerdata/96ffa7af-23e2-33a4-accf-129b1c8e78bc.json`
  остался `2935` байт (modified 2026-12-20T16:05:03Z), его
  `.before-mysql.bak` — `2935` байт, backup конфигурации — `3217` байт.
- **Проверка данных в MySQL** (read-only database explorer панели на базе
  PokeVelo): `schema_migrations` содержит версии `1`, `2`, `3` (applied
  2026-12-22 05:29:05); таблицы `players`, `pokemon`, `stores`,
  `store_slots`, `player_pokedex`, `player_data`, `schema_migrations`;
  `players=1`, `pokemon=2`, `stores=2`, `store_slots=2`, `player_data=1`,
  `player_pokedex=1`. Слоты: `PARTY` slot `0` → `cobblemon:pikachu` Lv.100
  (`form Normal`) и `PC` slot `0` → `cobblemon:pikachu` Lv.1
  (`form Normal`); store/pokemon revisions — `1`. Payload version `1`,
  размеры payload: Pokémon `826`/`1137` байт, `player_data` `12` байт,
  `player_pokedex` `269` байт. Read-back проверка мигратора сравнила все
  слоты/payloads, Pokédex и PC-боксы; рестарт сохранил строки MySQL и не
  перезаписал их из локального JSON.
- **Сеть и аллокации**: primary-аллокации не менялись и остаются locked:
  PokeHub `0.0.0.0:20000`, PokeDuel `0.0.0.0:20001`, PokeLand
  `0.0.0.0:20002`, PokeVelo `0.0.0.0:30014`. Через панель добавлены две
  отдельные HTTP-аллокации: PokeLand `20005` (UUID
  `f50e9bc9-20e7-43ea-a300-eeefdb54c75b`), PokeDuel `20004` (UUID
  `6785773e-475c-495e-bf91-dabcaf58abe0`), обе `0.0.0.0` /
  `gb1.plugged.host` с заметкой `Cobblemon Resource Pack Host HTTP`.
  Панель сначала выдала `20003` для PokeLand; эта аллокация освобождена,
  поэтому `20003` свободен и не занят. DNS: `gb1.plugged.host` →
  `66.51.120.246`, `fr2.plugged.host` → `51.159.221.195`,
  `db.plugged.host` → `45.90.98.181`. `velocity.toml` (не менялся):
  bind `0.0.0.0:30014`, `poke = "66.51.120.246:20002"`,
  `Duels = "66.51.120.246:20001"`, `lobby = "66.51.120.246:20000"`,
  `try = ["lobby"]`. Свежие логи: PokeVelo `Duel router ready (channel
  cobblemonpaper:duel, server Duels)`, `Listening on ...:30014`, `Done`;
  PokeHub загрузил FancyNpcs 2.13.0 и MCKotlin-Paper 1.5.1 и стартовал на
  `0.0.0.0:20000` с `Done`; PokeLand/PokeDuel сообщают `Cobblemon engine
  ready: 1025 species loaded, MySQL storage connected, Showdown ready=true.`,
  без MySQL fallback предупреждений и без Watchdog.
- **Публичный Resource Pack Host**: в обоих `config.yml` (mode `600`)
  установлены `resourcePack.host.enabled: true`, `bind: "0.0.0.0"`,
  `publicUrl` и пустые внешние `modernUrl`/`viaUrl`/`legacyUrl`:
  - PokeLand: port `20005`, `publicUrl:
    "http://66.51.120.246:20005/cobblemon-paper-generated.zip"`; свежий лог
    08:26:11: `Built-in resource pack host started at
    http://66.51.120.246:20005/cobblemon-paper-generated.zip
    (0.0.0.0:20005, 248817 files, SHA1
    492181cf8ecd0771144388a0ec52d4bb71bcd640)`.
  - PokeDuel: port `20004`, `publicUrl:
    "http://66.51.120.246:20004/cobblemon-paper-generated.zip"`; свежий лог
    08:26:49: `Built-in resource pack host started at
    http://66.51.120.246:20004/cobblemon-paper-generated.zip
    (0.0.0.0:20004, 248817 files, SHA1
    492181cf8ecd0771144388a0ec52d4bb71bcd640)`.
  - **Внешняя загрузка подтверждена**: PokeVelo (`fr2`) скачал оба
    публичных URL через panel `files/pull`; оба ZIP весят ровно `169237450`
    байт, SHA-1 скачанных байтов — `492181cf8ecd0771144388a0ec52d4bb71bcd640`
    (совпадает с логом/CI). Временные файлы `/public-pack-pokeland.zip` и
    `/public-pack-pokeduel.zip` на PokeVelo удалены.
  - Minecraft-клиенты получают URL и hash через существующий
    `PlayerConnectionListener.sendResourcePack`: `ResourcePackHost.urlFor()`
    возвращает настроенный `publicUrl`, а `player.setResourcePack(url,
    resourcePackHostSha1)` передаёт SHA-1; HTTP-хост отдаёт
    `/cobblemon-paper-generated.zip` с `X-Pack-SHA1`.
- **Ранее (история)**: тест PokeDuel со свежим кэшем и развёртывание
  `fedc46c` выполнялись до MySQL-миграции с локальным file storage
  (MySQL `127.0.0.1:3306` тогда был недоступен); их логи и JAR сохранены
  ниже как история.
- **Ранее: PokeDuel, тест со свежим кэшем и `timeout-time: 60`** (build
  `62c4d31`, JAR `105773181` байт): старый JAR и кэш пака сохранены в
  `.before-async.bak`, `cobblemon-paper-generated.zip` и fingerprint
  удалены, JAR скачан из `ci-latest`. Сервер дошёл до `Done (49.623s)`,
  `Showdown ready` в 22:23:15 и engine ready (1025 species, local file
  storage, Showdown ready=true); фоновая генерация шла 22:23:16–22:24:58
  и опубликовала `248817` файлов (SHA1
  `492181cf8ecd0771144388a0ec52d4bb71bcd640`), ZIP `169237450` байт и
  fingerprint, после чего хост начал отдавать пак. В свежем логе 0 строк
  `Watchdog` / `The server has not responded`, только ожидаемое
  предупреждение о MySQL и переходе на local file storage.
  `/pokemon reload` выполнен в 22:26:34 без остановки хоста,
  `/cobblemon resourcepack` в 22:27:12–22:27:13 переиспользовал кэш
  (`Reusing generated resource pack ...`), перезапустил хост и сообщил
  `Generated ... 248817 files for 1586 items. SHA1 ...`. Сервер остался
  `running`, без Watchdog.
- **Ранее: развёртывание `fedc46c`**: PokeDuel и PokeLand остановлены,
  предыдущие JAR `105773181` сохранены как `.before-display-sync.bak`,
  новый JAR `105774114` байт скачан из `ci-latest`, валидный кэш пака
  оставлен. PokeDuel дошёл до `Done (49.185s)` в 23:20:02, `Showdown
  ready` и engine ready (1025 species, local file storage, Showdown
  ready=true) в 23:20:28, переиспользовал кэш пака в 23:20:29–30 и поднял
  встроенный хост в 23:20:30. PokeLand дошёл до `Done (20.060s)` в
  23:23:07, `Showdown ready` и engine ready в 23:23:14, переиспользовал
  кэш и поднял хост в 23:23:14–15. В обоих свежих логах `248817` файлов,
  SHA1 `492181cf8ecd0771144388a0ec52d4bb71bcd640`, 0 строк `Watchdog` /
  `The server has not responded`, только ожидаемое предупреждение о MySQL;
  все четыре сервера остались `running`.
- **PokeHub** (lobby, `gb1:20000`): Cobblemon JAR не загружался; запущены
  только FancyNpcs 2.13.0 и MCKotlin-Paper 1.5.1, лог дошёл до `Done`.
- **PokeVelo** (Velocity, `fr2:30014`):
  `/plugins/CobblemonPaperVelocity-0.1.0-SNAPSHOT.jar` `1863270` байт
  (SHA-256
  `ff6658eb1d4895f121495e88820bf99704d6ed4fa7f8c44f18c52d6a4f2ab0c0`);
  лог: `Duel router ready (channel cobblemonpaper:duel, server Duels)` и
  `Done`. В `velocity.toml` зарегистрированы `poke`, `Duels`, `lobby`,
  `try = ["lobby"]` (имя сервера исправлено на `Duels`, которое ищет
  Velocity-плагин).
- Встроенный pack host теперь слушает `0.0.0.0:20005` (PokeLand) и
  `0.0.0.0:20004` (PokeDuel) с публичными URL выше; внешняя загрузка обоих
  ZIP подтверждена по размеру и SHA-1. Хост по-прежнему работает по plain
  HTTP без CDN/HTTPS termination.
- Live-проверка выполнена через panel API (`/resources`, `/logs`,
  `/files/stat`, `/files/contents`, `/files/copy`, `/files/delete`,
  `/files/download`, `/files/pull`, `/files/list`, `/files/chmod`, `/power`,
  `/command`, `/allocations` и read-only `/explorer/schema` +
  `/explorer/query`) и DNS over HTTPS: все четыре сервера в состоянии
  `running`. Реальный графический Minecraft-клиент на live-серверах не
  запускался; клиентская проверка остаётся протокольным ботом в CI.

## 1. Что реализовано и проверено CI

### Gradle и данные

- Многомодульный Gradle: `engine`, `storage-mysql`, `plugin`, `duel-protocol`,
  `velocity`; Kotlin JVM
  `2.2.20`, JVM target 21, Gradle Wrapper `8.14.3`, Shadow `9.2.2`.
- Paper API `1.21.11-R0.1-SNAPSHOT`; Gson `2.13.2`, HikariCP `6.3.3`,
  MySQL Connector/J `9.2.0`, Testcontainers `1.21.4`, JUnit `5.11.4`.
- GraalVM Polyglot/JS/Truffle/Regex/ICU4J `25.0.0`: `compileOnly` в
  `engine`/`plugin`; плагин сам загружает рантайм из `plugins/Cobblemon/graaljs`
  (при отсутствии JAR скачивает закреплённый набор с Maven Central), без
  `libraries` в `plugin.yml`; в CI/тестах используется classpath, поэтому
  `libraries` не требуется. Версия 25.0.0 исправляет
  `NoSuchMethodError: sun.misc.Unsafe.ensureClassInitialized` на Java 25;
  CI дополнительно запускает runtime smoke на JDK 25.
- Клиентский бот: `scripts/package.json` — `mineflayer` `4.39.1`,
  `minecraft-protocol` `1.68.0`, Node.js `>= 22`; `scripts/node_modules`
  и `scripts/package-lock.json` не коммитятся.
- CI получает из `https://gitlab.com/cable-mc/cobblemon.git` на коммите
  `5aba9a9c58f657037e336151589ef5fed2e11421`: `species` (1025),
  `dexes`, `dex_entries`, `spawn_pool_world`, `spawn_detail_presets`,
  `spawning`, `tms` (334), `berries` (70), `fossils` (15), `pokerods` (48),
  `mechanics`, `npcs` (4), `npc_presets` (1), `tags`, `ride_settings` (13),
  `seasonings` (84), `recipe/campfire_pot` (116), `showdown.zip`,
  `showdown.json`, а также оригинальные ассеты `assets/cobblemon/`
  (`models/item`, `models/block`, `textures/item`, `textures/block`,
  `textures/pokemon`, `textures/npcs`, `textures/gui/pc/wallpaper`,
  `sounds`, `sounds.json`). Отдельно в JAR копируется
  `bedrock/pokemon/models` и `bedrock/npcs/models` и индексируется в
  `META-INF/cobblemon/paper/pokemon-model-files.txt` для конвертации; в
  сам resource pack сырая bedrock-геометрия не попадает. Данные и ассеты
  не коммитятся в репозиторий.
- Shadow JAR: Gson/Hikari/MySQL relocated; SLF4J исключён; GraalJS не
  бандлится (плагин загружает `plugins/Cobblemon/graaljs` через
  `GraalVmRuntimeLoader`); проверяются ресурсы, новые индексы и отсутствие
  Fabric/Forge/NeoForge, Paper/Bukkit, Brigadier; `verify-integrity.py`
  проверяет `testzip`, дубликаты, точный набор port-assets по индексам,
  обязательные файлы и пороги, печатает SHA-256 JAR и `PORT_ASSETS_SHA256`.

### Оригинальные ассеты, звуки и модели покемонов

- `engine/build.gradle.kts` копирует оригинальные `models/item`,
  `models/block`, `textures/item`, `textures/block`, `textures/pokemon`,
  `textures/npcs`, `textures/gui/pc/wallpaper`, `sounds` и `sounds.json` в
  JAR под `data/cobblemon/port-assets/assets/cobblemon/...` и генерирует
  индекс `META-INF/cobblemon/paper/original-asset-files.txt`; исходная
  геометрия `bedrock/pokemon/models` и `bedrock/npcs/models` вместе со
  всеми файлами (включая лицензии) копируется туда же для конвертации и
  индексируется отдельно (`pokemon-model-files.txt`).
- `GeneratedResourcePack` включает оригинальные файлы в генерируемый ZIP:
  `assets/cobblemon/models/item/...`, `assets/cobblemon/models/block/...`,
  `assets/cobblemon/textures/...` (включая `textures/pokemon`,
  `textures/npcs`, `textures/gui/pc/wallpaper`),
  `assets/cobblemon/sounds/...`, `assets/cobblemon/sounds.json`; ZIP
  собирается потоково (без двойного хранения в памяти) с фиксированными
  timestamp и быстрым deflate. Сырая bedrock-геометрия в пак не
  копируется. `prepare`/`prepareForItems` нормализуют item/block id,
  `generatePrepared` пишет ZIP в уникальный staging-файл
  `.<zip>.<uuid>.tmp` в той же папке, сообщает прогресс каждые 4096
  записей, проверяет отмену, считает SHA-1 после закрытия и публикует
  атомарным `Files.move` (`ATOMIC_MOVE`, fallback `REPLACE_EXISTING`); при
  ошибке/отмене staging удаляется, старый архив остаётся, а fingerprint
  пишется атомарно только после успешной генерации.
- Привязка предметов к оригинальным моделям: `cobblemon:item/<id>`,
  для TM — `cobblemon:item/tm/<type>_tm` с fallback
  `cobblemon:item/tm/tm`, для блоков — `cobblemon:block/<id>`
  (`pc`, `tm_machine`, `pasture`, `campfire_pot` и др.), с fallback на
  сгенерированную 16×16 PNG-иконку, если оригинальной модели нет.
- `PokemonModels`: конвертирует оригинальную bedrock-геометрию каждого вида
  (box-UV и per-face UV, male/female/neutral, формы и Gigantamax) в
  ванильные Java item-модели. Геометрия/текстура выбираются по токенам
  формы/пола с алиасами (`alolan`→`alola`, `galarian`→`galar`,
  `hisuian`→`hisui`, `paldean`→`paldea`, `gigantamax`→`gmax`), генерируются
  `assets/cobblemonpaper/models/poke/<model>.json` и
  `items/poke_<model>.json`; shiny-варианты получают суффикс `__shiny`
  (`poke/pikachu_male__shiny`, `items/poke_pikachu_male__shiny.json`),
  пары геометрия/текстура, которые резолвер не может выбрать, отбрасываются;
  NPC-модели (`trainer`, `alex`, `steve`, `sacchi`) конвертируются в
  `models/npc/<name>.json` и `items/npc_<name>.json`. Модель центрируется
  по X/Z, ставится на y=0 и масштабируется в допустимые Java-координаты
  `[-16,32]`.
- `GeneratedResourcePack` также генерирует превью оригинальных обоев ПК
  (`models/item/wallpaper_<path>.json`, `items/wallpaper_<path>.json`), а
  `PokemonGui` показывает подходящую оригинальную текстуру обоев в слоте
  информации о боксе (`wallpaperModelKey`).
- `PokemonDisplay`: для wild/pasture маркеров создаёт/обновляет
  `ItemDisplay` с моделью `cobblemonpaper:poke/<model>` и масштабом под
  высоту формы; для NPC-тренеров — `ItemDisplay` с моделью
  `npc_<name>` (`attachNpc`/`removeNpc`, масштаб 0.9); для маунтов riding —
  отдельный `ItemDisplay` (`spawnVisual`/`syncVisual`/`removeById`).
  `ArmorStand`/маунт остаются невидимыми hitbox/payload-держателями, а
  `ItemDisplay` — видимой моделью; при перезагрузке чанков/сущностей модель
  восстанавливается. Для видов без оригинального poser/rig статичный
  fallback `ItemDisplay` отслеживается в `staticDisplays` и
  синхронизируется с движущимся ArmorStand (позиция/поворот, удаление при
  исчезновении стойки) каждый серверный тик в `PokemonDisplay.animate`,
  поэтому wild/pasture/follower-маркеры не оставляют модель на месте
  спавна.
- `WorldBlockService`: над каждой размещённой машиной блок-сущностью
  создаёт `ItemDisplay` с оригинальной моделью `cobblemon:block/<id>`
  (блок остаётся реальным ванильным блоком с PDC и коллизией), удаляет
  display при ломании и восстанавливает при загрузке чанка.
- `CobblemonSounds` читает оригинальный `sounds.json` и проигрывает
  события как `cobblemon:<event>`: `pc.on/off/grab/drop/release/click`,
  `block.tm_machine.open/craft`, `item.tm.use`, `block.campfire_pot.set/
  cook/take_item`, `block.healing_machine.active`,
  `poke_ball.throw/capture_succeeded/shake`, `gui.click`,
  `ride.loop.water_surface.stereo` / `ride.loop.wind.stereo`. Все
  используемые ключи проверены в оригинальном `sounds.json`; CI проверяет
  ассеты в JAR (`>=500` записей индекса, `>=200` item-моделей,
  `>=100` item-текстур, `>=50` звуков, `>=50` block-моделей,
  `>=50` block-текстур, `>=1000` оригинальных моделей покемонов,
  `>=1000` текстур покемонов, `>=4` NPC-моделей) и наличие файлов, включая
  `bedrock/pokemon/models/0025_pikachu/pikachu_male.geo.json`,
  `bedrock/npcs/models/trainer.geo.json`,
  `textures/pokemon/0025_pikachu/pikachu.png`,
  `textures/npcs/standard/trainer.png`,
  `textures/gui/pc/wallpaper/basic/wallpaper_basic_01.png`, а также
  сконвертированных `assets/cobblemonpaper/models/poke/pikachu_male.json`,
  `pikachu_male__shiny.json`, Partner/Gigantamax и NPC/wallpaper-записей в
  скачанном пакете; `scripts/verify-integrity.py` и `verify_generated_pack`
  проверяют целостность JAR и ZIP, ссылки моделей/родителей/текстур и
  печатают SHA-256.

### `engine`

- `Species`, `FormData`, `SpeciesJsonParser`, `SpeciesRegistry` — все 1025
  видов и формы, `evolutions`, `preEvolution`, `evolveTo`, `battleOnly`,
  `dynamaxBlocked`, `aspects`, `drops`, `abilities` с `h:`-скрытыми,
  `riding` (современные `behaviours` и legacy `behaviour` + `stats`,
  слитые в стиль поведения; `riding` формы перекрывает вид).
- `loot/DropTable` — оригинальные таблицы дропа видов/форм, бросок дропа с
  seed и тесты `DropTableTest`.
- `Pokemon`, `PokemonFactory`, `PokemonJsonCodec` — способность, Tera-тип,
  Dynamax/Gmax-поля, `benchedMoves`, счётчики прогресса эволюции,
  побеждённые сигнатуры, числовые `features`, строковые свойства,
  `rideBoosts` (`getRideStat`, `addRideBoost`, `setRideBoost`,
  `clearRideBoosts`) с JSON round-trip.
- `Moves`, `MoveTemplate`, `MoveSetBuilder`, `Abilities`, `HeldItems`,
  `HeldItemEffects` — загрузка из Showdown, fallback-сборка наборов
  приёмов, Everstone/Soothe Bell, Macho Brace и Power items.
- `riding/Riding.kt` — 13 оригинальных `ride_settings` (контроллерные
  выражения `speedExpr`, `staminaExpr`, `jumpExpr`, `infiniteStamina` и
  т.д.), `q.get_ride_stats('STAT', 'STYLE', max, min)` с арифметикой и
  множителями, `RideStatCall.parse` + `Arithmetic`, выбор стиля
  LAND/LIQUID/AIR по окружению, `RideSettingsRegistry.forBehaviour`,
  `RideService.compute/boolean/bestStyle`; тесты `RidingTest` (2).
- `cooking/Cooking.kt` — 84 оригинальных сезонности + 70 ягод как
  сезонности, 116 рецептов campfire pot (shaped/shapeless), процессоры
  `ingredient`, `food`, `flavour`, `mob_effects`, `food_colour`,
  `spawn_bait`, `ride_boosts`, `aprijuices.json`
  (`statPointFlavourThresholds`, `cookingQualityPointThresholds`,
  apricorn stat effects), `CookedResult` с JSON round-trip, поиск
  сезонности без namespace (`cheri_berry`/`cobblemon:cheri_berry`);
  тесты `CookingTest` (3).
- `data/LegacyPokemonImporter.kt` — импорт старых JSON, NBT/SNBT
  (compounds, lists, typed arrays, numeric suffixes), бинарного NBT
  (`importBinaryNbt` через `LegacyBinaryNbt.readObject`: gzip и raw,
  теги 0–12, лимиты массивов/строк) и MongoDB Extended
  JSON (`$numberInt/$numberLong/$numberDouble/$binary/$uuid`, UUID
  int-массивы, вложенный `pokemon`) с конвертацией старых
  stats/moves/features/counters/nickname/ability/gender/nature/held item/
  caught ball в канонический payload; тесты `LegacyPokemonImportTest` (4).
- `data/LegacyBinaryNbt.kt` — чтение gzip/raw бинарного NBT в
  `JsonObject`, ошибки `empty binary NBT`, `binary NBT root is not a
  compound (tag ...)`, `unknown binary NBT tag ...`.
- `data/LegacyStoreImporter.kt` — чтение старых `playerpartystore`/
  `pcstore` файлов (`SlotCount`/`SlotN`, `BoxCount`/`BoxN`/`SlotN`,
  `Boxes`), Mongo-документов (single/array/NDJSON/wrapper/party+pc
  arrays) и бинарных `.dat`/`.nbt` файлов (`importBinaryFile`:
  PartyStore/PCStore или одиночный покемон); тесты
  `LegacyStoreImporterTest` (5, включая gzip-NBT Pokémon-файл).
- `breeding/Breeding.kt`, `items/GameItemData.kt`, `GameItemEffects.kt`,
  `fishing/Fishing.kt`, `npc/NpcRegistry.kt`, `catching/CaptureCalculator`,
  `evolution/Evolution.kt`, `pokedex/*`, `spawning/*`, `tags/TagRegistry`,
  `battles/*` — `TmRegistry.isRecipeIngredient` сравнивает и полный id, и
  путь без namespace (`electric_gem`, `cobblemon:magnet`); тесты
  `GameItemsTest` (7, с новыми проверками TM-ингредиентов и кулинарных
  предметов).
- `WildSpawner` (plugin) — помимо surface/submerged/grounded строит
  seafloor-кандидата под водяной колонной и случайного cave-floor
  кандидата (два воздушных блока над твёрдым полом), перемешивает
  кандидатов и пробует их, пока `SpawnSelector` не выберет спавн.
- `battles/PokemonBattle.kt` — настоящий Showdown-протокол; при получении
  первого запроса до switch-строк (`seatActivesFromRequest`) активные слоты
  заполняются из `side.pokemon` с `active=true`, чтобы GUI и слушатели уже
  видели обоих активных; `slotsNeedingChoice` учитывает и `active`, и
  `forceSwitch`. `TARGET_PATTERN` принимает только Showdown-локаторы
  `[+-]?[1-3]` (положительные — противники, отрицательные — своя сторона).
  `BattleAi` и авто-выбор в плагине выбирают `+1` для обычных атак и
  `-1`/`-2` для `adjacentAlly`/`adjacentAllyOrSelf` в doubles; тесты
  `BattleRequestTest` (3), `ShowdownBattleTest` (5, включая doubles:
  запрос с двумя активными, посадка активных до switch-строк и forfeit).

### `storage-mysql`

- `MysqlConfig`: host/port/name/username/password + `maximumPoolSize`,
  `minimumIdle`, `connectionTimeout`, `socketTimeout`, `validationTimeout`,
  `keepaliveTime`, `maxLifetime`, `idleTimeout`, `startupAttempts`,
  `startupRetryDelay`; JDBC URL добавляет `connectTimeout`,
  `socketTimeout`, `tcpKeepAlive=true`; валидация диапазонов;
  transient-классификация (`SQLTransientException`,
  `SQLNonTransientConnectionException`, `ConnectException`,
  `SocketTimeoutException`, `UnknownHostException`, SQLState `08`).
- `MysqlPokemonStoreRepository`: `open` повторяет transient-ошибки
  `startupAttempts` раз с `startupRetryDelay` и сообщает
  `Could not connect to MySQL at ... after N attempt(s)`; `openChecked`
  проверяет `connection.isValid(validationTimeout)` и выполняет
  `SchemaMigrations` (версии 1–3); пул с validation/idle/maxLifetime/
  keepalive; закрытие пула/executor в `close()`.
- `LocalStorageMigrator`: сканирует `plugins/Cobblemon/playerdata/*.json`,
  пропускает игроков, уже существующих в MySQL, сбрасывает revision
  новых строк в 0, сохраняет через `MysqlPokemonStoreRepository` и
  читает обратно, сравнивая store slots/payloads/Покедекс/PC-боксы без
  revisions; при расхождении —
  `Local storage migration verification failed for <owner>; source file kept`;
  исходные файлы не меняются и не удаляются, лог —
  `Local storage migration: copied <uuid> to MySQL (<n> Pokémon); source file kept`
  и `copied <n> player(s) to MySQL; original JSON files kept`.
- `SchemaMigrations` (версии 1–3), таблицы `players`, `pokemon`,
  `stores`, `store_slots`, `player_pokedex`, `player_data`,
  `schema_migrations`; `load`/`save` party+PC+Pokédex+PC-боксов одной
  транзакцией с `SELECT ... FOR UPDATE`, проверкой revision, upsert и
  очисткой сирот; 19 тестов Testcontainers (`MysqlPokemonStoreRepositoryTest`
  12 + `MysqlConfigTest` 7: пул/timeouts/keepalive/maxLifetime/idleTimeout/
  startupAttempts/startupRetryDelay, JDBC URL и transient-ошибки).
- Live MySQL: `db.plugged.host:3306/s90c21cb8_cobblemon_port`; PokeLand
  мигрировал 1 player / 2 Pokémon, после рестарта данные в MySQL
  сохранены, исходный JSON `2935` байт не тронут; PokeDuel — без
  локальных данных; `schema_migrations` 1–3; в логах
  `MySQL storage connected`, 0 `MySQL is unavailable`.

### `plugin`

- `CobblemonPaperPlugin`: асинхронная загрузка видов, распаковка Showdown,
  запуск GraalJS, загрузка данных Showdown/предметов/NPC, установка
  `BattleManager`, запуск `GameService`, периодические и финальные
  сохранения, spawner settings, `WorldNpcService` (`load()`/`save()`),
  `RidingService` (`start()`/`shutdown()`), `ResourcePackHost` (старт в
  `onEnable` планирует фоновую сборку без блокировки main-thread,
  `reloadRuntimeConfig` сохраняет активную сборку при тех же настройках
  хоста и перезапускает только при изменении bind/port/publicUrl,
  `stop` отменяет и закрывает executor, `/cobblemon resourcepack`
  запускает сборку в фоне и печатает итог в main-thread),
  `openStorage` в `MYSQL`-режиме после открытия запускает
  `LocalStorageMigrator`, в `AUTO` — мигрирует при успешном MySQL или
  откатывается на `FilePokemonStoreRepository` с предупреждением
  `MySQL is unavailable: ...; using local file storage at ...`;
  `PluginConfig` читает `database.pool.*` (socket/validation/keepalive/
  maxLifetime/idleTimeout/startupAttempts/startupRetryDelay),
  `LegacyMigrationService` (создаётся после готовности движка,
  авто-миграция по `migration.*`), команды и события Paper.
- `GameService`: wild/PvP/trainer бои (включая doubles), захват в бою и
  мире, выбор приёма/переключения/мяча, forfeit/flee, награды, wild drops,
  эволюции после боя, способности/приёмы/held items/features, торговля
  слотами, контекст эволюции, биомы/блоки/структуры, `spawnWildAt`,
  `startTrainerBattle(..., format)`, `startWildBattle`, `startPvpBattle`;
  при загрузке грузит `RideSettingsRegistry` и `CookingRegistry` (с
  ягодами). `onRequest` сбрасывает `pendingActions`, строит prompt
  (включая `[Doubles]` с двумя активными), всегда переоткрывает боевой
  GUI и планирует авто-выбор через 60 тиков; `submitAction` копит выборы
  по активным слотам, `chooseMove`/`chooseSwitch`/`chooseCatch` играют
  звуки, `handleBattleEnd` чистит состояние и сохраняет сессии.
- `PaperBattleListener`: ожидающие выбора боя остаются открытыми
  3 секунды (60 тиков), чтобы игрок мог ответить через боевой GUI или
  `/battle move`; если игрок не ответил, выбирается первый доступный
  приём/переключение, чтобы бой не блокировал сервер.
- `GameplayService`: лечение, эволюция, захват по формуле, запись
  seen/caught, прогресс dex, разведение (`breed`), запуск wild-боя.
- `WildSpawner`: спавн вокруг игроков по `spawn_pool_world`, пресетам и
  `SpawnSelector`; маркерные ArmorStand-сущности с PDC-payload (persistent,
  без утечки счётчиков), видимая модель через `ItemDisplay`
  (`PokemonDisplay`), правый клик — захват мячом или бой (клик по
  `ItemDisplay` разрешается в его ArmorStand); seafloor и cave-floor
  кандидаты; звуки `poke_ball.throw`/`capture_succeeded`/`shake`;
  восстановление display при загрузке сущностей чанка.
- `blocks/WorldBlockService` + `WorldMotionListener`: предметы-блоки PC
  (`ender_chest`), Healing Machine (`blast_furnace`), Pasture (`barrel`),
  TM Machine (`furnace`), Campfire Pot (`campfire`) с `world_block` PDC,
  `block_<id>` item model и numeric `custom_model_data`; установка пишет
  PDC, копирует сохранённые ключи, зажигает campfire и создаёт
  `ItemDisplay` с оригинальной блочной моделью `cobblemon:block/<id>`
  (display не persistent, удаляется при ломании и восстанавливается на
  следующем тике при загрузке чанка); правый клик (только main hand)
  открывает Party/PC GUI, лечит пати (звук `block.healing_machine.active`),
  открывает Pasture GUI (16 слотов, маркеры `Pasture:`), открывает paged
  TM Machine GUI (334 TM, рецепт `blank_tm` + ингредиенты, звуки
  `block.tm_machine.open/craft`), запускает Campfire Pot (звуки
  `block.campfire_pot.set/cook/take_item`); ломание возвращает предмет с
  сохранёнными данными; левый клик по блоку-машине отменяется.
- `blocks/CampfirePotService`: все принятые предметы хранятся вместе в
  TileState (`pot_ingredients`, как в оригинальном котле, capacity 9;
  `pot_seasonings` читается/очищается для совместимости), принимаются
  только ингредиенты рецептов или сезонности (`isIngredient`/
  `seasoningFor`), сообщения `Added cobblemon:medicinalbrew to the
  Campfire Pot` / `Added seasoning Oranberry to the Campfire Pot`,
  приготовление по пустой руке/крадучись, сопоставление сохранённых
  предметов с рецептом (backtracking по ингредиентам + остатки-сезонности),
  выдача приготовленного предмета с `cooked_result` PDC, лором
  (качество/флейворы/еда/ride boosts/эффекты) и Paper data components
  `FOOD`/`CONSUMABLE`, так что предмет можно съесть, а `mobEffects`
  применяются при поедании (`PlayerItemConsumeEvent`); `createCookedItem`,
  `cookedMessage`, `readCooked`, `applyCooked` (применяет ride boosts к
  пати и расходует предмет).
- `npc/WorldNpcService`: сохранение размещений в
  `plugins/Cobblemon/world_npcs.json`, спавн невидимого hitbox-ArmorStand
  `<name> (Trainer)` с PDC `world_npc`/`world_npc_entity` и видимой
  `ItemDisplay`-моделью `npc_trainer`/`npc_sacchi`/`npc_steve`/`npc_alex`
  (`PokemonDisplay.attachNpc`/`removeNpc`, масштаб 0.9), удаление,
  список, `spawnIfMissing`, `spawnInChunk` (респавн после загрузки
  сущностей чанка), поиск сущности, правый клик — постройка оригинальной
  партии NPC (6 покемонов у `standard`) и запуск trainer-боя; диалогов и
  тренировочного UI NPC нет.
- `gameplay/RidingService`: `/cobblemon ride <slot>` / `dismount`, выбор
  стиля LAND/LIQUID/AIR по окружению, `RideService.compute/boolean`
  (`speedExpr`, `staminaExpr`, `jumpExpr`, `infiniteStamina`), спавн
  реального управляемого маунта: `Horse` (saddled, owner=player, `setTamed`,
  `setAware(false)`, невидим, `MOVEMENT_SPEED`/`FLYING_SPEED`/`JUMP_STRENGTH`)
  для LAND, `OakBoat` для LIQUID, `HappyGhast` (adult, harness в
  `EquipmentSlot.BODY`, `setGravity(false)`) для AIR; `mount.addPassenger
  (player)` (реальный житель транспорта, серверная телепортация при
  посадке), `ride_mount` PDC, имя `<Pokémon> (<STYLE>)`, видимая
  `ItemDisplay`-модель покемона над маунтом (`spawnVisual`/`syncVisual`/
  `removeById`, удаляется при смене стиля/снятии/удалении), смена стиля
  пересоздаёт маунта и его модель, расход/восстановление стамины,
  sneak/quit/join снимают и удаляют маунта и модель. `move_vehicle`
  принимается Paper в пределах лимитов; клиентский бот шлёт реальные
  `vehicle_move` пакеты и проверяет перемещение лошади на сервере.
- `gui/PokemonGui`: Party/PC GUI (30 боксов × 30 слотов, листание,
  имена/обои, выбор/перенос/обмен, shift-click между Party/PC,
  `InventoryDragEvent`/QUICK_CRAFT), поиск через чат
  (`AsyncChatEvent`, 45 результатов на страницу, фильтр Party + все PC по
  виду/никнейму/форме/типу/способности/held item/Tera/мячу/полу/природе/
  OT/приёмам/меткам), отдельный 54-слот экран детального покемона
  (статы с IV/EV/base, приёмы с PP/типом/силой, способность,
  природа/пол/дружба, held item/Tera, мяч/уровень/опыт, HP/статус/вид,
  типы/OT, никнейм/shiny/alpha, benched moves, Back/Close); слот
  информации о боксе показывает оригинальную текстуру обоев через
  `GeneratedResourcePack.wallpaperModelKey`; звуки
  `pc.on/off/click/grab/drop/release`. При отменённом drag Paper
  восстанавливает старое carried-состояние, поэтому перерисовка на
  следующем тике очищает курсор (`setItemOnCursor(ItemStack(AIR))`), чтобы
  иконка не возвращалась в инвентарь игрока. `PokemonGuiListener`
  обрабатывает клики/драги/закрытие/чат; `GameGuis` — боевой GUI
  (singles/doubles с целями `+1/+2/-1/-2`), Pokédex GUI, TM Machine GUI
  (страницы, крафт, `Missing for TM:`), Pasture GUI (депозит/вывод).
- `GameItemStacks`: `normalize` без namespace (`cobblemon:` отбрасывается),
  PDC `game_item` хранит нормализованный id, item model привязан к
  оригинальной или сгенерированной модели (`tm_thunderbolt`,
  `aprijuice_red`, `cheri_berry`), numeric `custom_model_data` стабилен.
- `GeneratedResourcePack`: оригинальные ассеты + сконвертированные модели
  покемонов, форм, shiny (`__shiny`), Gigantamax и NPC (`PokemonModels`) +
  превью обоев (`models/item/wallpaper_<path>.json`) + сгенерированные
  item model definitions (`assets/cobblemonpaper/items/<id>.json`),
  16×16 PNG-fallback, `models/item/block_<id>.json`, `pack.mcmeta`,
  `COBBLEMON_PAPER_PORT_NOTICE.txt`; потоковая запись ZIP с
  фиксированными timestamp и `Deflater.BEST_SPEED`; fingerprint содержимого
  (`PACK_VERSION`, commit, item/block ids); `prepare`/`prepareForItems` +
  `generatePrepared` с уникальным staging-файлом, прогрессом каждые 4096
  записей, отменой, SHA-1 после закрытия и атомарной публикацией
  (`ATOMIC_MOVE`, fallback `REPLACE_EXISTING`), старый архив сохраняется
  при ошибке/отмене; `/cobblemon resourcepack` запускает сборку в фоне и
  печатает SHA1, путь и число файлов после завершения.
- `ResourcePackBuildService`: фоновый single-thread executor
  (`CobblemonPaper-PackBuild`), стадии `PREPARING`/`CHECKING_CACHE`/
  `GENERATING`/`PUBLISHING`, только одна активная сборка (дубликат
  отклоняется), проверка fingerprint + ZIP и SHA-1 на worker, атомарная
  запись fingerprint только после успешной генерации, `isActive`/`cancel`/
  `close`, логи прогресса/ошибок; не использует Bukkit/Paper API.
- `ResourcePackHost`: встроенный JDK `com.sun.net.httpserver.HttpServer`
  (значения по умолчанию: `resourcePack.host.enabled: true`,
  `bind: 0.0.0.0`, `port: 8123`, `publicUrl: ""`; старые конфиги с
  `enabled: false` без внешнего URL тоже авто-стартуют), планирует фоновую сборку и сразу
  возвращается, не блокируя main-thread; генерирует или переиспользует по
  fingerprint
  `plugins/Cobblemon/resourcepack/cobblemon-paper-generated.zip` (sidecar
  `cobblemon-paper-generated.fingerprint`), публикует HTTP-хост только
  после готового архива, отдаёт GET/HEAD `/cobblemon-paper-generated.zip`
  с `Content-Type: application/zip`, `Content-Disposition`,
  `Cache-Control`, `X-Pack-SHA1`; URL —
  `http://<bind>:<port>/cobblemon-paper-generated.zip` или `publicUrl`;
  лог `Built-in resource pack host started at ...` / `Reusing generated
  resource pack ...`, стадии `Resource pack: ...` и предупреждение о
  firewall; при reload с теми же настройками активная сборка не
  отменяется, при изменении bind/port/publicUrl хост перезапускается;
  lifecycle generation защищает от устаревших callback'ов; online-игроки
  получают свежий пак через main-thread задачу после публикации.
  `PlayerConnectionListener` при отсутствии настроенного URL/SHA1 берёт
  URL и SHA1 у хоста; `stop()` очищает SHA1/URL.
- `migration/LegacyMigrationService`: `Result.summary()` →
  `Migration finished: $files files, $found Pokémon found, $imported
  imported, $players players, $skipped skipped[, errors: ...]`;
  `migrateWorld(directory, playerOverride)`, `migrateDatabase(source,
  player)`, `migrateFile(file, player, mongo)`, `resolvePlayer`,
  `applyGrouped` (онлайн-сессия или загрузка/сохранение через
  `PokemonStoreRepository`), `placePokemon` (пропуск уже сохранённых UUID,
  сначала свободный слот Party, затем PC, отметка caught), импорт
  бинарных `.dat`/`.nbt` через `importBinaryFile`; команды
  `/cobblemon migrate world <dir>`, `migrate db <player> <path>`,
  `migrate file <player> <path>`; авто-миграция при старте по
  `migration.autoWorldDirectory`, `autoDatabaseDirectory`,
  `autoDatabasePlayer` (по умолчанию пусто).
- Команды: `/pokemon` (`/party`), `/pc`, `list`, `info`, `heal`, `evolve`,
  `dex`, `catch`, `battle`, `flee`, `forfeit`, `give`, `reload`; `/battle`
  (GUI/move `<slot> [target]`/switch/catch/forfeit/flee/status), `/pokedex`
  (GUI/list), `/cobblemon` (ability/move/item/feature/evolve/useitem/heal/
  rename/trade/battle/ball/giveball/giveitem/box, breed, tm, usegameitem,
  useberry, fossil, fish, trainer `<npc> [doubles]`, resourcepack,
  givegameitem, cook, usecooked, ride, dismount, npc spawn/list/remove,
  giveblock, tmmachine, migrate world/db/file).
- Команды регистрируются через Paper Brigadier 1.21.11 lifecycle API.
- `PokemonGuiListener`/`GameGuis` открывают новые инвентари через
  `openInventory`, ItemStack-иконки несут displayName/lore; клики и драги
  отменяются (кроме PICKUP-выбора иконки в `PokemonGui`).

- `duel/DuelService`, `DuelScreens`, `DuelGuiListener`, `DuelPayloads`,
  `DuelMessageListener`, `DuelCommands` и модуль `duel-protocol`:
  `/duel <ник>` валидирует соперника, отсутствие боёв и загруженность
  сессий обоих игроков и отправляет приглашение. Приглашённый видит экран
  приглашения с кнопками Accept/Decline (закрытие экрана = отказ);
  отправитель ждёт ответа. После принятия оба игрока открывают
  существующий `PokemonGui` в режиме выбора: первый клик подсвечивает
  живого покемона, второй клик по нему подтверждает выбор, после
  подтверждения выбор заблокирован. Пока один подтвердил, а второй ещё
  выбирает, подтвердивший видит общий экран ожидания (своя голова в
  нижнем центре, слот 49; голова соперника сверху, слот 4; на голове
  `Confirmed: <summary>` или `Waiting for selection...`), а соперник
  получает подтверждённый summary в чате. Чистая машина состояний
  `DuelStateMachine` (`DuelPhase`, `DuelSession`, `DuelSelection`) в
  `duel-protocol` запускает общий 5-секундный отсчёт только после
  подтверждения обоих; оба экрана ожидания показывают один и тот же
  таймер `Duel — Starting in Ns`. По завершении отсчёта финальное
  `REQUEST`-сообщение с обоими заблокированными покемонами (канонический
  JSON `PokemonJsonCodec`, тип/индекс слота и summary для обоих) уходит
  через `cobblemonpaper:duel`; приглашение, выбор и отсчёт отменяются
  при выходе игрока, отказе, закрытии выбора без подтверждения или
  критических ошибках. На сервере Duels входящее `START`-сообщение
  сохраняется, защищено от дубликата (`DuelBattleStarts`), ждёт обоих
  игроков/загрузки сессий и запускает существующий
  `GameService.startPvpBattle` с точными выбранными покемонами обоих
  игроков; таймаут 60 секунд, отмена при выходе. Отдельный модуль
  `velocity` (`CobblemonVelocityPlugin`, `DuelCoordinator`, `DuelsCommand`,
  `velocity-plugin.json`) слушает канал, проверяет оба выбора, отклоняет
  дубликаты запросов/доставки, проверяет источник/Duels-сервер,
  перенаправляет обоих через `createConnectionRequest`, ждёт
  `ServerPostConnectEvent` обоих, пересылает `START` через текущее
  подключение к `Duels`, отменяет при disconnect и регистрирует команду
  `/duels` для прямого перехода на `Duels`; Unit-тесты покрывают
  маршрутизацию, дубликаты и ошибки. `DuelFlowTest` проходит полный
  сценарий приглашение → принятие → два клика → отсчёт → REQUEST →
  START → реальный Showdown PvP-бой с точными выбранными покемонами.

### Реальный клиентский бот в CI

- `scripts/paper-smoke.py`: поднимает MySQL 8.4 (`docker run`, порт 3307),
  скачивает `paper-1.21.11-133.jar`, пишет `server.properties`
  (`online-mode=false`, `enforce-secure-profile=false`,
  `difficulty=peaceful`, flat world, `view-distance=2`,
  `simulation-distance=2`, без NPC/животных/монстров), `config.yml` с
  `database` и `resourcePack.host.enabled: true`, bind `127.0.0.1`,
  port `8123`, копирует Shadow JAR, ждёт `Done (`, после `Done` шлёт
  из консоли `/pokemon reload` и ждёт `Configuration reloaded.` (во время
  фоновой генерации), затем ждёт `Cobblemon engine ready:`,
  `Showdown ready:` и `Built-in resource pack host started` (фоновая
  генерация и публикация архива), после чего запускает
  `node scripts/client-smoke.mjs`; после успешного первого прогона
  останавливает Paper, запускает его снова на тех же мире и MySQL,
  проверяет `Reusing generated resource pack`, запускает
  `node scripts/restart-smoke.mjs`, затем `verify_generated_pack()`
  проверяет сгенерированный ZIP (`testzip`, уникальность имён,
  обязательные записи, все `cobblemonpaper:` item-определения и их
  модели/родители/текстуры, отсутствие сырой bedrock-геометрии) и печатает
  `Generated pack: bytes=169237450 sha256=18d24e70ba9c025048cabb14df25061a4f4af24403fdcd71e3cce5d3f3fdc563` и
  `Resource pack integrity verified: ...`.
- При строке `CobbleBot joined the game` скрипт выдаёт боту `op`
  (консольная команда `op CobbleBot`).
- `scripts/client-smoke.mjs` (mineflayer 4.39.1, версия 1.21.11) проходит
  шаги и печатает `PASS`/`FAIL`, в конце `CLIENT_SMOKE_RESULT PASSED`:
  1. Resource pack: оффер встроенного хоста
     `http://127.0.0.1:8123/cobblemon-paper-generated.zip`, принятие,
     скачивание ZIP > 100 КБ с заголовком `X-Pack-SHA1`, проверка записей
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
  2. `/pokemon info party 1` (чат `Party slot 1:` и `IVs:`).
  3. `/pokedex`: список dex, клик по dex открывает виды (`Pokédex`), клик
     по виду печатает `Types:`, звук `cobblemon:gui.click`.
  4. `/cobblemon ability/move/item/feature/rename/box ...` (способность,
     приём, held item, feature, rename, имя бокса, обои `forest`).
  5. `/cobblemon cook red_aprijuice cheri_berry cheri_berry` →
     `Cooked aprijuice_red x1`, `riding boosts acceleration 3, stamina
     -1`; `/cobblemon usecooked 1` →
     `Applied riding boosts to Pikachu Lv.10`, звук
     `cobblemon:block.campfire_pot.take_item`.
  6. `/pokemon give CobbleBot garchomp 50` → `/cobblemon ride 2` →
     `Now riding Garchomp Lv.50`, `(LAND)`, `The mount is a real horse
     entity.`, маунт-сущность `horse` с именем `Garchomp ... (LAND)` и
     видимой `ItemDisplay`-моделью покемона рядом с маунтом; бот выбирает
     ближайшую лошадь под всадником
     (`@e[type=horse,limit=1,sort=nearest,distance=..8]`), чтобы
     wild-лошадь в smoke-мире не перехватила проверку, затем шлёт
     `vehicle_move` по 0.125 блока от подтверждённой сервером позиции
     (в зелёном прогоне 17 пакетов, `5.5` → `7.625` по x) и проверяет
     серверную позицию через `/data get entity ... Pos`;
     `/cobblemon dismount` → `Dismounted Garchomp Lv.50`, маунт и его
     `ItemDisplay` удаляются; Garchomp shift-click переносится в PC slot 1.
  7. Party/PC GUI `/pokemon`: заголовок `Pokémon Storage`; звук
     `pc.on`; выбор Garchomp (PC slot 1) → `Selected Garchomp Lv.50`,
     звук `pc.grab`; клик по party slot 1 → `Swapped Garchomp Lv.50`,
     новый GUI, звук `pc.drop`; обратный swap; drag через QUICK_CRAFT
     (slots 1+2) → `Moved Garchomp Lv.50`; shift-click обратно в PC;
     поиск через чат (`pikachu`) → `Pokémon Search: pikachu (1/1)`,
     выбор, `Details` → `Pokémon Details: Pikachu` (HP, ability, Back);
     возврат в поиск и закрытие (звук `pc.off`).
  8. Мировые блоки: PC (`ender_chest`) открывает `Pokémon Storage`;
     Healing Machine (`blast_furnace`) → `Healing Machine restored 1 party
     Pokémon`, звук `block.healing_machine.active`; Pasture (`barrel`) →
     GUI `Pasture (`, депозит Pikachu (`to the Pasture`, `Pasture (1/16)`,
     маркер `Pasture:` с видимым `ItemDisplay`), вывод (`Withdrew Pikachu
     Lv.10`); TM Machine (`furnace`) → GUI `TM Machine`, клик без
     ингредиентов → `Missing for TM:`, выдача `blank_tm`, `electric_gem`
     x9, `magnet`, листание `Next page` до `Thunderbolt`, крафт →
     `Crafted TM: Thunderbolt` (звук `block.tm_machine.craft`),
     `/cobblemon tm 1 thunderbolt` → `Taught thunderbolt to Pikachu`
     (звук `item.tm.use`); Campfire Pot (`campfire`) → `Added
     cobblemon:medicinalbrew ...`, `Added seasoning Oranberry ...` (звук
     `set`), приготовление крадучись → `Cooked potion x1` (звук `cook`);
     над размещёнными блоками-машинами есть `ItemDisplay` с оригинальной
     блочной моделью.
  9. `/cobblemon npc spawn standard` → ArmorStand `Trainer` с видимой
     `ItemDisplay`-моделью тренера рядом с ним, телепорт к нему, правый
     клик (`activateEntityAt`) → `challenged you with 6 Pokémon!`,
     `/battle status`, `/battle forfeit`, `npc list`, `npc remove
     standard` → `Removed trainer`.
  10. `/pokemon battle 1 pidgey 5` → `A wild Pidgey Lv.5 appeared!`,
      боевой GUI, `/battle catch master_ball` → `You caught Pidgey ...`
      (звук `poke_ball.throw`), GUI закрывается.
  11. `/pokemon catch CobbleBot pikachu 5 master_ball` → `caught.`,
      `Caught Pikachu Lv.5 ...`.
  12. Ожидание wild-спавн маркера (ArmorStand с `Lv.`, не Trainer/
      Pasture/`(LAND)`/`(AIR)`/`(LIQUID)`) в радиусе 32 блоков, проверка
      видимой `ItemDisplay`-модели покемона рядом с маркером, телепорт,
      правый клик → wild-бой, forfeit.
  13. Выдача и экипировка Master Ball, ожидание wild-маркера, телепорт,
      правый клик → `Gotcha! ... was caught`, звук
      `poke_ball.capture_succeeded`, маркер удаляется.
  14. Миграция: временный каталог `world/pokemon/...` с party JSON
      (Bulbasaur Lv.7), PC JSON (Charmander Lv.10) и бинарным gzip-NBT
      `.dat` в `playerpartystore` с UUID игрока и тем же UUID, что у
      Bulbasaur; `/cobblemon migrate world <dir>` → `Migration finished:
      3 files, 3 Pokémon found, 2 imported`; повторный запуск → `3 files,
      3 Pokémon found, 0 imported`; `/cobblemon migrate db CobbleBot
      <mongo-export.jsonl>` → `1 files, 1 Pokémon found, 1 imported`;
      `/pokemon info party 5` → `Charmander Lv.10`, party 6 →
      `Bulbasaur Lv.7`; в `/pokemon` PC slot 2 (GUI slot 19) — Squirtle,
      party slot 6 (GUI slot 5) — Bulbasaur.
  15. `/pokemon heal` → `Healed 6 party Pokémon.`; `/cobblemon trainer
      standard doubles` → `Trainer Red challenged you with 6 Pokémon in a
      doubles battle!`, боевой GUI с `(Doubles)`, оба активных ряда
      (первые приёмы в слотах 0 и 9), иконки Active 1/2 (8/17), партия
      18–23, кнопки целей 27–30; клик по `+2` (Foe 2) перерисовывает GUI
      с `+2` в именах приёмов; выбор приёма active 1 → `Choose a move for
      active Pokémon 2.`; выбор приёма active 2 → Showdown принимает оба
      выбора без `[Invalid choice]` и разрешает ход (`Turn 2` / следующий
      `Your turn!`); forfeit.
  16. **Перезапуск**: Paper останавливается и запускается снова на тех же
      мире и MySQL; в логе `Reusing generated resource pack`, pack host
      снова отдаёт пак; `verify_generated_pack()` проверяет
      сгенерированный ZIP и печатает `Generated pack: bytes=169237450
      sha256=18d24e70ba9c025048cabb14df25061a4f4af24403fdcd71e3cce5d3f3fdc563`;
      второй бот (`scripts/restart-smoke.mjs`)
      проверяет `/pokemon list` → `Party (6/6)`, `/pokemon info pc 2` →
      `Squirtle Lv.9`, `/pokemon info party 1` → `Pikachu Lv.10` и
      `Nickname: Sparky`, `/pokemon dex` → `kanto: 5/151 seen, 5/151
      caught`, `/pokemon heal` → `Healed 6 party Pokémon.` и печатает
      `RESTART_SMOKE_RESULT PASSED`; сервер не сообщает ошибок загрузки
      сохранённых данных.
- Клиентский вывод включает все `PASS`-строки; при отказе шаг печатает
  `FAIL` и продолжает, в конце бот выходит с кодом 1 и
  `CLIENT_SMOKE_RESULT FAILED`.
- Подтверждено в зелёном CI: бот скачал пак, прошёл все 15 шагов,
  напечатал `CLIENT_SMOKE_RESULT PASSED`, после перезапуска сервера
  второй бот напечатал `RESTART_SMOKE_RESULT PASSED`.

## 2. Что остаётся незавершённым / не проверялось

- **Визуал/клиентские модели**: оригинальные текстуры, звуки, `sounds.json`,
  геометрия покемонов/форм/shiny/Gmax, NPC и обои включены в JAR и resource
  pack; геометрия сконвертирована в Java-модели, wild/pasture/riding
  покемоны, NPC-тренеры и блоки-машины отображаются через `ItemDisplay`
  (бот проверяет записи ZIP с валидацией ссылок и наличие
  display-сущностей). Однако проверка шла через mineflayer-бота (протокол
  1.21.11), а не через графический Minecraft-клиент: экранный рендер,
  точное позиционирование/масштаб и звук не проверялись вручную.
  Оригинальные скелетные анимации исполняются серверно через per-bone и
  extra-cube `ItemDisplay` и матрицы преобразований по оригинальным
  poser/клипам (IDLE/WALK/RUN/SLEEP/ATTACK/FAINT, `q.look` и resolve-first
  именованные анимации), quirk-клипы (blink и др.) планируются отдельным
  таймлайном (3 с / ~7 с), дальние rig обновляются с throttling и не
  считаются без игроков в 48 блоках; Snowstorm-частицы и action effect
  таймлайны теперь воспроизводятся серверно (`SnowstormEffects`) с
  оригинальными текстурами через сгенерированные billboard-модели и
  `ItemDisplay`-сущности, с лимитами (64 action effect, 192 эмиттера, 512
  частиц, 160 на эмиттер), обновлением transformation только при изменении и
  остановкой тика при простое; при этом alpha-смешивание/шейдеры, точные
  locator-матрицы, полная коллизия, `particle_with_velocity` и статичные
  не-представимые повороты кубов остаются приближениями/ограничениями без
  клиентского мода; выбор формы/shiny основан на токенах имён и может
  выбрать ближайшую оригинальную модель или fallback; обои боксов
  показываются превью-иконкой в слоте информации о боксе PC GUI, а не
  полным фоном. Графическая проверка (раздел 4) подтвердила в реальном
  клиенте Minecraft 1.21.11 загрузку серверного пака, атлас предметов,
  оригинальные шары в хотбаре/инвентаре/руке и меню `/pokemon creative`,
  NPC-тренера и follower-ов 6 видов (shiny Pikachu, Galar Slowpoke,
  Garchomp, Bulbasaur, Sealeo, Inkay) с оригинальными текстурами;
  ограничения прогона — камера third-person-front попала внутрь follower-а,
  Slowpoke (Galar) снят вплотную, Pikachu/Inkay мелкие на дистанции
  прицела, дальний wild Lechonk виден сбоку от платформы.
- **Маунты/NPC**: riding использует реальные управляемые сущности
  (`Horse`/`OakBoat`/`HappyGhast`), которые невидимы, но над ними
  показывается отдельная `ItemDisplay`-модель покемона (её наличие и
  удаление проверены ботом, визуальный рендер — нет); NPC-тренеры
  показывают сконвертированную модель `trainer`/`sacchi`/`steve`/`alex`
  через `ItemDisplay` поверх невидимого ArmorStand, имеют имя и бой по
  правому клику, но без диалогов, дополнительных скинов и UI тренировки.
- **PC GUI**: выбор/перенос/обмен, drag (QUICK_CRAFT), shift-click, поиск
  и детальный экран проверены протокольным ботом; визуальный рендер
  инвентарей и превью обоев не проверялись вручную.
- **Бои**: doubles GUI проверен (оба активных, цели `+2`, принятие обоих
  выборов Showdown и разрешение хода); часть гиммиков/статусов вне
  Showdown не моделируется; trainer-бой запускается по клику на NPC и
  командой.
- **Импорт старых данных**: `LegacyMigrationService` обходит указанный
  каталог/файл и применяет старые JSON/SNBT/Mongo-экспорты и бинарный NBT
  (`.dat`/`.nbt`, gzip/raw); файлы без UUID игрока в имени/пути требуют
  `migrate file <player>` или override; авто-миграция при старте
  выполняется только при заданных `migration.autoWorldDirectory`/
  `autoDatabaseDirectory`/`autoDatabasePlayer`.
- **Resource pack**: встроенный HTTP-хостинг (`com.sun.net.httpserver.
  HttpServer`) переиспользует ZIP по fingerprint; на live PokeLand и
  PokeDuel он включён и доступен по публичным аллокациям `20005`/`20004`
  (`bind: 0.0.0.0`, явный `publicUrl`), внешняя загрузка обоих ZIP
  подтверждена по размеру и SHA-1. Ограничения: нет CDN и HTTPS
  termination; на других серверах/конфигах по умолчанию хост всё ещё
  требует `publicUrl` или доступного bind и открытого firewall-порта.
- **Duels через Velocity**: Paper-часть, приглашение/принятие/отказ, выбор
  в два клика, экраны ожидания/отсчёта, отправка `cobblemonpaper:duel` с
  обоими выборами и уведомления обоим игрокам проверены в реальном Paper
  smoke; чистая машина состояний, валидация протокола, маршрутизация с
  обоими выборами и реальный бой Showdown с декодированными выборами
  проверены Unit/интеграционными тестами и проверкой Velocity JAR. Живой
  Velocity-прокси в CI не поднимался; на сервере Duels без Paper-плагина
  владельцу нужен свой слушатель канала `cobblemonpaper:duel`. Авто-старт
  дуэли на Duels использует точных выбранных покемонов обоих игроков
  (старый API с одним выбором по-прежнему подставляет первого
  боеспособного покемона партии соперника).
- **Живые переходы через Velocity**: PokeVelo работает с Velocity 4.4.1,
  `Duel router ready (channel cobblemonpaper:duel, server Duels)` и
  слушает `0.0.0.0:30014`; `velocity.toml` маршрутизирует `poke`/`Duels`/
  `lobby` на реальные `66.51.120.246:20002/20001/20000`, `try=["lobby"]`,
  порты/аллокации/DNS проверены. Реальный вход игрока и переходы
  Velocity → PokeHub/PokeLand/PokeDuel с `Duels` без графического
  Minecraft-клиента не выполнялись; CI покрывает маршрутизацию,
  дубликаты и передачу `START` тестами `DuelCoordinatorTest`/
  `DuelFlowTest`.
- **Эволюция**: структуры и advancement-контекст добавлены в Paper-адаптер;
  часть нестандартных/модовых требований может не покрываться.
- **Спавн**: cave/seafloor кандидаты добавлены в WildSpawner; biome/block
  условия в flat smoke-мире проверяют в основном surface-спавны; held
  offhand bait/snack теперь распознаётся fishing-командой и передаётся в
  условие спавна.
- **Лицензии**: в `THIRD_PARTY_NOTICES.md` зафиксированы MPL-2.0 для
  Cobblemon, MIT для Showdown, UPL-1.0 для GraalJS; полный юридический
  аудит перед распространением за пределами CI всё равно рекомендуется.
- **Приватность**: репозиторий всё ещё публичный; перевод в Private и
  проверка приватности не выполнены.
- **Нагрузка**: длительная работа сервера под нагрузкой (утечки потоков/
  соединений) не проверялась; проверены запуск, reload, клиентский
  сценарий и остановка.

## 3. Критерии завершения

- [x] Модули компилируются в реальном CI (run `50979728732`, коммит
      `dbfa595`).
- [x] Обязательные написанные тесты выполняются и проходят (253 теста,
      engine 182 / storage-mysql 19 / plugin 30 / duel-protocol 14 /
      velocity 8), включая `StarterSelectorTest`, `ConfigTextTest`,
      `MysqlConfigTest` (7: пул/timeouts/retry/transient-ошибки),
      `VisualAnimationTest` (реальные poser/клипы Slowpoke/Slaking/Bulbasaur
      и Molang), `FollowerNavigationTest` (7 тестов движения/препятствий/
      воды/полёта/телепорта/скорости), `FollowerDataTest` (реальные
      `behaviour.moving` Pikachu/Yanma/Noctowl/Haxorus),
      `OwnedBehaviourTest` (12), `BehaviourDataTest` (7),
      `BehaviourBrainTest` (5), `MolangEngineTest` (5),
      `PokemonLifecycleTest` (8), `SaccharineLeafRulesTest` (3),
      `GeneratedResourcePackTest` (5: яйца призыва, locator'ы, per-bone
      модели rig, saccharine logs, staging/атомарная публикация и отмена)
      и `ResourcePackBuildServiceTest` (6: фоновая сборка без блокировки
      вызывающего потока, отказ дубликата, переиспользование кэша,
      fingerprint только после успеха, сохранение архива/fingerprint при
      ошибке и отмене).
- [x] CI успешно завершён (run `50979728732`, job `157384659482`, 4m 0s;
      smoke-шаг 2m 44s, MySQL 8.4 ready 05:19:35, `CLIENT_SMOKE_RESULT
      PASSED` 05:21:36, `RESTART_SMOKE_RESULT PASSED` 05:21:54, pack host
      переиспользовал ZIP 05:21:49; riding-шаг выбрал ближайшую лошадь под
      всадником и сдвинул её с `5.5` на `7.625` за 17 `vehicle_move`
      пакетов; 0 строк `Watchdog` / `The server has not responded`;
      включая Paper runtime smoke на JDK 25, финальный
      MoLang/Brain/lifecycle, Stage 5 и wild-поведение).
- [x] Проверенные JAR опубликованы в prerelease `ci-latest` и развёрнуты
      через panel API `files/pull`: PokeLand и PokeDuel обновлены до
      `105785330` байт (SHA-256
      `d74b5ec2d81c7fa95cb147b6256105bf98e94fdb25b2b53e9d832c65e3e69286`),
      старые JAR сохранены как `.before-mysql.bak` (`105774114` байт),
      `.before-async.bak` и `.before-display-sync.bak`; конфигурация до
      MySQL сохранена как `config.yml.before-mysql.bak`; `timeout-time`
      остаётся `60`. PokeDuel/PokeLand переведены с локального fallback
      на `db.plugged.host:3306` (`s90c21cb8_cobblemon_port`,
      `u90c21cb8_eowpKv2qnl`), миграция PokeLand скопировала 1 player
      (2 Pokémon) с read-back проверкой и сохранила исходный JSON
      (`2935` байт); рестарт подтвердил `MySQL already has data ...
      database data kept and local file left untouched`; в MySQL
      `schema_migrations` 1–3, `players=1`, `pokemon=2` (PARTY Lv.100 /
      PC Lv.1 Pikachu), `player_data=1`, `player_pokedex=1`, `stores=2`,
      `store_slots=2`; PokeVelo получил Velocity JAR, PokeHub запущен без
      Cobblemon; все четыре сервера `running`, свежие логи PokeLand/PokeDuel
      содержат `Cobblemon engine ready` (1025 species, MySQL storage
      connected, Showdown ready=true), лог PokeVelo — `Duel router ready`
      (`Duels`) и `Listening on ...:30014`; primary-аллокации
      20000/20001/20002/30014 не менялись, добавлены 20005 (PokeLand) и
      20004 (PokeDuel), `20003` свободен.
- [x] Публичный resource-pack URL/порт для PokeLand/PokeDuel: PokeLand
      `http://66.51.120.246:20005/cobblemon-paper-generated.zip`
      (`bind: 0.0.0.0`, allocation `20005`), PokeDuel
      `http://66.51.120.246:20004/cobblemon-paper-generated.zip`
      (`bind: 0.0.0.0`, allocation `20004`); `resourcePack.host.enabled:
      true`. Внешняя загрузка с PokeVelo (`fr2`) через panel `files/pull`
      скачала оба ZIP: `169237450` байт, SHA-1
      `492181cf8ecd0771144388a0ec52d4bb71bcd640`; временные файлы удалены.
      URL и SHA-1 передаются Minecraft-клиентам через
      `PlayerConnectionListener.sendResourcePack` (`ResourcePackHost.urlFor()`
      → `publicUrl`, `setResourcePack(url, resourcePackHostSha1)`).
- [x] Shadow JAR собирается и проверяется в CI; `verify-integrity.py`
      проверяет целостность, точный набор port-assets и печатает SHA-256
      JAR
      (`d74b5ec2d81c7fa95cb147b6256105bf98e94fdb25b2b53e9d832c65e3e69286`)
      и `PORT_ASSETS_SHA256`; отдельный Velocity JAR проверен
      `scripts/verify-velocity-jar.sh`.
- [x] Нет Fabric/Forge/NeoForge runtime dependencies в JAR.
- [x] Реальные Showdown-бои в GraalJS подтверждены тестами CI (включая
      doubles: запрос, посадка активных до switch-строк и forfeit).
- [x] Party/PC GUI с 30×30 боксами, выбор/обмен/drag/поиск/детальный
      экран, боевой GUI (singles/doubles) и Pokédex GUI реализованы и
      проверены клиентским ботом.
- [x] MySQL-хранилище Party/PC/Pokédex/PC-боксов подтверждено тестами;
      подключение поддерживает host из букв/цифр, IP или `host:port`,
      предпочитает TLS (`sslMode=PREFERRED`), upsert-запросы совместимы с
      MySQL 5.7/8 и MariaDB; пул с bounded timeouts, keepalive/maxLifetime/
      idleTimeout и transient-retry; локальный файловый fallback
      (`storage.type: auto|mysql|file`, `plugins/Cobblemon/playerdata`)
      позволяет плагину запускаться без MySQL и также покрыт тестами.
- [x] Live MySQL: база создана через панель под PokeVelo
      (`db.plugged.host:3306/s90c21cb8_cobblemon_port`,
      `u90c21cb8_eowpKv2qnl`); PokeLand мигрировал локальный JSON
      (`copied 1 player(s) to MySQL`, 2 Pokémon) с read-back проверкой и
      сохранением исходного файла (`2935` байт), после рестарта на
      `storage.type: mysql` — `MySQL already has data ... database data
      kept and local file left untouched`; PokeDuel подключён к MySQL без
      локальных данных; оба сервера логируют `MySQL storage connected`
      (0 fallback-предупреждений), все 4 сервера `running`.
- [x] Проверка данных через read-only database explorer панели:
      `schema_migrations` 1–3, `players=1`, `pokemon=2`, `stores=2`,
      `store_slots=2`, `player_data=1`, `player_pokedex=1`, `PARTY` slot 0
      Pikachu Lv.100 и `PC` slot 0 Pikachu Lv.1, payload version 1;
      целостность payload подтверждена read-back проверкой мигратора.
- [x] Сеть/аллокации: primary PokeHub `20000`, PokeDuel `20001`, PokeLand
      `20002`, PokeVelo `30014` (locked, не менялись); добавлены HTTP
      аллокации PokeDuel `20004` (UUID `6785773e-475c-495e-bf91-dabcaf58abe0`)
      и PokeLand `20005` (UUID `f50e9bc9-20e7-43ea-a300-eeefdb54c75b`),
      обе `0.0.0.0`/`gb1.plugged.host`, заметка `Cobblemon Resource Pack
      Host HTTP`; временно выданная `20003` освобождена, `20003` не занят.
      DNS `gb1.plugged.host=66.51.120.246`,
      `fr2.plugged.host=51.159.221.195`, `db.plugged.host=45.90.98.181`;
      `velocity.toml` маршрутизирует `poke`/`Duels`/`lobby` на реальные
      адреса, `try=["lobby"]`; свежие логи PokeVelo/PokeHub/PokeLand/
      PokeDuel подтверждают `Duel router ready`, `Done`, MySQL storage,
      публичный pack host на `0.0.0.0:20005`/`0.0.0.0:20004` и отсутствие
      ошибок маршрутизации/портов.
- [x] Smoke riding-шаг выбирает управляемую лошадь под всадником
      (`sort=nearest,distance=..8`), а не произвольный `@e`, поэтому
      wild-лошадь в smoke-мире не ломает проверку движения; CI `dbfa595`
      сдвинул маунта на сервере и прошёл `PASS riding`.
- [x] Реальный smoke-запуск на Paper 1.21.11 (MySQL 8.4, Shadow JAR,
      Showdown, фоновая генерация resource pack без блокировки main-thread,
      `/pokemon reload` во время генерации, штатная остановка) подтверждён CI.
- [x] Клиентская проверка GUI, поиска/drag/detail, doubles, мира и
      миграции реальным ботом (mineflayer) выполнена в CI
      (`CLIENT_SMOKE_RESULT PASSED`).
- [x] Resource-pack слой: оригинальные модели/текстуры/звуки + генерируемые
      модели/иконки, сконвертированные модели покемонов (формы, shiny
      `__shiny`, Gmax), NPC и обоев, привязка к предметам Paper
      (`setItemModel` + `custom_model_data`), отображение покемонов/маунтов/
      NPC/блоков через `ItemDisplay`, встроенный хостинг пака,
      переиспользование по fingerprint и скачивание пакета клиентским
      ботом подтверждены CI; `ResourcePackBuildServiceTest` (6) и
      `GeneratedResourcePackTest` (5) покрывают фоновую сборку,
      staging/атомарную публикацию, отмену, ошибки, дубликаты и кэш.
- [x] Live-проверка фоновой генерации на PokeDuel с `timeout-time: 60` и
      свежим кэшем: 248817 файлов опубликованы в фоне за 22:23:16–22:24:58,
      хост стартовал после архива, 0 строк Watchdog/not-responded,
      `/pokemon reload` и `/cobblemon resourcepack` переиспользовали кэш;
      финальный build `fedc46c` развёрнут на PokeDuel (23:20) и PokeLand
      (23:23) с переиспользованием кэша, 0 Watchdog, оба сервера `running`.
- [x] Статичные fallback-дисплеи wild/pasture/follower-маркеров (виды без
      оригинального poser) синхронизируются с движущимся ArmorStand каждый
      тик (`PokemonDisplay.syncStaticDisplays`); smoke проверяет дисплей у
      текущей позиции маркера и ждёт настоящую строку `Built-in resource
      pack host started at ...` перед запуском клиента; CI подтвердил
      wild-маркер Combee и загрузку пака без таймаута.
- [x] Реальные управляемые маунты (`Horse`/`OakBoat`/`HappyGhast`),
      кулинария/сезонности, блоковые механики (PC, Healing Machine,
      Pasture, TM Machine, Campfire Pot), мировые NPC и миграция старых
      JSON/SNBT/Mongo и бинарного NBT реализованы и проверены.
- [x] Система `/duel <ник>`: приглашение с принятием/отказом, два клика
      выбора в существующем `PokemonGui`, общий экран ожидания с головами
      и подтверждёнными покемонами, общий 5-секундный отсчёт, отмена при
      выходе/отказе/ошибках, финальный `cobblemonpaper:duel` с обоими
      выборами; Velocity-плагин проверяет оба выбора, отклоняет дубликаты,
      перенаправляет обоих на сервер `Duels` и передаёт `START`-данные;
      `/duels` перенаправляет напрямую; клиентский smoke проверяет
      приглашение, два клика, экран ожидания и отсчёт, `DuelStateTest`
      покрывает все состояния/синхронизацию/отмены, `DuelCoordinatorTest`
      — маршрутизацию, дубликаты и ошибки, `DuelFlowTest` — полный
      сценарий до реального боя Showdown с точными покемонами.
- [x] Перезапуск Paper на тех же мире и MySQL: переиспользование pack
      fingerprint, целостность сгенерированного ZIP и восстановление
      Party, PC, никнейма, Pokédex и лечения подтверждены
      `RESTART_SMOKE_RESULT PASSED`.
- [x] Бинарный NBT-импорт (`.dat`/`.nbt`, gzip/raw) добавлен и покрыт
      тестом `LegacyStoreImporterTest` и клиентским сценарием миграции.
- [ ] Лицензионный аудит и финальная приватность репозитория выполнены.
- [x] Stage 3 follower-покемоны: `/pokemon send|follow|recall` и
      `/cobblemon send|recall`, безопасный выпуск/возврат, A*
      следование/обход/шаг/спуск/вода/полёт, ограничения скорости вида,
      PDC-персистентность и восстановление после рестарта, перенос при
      смене мира, пауза/возврат в бою и riding, авто-возврат при
      fainted/PC; проверено `FollowerNavigationTest` (7),
      `FollowerDataTest` (1) и реальным Paper smoke (маркер и ItemDisplay,
      движение к владельцу после телепорта, удаление при возврате).
- [x] Stage 3 визуальный паритет: исправлен масштаб rig-матриц, разобраны
      geometry locators и их позиции из анимированных костей, добавлены
      SWIM/FLOAT/FLY/HOVER, условия isTouchingWater/isBattle/sand/dusk,
      pose-specific namedAnimations, приоритет именованных анимаций и
      длительность по клипу, пауза quirks во время named/one-shot,
      окружение/бой wild-marker; проверено `VisualAnimationTest` и
      проверками locator'ов/условий Pikachu/Smoochum.
- [ ] Финальный визуальный рендер/позиционирование моделей, маунтов, NPC
      и follower-покемонов в графическом клиенте (не только протокольный
      бот) проверены частично: реальный клиент 1.21.11 (workflow `Visual
      client verification`, run 4 на `918de33`) загрузил пак, снял атлас
      предметов, оригинальные шары в хотбаре/инвентаре/руке и меню
      `/pokemon creative`, NPC-тренера и follower-ов 6 видов (включая shiny
      Pikachu и Galar Slowpoke) с оригинальными текстурами; маунты, PC GUI,
      крупные планы всех форм/позы/анимации и звук в графическом клиенте
      ещё не проверены.
- [x] Stage 4 wild-поведение: оригинальные `behaviour.combat`/`herd`/
  `resting` и species `ai` разобраны; `WildController`/
  `WildBehaviourService` выполняют автономный wander (земля/вода/полёт),
  скорости/позы/поворот, сон/пробуждение, herd-лидеров, побег/ответную
  агрессию с 20-тиковым cooldown, правила Zangoose/Seviper и
  Pidgeotto/Magikarp, паузу/возврат Showdown-боя и восстановление
  wild-маркеров; проверено `WildDataTest` (4), `WildControllerTest` (6),
  тегом `cobblemonpaper_wild` и wild-шагом реального Paper smoke.
- [x] `pokemon_eats_grass`, fox berry harvesting, bee pollination/hive/
      saccharine leaves, стрижка `sheared`/`color`, Alpha level
      matching (20-тиковый сенсор, 32 блока, cry/`statup_actor`, диапазоны
      партии и `minEvolutionLevel`), `has_nectar`/species `features`,
      saccharine leaves block item и `hit_by_pokeball` anger-memory;
      проверено `WildForagingTest` (9), `AlphaLevelMatchingTest` (3),
      `PokemonJsonCodecTest` (11), `WildDataTest` (4) и `WildControllerTest`
      (6).
- [x] Stage 5 owned/pasture/follower AI: `PastureService` выполняет
      tether-box 32, rescue за блоком пастбища, conflict-атаки hostile-мобов,
      pickup/eating (fox pickup items, `onUseEffect`, return/drop), cooldown
      еды, `mobGriefing`, PDC-персистентность и восстановление;
      `FollowerService` защищает владельца от атакующего моба и спит у
      кровати владельца по `willSleepOnBed`; проверено `OwnedBehaviourTest`
      (12) и реальным Paper smoke.
- [x] Stage 5 среда и визуальные детали: `behaviours/**` и `molang/**`
      копируются/индексируются, `BehaviourData`/`BehaviourRegistry`
      разбирают и резолвят оригинальный граф задач/условий,
      `MolangScripts` загружает скрипты; `SaccharineLogService`
      реализует slathered-лог (32-блочный детектор, `honey_drenched`,
      hidden ability/shiny/alpha, safe move, particles, burp, возврат
      обычного лога и revert от воды/лавы), `SaccharineLeavesService` —
      random-tick перенос мёда, waterlogging и ambient drip;
      `PokemonRigRuntime` скрывает wool-кости Mareep/Wooloo/Dubwool при
      `sheared` и добавляет `eat`/`sleep`/`faint` named-клипы; проверено
      `BehaviourDataTest` (7), `SaccharineLeafRulesTest` (3),
      `GeneratedResourcePackTest` и Paper smoke.
- [x] Финал полный MoLang/Brain: Kotlin MoLang runtime с values/objects/
      arrays/scope/statements/loops/returns/standard functions/scripts,
      rich-scope resolve и реальное исполнение оригинальных
      `apply_species_properties`/`apply_fox_properties`/
      `apply_bee_properties`/`stepsound_*`/`home_walk_task`/
      `wander_around_hive`; `BehaviourBrain` с memories/activities/priority/
      built-in tasks/onAdd/onRemove/undo и подключением к Pasture, Wild и
      Follower runtime; проверено `MolangEngineTest` (5) и
      `BehaviourBrainTest` (5).
- [x] Финал жизненный цикл: `currentFullness`/`metabolismCycle`/
      `interactionCooldowns`/`canDropHeldItem`/`swapHeldItem`/
      `faintedTimer`/`healTimer`, feeding/metabolism/cooldowns/faint/sleep/
      heal, persistence в `PokemonJsonCodec`, party second tick и dawn-sleep
      heal; проверено `PokemonLifecycleTest` (8), `PokemonJsonCodecTest`
      (12) и `PlayerSessionTest` (6).
- [ ] Остаточные ограничения финального этапа: wild/owned/follower движение
      — серверный A* по маркерам, а не полная оригинальная
      `OmniPathNavigation`/Minecraft Mob физика и не все оригинальные
      Brain-сенсоры (сенсоры/часть world-задач остаются в Paper-
      контроллерах; неизвестные задачи пишутся в `unknownTasks`); wander
      пастбища ограничен 9 блоками вокруг текущей позиции (внутри tether
      32); редкий `move_to_owner` для pastured non-party не исполняется;
      slathered revert проверяет прямую воду/лаву раз в секунду (не fluid
      amount >3), частицы ванильные, dispenser-поведение не реализовано;
      графический рендер новых анимаций/скрытия шерсти и wild/follower
      внешнего вида не проверялся в реальном Minecraft-клиенте.

## 4. Графическая проверка в реальном клиенте Minecraft 1.21.11

- Добавлен workflow `Visual client verification`
  (`.github/workflows/visual-verify.yml`, скрипты `scripts/visual/`):
  `launch.mjs` запускает настоящий клиент Minecraft 1.21.11 через
  `minecraft-launcher-core` (offline `VisualCheck`, окно 960x540, лог
  клиента `/tmp/cobblemon-visual/minecraft.log`), `run.sh` под `xvfb-run`
  с Mesa llvmpipe подключается к `PokeVelo` (`51.159.221.195:30014`),
  переходит в PokeDuel командой прокси `/duels`, принимает
  ресурспак-промпт (останавливает нажатия при появлении в логе
  `Reloading ResourceManager: .*server/`), ждёт второй
  `minecraft:textures/atlas/items.png-atlas` и сохраняет скриншоты
  1280x800, `launcher.log`, `minecraft.log` в prerelease `visual-verify`.
  Workflow run 3 (`f102b58`, `51039686217`) и run 4 (`918de33`,
  `51049336117`, job `157617159789`) — зелёные; обычный CI на `918de33`
  тоже зелёный.
- **Run 1** (`f102b58`): реальный клиент под Xvfb/llvmpipe вошёл через
  PokeVelo в PokeDuel (`VisualCheck joined the game`), скачал и загрузил
  серверный пак (265992 файла, SHA1
  `f37dcb9c6237a52471d93efc934f52f35dbe25e5`, атлас `16384x8192`),
  `/cobblemon ball poke_ball|great_ball|ultra_ball|master_ball 10` выдал
  настоящие предметы (оригинальные спрайты в хотбаре/инвентаре/руке и
  меню `/pokemon creative` — 46 шаров), стартовый шар открылся в Inkay
  (`Opened the Poké Ball: Inkay Lv.5 ... joined your Party slot 1`),
  NPC-тренер `Red (standard)` появился/удалён, `/cobblemon send`/`recall`
  отработали; из-за стены спавна follower-ы были видны лишь частично.
- **Run 2** (`918de33`): скрипт строит площадку `/fill 8 115 8 28 115 28
  minecraft:light_gray_concrete`, телепортирует игрока на `18.5 116 18.5`
  (yaw 0, pitch 24), отправляет/возвращает 6 follower-ов и снимает
  first-person и third-person-front кадры; лог PokeDuel подтвердил
  `Successfully filled 441 block(s)`, телепорт, `/cobblemon send 1..6`,
  `/cobblemon recall`, возврат на спавн и `/fill ... minecraft:air`, лог
  клиента — загрузку пака и атлас без ошибок моделей. Для проверки
  shiny/формы данные тестового игрока `VisualCheck` в MySQL были изменены
  (Pikachu `shiny=true`, Slowpoke `form='Galar'` в колонке и payload,
  Sealeo из PC slot 1 в Party slot 6, Slaking в PC slot 1, revision стора
  +1) через database explorer панели (PokeVelo, MariaDB; explorer работает
  в read-only транзакции, поэтому UPDATE выполнялся как `COMMIT; SET
  TRANSACTION READ WRITE; UPDATE ...`), контрольный SELECT подтвердил
  Party: Inkay, shiny Pikachu, Garchomp, Bulbasaur, Slowpoke (Galar),
  Sealeo; PC: Slaking.
- **Что подтверждено скриншотами run 2** (`40-platform.png`,
  `50-follower-slot1..6-firstperson.png`,
  `51-follower-slot1..6-thirdperson-front.png`, `60-final.png`): чистая
  серая платформа под голубым небом; в хотбаре 4 стека по 10 оригинальных
  шаров (Poké/Great/Ultra/Master Ball); Garchomp — собранная оригинальная
  модель (сине-фиолетовая текстура, красная грудь, плавники); Bulbasaur —
  бирюзовое тело с пятнами и зелёной луковицей; Sealeo — синее тело с
  кремовым животом/головой и ластами; shiny Pikachu — оранжевая
  shiny-текстура с ушами/хвостом; Slowpoke (Galar) — розовая текстура с
  жёлтым; Inkay — сине-голубой силуэт. Текстуры оригинальные,
  «развалившихся» кубов нет. Run 2 заодно подтвердил исправления
  `8763dc9`/`60212ba` в реальном клиенте после развёртывания JAR
  `105793097` байт (SHA-256
  `b3b803d4b60fb1d0a7148be34f3d9e0920b493fc6905de316720430e7eb4920d`)
  на PokeDuel.
- **Ограничения run 2**: кадры `51-...-thirdperson-front.png` сняты
  камерой внутри/вплотную за follower-ом (огромные фрагменты моделей),
  поэтому как крупные планы непригодны; Slowpoke (Galar) в first-person
  занял почти весь экран (модель вплотную к камере; причина — расстояние
  release-spot или масштаб формы — требует отдельной проверки); Pikachu и
  Inkay на дистанции прицела слишком мелкие; сбоку от платформы виден
  nametag далёкого wild Lechonk. Звук в графическом клиенте не слушался, PC GUI,
  поиск/детальный экран, частицы и плавность анимаций в реальном клиенте
  ещё не проверялись; ванильный Creative inventory не показывает
  кастомные ID Cobblemon (в Paper 1.21.11 нет writable item registry в
  `RegistryEvents`), поэтому шары в игре берутся из `/pokemon creative`
  (`/pokemon balls`) и `/cobblemon ball`/`giveball`.
- **Эксплуатация после проверки**: временный OP `VisualCheck` удалён из
  `ops.json` PokeDuel (сервер остановлен, `/ops.json` восстановлен из
  `/ops.json.before-visual-check.bak` — только `artem205455`, сервер
  запущен, `Reusing generated resource pack ... 265992 files` в 12:06:59).
  JAR `105793097` развёрнут и на **PokeLand**: бэкапы
  `CobblemonPaper-0.1.0-SNAPSHOT.jar.before-rig-dspace.bak` (прежний
  `105785330`), `config.yml.before-rig-dspace.bak`,
  `server.properties.before-rig-dspace.bak`; после остановки/загрузки
  (`pull 200`, JAR `105793097`) сервер запущен (`running` в 12:14:31),
  лог: `Done (19.962s)` в 12:14:14, `MySQL storage connected`,
  `Showdown ready=true` и `Cobblemon engine ready: 1025 species loaded` в
  12:14:21; новый пак сгенерирован в фоне и опубликован в 12:15:47
  (`265992 files, SHA1 f37dcb9c6237a52471d93efc934f52f35dbe25e5`,
  `Built-in resource pack host started at
  http://66.51.120.246:20005/cobblemon-paper-generated.zip`). Тестовые
  данные `VisualCheck` в MySQL (shiny Pikachu, Galar Slowpoke,
  Sealeo/Slaking) оставлены как тестовые и не затрагивают
  `artem205455`.

**Вывод:** это рабочий серверный порт с движком, настоящими Showdown-боями
(singles и doubles), захватом, эволюцией, Pokédex, спавном, MySQL, GUI,
разведением, рыбалкой, предметами, NPC-тренерами, реальными маунтами,
реальными follower-покемонами, кулинарией, мировыми блоками,
legacy-импортом (включая бинарный NBT),
оригинальными моделями/текстурами/звуками в resource pack, видимыми
моделями покемонов/форм/shiny/Gmax/NPC/маунтов/блоков через ItemDisplay,
перезапуском с восстановлением данных и встроенным HTTP-хостингом пака с
реальной клиентской проверкой и проверкой целостности в CI, но он **не
является полным автономным Cobblemon Paper Port** по анимациям покемонов,
полноте резолвинга форм, диалогам/дополнительным скинам NPC и некоторым
внешним/модовым механикам.
