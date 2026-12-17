package com.cobblemon.paper.engine.battles

import com.cobblemon.paper.engine.abilities.Abilities
import com.cobblemon.paper.engine.battles.showdown.GraalShowdownService
import com.cobblemon.paper.engine.battles.showdown.ShowdownArchive
import com.cobblemon.paper.engine.catching.CaptureAttempt
import com.cobblemon.paper.engine.catching.CaptureCalculator
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.GameDataLoader
import com.cobblemon.paper.engine.data.ShowdownGameData
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.item.HeldItems
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Runs the real Cobblemon Showdown bundle in GraalJS: loads the move,
 * ability, item and type data through `index.js`, plays complete wild battles
 * through the protocol, captures a Pokémon with a Master Ball and flees.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ShowdownBattleTest {
    private lateinit var showdownDir: File
    private lateinit var service: GraalShowdownService
    private lateinit var species: SpeciesRegistry
    private lateinit var gameData: ShowdownGameData

    private val chat = CopyOnWriteArrayList<String>()
    private val requestLog = CopyOnWriteArrayList<String>()
    private val results = ConcurrentHashMap<UUID, BattleResult>()

    private val listener = object : BattleListener {
        override fun onBattleMessage(battle: PokemonBattle, message: String) {
            chat.add(message)
        }

        override fun onActorMessage(battle: PokemonBattle, actor: BattleActor, message: String) {
            chat.add("${actor.showdownId}: $message")
        }

        override fun onRequest(battle: PokemonBattle, actor: BattleActor, request: BattleRequest) {
            requestLog.add("${actor.showdownId}:${request.slotsNeedingChoice}")
        }

        override fun onBattleEnd(battle: PokemonBattle, result: BattleResult) {
            results[battle.battleId] = result
        }
    }

    @BeforeAll
    fun boot() {
        val loader = ShowdownBattleTest::class.java.classLoader
        val metadata = ShowdownArchive.readMetadata(
            loader.getResourceAsStream("data/cobblemon/showdown.json")
                ?: error("data/cobblemon/showdown.json is missing from the test resources")
        )
        showdownDir = Files.createTempDirectory("cobblemon-showdown-test").toFile()
        val zip = loader.getResourceAsStream("data/cobblemon/showdown.zip")
            ?: error("data/cobblemon/showdown.zip is missing from the test resources")
        ShowdownArchive.install(zip, metadata, showdownDir)
        service = GraalShowdownService(showdownDir)
        service.openConnection()
        service.indicateSpeciesInitialized()
        gameData = GameDataLoader.load(service)
        BattleManager.install(
            showdownService = service,
            battleListener = listener,
            resolver = { battle, actor, ball -> resolveCapture(battle, actor, ball) },
            rng = Random(1),
        )
        species = SpeciesRegistry.loadFromClasspath()
    }

    @AfterAll
    fun shutdown() {
        BattleManager.stopAll()
        service.closeConnection()
        showdownDir.deleteRecursively()
    }

    private fun pokemon(speciesId: String, level: Int, seed: Int): Pokemon =
        PokemonFactory.create(species.require(speciesId), level = level, random = Random(seed))

    private fun await(timeoutMs: Long = 25_000, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            BattleManager.tick()
            if (condition()) return true
            Thread.sleep(2)
        }
        BattleManager.tick()
        return condition()
    }

    private fun resolveCapture(
        battle: PokemonBattle,
        actor: BattleActor,
        ball: Identifier,
    ): CaptureResolution? {
        if (ball.path != "master_ball") return null
        val target = battle.sideOf(actor).opposite.activePokemon
            .firstOrNull { it.isAlive() }
            ?.battlePokemon
            ?: return null
        val attempt = CaptureAttempt(
            catchRate = target.pokemon.form.catchRate,
            maxHealth = target.maxHealth,
            currentHealth = target.health,
            level = target.pokemon.level,
            status = target.pokemon.status,
            guaranteed = true,
            inBattle = true,
            highestPartyLevel = actor.pokemonList.maxOf { it.pokemon.level },
        )
        val result = CaptureCalculator.calculate(attempt, Random(1))
        return CaptureResolution(ball, target, result, consumed = true)
    }

    @Test
    fun `showdown data and type chart load`() {
        assertTrue(gameData.moves >= 800, "Expected Showdown moves, found ${gameData.moves}")
        assertTrue(gameData.abilities >= 250, "Expected Showdown abilities, found ${gameData.abilities}")
        assertTrue(gameData.heldItems >= 400, "Expected Showdown items, found ${gameData.heldItems}")
        assertEquals(2F, gameData.typeChart.effectiveness("fire", "grass"), "Fire must be strong against Grass")
        assertEquals(0F, gameData.typeChart.effectiveness("electric", "ground"), "Electric must not hit Ground")
        assertEquals(0.5F, gameData.typeChart.effectiveness("fire", "water"))
        assertEquals(2F, gameData.typeChart.effectiveness("water", "fire"))
        assertEquals(1F, gameData.typeChart.effectiveness("normal", "normal"))

        val thundershock = Moves.getByName("thundershock")
        assertNotNull(thundershock)
        assertEquals("electric", thundershock!!.elementalType.path)
        assertEquals(30, thundershock.pp)
        assertEquals("special", thundershock.damageCategory.showdownId.lowercase())
        assertNotNull(Abilities.get("static"))
        assertNotNull(HeldItems.get("leftovers"))
        assertNotNull(HeldItems.get("razor_claw"))
    }

    @Test
    fun `wild battle runs real showdown turns and ends in victory`() {
        val playerId = UUID.randomUUID()
        val pikachu = PokemonFactory.create(species.require("pikachu"), level = 50, random = Random(1))
        pikachu.originalTrainer = playerId.toString()
        pikachu.moves.add(MoveSlot(Identifier.cobblemon("thunderbolt"), 15, 15))
        pikachu.moves.add(MoveSlot(Identifier.cobblemon("quickattack"), 30, 30))
        val wild = PokemonFactory.create(species.require("bulbasaur"), level = 2, random = Random(2))
        val battle = BattleManager.startWild(BattlePlayer(playerId, "Ash", listOf(pikachu)), wild)
        val playerActor = battle.participantOfPlayer(playerId) ?: error("Missing player actor")

        var turns = 0
        while (!battle.ended && turns < 20) {
            assertTrue(
                await { battle.ended || playerActor.mustChoose },
                "Timed out waiting for a request; log=$chat bridge=${service.debugState()}",
            )
            if (battle.ended) break
            val request = playerActor.request ?: error("No pending request")
            val moveset = request.active?.firstOrNull() ?: error("No active moveset")
            val usable = moveset.moves.filter { it.canUse() }
            assertTrue(usable.isNotEmpty(), "Pikachu must have a usable move")
            val chosen = usable.firstOrNull { it.id == "thunderbolt" } ?: usable.first()
            battle.choose(playerActor, listOf(BattleAction.Move(chosen.id)))
            turns++
        }

        assertTrue(battle.ended, "Battle did not end after $turns turns; log=$chat")
        val result = results[battle.battleId] ?: error("No battle result; log=$chat")
        assertEquals(BattleOutcome.VICTORY, result.outcome, "Expected victory; log=$chat")
        assertTrue(result.winners.any { it.type == ActorType.PLAYER })
        assertTrue(result.losers.any { it.type == ActorType.WILD })
        assertTrue(requestLog.isNotEmpty(), "Showdown must have sent requests")
        assertFalse(chat.any { it.contains("[Invalid choice]") }, "Showdown rejected a choice: $chat")
        assertFalse(battle.unhandledMessages.contains("request"))
        assertEquals(wild.maxHealth, wild.currentHealth, "Wild Pokémon are healed at battle end")
        assertTrue(pikachu.moves.any { it.move.path == "thunderbolt" && it.pp <= 15 })
    }

    @Test
    fun `wild capture ends the battle`() {
        val playerId = UUID.randomUUID()
        val pikachu = PokemonFactory.create(species.require("pikachu"), level = 20, random = Random(3))
        val wild = PokemonFactory.create(species.require("bulbasaur"), level = 5, random = Random(4))
        val battle = BattleManager.startWild(BattlePlayer(playerId, "Misty", listOf(pikachu)), wild)
        val playerActor = battle.participantOfPlayer(playerId) ?: error("Missing player actor")

        assertTrue(
            await { battle.ended || playerActor.mustChoose },
            "Timed out waiting for the first request; log=$chat bridge=${service.debugState()}",
        )
        if (!battle.ended) {
            battle.choose(playerActor, listOf(BattleAction.Catch(Identifier.cobblemon("master_ball"))))
        }
        assertTrue(await { battle.ended }, "Capture did not end the battle; log=$chat")
        val result = results[battle.battleId] ?: error("No battle result; log=$chat")
        assertEquals(BattleOutcome.CAPTURE, result.outcome, "Expected capture; log=$chat")
        val capture = result.capture ?: error("Captured battle must carry the capture resolution")
        assertTrue(capture.result.success)
        assertEquals("master_ball", capture.ball.path)
        assertTrue(battle.captureSucceeded)
        assertTrue(chat.any { it.contains("caught", ignoreCase = true) }, "log=$chat")
        assertEquals(wild.maxHealth, wild.currentHealth, "Captured Pokémon is healed like the original")
    }

    @Test
    fun `doubles request seats both active Pokemon before switch lines`() {
        val playerId = UUID.randomUUID()
        val pikachu = PokemonFactory.create(species.require("pikachu"), level = 50, random = Random(7))
        pikachu.originalTrainer = playerId.toString()
        val garchomp = PokemonFactory.create(species.require("garchomp"), level = 50, random = Random(8))
        garchomp.originalTrainer = playerId.toString()
        val trainerParty = listOf(
            PokemonFactory.create(species.require("spiritomb"), level = 100, random = Random(9)),
            PokemonFactory.create(species.require("porygonz"), level = 100, random = Random(10)),
        )
        val battle = BattleManager.startTrainer(
            BattlePlayer(playerId, "Ash", listOf(pikachu, garchomp)),
            "Red",
            trainerParty,
            BattleFormat.GEN_9_DOUBLES,
        )
        val playerActor = battle.participantOfPlayer(playerId) ?: error("Missing player actor")

        assertTrue(
            await { playerActor.mustChoose || battle.ended },
            "Timed out waiting for the doubles request; log=$chat bridge=${service.debugState()}",
        )
        if (!battle.ended) {
            assertEquals(2, playerActor.request?.active?.size, "Doubles request must have two active movesets")
            assertNotNull(playerActor.activePokemon.getOrNull(0)?.battlePokemon, "Active 1 must be seated on the request")
            assertNotNull(playerActor.activePokemon.getOrNull(1)?.battlePokemon, "Active 2 must be seated on the request")
            battle.forfeit(playerActor)
        }
        assertTrue(await { battle.ended }, "Forfeit did not end the doubles battle; log=$chat")
        assertEquals(BattleOutcome.FORFEIT, results[battle.battleId]?.outcome)
    }

    @Test
    fun `fleeing a wild battle keeps the wild Pokemon and heals it`() {
        val playerId = UUID.randomUUID()
        val pikachu = PokemonFactory.create(species.require("pikachu"), level = 20, random = Random(5))
        val wild = PokemonFactory.create(species.require("bulbasaur"), level = 5, random = Random(6))
        val battle = BattleManager.startWild(BattlePlayer(playerId, "Brock", listOf(pikachu)), wild)
        val playerActor = battle.participantOfPlayer(playerId) ?: error("Missing player actor")

        assertTrue(
            await { playerActor.mustChoose || battle.ended },
            "Timed out waiting for a request; bridge=${service.debugState()}",
        )
        if (!battle.ended) {
            battle.flee(playerActor)
        }
        assertTrue(await { battle.ended }, "Flee did not end the battle")
        val result = results[battle.battleId] ?: error("No battle result")
        assertEquals(BattleOutcome.FLED, result.outcome, "log=$chat")
        assertEquals(wild.maxHealth, wild.currentHealth, "Wild Pokémon is healed after fleeing")
        assertFalse(chat.any { it.contains("[Invalid choice]") }, "log=$chat")
    }
}
