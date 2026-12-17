# Карта зависимостей Cobblemon и целевого Paper-плагина

Пути к исходникам ниже даны относительно корня рабочей области (`cobblemon-main/...`).

## 1. Основные зависимости исходного проекта

| Зависимость | Где используется | Зачем | Целевое решение |
|---|---|---|---|
| Kotlin `2.2.20` | `common`, `fabric`, `neoforge`, build-logic | язык проекта | сохранить Kotlin; зафиксировать совместимую с Paper/JDK 21 версию |
| Java 21 | `cobblemon.base-conventions` | toolchain, Minecraft 1.21.1 | сохранить JDK 21. Paperweight/Paper API должны быть зафиксированы под 1.21.11 |
| Gradle + Kotlin DSL | `settings.gradle.kts`, все `build.gradle.kts` | сборка | сохранить Gradle Kotlin DSL; заменить Architectury Loom-слои |
| Architectury Loom `1.11-SNAPSHOT` | `build-logic`, `common`, платформы | Minecraft mappings, общий код, remap | удалить из целевой сборки; Paperweight-userdev только для NMS-адаптера при необходимости |
| Architectury Plugin `3.4-SNAPSHOT` | `common` | общий модуль Fabric/NeoForge | удалить |
| Fabric Loader `0.17.2` | `common`, `fabric` | загрузка/события Fabric | удалить |
| Fabric API `0.116.6+1.21.1` | `fabric` | события, реестры, пакеты, ресурсы | заменить Paper/Bukkit API |
| Fabric Language Kotlin `1.13.6+kotlin.2.2.20` | `fabric` | Kotlin runtime Fabric | заменить собственным shading Kotlin runtime |
| NeoForge `21.1.195` | `neoforge` | загрузка/события/реестры | удалить |
| Kotlin for Forge `5.10.0` | `neoforge` | Kotlin runtime NeoForge | удалить |
| Parchment `2024.07.28@zip` | `build-logic` | parameter mappings 1.21.1 | заменить mappings Paper 1.21.11 или не использовать в engine |
| Mojang mappings | mappings Minecraft | имена NMS | Paperweight userdev Mojang-mapped server 1.21.11 |
| `com.bedrockk.molang:1.1.21` | `common`, локальный `deps/local` | MoLang runtime для поведения/riding/action effects | сохранить как изолированную зависимость после аудита лицензии; не смешивать с engine-математикой |
| Gson | data registries, config, network, storage | JSON | сохранить; не дублировать другим JSON-парсером без причины |
| `com.mojang.serialization` (DFU) | `Pokemon`, datafixer, codecs | Codec/DataResult/NbtOps/JsonOps | можно сохранить как отдельную библиотеку; в engine заменить Minecraft-зависимые NbtOps/RegistryOps на адаптеры |
| Netty/ByteBuf/StreamCodec | `net`, `Pokemon`, storage | сеть и сериализация | удалить из engine; сетевые пакеты не нужны для ванильного клиента |
| GraalVM JS/Truffle `22.3.0` | `battles/runner/graal`, `common` | запуск Showdown JS | сохранить в модуле `showdown`; проверить на Paper/JDK 21 и изолировать classloader |
| Graal SDK/Regex/Truffle | Graal runtime | зависимости JS | сохранить только вместе с Graal-модулем |
| ICU4J `71.1` | Showdown/JS | Unicode/интернационализация | сохранить, если нужен Showdown |
| MongoDB driver `4.10.2` | storage, player data | альтернативное хранение | удалить из целевой сборки; заменить MySQL Connector/J + HikariCP |
| HikariCP | сейчас нет | пул соединений | добавить в `storage-mysql` по требованию |
| MySQL Connector/J | сейчас нет | JDBC к MySQL | добавить в `storage-mysql`; драйвер не должен попадать в engine |
| JUnit 5 `5.11.4`, JUnit Params, Mockito `5.14.2`, MockK `1.13.14`, ClassGraph | `common` test | unit tests | сохранить/перенести тестовую инфраструктуру; добавить integration tests MySQL |
| JEI API | `common` compileOnly, `fabric` runtime | клиентская интеграция рецептов | удалить |
| AppleSkin API | `common`, платформы | клиентская HUD-интеграция | удалить |
| LambDynamicLights API | `common` | клиентское освещение | удалить |
| ModMenu | `fabric` | клиентское меню модов | удалить |
| C2ME | `fabric`/`neoforge` runtimeOnly | клиент/серверный чанк-оптимизатор, не API плагина | удалить |
| debugutils | dev runtime | отладка | удалить |
| OSHI | импорт в `GraalShowdownUnbundler` | случайная зависимость в коде | удалить, если не используется; проверить компиляцией |
| Fabric/NeoForge permissions | платформы | права мода | заменить Bukkit permissions; LuckPerms не обязателен |
| Paper API `1.21.11-R0.1-SNAPSHOT` | сейчас нет | Bukkit/Paper API | добавить; зафиксировать конкретный timestamp-сборку в lock/versions |
| Paperweight-userdev | сейчас нет | NMS/Mojang-mapped server internals | подключать только для необходимого NMS-адаптера; не делать основой engine |
| ViaVersion API | сейчас нет | определение версии/протокола клиента | compileOnly/optional integration, softdepend |
| ViaBackwards | сейчас нет | протокольный перевод старых клиентов | softdepend; не считать средством ресурспака |
| Adventure API | сейчас нет | текст/сообщения/интерфейсы | входит в Paper API; использовать в Paper-слое |
| Resource pack API | сейчас нет | выдача RP клиенту | Paper API + отдельные pack-артефакты |

## 2. Где именно возникают зависимости от Fabric/NeoForge/Minecraft

### 2.1. Платформенные API

* `fabric/src/main/kotlin/com/cobblemon/mod/fabric/CobblemonFabric.kt` — события жизненного цикла, регистрации, реестры, builtin packs, команды, сеть.
* `neoforge/src/main/kotlin/com/cobblemon/mod/neoforge/CobblemonNeoForge.kt` — те же обязанности на NeoForge, плюс worldgen/biome modifiers, enumextensions, resource reload.
* `common/src/main/kotlin/com/cobblemon/mod/common/Cobblemon.kt` — центральный singleton, который сам знает и о сервере, и о клиенте; содержит `Minecraft.getInstance()`, `ServerPlayer`, пакеты, звуки, серверные события и хранение.
* `common/src/main/kotlin/com/cobblemon/mod/common/CobblemonImplementation.kt` — интерфейс платформы с `ModAPI`, `NetworkManager`, регистрацией сущностей/блоков/предметов/рецептов/мира.

Эти классы не переносятся в engine; их заменяют `PaperBootstrap`, `PaperNetworkAdapter`, `PaperRegistryAdapter`, `PaperScheduler`.

### 2.2. Minecraft-типы, которые встречаются даже в «серверных» классах

| Тип/пакет | Пример | Как обойти |
|---|---|---|
| `net.minecraft.resources.ResourceLocation` | `Species`, `Pokemon`, `PokemonProperties`, data registries, storage | `engine.Identifier`; конвертация на границе Paper |
| `net.minecraft.network.chat.Component` | `Stats`, `Natures`, `Species`, `Pokemon`, команды | `engine.Text`/translation key; Adventure только в Paper-слое |
| `net.minecraft.world.entity.EntityDimensions` / `AABB` | `Species.hitbox`, спавн | `engine.Hitbox`/`Box`; адаптер Paper |
| `net.minecraft.nbt.CompoundTag`, `NbtOps` | `Pokemon`, `PokemonStore`, `Ability` | канонический JSON/собственный codec; импорт NBT отдельным адаптером |
| `net.minecraft.core.RegistryAccess`, `HolderLookup.Provider` | `ServerJsonDataRegistry`, `PokemonStore`, сериализация | `engine.DataLookup`; адаптер Paper/данных |
| `net.minecraft.server.level.ServerLevel` | спавн, эволюция, способности, `PokemonEntity` | `WorldPort`/`SpawnEnvironment`; Paper-адаптер только в main thread |
| `net.minecraft.server.level.ServerPlayer` | ловля, хранение, эволюция, команды | `PlayerRef`/`PlayerPort` |
| `net.minecraft.world.item.ItemStack` | held items, `Pokemon`, крафт | `engine.ItemRef`/`ItemStackSnapshot`; Paper `ItemStack` только в адаптере |
| `net.minecraft.world.level.biome.Biome`/`Block`/`Fluid`/`Structure` | условия спавна, требования | `engine.registry refs`; Paper-адаптер |
| `net.minecraft.world.entity.LivingEntity` | capture calculator, `PokemonEntity` | `CaptureActor`/`WorldActor`; не тащить Minecraft entity в engine |
| `net.minecraft.network.codec.StreamCodec` | `Pokemon`, `IVs`, `EVs`, сетевые пакеты | удалить из engine; хранить JSON/собственный codec |
| `net.minecraft.client.*` | `Pokemon` (`Minecraft.getInstance()`), `client/render`, `client/gui`, `client/battle` | удалить из серверной сборки; visual/legacy adapters |

Число файлов только с импортами `net.minecraft.client.*`, `fabric`, `neoforge`, `architectury`, `graal`, `molang` велико: поиск по `common/src/main/kotlin` вернул более 215 совпадений и остановился на 100 файлах. Это подтверждает, что разделение нужно делать по границам, а не переносить `common` целиком.

## 3. Зависимости подсистем

| Подсистема | Fabric/NeoForge/Minecraft-зависимость | Можно ли оставить | Что делать |
|---|---|---|---|
| Data registries | `ResourceManager`, `PackType`, `ServerPlayer` для sync | нет напрямую | сохранить JSON-схему/Gson-адаптеры; заменить источник ресурсов и sync на Paper-события |
| Species/FormData | `Component`, `ResourceLocation`, `EntityDimensions`, `ItemPredicate`, `Biome` | частично | вынести value-типы; адаптеры для Paper-реестров |
| Pokemon | `ServerPlayer`, `ServerLevel`, `ItemStack`, `Component`, пакеты, `Minecraft` | нет | разделить на `Pokemon` (engine), `PokemonNotifier` (port), `PaperPokemonView` |
| Stats | `Component`, `ResourceLocation`, `RegistryFriendlyByteBuf` | почти да | сохранить формулы; заменить типы и codec |
| Capture | `LivingEntity`, `ServerPlayer`, `EmptyPokeBallEntity`, `PokemonEntity`, мир/статусы | алгоритмы — да | сохранить формулы; заменить контекст и эффекты на порты |
| Spawning | `ServerLevel`, `ChunkAccess`, `Biome`, `StructureManager`, `AABB`, `PokemonEntity` | правила — да | порты `SpawnWorld`, `SpawnPosition`; main-thread адаптер; выбор сохранить |
| Evolution | `ServerPlayer`, мир, блоки, предметы | логика — да | сохранить требования/прогресс; порты взаимодействия |
| Experience | почти чистая математика + config | да | перенести почти дословно |
| Moves/Abilities | `ResourceLocation`, `Component`, Showdown-архив, `EvaluateRequirement` | данные — да | оставить JSON/Showdown; заменить runtime-обёртки |
| Breeding | данных нет, только eggGroups/events | данных — да | не выдумывать механику; сохранить данные/события |
| Storage | `ServerPlayer`, `RegistryAccess`, packet-вызовы, Mongo/JSON/NBT | контракты — да | MySQL repository + async cache; игровые инварианты сохранить |
| Battle | `ShowdownService`, Graal, `ServerPlayer`/пакеты в actor | интерпретатор — да | сохранить Showdown и сообщения; заменить транспорт/планировщик |
| Riding/Entity AI | Minecraft `LivingEntity`, `Brain`, `MemoryModuleType`, `Sensor`, `PathNavigation`, `ServerLevel` | нет напрямую | переписать в `PokemonActor` + Paper-адаптеры; поведенческие данные сохранить |
| Blocks/BlockEntities | Minecraft block/block entity/menu/recipe | нет напрямую | перенести только нужные механики на Paper/display/инвентари; не регистрировать десятки кастомных блоков через Bukkit |
| Client render | `net.minecraft.client`, PoseStack, RenderType, ModelPart, RenderSystem | нет | удалить из runtime; оставить данные для resource-pack visual tier |
| Network | Fabric/NeoForge channel/packet API | нет | заменить на Bukkit events/Adventure; кастомные пакеты не отправлять ванильному клиенту |
| Commands | Brigadier + Minecraft arguments + Fabric/NeoForge регистрация | частично | Brigadier Paper, `LifecycleEvents.COMMANDS`, adapter аргументов |
| Integrations | Fabric/NeoForge mod APIs | нет | удалить; при необходимости ViaVersion/LuckPerms через мягкие адаптеры |

## 4. Зависимости и лицензии

| Компонент | Лицензия/статус | Действие |
|---|---|---|
| Kotlin-код Cobblemon | MPL-2.0 (`LICENSE`, `HEADER`) | сохранять заголовки и уведомления; изменённые файлы не закрывать проприетарной лицензией |
| Bedrock-модели/анимации | персональные файлы `license` внутри каталогов моделей; в Charizard обнаружена Creative Commons-лицензия с запретом коммерческого использования (раздел 4(b)) | сохранять каждый license-файл; аудит каждой модели перед распространением RP; не считать все ассеты MPL |
| Звуки/текстуры | отдельные файлы/происхождение не проверены | провести инвентаризацию перед публикацией; сохранять атрибуцию |
| `showdown.zip` | архив не исследован; метаданные версии `19` | не перепаковывать и не распространять до аудита лицензии; сохранить неизменным |
| `molang-1.1.21.jar` | локальный JAR в `deps/local`; лицензия не проверена | проверить лицензию и возможность включения; не считать его MPL-зависимостью |
| Graal/Truffle/ICU4J | внешние библиотеки | включить license-отчёт в релиз; сохранить уведомления |
| Gson | внешняя библиотека | сохранить уведомление; не менять API без причины |

## 5. Правила зависимостей для сборки

1. `engine` не имеет зависимостей на Paper/Bukkit/NMS.
2. `storage-mysql` не имеет зависимостей на Paper/Bukkit/NMS.
3. `showdown` не имеет зависимостей на Paper/Bukkit/NMS.
4. `visual` может зависеть от Paper API, но не от `storage-mysql`.
5. `plugin` — единственный модуль, который регистрирует listeners и команды.
6. Никаких `fabric.mod.json`, `neoforge.mods.toml`, Architectury, mixins, access wideners в целевом артефакте.
7. NMS/Paperweight — только в изолированном пакете `paper.nms`; каждое обращение к NMS имеет комментарий, почему нельзя через Paper API.
8. ViaVersion API не попадает в engine; интеграция опциональна.
9. Все внешние библиотеки, которые шейдятся в JAR, проверяются на лицензию и relocation.
10. В CI публикуется список зависимостей и их лицензий.
