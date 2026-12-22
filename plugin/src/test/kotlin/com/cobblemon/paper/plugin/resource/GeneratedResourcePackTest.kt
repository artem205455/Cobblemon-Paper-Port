package com.cobblemon.paper.plugin.resource

import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.visual.SnowstormParticles
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.zip.ZipFile

class GeneratedResourcePackTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `generated pack includes original models textures sounds and binds item models`() {
        assertTrue(GeneratedResourcePack.hasOriginalAssets(), "original Cobblemon assets must be copied at build time")
        val output = tempDir.resolve("pack.zip")
        val pack = GeneratedResourcePack.generateForItems(
            output,
            listOf("tm_thunderbolt", "cheri_berry", "helix_fossil", "poke_rod", "potion"),
            listOf("pc", "tm_machine", "campfire_pot", "saccharine_leaves"),
        )
        assertEquals(5, pack.items.size)
        assertTrue(Files.isRegularFile(output))
        assertEquals(40, pack.sha1.length)
        assertTrue(pack.fileCount > 100)

        ZipFile(output.toFile()).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertEquals(pack.fileCount, names.size)
            assertTrue("pack.mcmeta" in names)
            assertTrue("COBBLEMON_PAPER_PORT_NOTICE.txt" in names)
            assertTrue("assets/cobblemon/models/item/tm/electric_tm.json" in names)
            assertTrue("assets/cobblemon/textures/item/tms/electric_tm.png" in names)
            assertTrue("assets/cobblemon/models/item/cheri_berry.json" in names)
            assertTrue("assets/cobblemon/textures/item/berries/cheri_berry.png" in names)
            assertTrue("assets/minecraft/atlases/items.json" in names)
            val itemAtlas = zip.getInputStream(
                zip.getEntry("assets/minecraft/atlases/items.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(itemAtlas.contains("\"source\": \"pokemon\""))
            assertTrue(itemAtlas.contains("\"source\": \"npcs\""))
            assertTrue("assets/cobblemon/models/item/poke_ball.json" in names)
            assertTrue("assets/cobblemon/textures/item/poke_balls/poke_ball.png" in names)
            val collectIds = GeneratedResourcePack.collectItemIds()
            assertTrue("poke_ball" in collectIds)
            assertTrue("great_ball" in collectIds)
            assertTrue("assets/cobblemon/sounds.json" in names)
            assertTrue("assets/cobblemon/sounds/use_item.ogg" in names)
            assertTrue("assets/cobblemon/sounds/ride/loop/wind_loop_stereo.ogg" in names)
            assertTrue("assets/cobblemon/models/block/pc.json" in names)
            assertTrue("assets/cobblemon/models/block/tm_machine.json" in names)
            assertTrue("assets/cobblemon/textures/pokemon/0025_pikachu/pikachu.png" in names)
            assertFalse(
                "assets/cobblemon/bedrock/pokemon/models/0025_pikachu/pikachu_male.geo.json" in names,
                "Raw bedrock geometry should only be converted, not shipped in the pack",
            )
            assertTrue("assets/cobblemonpaper/items/poke_pikachu_male.json" in names)
            assertTrue("assets/cobblemonpaper/items/poke_pikachu_female.json" in names)
            assertTrue("assets/cobblemonpaper/items/poke_pikachu_male__shiny.json" in names)
            val pokemonModel = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/models/poke/pikachu_male.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(pokemonModel.contains("\"elements\""))
            assertTrue(pokemonModel.contains("cobblemon:pokemon/0025_pikachu/pikachu"))
            assertTrue(pokemonModel.contains("\"north\""))
            val shinyModel = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/models/poke/pikachu_male__shiny.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(shinyModel.contains("pikachu_shiny"))
            val pikachuMale = PokemonModels.modelFor(
                "pikachu", "Normal", emptySet(), Gender.MALE, shiny = false,
            )
            assertEquals("poke_pikachu_male", pikachuMale?.definitionKey)
            assertTrue((pikachuMale?.height ?: 0.0) > 1.0)
            assertEquals(
                "poke_pikachu_female",
                PokemonModels.modelFor(
                    "pikachu", "Normal", emptySet(), Gender.FEMALE, shiny = false,
                )?.definitionKey,
            )
            assertEquals(
                "poke_pikachu_male__shiny",
                PokemonModels.modelFor(
                    "pikachu", "Normal", emptySet(), Gender.MALE, shiny = true,
                )?.definitionKey,
            )
            assertTrue(
                PokemonModels.modelFor(
                    "missingno", "Normal", emptySet(), Gender.MALE, shiny = false,
                ) == null,
            )
            val partner = PokemonModels.modelFor(
                "pikachu", "Partner", setOf("partner-cap"), Gender.MALE, shiny = false,
            )
            assertTrue(partner?.definitionKey?.contains("cap_partner") == true, "Partner form model: $partner")
            assertTrue("assets/cobblemonpaper/items/${partner?.definitionKey}.json" in names)
            assertTrue("assets/cobblemonpaper/models/${partner?.modelPath}.json" in names)
            val gmax = PokemonModels.modelFor(
                "pikachu", "Gmax", setOf("gmax"), Gender.MALE, shiny = false,
            )
            assertTrue(gmax?.definitionKey?.contains("gigantamax") == true, "Gmax form model: $gmax")
            assertTrue("assets/cobblemonpaper/items/${gmax?.definitionKey}.json" in names)
            assertTrue("assets/cobblemon/textures/npcs/standard/trainer.png" in names)
            assertTrue("assets/cobblemonpaper/models/npc/trainer.json" in names)
            assertTrue("assets/cobblemonpaper/items/npc_trainer.json" in names)
            assertEquals("npc_trainer", PokemonModels.npcDefinitionKey("standard"))
            assertEquals("npc_sacchi", PokemonModels.npcDefinitionKey("cobblemon:sacchi"))

            val tmDefinition = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/items/tm_thunderbolt.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(tmDefinition.contains("minecraft:model"))
            assertTrue(tmDefinition.contains("cobblemon:item/tm/electric_tm"))
            assertTrue(zip.getEntry("assets/cobblemonpaper/models/item/tm_thunderbolt.json") == null)

            val berryDefinition = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/items/cheri_berry.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(berryDefinition.contains("cobblemon:item/cheri_berry"))
            assertTrue(zip.getEntry("assets/cobblemonpaper/textures/item/cheri_berry.png") == null)

            val slowpokeRig = PokemonModels.rigFor(
                "slowpoke", "Normal", emptySet(), Gender.GENDERLESS, shiny = false,
            )
            assertTrue(slowpokeRig != null, "Slowpoke must have an original bone rig")
            val slowpokeBoneNames = slowpokeRig!!.bones.map { it.name }.toSet()
            assertTrue(
                slowpokeRig.bones.any { it.parent != null && it.parent in slowpokeBoneNames },
                "rig must preserve the original bone parent hierarchy",
            )
            assertTrue(
                slowpokeRig.bones.all { it.pivot.size == 3 && it.rotation.size == 3 },
                "rig bones must keep 3-axis bind pivots and rotations",
            )
            val rigBones = slowpokeRig.bones.filter { it.itemKey != null }
            assertTrue(rigBones.size >= 3, "Slowpoke rig must expose original cube bones: $rigBones")
            for (bone in rigBones) {
                val key = bone.itemKey!!
                assertTrue("assets/cobblemonpaper/items/$key.json" in names, "missing bone definition $key")
                val modelPath = "assets/cobblemonpaper/models/poke/${key.removePrefix("poke_")}.json"
                assertTrue(modelPath in names, "missing bone model $modelPath")
                val boneModel = zip.getInputStream(zip.getEntry(modelPath))
                    .readBytes().toString(Charsets.UTF_8)
                assertTrue(boneModel.contains("\"elements\""), "empty bone model $modelPath")
                assertTrue(boneModel.contains("cobblemon:pokemon/0079_slowpoke/slowpoke"))
            }
            val loaded = PokemonAnimations.load(
                "slowpoke", "Normal", emptySet(), Gender.GENDERLESS, shiny = false,
            )
            assertTrue(loaded != null, "original Slowpoke poser and clips must load from the JAR")
            assertTrue("animation.slowpoke.ground_idle" in loaded!!.clips)
            assertTrue("animation.slowpoke.ground_walk" in loaded.clips)
            assertTrue("animation.slowpoke.sleep" in loaded.clips)

            val rigChecks = listOf(
                PokemonModels.rigFor("pikachu", "Normal", emptySet(), Gender.MALE, shiny = false),
                PokemonModels.rigFor("pikachu", "Normal", emptySet(), Gender.MALE, shiny = true),
                PokemonModels.rigFor("pikachu", "Partner", setOf("partner-cap"), Gender.MALE, shiny = false),
            )
            for (rig in rigChecks) {
                assertTrue(rig != null, "Pikachu rig must resolve for every form/gender/shiny variant")
                val bones = rig!!.bones.filter { it.itemKey != null }
                assertTrue(bones.isNotEmpty(), "Pikachu rig has no cube-bearing bones: ${rig.keyBase}")
                for (bone in bones) {
                    val key = bone.itemKey!!
                    assertTrue("assets/cobblemonpaper/items/$key.json" in names, "missing rig item $key")
                    val modelPath = "assets/cobblemonpaper/models/poke/${key.removePrefix("poke_")}.json"
                    assertTrue(modelPath in names, "missing rig model $modelPath")
                }
            }

            // Original geometry locators are parsed and kept relative to their
            // owning animated bone for particle/attachment effects.
            val smoochumRig = PokemonModels.rigFor(
                "smoochum", "Normal", emptySet(), Gender.FEMALE, shiny = false,
            )
            assertTrue(smoochumRig != null, "Smoochum rig must load for locator checks")
            val locatorNames = smoochumRig!!.locators.map { it.name }.toSet()
            assertTrue("target" in locatorNames, "missing original target locator: $locatorNames")
            assertTrue("top" in locatorNames, "missing original top locator: $locatorNames")
            assertTrue("middle" in locatorNames, "missing original middle locator: $locatorNames")
            val targetLocator = smoochumRig.locators.first { it.name == "target" }
            assertEquals(3, targetLocator.position.size)
            assertTrue(
                smoochumRig.bones.any { it.name == targetLocator.bone },
                "locator must reference an animated rig bone",
            )

            val pcDefinition = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/items/block_pc.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(pcDefinition.contains("cobblemon:block/pc"))
            val saccharineDefinition = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/items/block_saccharine_leaves.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(saccharineDefinition.contains("cobblemon:block/saccharine_leaves"))

            assertTrue(ParticlePackModels.modelCount() > 100, "Snowstorm particle region models must be generated")
            val protectRegion = SnowstormParticles.FrameRegion(
                frame = 0,
                textureId = "cobblemon:particle/moves/protect_block",
                textureWidth = 160,
                textureHeight = 20,
                u = 0.0,
                v = 0.0,
                width = 20.0,
                height = 20.0,
            )
            val particleKey = ParticlePackModels.modelKeyFor(protectRegion)
            assertEquals(SnowstormParticles.modelKey(protectRegion), particleKey)
            val particleItemPath = "assets/cobblemonpaper/items/$particleKey.json"
            val particleModelPath = "assets/cobblemonpaper/models/$particleKey.json"
            assertTrue(particleItemPath in names, "missing particle item definition $particleItemPath")
            assertTrue(particleModelPath in names, "missing particle model $particleModelPath")
            val particleItem = zip.getInputStream(zip.getEntry(particleItemPath))
                .readBytes().toString(Charsets.UTF_8)
            assertTrue(particleItem.contains("minecraft:model"))
            assertTrue(particleItem.contains("minecraft:custom_model_data"))
            val particleModel = zip.getInputStream(zip.getEntry(particleModelPath))
                .readBytes().toString(Charsets.UTF_8)
            assertTrue(particleModel.contains("cobblemon:particle/moves/protect_block"))
            assertTrue(particleModel.contains("\"tintindex\":0"))

            // Multi-axis / >45 degree cube rotations and Bedrock mirror flags are
            // adapted to separate models with server-side matrix composition.
            val extraRig = sequenceOf(Gender.MALE, Gender.FEMALE, Gender.GENDERLESS)
                .mapNotNull { gender ->
                    PokemonModels.rigFor("sealeo", "Normal", emptySet(), gender, shiny = false)
                }
                .firstOrNull { rig -> rig.bones.any { it.extraCubes.isNotEmpty() } }
            assertTrue(extraRig != null, "Sealeo must have cubes with non-Java Bedrock rotations")
            val extras = extraRig!!.bones.flatMap { it.extraCubes }
            assertTrue(extras.isNotEmpty(), "non-representable cube rotations must produce extra cube models")
            assertTrue(
                extras.all { it.pivot.size == 3 && it.rotation.size == 3 && it.from.size == 3 && it.to.size == 3 },
                "extra cubes must keep pivot, rotation and local bounds",
            )
            val extra = extras.first()
            val extraItemPath = "assets/cobblemonpaper/items/${extra.itemKey}.json"
            val extraModelPath = "assets/cobblemonpaper/models/poke/${extra.itemKey.removePrefix("poke_")}.json"
            assertTrue(extraItemPath in names, "missing extra cube definition $extraItemPath")
            assertTrue(extraModelPath in names, "missing extra cube model $extraModelPath")
            val extraModel = JsonParser.parseString(
                zip.getInputStream(zip.getEntry(extraModelPath)).readBytes().toString(Charsets.UTF_8),
            ).asJsonObject
            val extraElements = extraModel.getAsJsonArray("elements")
            assertEquals(1, extraElements.size())
            val extraElement = extraElements[0].asJsonObject
            assertFalse(extraElement.has("rotation"), "extra cube rotation is composed on the server")
            val mirroredExtra = extras.firstOrNull { it.mirror }
            assertTrue(mirroredExtra != null, "Sealeo has a mirrored extra cube")
            val mirrorCube = mirroredExtra!!
            val mirroredPath = "assets/cobblemonpaper/models/poke/${mirrorCube.itemKey.removePrefix("poke_")}.json"
            val mirroredModel = JsonParser.parseString(
                zip.getInputStream(zip.getEntry(mirroredPath)).readBytes().toString(Charsets.UTF_8),
            ).asJsonObject
            val mirroredElement = mirroredModel.getAsJsonArray("elements")[0].asJsonObject
            val mirroredFrom = mirroredElement.getAsJsonArray("from")
            val mirroredTo = mirroredElement.getAsJsonArray("to")
            val shiftX = 8.0 - mirrorCube.center[0]
            val shiftY = 8.0 - mirrorCube.center[1]
            val shiftZ = 8.0 - mirrorCube.center[2]
            assertEquals(mirrorCube.from[0] + shiftX, mirroredFrom[0].asDouble, 0.002)
            assertEquals(mirrorCube.from[1] + shiftY, mirroredFrom[1].asDouble, 0.002)
            assertEquals(mirrorCube.from[2] + shiftZ, mirroredFrom[2].asDouble, 0.002)
            assertEquals(mirrorCube.to[0] + shiftX, mirroredTo[0].asDouble, 0.002)
            assertEquals(mirrorCube.to[1] + shiftY, mirroredTo[1].asDouble, 0.002)
            assertEquals(mirrorCube.to[2] + shiftZ, mirroredTo[2].asDouble, 0.002)
            val mirroredFaces = mirroredElement.getAsJsonObject("faces")
            var checkedMirroredUv = false
            for ((face, value) in mirroredFaces.entrySet()) {
                val expected = mirrorCube.faceUvs[face] ?: continue
                val uv = value.asJsonObject.getAsJsonArray("uv")
                for (i in 0..3) {
                    assertEquals(expected[i], uv[i].asDouble, 0.002)
                }
                checkedMirroredUv = true
            }
            assertTrue(checkedMirroredUv, "mirrored extra cube model must contain faces")

            val png = zip.getInputStream(
                zip.getEntry("assets/cobblemon/textures/item/berries/cheri_berry.png"),
            ).readBytes()
            assertArrayEquals(
                byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
                png.copyOfRange(0, 4),
            )
            assertTrue(png.size > 50)

            val meta = zip.getInputStream(zip.getEntry("pack.mcmeta")).readBytes().toString(Charsets.UTF_8)
            assertTrue(meta.contains("Cobblemon Paper Port generated item pack"))
            assertTrue(meta.contains("\"min_format\":75"))
            assertTrue(meta.contains("\"max_format\":75"))
            // Ball item definitions must point at the original Cobblemon models
            // and be created for the server-side ball items.
            val ballsOutput = tempDir.resolve("balls.zip")
            GeneratedResourcePack.generateForItems(ballsOutput, listOf("poke_ball", "great_ball", "ultra_ball"))
            ZipFile(ballsOutput.toFile()).use { balls ->
                val ballDefinition = balls.getInputStream(
                    balls.getEntry("assets/cobblemonpaper/items/poke_ball.json"),
                ).readBytes().toString(Charsets.UTF_8)
                assertTrue(ballDefinition.contains("cobblemon:item/poke_ball"))
                assertTrue(ballDefinition.contains("minecraft:model"))
                assertTrue(balls.getEntry("assets/cobblemonpaper/models/item/poke_ball.json") == null)
                assertTrue(balls.getEntry("assets/cobblemonpaper/textures/item/poke_ball.png") == null)
            }
        }
    }

    @Test
    fun `generated fallback pack is deterministic and contains no original cobblemon assets`() {
        val first = GeneratedResourcePack.generateForItems(
            tempDir.resolve("first.zip"),
            listOf("cheri_berry", "poke_rod"),
            includeOriginalAssets = false,
        )
        val second = GeneratedResourcePack.generateForItems(
            tempDir.resolve("second.zip"),
            listOf("cheri_berry", "poke_rod"),
            includeOriginalAssets = false,
        )
        assertEquals(first.sha1, second.sha1)
        assertEquals(1 + 2 * 3, first.fileCount)

        ZipFile(tempDir.resolve("first.zip").toFile()).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertTrue("assets/cobblemonpaper/items/cheri_berry.json" in names)
            assertTrue("assets/cobblemonpaper/models/item/cheri_berry.json" in names)
            assertTrue("assets/cobblemonpaper/textures/item/cheri_berry.png" in names)
            for (entry in zip.entries()) {
                val name = entry.name.lowercase()
                assertFalse(name.contains("assets/cobblemon/"), "Original Cobblemon asset found: $name")
                assertFalse(name.endsWith(".ogg"), "Sound asset found: $name")
                assertFalse(name.endsWith(".geo.json"), "Original model found: $name")
                assertFalse(name.endsWith(".animation.json"), "Original animation found: $name")
            }
            val definition = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/items/cheri_berry.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(definition.contains("cobblemonpaper:item/cheri_berry"))
        }

        val all = GeneratedResourcePack.generate(tempDir.resolve("all.zip"))
        assertTrue(all.items.size > 500, "Expected all game items, found ${all.items.size}")
        assertTrue(all.fileCount > 1000, "Expected model, texture, sound and definition entries, found ${all.fileCount}")
    }

    @Test
    fun `machine block items are bound to original block models and fallback parents`() {
        val output = tempDir.resolve("blocks.zip")
        val pack = GeneratedResourcePack.generateForItems(
            output,
            listOf("tm_thunderbolt"),
            GeneratedResourcePack.BLOCK_MODELS.keys,
            includeOriginalAssets = false,
        )
        assertEquals(1 + 3 + GeneratedResourcePack.BLOCK_MODELS.size * 2, pack.fileCount)
        ZipFile(output.toFile()).use { zip ->
            val pcDefinition = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/items/block_pc.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(pcDefinition.contains("cobblemonpaper:item/block_pc"))
            val pcModel = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/models/item/block_pc.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(pcModel.contains("minecraft:block/ender_chest"))
            assertTrue(zip.getEntry("assets/cobblemonpaper/items/block_campfire_pot.json") != null)
            assertTrue(zip.getEntry("assets/cobblemonpaper/models/item/block_tm_machine.json") != null)
        }

        val original = GeneratedResourcePack.generateForItems(
            tempDir.resolve("blocks-original.zip"),
            listOf("tm_thunderbolt"),
            GeneratedResourcePack.BLOCK_MODELS.keys,
        )
        ZipFile(tempDir.resolve("blocks-original.zip").toFile()).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertTrue("assets/cobblemon/models/block/pc.json" in names)
            assertTrue("assets/cobblemon/models/block/tm_machine.json" in names)
            val pcDefinition = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/items/block_pc.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(pcDefinition.contains("cobblemon:block/pc"))
            val tmDefinition = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/items/block_tm_machine.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(tmDefinition.contains("cobblemon:block/tm_machine"))
            val logDefinition = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/items/block_saccharine_log.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(logDefinition.contains("cobblemon:block/saccharine_log"))
            val horizontalLogDefinition = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/items/block_saccharine_log_horizontal.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(horizontalLogDefinition.contains("cobblemon:block/saccharine_log_horizontal"))
            val slatheredDefinition = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/items/block_saccharine_log_slathered.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(slatheredDefinition.contains("cobblemon:block/saccharine_log_slathered_0"))
            assertTrue("assets/cobblemon/models/block/saccharine_log_slathered_5.json" in names)
            assertTrue(original.fileCount > 1000)
        }
    }

    @Test
    fun `spawn egg items cover every implemented species with generated minimalist textures`() {
        val output = tempDir.resolve("spawn-eggs.zip")
        val pack = GeneratedResourcePack.generateForItems(
            output,
            listOf("spawn_egg_pikachu", "spawn_egg_slowpoke"),
            includeOriginalAssets = false,
        )
        assertEquals(1 + 2 * 3, pack.fileCount)
        ZipFile(output.toFile()).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            for (species in listOf("pikachu", "slowpoke")) {
                assertTrue("assets/cobblemonpaper/items/spawn_egg_$species.json" in names)
                assertTrue("assets/cobblemonpaper/models/item/spawn_egg_$species.json" in names)
                assertTrue("assets/cobblemonpaper/textures/item/spawn_egg_$species.png" in names)
            }
            val pikachu = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/textures/item/spawn_egg_pikachu.png"),
            ).readBytes()
            val slowpoke = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/textures/item/spawn_egg_slowpoke.png"),
            ).readBytes()
            assertArrayEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47), pikachu.copyOfRange(0, 4))
            assertTrue(pikachu.size > 50)
            assertTrue(!pikachu.contentEquals(slowpoke), "different species must get different colours")
        }
        val ids = GeneratedResourcePack.collectItemIds()
        val expected = SpeciesRegistry.loadFromClasspath().all()
            .count { it.implemented && it.nationalPokedexNumber > 0 }
        assertEquals(expected, ids.count { it.startsWith("spawn_egg_") })
        assertTrue("spawn_egg_pikachu" in ids)
        assertTrue("spawn_egg_slowpoke" in ids)
    }

    @Test
    fun `cancelled prepared build keeps the old archive and cleans staging files`() {
        val output = tempDir.resolve("atomic.zip")
        GeneratedResourcePack.generateForItems(
            output,
            listOf("cheri_berry"),
            includeOriginalAssets = false,
        )
        val previous = Files.readAllBytes(output)

        assertThrows(CancellationException::class.java) {
            GeneratedResourcePack.generateForItems(
                output,
                listOf("poke_rod"),
                includeOriginalAssets = false,
                cancelled = { true },
            )
        }
        assertArrayEquals(previous, Files.readAllBytes(output))

        val leftovers = mutableListOf<String>()
        Files.newDirectoryStream(tempDir).use { stream ->
            for (path in stream) {
                if (path.fileName.toString().endsWith(".tmp")) {
                    leftovers.add(path.fileName.toString())
                }
            }
        }
        assertTrue(leftovers.isEmpty(), "staging files leaked: $leftovers")

        val stagedOutput = tempDir.resolve("staged.zip")
        val prepared = GeneratedResourcePack.prepareForItems(
            stagedOutput,
            listOf("Cheri_Berry"),
            listOf("PC"),
            includeOriginalAssets = false,
        )
        assertEquals(listOf("cheri_berry"), prepared.itemIds)
        assertEquals(listOf("pc"), prepared.blockIds)
        var lastProgress = -1
        val generated = GeneratedResourcePack.generatePrepared(
            prepared,
            progress = { lastProgress = it },
        )
        assertEquals(generated.fileCount, lastProgress)
        assertTrue(Files.isRegularFile(stagedOutput))
    }
}
