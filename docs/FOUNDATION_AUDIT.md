# Аудит фундамента Cobblemon Paper Port

Дата проверки: 2026-12-16 (статический аудит исходников, без запуска сборки).

## 0. Статус проверки

**Сборка и тесты не запускались.** В этом окружении нет shell, JDK и Docker;
поэтому ниже нет утверждений о том, что код компилируется или тесты проходят.
Всё, что проверено, проверено чтением исходников, сверкой с `cobblemon-main`,
и официальными источниками Paper (javadoc 1.21.11, Maven metadata, документация
Paper). Для каждого исправления указано, каким тестом оно должно покрываться при
запуске `./gradlew build`.

Команды для реальной проверки (нужны JDK 21 и Docker для Testcontainers):

```bash
cd cobblemon-paper
./gradlew :engine:test
./gradlew :storage-mysql:test   # требует Docker
./gradlew build                 # собирает shadowJar плагина
```

## 1. Итог аудита

| # | Проблема | Важность | Исправлена |
|---|---|---|---|
| 1 | `Stats.fromKey` не знал ключ `defence`: база DEFENCE всех 1025 видов загружалась как 1, `evYield` defence терялся, а JSON-кодек не мог декодировать IV/EV с defence | Критическая | Да |
| 2 | `Commands.register` в Paper 1.21.11 принимает только `LiteralCommandNode` и `Collection<String>`; передача `LiteralArgumentBuilder` и vararg-алиаса не компилируется | Критическая | Да |
| 3 | Paper API был закреплён на timestamp-версию `1.21.11-R0.1-20261212.192922-92`; до Paper 26.1 такие версии не резолвятся, POM по этому пути отдаёт 404 | Высокая | Да |
| 4 | `Species.forms` не содержал standardForm для видов с формами и мог продублировать явную форму `Normal` | Высокая | Да |
| 5 | Фоновые потоки читали не-volatile `JavaPlugin.isEnabled`; гонка при выключении плагина | Средняя (потокобезопасность) | Да |
| 6 | В БД не было инварианта «один покемон — один слот»; дубликат UUID в двух сторах проходил бы молча | Средняя | Да |
| 7 | `players.name` никогда не записывался | Средняя | Да |
| 8 | Ошибка quit-сохранения не логировалась, если игрок успевал переподключиться и забрать pending-save из карты | Средняя | Да |
| 9 | `Natures.getNature(String)` не повторял порядок поиска оригинала (сначала namespace `cobblemon`) | Низкая | Да |
| 10 | Регистрация команды/алиаса могла бросить исключение при конфликте имён и уронить `onEnable` | Низкая | Да |

## 2. Проверка по приоритетам

### 2.1. Все 1025 Species и их формы

Проверено:
- В `cobblemon-main/common/src/main/resources/data/cobblemon/species` найдено
  ровно **1025** JSON-файлов; индекс `species-files.txt` строится по ним.
- `SpeciesJsonParser` сверен с `Species.kt` и `FormData.kt` оригинала:
  значения по умолчанию (`catchRate=45`, `baseScale=1`, `baseExperienceYield=10`,
  `eggCycles=120`, `maleRatio=0.5`, `height/weight=1`, `experienceGroup=erratic`)
  совпадают с оригиналом; отсутствующие baseStats заполняются 1, как
  `CobblemonStatProvider.allocate`.
- `evYield` формы теперь возвращает `null` при отсутствии поля и корректно
  наследует evYield вида (раньше возвращал пустую карту и затирал наследование).

Найдено и исправлено:
- **Ключ `defence`.** JSON видов использует `"defence"` (например,
  `generation1/pikachu.json`, baseStats.Defence = 40), а `Stats.fromKey` знал
  только `def`, `defense`, `attack`, `speed` и т.п. В результате:
  - `SpeciesJsonParser.parseBaseStats` пропускал `defence`, а затем заполнял
    пропуск значением 1 — **DEFENCE = 1 у всех 1025 видов**;
  - `parseEvYield` терял `defence` (у Пикачу `evYield[defence]` был бы не 0, а
    отсутствовал);
  - `PokemonJsonCodec.decode` не мог прочитать `defence` в IV/EV/hyper-trained
    (исключение «unknown IV stat 'defence'»).
  Исправление: `Stats.fromKey` теперь принимает showdown ID, identifier path
  (`defence`, `special_defence`), namespace-префикс (`cobblemon:defence`),
  американское `defense`/`special_defense` и обрезает пробелы.
  Тесты: `StatsTest`, точные статы Пикачу и проверки всех видов/форм в
  `PokemonJsonCodecTest`.

Остаётся открытым (не влияет на загрузку 1025 видов, но важно для следующих
этапов):
- `Species` — подмножество оригинала. Не перенесены: `shoulderMountable`,
  `shoulderEffects`, `features`, `drops`, `dynamaxBlocked`, `riding`, `evolutions`,
  `preEvolution`, `standingEyeHeight`/`swimmingEyeHeight`/`flyingEyeHeight`,
  `behaviour`, `battleTheme`, `lightingData`, `silenceStepSounds`,
  `signatureMoves`, `defaultWildMovesetBuilder`, `baseAI`/`ai`, `possibleGenders`.
- `FormData` — подмножество. Не перенесены: `evolutions`, `preEvolution`,
  `shoulderMountable`, `shoulderEffects`, `drops`, `dynamaxBlocked`,
  `requiredMove`/`requiredItem`/`requiredItems`, `gigantamaxMove`, `riding`,
  `baseAI`/`ai`, eye heights, `battleTheme`, `lightingData`.
- JSON-поля `features`, `battleOnly`, `dynamaxBlocked`, `preEvolution`,
  `evolutions` в данные загружаются, но игнорируются парсером (не
  интерпретируются молча как другие поля). Это нужно учесть при спавне,
  эволюции и формах в бою.
- `Species.forms` после загрузки содержит standardForm первым элементом для видов
  с формами, как оригинал (`Species.initialize`). Явная форма с именем `Normal`
  не добавляется повторно. `getFormByName` у нас nullable (у оригинала
  возвращает standardForm при промахе); JSON-кодек это компенсирует.
- `Species.abilities` — список строк с сохранением префикса `h:`; `AbilityPool`
  оригинала (обычные/скрытые способности и приоритеты) не портирован.

### 2.2. Сравнение структуры Species и Pokémon с оригиналом

`Species`:
- Совпадают: id, name, nationalPokedexNumber, implemented, primaryType,
  secondaryType, maleRatio, baseStats, evYield, baseExperienceYield,
  experienceGroup, catchRate, eggCycles, baseFriendship, baseScale, height,
  weight, hitbox, abilities, moves (Learnset как список строк), eggGroups, labels,
  pokedex, aspects, forms.
- Отличия: см. список выше; `moves` у оригинала — полноценный `Learnset` с
  `evolutionMoves`, `getLevelUpMovesUpTo` и т.д.; у нас — строковый список и
  парсинг level-up записей.

`Pokemon`:
- Совпадают по смыслу: uuid, species, form, level, shiny, gender, nature,
  mintedNature/effectiveNature, experience, ivs, evs, friendship, currentHealth,
  status (у нас строка), nickname, heldItem, caughtBall, originalTrainer,
  originalTrainerName, isAlpha, scaleModifier, moves, maxLevel.
- Не перенесены из оригинала: `ability`, `moveSet`/`benchedMoves`,
  `teraType`, `dmaxLevel`, `gmaxFactor`, `tradeable`, `marks`/`activeMark`/
  `markings`/`potentialMarks`, `features`/`aspects`, `cosmeticItem`,
  `heldItemVisible`, `currentFullness`, `rideStamina`, `interactionCooldowns`,
  `persistentData`, `metData`, `originalTrainerFriendship`, `originalTrainerType`,
  `faintedTimer`, `healTimer`, `tetheringId`, `evolutions`/`preEvolution`.
- `status` у оригинала — `PersistentStatusContainer` (имя + оставшиеся секунды);
  у нас только строка, поэтому таймер статуса не сохраняется.
- `moves` у оригинала — `MoveSet` с уникальностью и вычислением PP; у нас
  `MutableList<MoveSlot>` без проверки дубликатов.

Вывод: модель — осознанное подмножество первого среза. Кодек сохраняет **все
поля текущей модели**, но это не «полное» восстановление оригинального
`Pokemon`: импорт старых NBT/JSON потребует отдельного адаптера и расширения
модели (в первую очередь `ability`, `teraType`, `gmaxFactor`, `dmaxLevel`,
`tradeable`, marks/aspects, статус с таймером и moveSet).

### 2.3. PokemonJsonCodec

Проверено:
- Все поля конструктора `Pokemon` кодируются и декодируются: uuid, species,
  form, level, shiny, gender, nature, mintedNature, experience, ivs (+
  hyperTrainedIVs), evs, friendship, health, status, nickname, heldItem,
  caughtBall, originalTrainer, originalTrainerName, isAlpha, scaleModifier,
  moves, maxLevel.
- `decode(StoredPokemon)` проверяет `payloadVersion == 1`, UUID, вид, форму и
  уровень строки против payload; `decodeStore` проверяет соответствие UUID
  строки; `decode` отвергает неизвестный вид/форму/природу/пол, IV вне 0..31,
  EV вне 0..252, сумму EV > 510, `pp > maxPp`, отрицательный опыт, `health`
  вне `0..maxHealth`, `maxLevel` вне 1..1000.
- Канонический порядок: IV/EV кодируются по `Stats.PERMANENT`, обычные
  значения hyper-trained статов сортируются по identifier path.
- **Исправлено:** без исправления `Stats.fromKey` тест `samplePokemon`
  (в нём есть DEFENCE) падал бы на декодировании; теперь defence читается
  корректно.

Добавлены тесты:
- round trip всех полей `samplePokemon` (включая DEFENCE, hyper-training,
  mintedNature, item, ball, moves, status);
- декодирование payload без опциональных полей;
- отклонение некорректного payload (неизвестный вид/природа/пол, IV/EV вне
  диапазона, `pp > maxPp`);
- проверка `StoredPokemon` (версия и колонки) и `PlayerStores` round trip;
- загрузка всех 1025 видов, всех форм, проверка ключей baseStats и
  уникальности имён форм, точные данные Пикачу.

Ограничения:
- Формат — собственный JSON v1, **не** оригинальный NBT/JSON Cobblemon.
  `payloadVersion` позволяет мигрировать формат, но неизвестные поля при
  decode отбрасываются; для импорта старых данных нужен отдельный конвертер.
- `decode` не проверяет пол против `possibleGenders` вида и не проверяет, что
  опыт соответствует уровню; это семантика оригинала/будущего MoveSet.
- `encode` не сохраняет `mintedNature == null` отдельным флагом — отсутствие
  поля и есть null.

### 2.4. Party/PC и транзакции MySQL

Проверено:
- Схема совпадает с `ARCHITECTURE.md`: `players`, `pokemon`, `stores`,
  `store_slots`, `schema_migrations`. Таблицы `player_data`,
  `player_pokedex`, `player_tm_moves`, `battle_snapshots` пока не реализованы
  (это следующие этапы).
- Загрузка: `SELECT` в транзакции с `autoCommit=false` и откатом; читает
  `stores` по `owner_uuid`, затем `store_slots LEFT JOIN pokemon`; отсутствующие
  сторы возвращаются пустыми с revision 0 и детерминированным UUID.
- Сохранение: одна транзакция на party+PC; `SELECT ... FOR UPDATE` в
  детерминированном порядке store UUID; проверка revision; upsert `pokemon` с
  версионированием; перезапись `store_slots`; удаление осиротевших `pokemon`
  (`NOT EXISTS` в `store_slots`); вставка/обновление `stores` с revision+1;
  commit/rollback.
- `StorageConflictException` при несовпадении revision; запись не выполняется.
- Исправлено: **уникальный ключ `store_slots.pokemon_uuid`** (миграция 2) —
  один покемон может быть только в одном слоте среди всех сторов. Нарушение
  целостности (`SQLIntegrityConstraintViolationException`) откатывается и
  превращается в `StorageException`, а не в `StorageUnavailableException`.
- Исправлено: **`players.name`** теперь пишется при сохранении (`save(stores,
  playerName)` из сервиса); `COALESCE(new.name, players.name)` не затирает имя
  при сохранении без имени. Тест проверяет запись, замену и сохранение
  предыдущего имени.

Ограничения:
- Стор PC — один на 30 слотов, без боксов, обоев, переименования, custom и
  bottomless-сторов; `PCStore` оригинала (боксы × 30) не воспроизведён.
- `store_slots.position` хранит позицию слота; загрузка требует одинаковую
  позицию у всех слотов одного стора (для будущих боксов PC нужно
  переосмыслить).
- `pokemon.revision` инкрементируется, но не используется для конфликтов
  (единица оптимистичной блокировки — стор, как в архитектуре первого среза).
- Запись не проверяет владельца `pokemon` при upsert по UUID: защита от
  дубликата UUID между игроками обеспечивается только уникальным ключом
  `store_slots` (транзакция откатывается).

### 2.5. Конкурентные сохранения и revision conflicts

Проверено:
- Все сохранения игрока сериализуются через `INSERT ... ON DUPLICATE KEY UPDATE
  updated_at = CURRENT_TIMESTAMP` по строке `players`, поэтому два сохранения
  одного игрока не могут прочитать revision одновременно.
- Блокировка строк `stores` — в детерминированном порядке UUID, без взаимных
  блокировок между party и PC.
- Тесты:
  - два одновременных `save` с revision 0: ровно один успешен, второй —
    `StorageConflictException`;
  - устаревший снимок с изменением PC и party не записывает ничего;
  - перенос party → PC одной транзакцией не оставляет дубликатов и удаляет
    сироту после release;
  - повторное сохранение без изменений увеличивает revision монотонно.
- В плагине `saveAfter` перебазирует revision захваченного снимка на revision
  завершившегося сохранения; при ошибке предыдущего сохранения повторяет с
  исходными revision (если БД восстановилась — сохранение пройдёт, если нет —
  ошибка логируется).

Остаётся риск: при `StorageConflictException` из-за внешнего изменения БД
плагин только логирует ошибку и не перезагружает состояние автоматически;
это защищает от перезаписи, но требует ручного вмешательства/реконнекта.
Тест на конкурентные сохранения зависит от Docker и в этом окружении не
запускался.

### 2.6. Жизненный цикл PlayerSessionService

Проверено по исходникам:
- Join: сессия создаётся на main thread; если есть quit-save (pending), загрузка
  ждёт его; `repository.load` → `decodePlayerStores` в executor → применение
  на main thread через `runMain`; проверка, что сессия всё ещё в карте.
- Quit: сессия удаляется из карты; снимок кодируется на main thread; сохранение
  ставится в очередь после in-flight сохранения (с rebase revision); pending
  хранится для быстрого реконнекта и shutdown.
- Autosave: `saveDirty` только для dirty-сессий; если сохранение уже в полёте,
  dirty остаётся; после успеха revision применяются, dirty сбрасывается только
  если `mutationVersion` не изменился.
- Shutdown: `acceptingTasks=false` до сохранений; финальный снимок каждого
  живого стора ставится после in-flight и rebase; ожидание futures с общим
  таймаутом 10 с; затем закрывается пул.
- Недоступная БД: ошибки `load`/`save` не валят сервер; `loadError` показывает
  команде причину; периодическая запись продолжает попытки.

Исправлено:
- **Гонка quit-лога:** ошибка quit-сохранения теперь логируется всегда, даже
  если реконнект уже забрал pending из `pendingSaves`.
- **Volatile-флаг жизненного цикла:** вместо чтения `JavaPlugin.isEnabled`
  фоновые потоки используют `@Volatile acceptingTasks`; в `onDisable` он
  сбрасывается **до** финальных сохранений. Это также исключает попытку
  поставить задачу на main thread во время выключения.
- Регистрация команд обёрнута в try/catch на команду: конфликт имени/алиаса
  логируется, но не ломает `onEnable`.

Не покрыто тестами (нужны интеграционные тесты на Paper или вынесение логики
в тестируемый слой): join/quit/autosave/shutdown, гонки реконнекта, disable во
время загрузки, недоступная БД на старте и в рантайме.

### 2.7. Безопасность команд и permission nodes

Проверено:
- `/pokemon` (и alias `/party`) — `cobblemon.command.pokemon` (default true).
- `/pokemon list`, `/pokemon info party|pc <slot>` — та же проверка; слоты
  ограничены Brigadier `integer(1, 6)` и `integer(1, 30)`.
- `/pokemon give <player> <species> [level]` — `cobblemon.command.admin`
  (default op); уровень ограничен 1..100; игрок ищется только среди online;
  species — только из загруженного реестра.
- `/pokemon reload` — `cobblemon.admin.reload` (default op).
- `/pc [slot]` — `cobblemon.command.pc` (default true).
- Все permission nodes объявлены в `plugin.yml` с теми же именами, что в
  `Permissions`.
- SQL — только `PreparedStatement`; пароль БД не логируется; сообщения об
  ошибках не содержат пароль.
- Тексты сообщений отправляются через Adventure `Component.text` (без
  MiniMessage-разбора ввода игрока).

Исправлено:
- Paper 1.21.11 `Commands.register` требует `LiteralCommandNode` и
  `Collection<String>`; регистрация переведена на `.build()` и
  `listOf("party")`. Без этого плагин не скомпилировался бы.
- Конфликт команды/алиаса больше не прерывает `onEnable`.

Остаётся:
- Нет команды `/pokedex` и GUI-инвентарей (следующий этап).
- Нет ограничения частоты команд; при необходимости добавить cooldown.
- Никнейм/статус (`Component.text`) может содержать символ `§` из данных БД;
  при появлении команд, задающих никнейм, нужна очистка/фильтрация.
- Тестов на permission-проверки и Brigadier-дерево нет (нужен Paper
  test harness или моки Brigadier).

### 2.8. Обработка недоступной MySQL

Проверено:
- Невалидный `config.yml` (пустые `database.name`/`username`, неверный порт,
  размеры пула, таймаут) → `ConfigException`, понятные сообщения в лог,
  игровая часть не запускается, плагин не падает.
- Ошибка подключения/миграции → `StorageUnavailableException` в future,
  закрытие пула/executor, сообщение «Cobblemon is disabled…»; `isEngineReady`
  остаётся false.
- Команды при недоступном хранилище отвечают понятным сообщением и не делают
  NPE/исключений; слушатели join/quit ничего не делают, пока сервис null.
- Если species загрузились, а storage упал (или наоборот) — ресурсы закрываются
  в `whenComplete`/`thenApply`.
- Ошибка во время работы (периодическое сохранение/quit) логируется; плагин
  продолжает работать, dirty остаётся для повторной попытки.

Исправлено:
- Закрытие репозитория при `!acceptingTasks` до и после установки движка;
  `pendingRepository` закрывается в `onDisable` (устраняет утечку пула при
  выключении во время асинхронного старта).
- Сброс `acceptingTasks` при ошибке конфигурации.

Остаётся:
- Плагин не переподключается к БД после сбоя на старте без рестарта сервера
  (`/pokemon reload` перечитывает конфиг, но не открывает новое подключение).
- Нет метрики/health-check/уведомления администратору, кроме лога.
- Нет тестов на недоступную БД (Testcontainers-тест проверяет только успешный
  путь и ошибку целостности; сценарий «контейнер не поднялся» не покрыт).

### 2.9. Потокобезопасность

Проверено:
- `engine`: `Pokemon`/`IVs`/`EVs` — изменяемые объекты только для main thread;
  снимки (`PokemonStoreSnapshot`/`PlayerStores`) не мутируются, а
  `StoredStore`/`StoredPokemon` несут JSON, закодированный на main thread до
  передачи в executor. `SpeciesRegistry` неизменяем после загрузки; `Species.standardForm` —
  synchronized lazy; `CachedLevelThresholds` синхронизирован; `Natures` —
  только чтение после инициализации.
- `storage-mysql`: JDBC только в executor; локальные переменные и Hikari;
  `close()` идемпотентен; при отклонённой задаче возвращается failed future.
- `plugin`: `sessions` — только main thread; `pendingSaves` —
  ConcurrentHashMap (main thread + callbacks executor); результат загрузки/
  сохранения применяется на main thread; `acceptingTasks`, `repository`,
  `pendingRepository`, `registry`, `sessionService`, `isEngineReady` —
  volatile.

Найдено и исправлено:
- Чтение `JavaPlugin.isEnabled` из executor-потоков заменено на volatile
  `acceptingTasks`.
- `pendingSaves.remove` только после успешного логирования ошибки quit-сохранения.

Остаточные риски:
- `PokemonStoreSnapshot.slots` содержит ссылки на изменяемые `Pokemon`; это
  безопасно только потому, что кодирование в JSON делается на main thread до
  передачи в executor. Стоит либо запретить мутацию `Pokemon` после снимка,
  либо сделать `Pokemon` immutable/снимок с глубокой копией (важно для GUI).
- `StoredPokemon.payload` — mutable `JsonObject`; соглашение «не мутировать
  после создания» не проверяется типами. Для будущего GUI/сети стоит сделать
  обёртку/копию или неизменяемый JSON-тип.
- `StoredPlayerStores` не проверяет уникальность UUID между владельцами (это
  ловится только БД-ключом и откатом).
- `PlayerSessionService` не имеет тестов на гонки; нужны тесты с
  контролируемыми executor/future или вынесение оркестрации в тестируемый класс.
- `CobblemonPaperPlugin.runMain` использует `BukkitScheduler`, который
  потокобезопасен, но при выключении задача может быть отменена после
  успешного планирования; ресурсы закрываются через `pendingRepository`/
  `acceptingTasks`, но это стоит проверить интеграционно.

### 2.10. Gradle dependencies и Paper API 1.21.11 / Java 21

Проверено по официальным источникам:
- Paper API `1.21.11-R0.1-SNAPSHOT` существует: metadata в
  `repo.papermc.io/repository/maven-public` указывает timestamp
  `20261212.192922`, build `92`; в snapshot-репозитории лежат jar, pom,
  sources, javadoc.
- Документация Paper: до `26.1` (`1.21.11` и ниже) версия зависимости —
  `{VERSION}-R0.1-SNAPSHOT`, «with no way to reference a specific build».
  Прямой URL POM для `1.21.11-R0.1-20261212.192922-92` в maven-public даёт
  404; поэтому прежний пин был бы нерезолвим.
  Исправлено: `paper-api = "1.21.11-R0.1-SNAPSHOT"`.
- Java 21: Paper 1.21.11 требует JDK 21; `jvmToolchain(21)`, `jvmTarget=21`,
  `options.release=21` согласованы. POM Paper API 1.21.11 тянет Adventure
  4.26.1, Brigadier 1.3.10, SLF4J 2.0.16, Gson 2.11.0, Guava 33.3.1-jre.
- Команды Paper 1.21.11: по javadoc `Commands.register` принимает
  `LiteralCommandNode` (и `Collection<String>`), а не `LiteralArgumentBuilder`;
  `LifecycleEvents.COMMANDS` имеет тип
  `LifecycleEventType.Prioritizable<LifecycleEventOwner,
  ReloadableRegistrarEvent<Commands>>`, событие даёт `registrar()`; регистрация
  в `JavaPlugin.onEnable()` подтверждена документацией и javadoc.
  Исправлено в `CobblemonPaperPlugin.registerCommands()`.
- `CommandSourceStack.getSender()` — возвращает `CommandSender`; используем
  `source.sender`.
- `LifecycleEventHandler` — functional interface с `run(E)`, лямбда в Kotlin
  подходит.

Версии каталога, проверенные по метаданным репозиториев:
- Kotlin `2.2.20` — есть в Maven Central (актуальная на дату проверки 2.5.0).
- Shadow `9.2.2` — есть (`com.gradleup.shadow:shadow-gradle-plugin`).
- HikariCP `6.3.3` — есть.
- MySQL Connector/J `9.2.0` — есть (актуальная ветка 26.x).
- Testcontainers `1.21.3` — есть (`org.testcontainers:mysql`, последняя 1.21.4).

Не проверялись отдельно в этом проходе: JUnit `5.11.4`, Gson `2.13.2`,
SLF4J `2.0.17`, Gradle `8.14.3`, совместимость Kotlin 2.2.20 с Gradle 8.14.3
и Shadow 9.2.2 с Gradle 8.14.3 (по документации этих версий требуют
Gradle 8.11+/Java 17+, но запуск сборки не выполнялся).

Репозитории: `plugin` добавляет `https://repo.papermc.io/repository/maven-public/`;
`engine`/`storage-mysql` используют Maven Central; `gradlePluginPortal()` и
`mavenCentral()` для плагинов. `implementation(project(":engine"))` в
`storage-mysql` и `plugin` не экспортирует транзитивный Gson автоматически,
поэтому `implementation(libs.gson)` добавлен в оба модуля явно.

## 3. Тесты, добавленные/усиленные в этом аудите

- `engine/.../stats/StatsTest.kt` — все ключи статов (showdown, identifier
  path, namespace, `defence`/`defense`, регистр/пробелы).
- `engine/.../data/PokemonJsonCodecTest.kt` — 1025 видов, все формы,
  standardForm первым, уникальность имён форм, ключи baseStats, точные данные
  Пикачу, round trip всех полей, payload без опциональных полей, отказ
  некорректного payload, PlayerStores round trip.
- `storage-mysql/.../MysqlPokemonStoreRepositoryTest.kt` — добавлены проверки
  `players.name` (запись/замена/сохранение прежнего), запрет одного Pokémon
  UUID в двух сторах с откатом.

**Все эти тесты требуют запуска.** В этом окружении они не выполнялись.

## 4. Что нужно для следующего этапа (Party/PC GUI и Pokédex)

Перед GUI/Pokédex нужно закрыть/учесть:
1. `ability` и `moveSet` в `Pokemon`/JSON-кодеке (GUI показывает способность
   и приёмы; без этого данные будут неполными).
2. PC-боксы (30 × N слотов, позиции боксов, обои/имена) в модели и MySQL;
   текущий PC — один стор на 30 слотов.
3. `player_pokedex` и загрузчик `data/cobblemon/dexes` (Dexes/entries) —
   таблица в схеме есть в плане, кода нет.
4. `player_data` (настройки игрока) — таблица в плане, кода нет.
5. Инвентарные GUI на Paper API: listener кликов, защита от дюпа/потери
   данных, сериализация в main thread и сохранение через `PlayerSessionService`.
6. Интеграционные тесты Paper (или вынесение логики GUI в тестируемый
   контроллер) — без них GUI нельзя считать проверенным.
