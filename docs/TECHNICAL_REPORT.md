# Технический отчёт: Cobblemon → Paper-плагин для Minecraft 1.21.11

## 0. Границы отчёта и исходные данные

Отчёт подготовлен по предоставленной директории `cobblemon-main`. Исходники не изменялись, новый Pokémon-проект с нуля не создавался.

Проверенная база:

| Параметр | Значение | Источник |
|---|---|---|
| Версия Cobblemon | `1.8.5` | `cobblemon-main/gradle.properties` |
| Minecraft исходников | `1.21.1` | `cobblemon-main/gradle.properties` |
| Java | 21 | `cobblemon-main/gradle.properties`, `build-logic` |
| Kotlin | `2.2.20` | `cobblemon-main/gradle/libs.versions.toml` |
| Модули | `common`, `fabric`, `neoforge` | `cobblemon-main/settings.gradle.kts` |
| Платформенный слой | Architectury Loom + Fabric Loader/API + NeoForge | `settings.gradle.kts`, `*/build.gradle.kts` |
| Лицензия исходного кода | MPL-2.0 | `cobblemon-main/LICENSE`, заголовки файлов |
| Боевой runtime | упакованный `showdown.zip`, версия метаданных `19` | `data/cobblemon/showdown.json`, `GraalShowdownService` |

Ограничения исследования: `showdown.zip` и локальный `molang-1.1.21.jar` являются бинарными архивами и не исследовались через текстовые инструменты. Поэтому содержимое боевых JS-скриптов, их лицензии и точные версии внутри архива требуют отдельного аудита перед распространением. Утверждения о полном совпадении боевых формул без такого аудита были бы необоснованны.

Структура исходников не является чистым разделением «сервер/клиент»: каталог `common` содержит и игровую логику, и клиентский рендер, GUI, ввод, сетевые пакеты и интеграции. Это главный архитектурный факт, определяющий стратегию переноса.

---

## 1. Как устроен оригинальный Cobblemon

### 1.1. Модульная и платформенная модель

`common` — общий код для Fabric и NeoForge. Он подключается к Architectury Loom и использует Minecraft-классы напрямую. Платформенные модули `fabric` и `neoforge` реализуют интерфейс `CobblemonImplementation` и регистрируют сущности, блоки, предметы, рецепты, критерии, звуки, эффекты, worldgen и сетевые обработчики.

Важно: `common` не является платформенно-независимым ядром. В нём есть импорты `net.minecraft.client.*`, `net.minecraft.server.*`, `net.minecraft.network.*`, а также прямые вызовы клиентского рендера и GUI. Например:

* `Pokemon.kt` — 2437 строк, одновременно содержит состояние покемона, сетевые пакеты, звуки, сущности, эволюцию, статистику, хранение и client-facing код.
* `PokemonEntity.kt` — 2752 строки, наследует Minecraft `ShoulderRidingEntity`, использует `Brain`, `EntityDataAccessor`, `ServerLevel`, `ServerPlayer`, пакеты и клиентские делегаты.
* Клиентский рендерный слой расположен в том же `common` (`client/render`, `client/gui`, `client/battle`, `client/entity`).

Поэтому «перенести `common` как есть» нельзя: его необходимо сначала разделить по зависимостям, сохранив алгоритмы и данные.

### 1.2. Данные и реестры

Cobblemon использует собственные реестры данных, загружаемые из `data/cobblemon` через Minecraft `ResourceManager`. Базовые абстракции:

* `api/data/DataRegistry.kt` — контракт реестра.
* `api/data/JsonDataRegistry.kt` — загрузка JSON.
* `api/data/ServerJsonDataRegistry.kt` — серверные JSON-реестры с доступом к registry lookup.
* `data/CobblemonDataProvider.kt` — регистрация и порядок загрузки десятков реестров.

Регистрируются, в частности: виды, дополнительные виды, формы и признаки форм, способности, приёмы, наборы приёмов, поведение, метки, покеболы, спавн-пулы, правила спавна, бои, диалоги, ископаемые, NPC, декс, косметика, стартовые данные, TM, ягоды, рецепты и др.

Фактические данные в `common/src/main/resources/data/cobblemon` включают, среди прочего:

* 11 каталогов поколений и 1025 JSON-файлов видов (результат listing: 1036 записей, из них 11 каталогов);
* 1591 JSON-файл в `spawn_pool_world`;
* отдельные каталоги `spawn_rules`, `spawn_detail_presets`, `moveset_builders`, `held_items`, `bag_items`, `dex_entries`, `dexes`, `pokedex`, `tags`, `loot_table`, `recipe`, `worldgen` и др.;
* JS-скрипты предметов сумки/удерживаемых предметов; основные определения приёмов и способностей находятся внутри боевого Showdown-архива.

Значит, значительная часть игрового баланса уже представлена данными, а не Kotlin-кодом. Эти данные нужно сохранить в неизменном виде и загрузить серверным загрузчиком.

### 1.3. Модель покемона

`common/src/main/kotlin/com/cobblemon/mod/common/pokemon/Pokemon.kt` содержит:

* UUID, вид, форму, уровень, опыт;
* IV, EV, характер, hyper training, characteristic;
* текущее здоровье, статус, дружбу, сытость, масштаб;
* способность, набор приёмов, отработанные приёмы;
* оригинального тренера, метки, косметику, покебол;
* состояние сущности (`Inactive`, `SentOut`, `Shouldered`);
* эволюционный прокси и прогресс;
* сериализацию через Mojang Codec/DFU;
* рассылку пакетов обновления при изменении полей.

`FormData` переопределяет базовые характеристики, типы, способности, приёмы, эволюции, дроп, размеры, поведение, riding-параметры, egg groups и т.д. Формы наследуют значения вида, если поле не задано явно.

Это ценная исходная логика, но класс смешивает домен и транспорт. В Paper-плагине его нужно разделить как минимум на:

1. неизменяемые/контролируемо изменяемые доменные данные;
2. сервис применения изменений и событий;
3. адаптер уведомления клиента;
4. адаптер сущности/визуала.

### 1.4. Характеристики и формулы

`CobblemonStatProvider.kt` задаёт точные формулы. Их необходимо перенести буквально:

```text
HP = floor(floor((2*base + IV + floor(EV/4) + 100) * level / 100) + 10)
```

Для Shedinja HP принудительно равен 1. Остальные характеристики:

```text
floor((2*base + IV + floor(EV/4)) * level / 100 + 5),
```

после чего применяется модификатор характера:

```kotlin
when (stat) {
    increasedStat -> floor(value * 1.1)
    decreasedStat -> floor(value * 0.9)
    else -> value
}
```

IV: диапазон `0..31`, максимум суммы 186. EV: одна характеристика до 252, сумма до 510. Максимальный уровень берётся из конфигурации. Объём вычислений невелик, но семантика округления и порядок операций критичны.

Опыт задаётся группами `erratic`, `fast`, `medium_fast`, `medium_slow`, `slow`, `fluctuating` в `api/pokemon/experience/ExperienceGroups.kt`; боевой опыт рассчитывается в `api/pokemon/experience/ExperienceCalculator.kt` (`StandardExperienceCalculator`) с множителями участия, OT, Lucky Egg, эволюции, дружбы и конфигурации.

### 1.5. Ловля

Ловля реализована в Kotlin в `pokeball/catching/calculators/*` и не зависит от боевого Showdown. Зарегистрированы калькуляторы поколений 1–9, `cobblemon` и отладочный `debug`. Основной `CobblemonCaptureCalculator` повторяет формулу Gen 9 с модификатором сложности Gen 8 и включает:

* гарантированную ловлю;
* модификатор мяча (`behavior` + `value`);
* штраф за уровень и состояние;
* бонус уровня `< 13`;
* статус (сон/заморозка 2.5, паралич/ожог/отравление 1.5);
* критическую ловлю по прогрессу декса;
* четыре проверки дрожания;
* Gen 1–9-калькуляторы и их особенности.

Интерфейсы `CaptureCalculator`, `CatchRateModifier`, `CriticalCaptureProvider`, `PokedexProgressCaptureMultiplierProvider`, `PokedexStatusCaptureInfluencer` — готовая граница для переноса. Зависимости от `LivingEntity`, `ServerPlayer`, `EmptyPokeBallEntity` и мира нужно заменить контекстом сервера/игрока, не меняя формулы.

### 1.6. Спавн

Система спавна находится в `api/spawning/*` и является полностью авторской: она не использует ванильный спавнер напрямую.

Ключевые этапы:

1. `SpawningZoneGenerator` строит зону/кандидаты.
2. `AreaSpawnablePositionResolver` и калькуляторы определяют позиции (`Grounded`, `Surface`, `Submerged`, `Seafloor`, `Lavafloor`, `Fishing`).
3. `SpawnPool` и условия (`conditions`, `anticonditions`, `compositeCondition`) проверяют биомы, свет, время, погоду, блоки, структуры, высоту, луну и т.д.
4. `SpawningInfluence` меняет веса и выбор ведра (инцесс, приманки, игрок, зона).
5. `FlatSelector`/`SpawningSelector` выбирает `SpawnAction`.
6. `SpawnAction` создаёт сущность/NPC/группу.

Точные веса, bucket-конфигурация и условия — часть баланса. Их нужно перенести, заменив только получение мира, чанков, биомов и сущностей на Paper-адаптеры. `SpawnablePosition` уже использует `ServerLevel`, `BlockPos`, `Biome`, `StructureManager`; серверная часть Paper может предоставить эти сведения, но не должна позволять движку напрямую мутировать мир из фонового потока.

### 1.7. Боевая система

В Kotlin находятся:

* `PokemonBattle`, `BattleSide`, `BattleActor`, `BattlePokemon`, `ActiveBattlePokemon`;
* `BattleRegistry`, `ChallengeManager`, `BattleFormat`;
* интерпретатор сообщений Showdown (`ShowdownInterpreter`) и десятки инструкций (`MoveInstruction`, `DamageInstruction`, `SwitchInstruction`, `FaintInstruction` и т.д.);
* ИИ (`RandomBattleAI`, `StrongBattleAI`).

Но сами расчёты урона, типов, способностей, приёмов, предметов, статусов, приоритетов и очерёдности ходов выполняет упакованный Showdown-скрипт. `GraalShowdownService` запускает JS в GraalVM и связывает его с Kotlin через `startBattle`, `send`, `getRegistryData`, `receiveData`. `SocketShowdownService` — альтернативный транспорт, но серверная часть этого socket-протокола в данном репозитории отсутствует.

Следствие: переносить нужно **интеграцию с Showdown и семантику интерпретации**, а не переписывать формулы урона на Kotlin. Иначе будет создана параллельная, менее точная боевая система.

### 1.8. Эволюция

Эволюции описаны в JSON вида/формы: `evolutions`, `preEvolution`, требования, результат, `consumeHeldItem`, `optional`. В Kotlin есть условия, прогресс, контроллеры (`LevelUpEvolution`, `ItemInteractionEvolution`, `TradeEvolution`, `BlockClickEvolution`, `PassiveEvolution`) и прокси. Это подходит для переноса: нужно сохранить условия и события, заменить проверки мира/игрока/предмета на Paper-контекст.

### 1.9. Разведение

В исходниках есть только данные и точки расширения:

* `eggGroups`, `eggCycles` у вида/формы;
* `EggGroup`;
* события `CollectEggEvent`, `HatchEggEvent`;
* статистика/advancement-хуки.

No `BreedingManager`, no расчёт наследования IV/природы/способности, no логика создания яйца и вылупления в `cobblemon-main` не обнаружены. Следовательно, переносить «оригинальную механику разведения» неоткуда. Её нельзя выдавать за уже существующую реализацию. В целевом проекте можно сохранить данные и события, а полноценное разведение считать новой функцией только после отдельного согласования.

### 1.10. Хранение

`PokemonStore` — абстрактный контейнер; `PartyStore`, `PlayerPartyStore`, `PCStore`, `PCBox`, `BottomlessStore` реализуют слоты, обмен, перемещение, резерв. `PokemonStoreManager` и фабрики отвечают за кэш, периодическое сохранение и отключение игрока.

Оригинал поддерживает `nbt`, `json` и `mongodb`. MongoDB-адаптеры используют `MongoClient`/`Document`; файловые адаптеры пишут JSON/NBT в каталог мира. В Paper-плагине остаётся только MySQL по требованию; контракты `PokemonStore` и формат полезной нагрузки можно сохранить, но адаптеры и планировщик должны быть заменены.

### 1.11. Ресурсы и визуал

В `common/src/main/resources` находятся:

* `assets/cobblemon/bedrock/pokemon/{models,animations,posers,resolvers}` — Bedrock geometry, анимации, позеры;
* `textures/pokemon`, `textures/poke_balls`, `textures/item`, `textures/block`, `textures/gui`, `textures/particle` и др.;
* звуки и `sounds.json`;
* локализации;
* `data/cobblemon/*` — данные;
* шейдеры и Bedrock-частицы.

Модель Charizard: `charizard.geo.json` — 1085 строк, `charizard.animation.json` — 38 060 строк. У моделей есть отдельные файлы `license`; например, лицензия Charizard содержит условия Creative Commons с запретом коммерческого использования (раздел 4(b)). Это нельзя игнорировать при сборке ресурспака.

Bedrock `.geo.json` и анимации не являются форматом ресурспака Java Edition. Для ванильного клиента их нужно конвертировать или использовать упрощённые представления. Клиент без мода не исполняет render controllers, произвольные скелетные анимации и Bedrock-частицы.

### 1.12. Сеть, команды, GUI

Сетевой слой (`net/messages/client`, `net/messages/server`, `net/serverhandling`, `net/clienthandling`) — это внутренний протокол мода. Клиента без Cobblemon он не обслуживает. Для Paper нужны:

* серверные события Bukkit/Paper;
* команды через Brigadier (`LifecycleEvents.COMMANDS`);
* интерфейсы через инвентари, Paper Dialog API и/или Adventure;
* собственные серверные события API для аддонов.

Командный слой содержит 74 записи, включая аргументы; большинство административных команд можно перенести на Brigadier, но клиентские редакторы поведения/моделей/камеры придётся убрать или заменить.

---

## 2. Что можно перенести почти напрямую

После замены Minecraft-типов на собственные value-типы (`Identifier`, `Text`, `Hitbox`, `PlayerRef`, `WorldRef`) почти без изменения алгоритмов переносятся:

1. `Stats`, `Stat`, `StatProvider`, `CobblemonStatProvider`, `Natures`, `Nature`, `IVs`, `EVs`, `PokemonStats`.
2. Формулы опыта (`ExperienceGroups`, `StandardExperienceCalculator`) и EV-калькулятор.
3. `CaptureContext`, `CatchRateModifier`, все `*CaptureCalculator`, `CriticalCaptureProvider`, `PokedexProgressCaptureMultiplierProvider`, `PokedexStatusCaptureInfluencer`.
4. Чистые части `PokemonProperties` (парсинг строки свойств, диапазоны, сериализация), если не тянуть Minecraft `ItemStack`/`Component` в ядро.
5. Модели данных видов/форм/эволюций/способностей/приёмов/дропа/спавна, при условии отделения `EntityDimensions`, `ResourceLocation`, `Item`, `Block` в идентификаторы и адаптеры.
6. `FlatSelector`, весовой выбор, `WeightMultiplier`, `TimeRange`, `MoonPhaseRange`, части условий спавна, не требующие мира.
7. `PokemonStore`, `PCStore`, `PartyStore`, `BottomlessStore` после отделения `ServerPlayer`, `RegistryAccess` и сетевых пакетов.
8. Ядро интерпретатора Showdown (`BattleMessage`, `InstructionSet`, инструкции), если заменить отправку пакетов и планировщик на порты.
9. Часть командных деревьев Brigadier и проверку прав.
10. Локализационные ключи и JSON-схемы данных.

Это не означает «скомпилируется без изменений»: почти везде импорты Minecraft надо заменить. Это означает «алгоритм и семантика сохраняются».

## 3. Что нужно адаптировать

1. `Species`/`FormData`/`Pokemon`: отделить домен от рендера, пакетов, `Component` и `EntityDimensions`.
2. `PokemonProperties`: парсинг и кодек сохранить, но `ItemStack`, `ResourceLocation`, `Component` вынести в адаптеры.
3. `PokemonSpecies`/`JsonDataRegistry`: заменить `ResourceManager` на серверный источник ресурсов, сохранив JSON-схему и Gson-адаптеры.
4. Спавн: заменить `ServerLevel`, `ChunkAccess`, `Biome`, `StructureManager`, `AABB` и `PokemonEntity` на порты мира и актора; `SpawningCondition` разделить на «чистое условие» и «условие, читающее мир».
5. `PokemonStore`/`PCStore`/`PartyStore`: убрать `ServerPlayer` и прямые packet-вызовы; добавить порт уведомлений и асинхронный репозиторий.
6. `Evolution`: заменить проверку мира/игрока/предмета на контекст Paper, сохранив требования и прогресс.
7. `ShowdownInterpreter`: оставить разбор сообщений, но заменить `runOnServer`, сетевые пакеты, визуальные вызовы и `Component` на порты.
8. Команды: перенести аргументы на Brigadier/Paper API; клиентские редакторы исключить из серверной сборки.
9. Звуки: сохранить `sounds.json` и ключи; воспроизведение через Paper/Adventure проверить для кастомных sound key.
10. События `CobblemonEvents`: сохранить смысл и порядок (pre/post, cancelable, priority), но реализовать собственный серверный event bus; нельзя тащить Fabric/NeoForge event API.

## 4. Что придётся переписать

1. Fabric/NeoForge bootstrap, регистрации, mixins, access wideners и Architectury Loom.
2. Всю сетевую модель мода: пакеты, сериализацию пакетов, клиентские обработчики, синхронизацию реестров.
3. Клиентские GUI/экраны/виджеты/ввод/камеру/рендер/частицы/анимации/меню/клавиши.
4. Регистрацию Minecraft-сущностей, блоков, предметов, block entity, menu, recipe, criteria, mob effects, sensors/memories/activity, worldgen/POI и структур.
5. `PokemonEntity`, `NPCEntity`, `EmptyPokeBallEntity`, `PokeRodFishingBobberEntity` и AI/Brain/riding на Bukkit/Paper-сущностях. Это не прямой подкласс Entity; серверная логика должна жить в `PokemonActor`, а визуал — в отдельных display-прокси.
6. Все хранилища: Mongo/JSON/NBT-адаптеры заменяются на MySQL + HikariCP; кэш и транзакции переписываются.
7. Ресурсную систему: один в один перенести Bedrock-рендер в vanilla resource pack невозможно; нужен конвертер/упрощённый visual tier.
8. Клиентский UI: вместо оригинальных экранов — инвентари, Paper Dialog API и Adventure.
9. Интеграции JEI/AppleSkin/ModMenu/LambDynamicLights/C2ME/debugutils — исключаются.
10. Сборочный слой Gradle: вместо Architectury Loom нужен Paperweight-userdev и обычная Kotlin-сборка плагина; при необходимости — отдельный NMS-модуль.

## 5. Что можно удалить из целевой сборки

Удалять можно только из целевой сборки/артефакта, не из `cobblemon-main`:

* `fabric/` и `neoforge/` после переноса нужных частей;
* все client-only экраны, рендереры, виджеты, ввод, камеру, Snowstorm-рендер, GUI-шейдеры;
* Fabric/NeoForge initializers, mixins, access widener, `fabric.mod.json`, `neoforge.mods.toml`;
* интеграции JEI/AppleSkin/ModMenu/LambDynamicLights/C2ME/debugutils;
* Mongo-драйверы, Mongo-адаптеры и файловые адаптеры из runtime-плагина;
* сетевые пакеты и обработчики мода после замены на серверные события;
* неиспользуемые worldgen/block/entity/item-регистрации после подтверждения, что соответствующие данные и механики не нужны серверу.

Нельзя удалять или исключать до отдельного аудита:

* `showdown.zip` и `showdown.json`;
* `data/cobblemon/species`, `spawn_pool_world`, `spawn_rules`, `dex*`, `moveset_builders`, `tms`, `abilities`-данные, `held_items`, `bag_items`, `tags`, рецепты/логические данные;
* `assets/cobblemon/bedrock/pokemon`, текстуры, звуки, локализации и **файлы лицензий моделей**;
* `LICENSE`, `HEADER`, MPL-заголовки;
* оригинальные формулы и условия эволюции/ловли/опыта/спавна.

## 6. Какие оригинальные ресурсы сохраняются

### 6.1. Серверная часть

В серверный JAR/данные включаются:

* JSON видов и форм;
* JSON спавн-пулов, правил и пресетов;
* боевые JS-архивы Showdown (как есть);
* данные способностей/приёмов/предметов/ягод/игр;
* JSON диалогов, NPC, декса, меток, рецептов, тегов;
* локализационные ключи для сообщений сервера;
* звуковые ключи и файлы, если серверный visual tier воспроизводит звук.

Делать 250-мегабайтный JAR из всех ассетов нецелесообразно. Ресурспак лучше собирать отдельным артефактом и раздавать по URL/хэшу; серверный JAR должен содержать только данные, нужные серверу.

### 6.2. Визуальная часть

Ресурспак может использовать:

* 2D-текстуры и спрайты;
* предметы/блоки с custom model data или актуальным компонентом `item_model`;
* модели предметов и блоков, в том числе Display-модели;
* частицы, звуки, шрифты, локализацию;
* ограниченные vanilla-шейдеры, если они реально загружаются клиентом.

В ресурспак нельзя автоматически превратить:

* произвольные Bedrock `.geo.json` с бедрок-координатами и десятками костей;
* произвольные Bedrock animation controllers и MoLang-анимации;
* Snowstorm/Bedrock-частицы один в один;
* рендер-контроллеры сущностей, подмена скелета LivingEntityRenderer, камеры riding;
* произвольную клиентскую логику GUI и ввода.

Модели можно конвертировать выборочно: статическая геометрия → набор Display-элементов/моделей; анимации → серверно управляемые transform-шаги с ограничением по количеству сущностей. Для 100+ одновременно видимых покемонов это быстро станет узким местом, поэтому нужны LOD, culling и лимиты.

## 7. Какие зависимости необходимо заменить

| Оригинал | Назначение | Замена/решение |
|---|---|---|
| Fabric Loader/API | события, регистрация, ресурсы, сеть | Paper API, Bukkit/Paper events, Paper resource pack API, `LifecycleEvents.COMMANDS` |
| NeoForge | регистрация, события, worldgen | исключить из целевой сборки |
| Architectury Loom | Common + platform | Paperweight-userdev только для нужных NMS-адаптеров; Kotlin JVM для ядра |
| Minecraft/Architectury mappings | NMS-классы | Paperweight Mojang-mapped 1.21.11; ядро не должно зависеть от NMS |
| `ResourceLocation` | идентификаторы | собственный `Identifier` в ядре; адаптер в Paper-слое |
| `Component` | текст | Adventure в Paper-слое; key/argument в ядре |
| `EntityDimensions`/`AABB` | размеры | собственный `Hitbox`/`Box`; адаптер в Paper-слое |
| Fabric/NeoForge networking | синхронизация | Bukkit events + server-only visual adapter; кастомные пакеты только для опционального будущего клиента |
| MongoDB (`mongodb-driver-*`) | хранение | MySQL Connector/J + HikariCP; prepared statements, transactions |
| GameRule/Advancement/Criteria API | прогресс/правила | Paper API/собственные серверные правила и достижения, где применимо |
| Fabric/NeoForge permissions | права | Bukkit permissions/LuckPerms-compatible nodes |
| JEI/AppleSkin/ModMenu/LambDynamicLights/C2ME/debugutils | клиентские интеграции | удалить |
| `oshi` import в `GraalShowdownUnbundler` | случайный импорт | удалить, если не используется |
| GraalJS/Truffle/ICU4J | Showdown | сохранить, но изолировать в модуле `showdown`, проверить на Paper/JDK 21 |
| MoLang `molang-1.1.21.jar` | MoLang-выражения, riding, поведение, action effects | сохранить до аудита лицензии; изолировать; не тащить в чистые формулы stats/capture |
| Gson | JSON | сохранить, не дублировать; в ядре можно использовать Gson или собственный JSON-адаптер |
| JUnit/MockK/Mockito | тесты | сохранить; добавить MySQL integration tests в CI |

## 8. Технические ограничения Paper 1.21.11

1. **Нет загрузчика модов.** Fabric/NeoForge регистрации, mixins, access wideners и события не работают. Paper API даёт Bukkit/Paper API, Brigadier, Adventure, Paper Dialog API, Display API, resource pack API и ограниченный доступ через Paperweight к серверным внутренностям.
2. **Нет стабильной регистрации произвольных EntityType/Block/Item через Bukkit.** Официальный `RegistryEvents` Paper 1.21.11 содержит, например, `DAMAGE_TYPE`, `ENCHANTMENT`, `DIALOG`, варианты мобов, но не `ENTITY_TYPE`, `BLOCK`, `ITEM`. Регистрация через NMS/рефлексию возможна только как внутренний, версионно-хрупкий путь и не должна быть основой первой версии.
3. **Нет клиентского мода.** Клиент не исполняет Cobblemon-код, не загружает Bedrock-модели и не знает внутренние пакеты. Видимая часть ограничена ресурспаком и ванильными сущностями/частицами/интерфейсами.
4. **Display entities появились в 1.19.4.** Для заявленного диапазона ViaVersion 1.16.5–1.21.11 клиенты 1.16.5–1.19.3 не смогут увидеть Display/Interaction-сущности. Для них нужен отдельный legacy-tier: частицы, звуки, actionbar/бот-сообщения, инвентарные спрайты; полноценная 3D-модель невозможна.
5. **Ресурспак не исполняет логику.** Он не умеет менять модель по произвольному состоянию без серверного обновления item stack/model data, не проигрывает Bedrock animation controllers и не поддерживает произвольные GUI-экраны.
6. **ViaVersion/ViaBackwards переводят протокол, но не ресурспак и не клиентские возможности.** Для 1.16.5, 1.20.1, 1.21.4, 1.21.11 нужны отдельные варианты RP с корректным pack format/overlay и проверкой реального отображения. Нельзя обещать полную совместимость до тестов на каждом протоколе.
7. **Showdown — тяжёлый JS runtime.** GraalJS/Truffle большой, чувствителен к classloader/модулям, требует отдельного потока и контролируемого доступа. Боевые ошибки не должны ронять основной поток сервера. Нужны таймауты, изоляция, логи и интеграционный тест на Paper.
8. **MySQL нельзя вызывать из main thread.** Все запросы — через асинхронный executor/HikariCP. Мир и Bukkit API, наоборот, изменяются только в основном потоке. Нужен явный переход между потоками.
9. **Производительность визуала.** Один покемон, разложенный на десятки Display-сущностей, умножает количество сущностей и пакетов. Нужны лимиты на игрока/чанк, culling, LOD, запрет тяжелых вычислений каждый тик и профилирование.
10. **Версия исходников 1.21.1 отличается от 1.21.11.** NMS-сигнатуры, реестры, codecs, `ResourceLocation`, chunk API и item components менялись. Даже «серверные» классы `Pokemon`/`PokemonSpecies` нельзя считать совместимыми без компиляции и тестов на 1.21.11.
11. **Лицензии.** Исходный код MPL-2.0; часть моделей имеет отдельные Creative Commons-лицензии с ограничениями; лицензия `showdown.zip` и Molang JAR требует проверки. Нельзя перепаковать все ассеты под одной лицензией без аудита.

## 9. Как сохранить оригинальную игровую логику

Правило: **копируем алгоритм с сохранением исходной семантики, а не пишем «по мотивам»**.

Практическая схема:

1. Для каждой подсистемы создаётся таблица «оригинальный файл → целевой класс → тест-вектор → статус».
2. Формулы stats/capture/exp переносятся дословно с сохранением округления, порядка операций, границ и special cases.
3. JSON-схема, имена полей, значения по умолчанию и ID (`cobblemon:charizard`, `cobblemon:heavy_ball`) сохраняются. Внутренние Kotlin-имена можно менять только с адаптером.
4. Боевые расчёты не переписываются: исходный `showdown.zip` остаётся источником правил. Kotlin-код только передаёт выбор, интерпретирует сообщения и применяет результаты к домену.
5. Спавн сохраняет все условия, веса, bucket-веса, множители и порядок выбора. Меняется только адаптер мира.
6. Эволюция сохраняет требования, результат, расход предмета и события.
7. Для каждого переноса пишется parity-тест на одинаковых входах. Если поведение изменилось, тест фиксирует объяснённое отклонение, а не подгоняется под новый результат.
8. Оригинальный код остаётся в `cobblemon-main` как эталон; изменения в нём не нужны.

## 10. Какую архитектуру Kotlin-плагина следует построить

Рекомендуемая многомодульная Gradle-сборка:

```text
cobblemon-paper/
├── build.gradle.kts
├── settings.gradle.kts
├── gradle/libs.versions.toml
├── engine/          # домен, данные, формулы, capture, evolution, spawning, battle model, порты
├── showdown/         # GraalJS + распакованный Showdown + интерпретаторы
├── storage-mysql/    # HikariCP, MySQL, schema/migrations, repositories
├── visual/           # Paper Display/Interaction, resource pack client, tiers
└── plugin/           # Paper bootstrap, команды, listeners, config, permissions, API/интеграции
```

Границы:

* `engine` не импортирует `org.bukkit.*` и `net.minecraft.*`. Это проверяется правилом сборки/CI.
* `showdown` не знает Paper и Bukkit; получает события через порты.
* `storage-mysql` реализует порты `engine`, не содержит игровых формул.
* `visual` знает Paper API, но не владеет состоянием покемона.
* `plugin` связывает всё, регистрирует команды/события и управляет потоками.

Основные потоки:

```text
Bukkit/Paper event -> adapter -> engine use case -> storage repo (async) -> MySQL
                                      |
                                      +-> battle port -> Showdown (отдельный поток)
                                      |
                                      +-> visual port -> Display/частицы/звук (main thread)
```

Для сущностей покемонов: доменный `PokemonActor` хранит игровую логику (позиция, движение, ИИ, состояние, бой), Paper-слой хранит физического представителя (Interaction/Display/marker) только как проекцию. Визуал обновляется с частотой, достаточной для клиента, а не каждый тик для каждой кости. При отсутствии Display (старые клиенты) включается legacy-tier без 3D-модели.

Для хранения: таблицы `players`, `pokemon`, `stores`, `store_slots`, `player_data`, `player_pokedex`, `player_tm_moves`, `battle_snapshots` (если нужно) и `schema_migrations`. Полезная нагрузка покемона/стора хранится как канонический JSON в `JSON`-колонке с версией; индексы — по UUID/owner/type/slot. Запись стора — транзакция с проверкой версии; чтение и запись — только вне main thread; результат публикуется в main thread через scheduler.

Целевая структура подробно описана в `ARCHITECTURE.md`, порядок работ — в `MIGRATION_PLAN.md`, зависимости — в `DEPENDENCY_MAP.md`, ресурсы — в `RESOURCE_MAP.md`, исключения — в `REMOVAL_PLAN.md`.

## 11. Ответы на десять вопросов первого этапа

1. **Как устроен оригинальный Cobblemon.** Это Architectury-мод из `common`, `fabric`, `neoforge`; `common` содержит и домен, и клиент; данные — JSON-реестры; бой — GraalJS + упакованный Showdown; хранение — NBT/JSON/Mongo; рендер — собственный Bedrock/Blockbench-слой.
2. **Что можно перенести почти напрямую.** Формулы stats/опыта/capture, условия и веса спавна, модели данных, evolution conditions, ядро интерпретатора Showdown, контракты хранилищ, чистые утилиты и часть команд.
3. **Что нужно адаптировать.** `Species`/`Pokemon`/`FormData`, JSON-реестры, спавн-условия, эволюционные проверки, Showdown-интерпретатор, команды, события, звуки, API данных.
4. **Что придётся переписать.** Платформенный bootstrap, сеть, клиентский рендер/GUI, Minecraft-сущности/блоки/предметы, `PokemonEntity`-логику в серверных акторах, хранилище под MySQL, resource-pack visual tier, интеграции.
5. **Что можно удалить.** Client-only код, Fabric/NeoForge, mixins, access wideners, Mongo и файловые адаптеры в целевом runtime, клиентские интеграции, сетевые пакеты после замены. Только из целевой сборки, не из эталонного репозитория.
6. **Какие ресурсы сохранить.** Все JSON видов/форм/спавна/боя/предметов/способностей, Showdown-архив, текстуры/модели/анимации/звуки/локализации как исходные артефакты, все файлы лицензий и уведомления об авторстве.
7. **Какие зависимости заменить.** Fabric/NeoForge/Architectury — на Paper API/Paperweight; Minecraft-типы в ядре — на собственные value-типы; Mongo — на MySQL Connector/J + HikariCP; JEI/AppleSkin/ModMenu/LambDynamicLights/C2ME — удалить.
8. **Какие будут ограничения.** Нет клиентского мода; RP не умеет Bedrock-рендер; старые клиенты не имеют Display; нет стабильной регистрации кастомных EntityType/Block/Item; Showdown тяжёлый и требует изоляции; MySQL только асинхронно; визуал ограничен производительностью; лицензии требуют аудита.
9. **Как сохранить логику.** Переносить алгоритмы дословно, сохранять JSON-схемы/ID/условия/веса, не переписывать боевые формулы, использовать Showdown как источник истины, писать parity-тесты и хранить эталонный `cobblemon-main`.
10. **Какую архитектуру строить.** Многомодульный Kotlin-проект: чистое `engine`, отдельные `showdown`, `storage-mysql`, `visual`, связующий `plugin`; engine не знает Paper; визуал и хранилище подключаются через порты; main-thread только для Bukkit/мира, JDBC асинхронно, Showdown в своём потоке.

## 12. Рекомендуемое решение

Для первой рабочей версии не следует пытаться воспроизвести все клиентские возможности Cobblemon. Разумный порядок:

1. сохранить и загрузить оригинальные данные видов/форм/способностей/приёмов/спавна;
2. перенести чистые формулы stats, capture, exp и эволюцию;
3. поднять Paper-плагин с командами, правами, конфигурацией и MySQL-хранилищем;
4. подключить Showdown без переписывания боевых расчётов;
5. обеспечить серверный спавн, сохранение/загрузку, декс и API;
6. затем добавить визуальный tier: современный Display-режим, legacy-режим и ресурспак;
7. только после этого расширять блоки/предметы/riding и другие клиентские механики.

Главный технический вывод: Cobblemon можно использовать как источник кода и данных для Paper-плагина, но не как готовую библиотеку для прямой сборки. Успех зависит от строгого разделения `engine` и Paper-слоя, сохранения Showdown как боевого runtime и честного ограничения визуальных ожиданий для ванильных клиентов.
