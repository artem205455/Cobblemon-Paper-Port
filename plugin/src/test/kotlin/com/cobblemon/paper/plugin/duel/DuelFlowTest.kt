package com.cobblemon.paper.plugin.duel

import com.cobblemon.paper.duel.protocol.DuelProtocol
import com.cobblemon.paper.duel.state.DuelBattleStarts
import com.cobblemon.paper.duel.state.DuelPhase
import com.cobblemon.paper.duel.state.DuelSelection
import com.cobblemon.paper.duel.state.DuelStateMachine
import com.cobblemon.paper.engine.battles.BattleListener
import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.battles.BattleMoveSetPreparer
import com.cobblemon.paper.engine.battles.BattlePlayer
import com.cobblemon.paper.engine.battles.showdown.GraalShowdownService
import com.cobblemon.paper.engine.battles.showdown.ShowdownArchive
import com.cobblemon.paper.engine.data.GameDataLoader
import com.cobblemon.paper.engine.data.PokemonJsonCodec
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * End-to-end `/duel` flow without a running Paper server: the pure state
 * machine drives invitation → accept → two-click selection → shared countdown,
 * the final REQUEST and forwarded START round trip through the binary
 * protocol and real JSON codec, and the decoded selections start a real
 * Showdown PvP battle with exactly the Pokémon chosen by each player.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DuelFlowTest {
    private lateinit var showdownDir: File
    private lateinit var showdown: GraalShowdownService
    private lateinit var species: SpeciesRegistry
    private lateinit var codec: PokemonJsonCodec

    @BeforeAll
    fun boot() {
        val loader = DuelFlowTest::class.java.classLoader
        val metadata = ShowdownArchive.readMetadata(
            loader.getResourceAsStream("data/cobblemon/showdown.json")
                ?: error("data/cobblemon/showdown.json is missing from the test resources"),
        )
        showdownDir = Files.createTempDirectory("cobblemon-duel-flow-test").toFile()
        val zip = loader.getResourceAsStream("data/cobblemon/showdown.zip")
            ?: error("data/cobblemon/showdown.zip is missing from the test resources")
        ShowdownArchive.install(zip, metadata, showdownDir)
        showdown = GraalShowdownService(showdownDir)
        showdown.openConnection()
        showdown.indicateSpeciesInitialized()
        GameDataLoader.load(showdown)
        BattleManager.install(
            showdownService = showdown,
            battleListener = object : BattleListener {},
        )
        species = SpeciesRegistry.loadFromClasspath()
        codec = PokemonJsonCodec(species)
    }

    @AfterAll
    fun shutdown() {
        BattleManager.stopAll()
        showdown.closeConnection()
        showdownDir.deleteRecursively()
    }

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

    @Test
    fun `duel invitation selection countdown request and battle start use both exact pokemon`() {
        val requesterId = UUID.randomUUID()
        val targetId = UUID.randomUUID()
        val pikachu = PokemonFactory.create(species.require("pikachu"), level = 50, random = Random(21))
        BattleMoveSetPreparer.ensureMoves(pikachu)
        val bulbasaur = PokemonFactory.create(species.require("bulbasaur"), level = 50, random = Random(22))
        BattleMoveSetPreparer.ensureMoves(bulbasaur)
        pikachu.originalTrainer = requesterId.toString()
        bulbasaur.originalTrainer = targetId.toString()

        val machine = DuelStateMachine()
        val invite = machine.invite(requesterId, "Ash", targetId, "Misty", now = 1_000L).session
            ?: error("invite failed")
        assertEquals(DuelPhase.INVITED, invite.phase)
        val selecting = machine.accept(invite.duelId, targetId, now = 2_000L).session
            ?: error("accept failed")
        assertEquals(DuelPhase.SELECTING, selecting.phase)

        val requesterSelection = DuelSelection("party", 0, codec.encode(pikachu).toString(), pikachu.describe())
        val targetSelection = DuelSelection("pc", 899, codec.encode(bulbasaur).toString(), bulbasaur.describe())
        machine.highlightSelection(invite.duelId, requesterId, requesterSelection)
        val first = machine.confirmSelection(invite.duelId, requesterId, requesterSelection, now = 3_000L).session
            ?: error("first confirm failed")
        assertEquals(DuelPhase.SELECTING, first.phase)
        assertNotNull(first.waitingScreen(requesterId, 3_000L))
        assertNull(first.waitingScreen(targetId, 3_000L))
        machine.highlightSelection(invite.duelId, targetId, targetSelection)
        val both = machine.confirmSelection(invite.duelId, targetId, targetSelection, now = 4_000L).session
            ?: error("second confirm failed")
        assertEquals(DuelPhase.COUNTDOWN, both.phase)

        assertTrue(machine.tick(4_999L).ready.isEmpty())
        val readyTick = machine.tick(9_000L)
        assertEquals(1, readyTick.ready.size)
        val ready = readyTick.ready.single()

        val request = DuelPayloads.createRequest(ready)
        val decodedRequest = DuelProtocol.decode(DuelProtocol.encode(request))
        val startMessage = decodedRequest.copy(type = DuelProtocol.Type.START)
        val start = DuelProtocol.decode(DuelProtocol.encode(startMessage))
        val selections = DuelPayloads.decodeSelections(start, codec)
        assertEquals(pikachu.uuid, selections.first.uuid)
        assertEquals("pikachu", selections.first.species.id.path)
        assertEquals(bulbasaur.uuid, selections.second.uuid)
        assertEquals("bulbasaur", selections.second.species.id.path)

        val claims = DuelBattleStarts()
        assertTrue(claims.claim(start.requestId))
        assertFalse(claims.claim(start.requestId))

        val battle = BattleManager.startPvp(
            BattlePlayer(requesterId, "Ash", listOf(selections.first)),
            BattlePlayer(targetId, "Misty", listOf(selections.second)),
        )
        val requesterActor = battle.participantOfPlayer(requesterId) ?: error("missing requester actor")
        val targetActor = battle.participantOfPlayer(targetId) ?: error("missing target actor")
        assertEquals(listOf(pikachu.uuid), requesterActor.pokemonList.map { it.pokemon.uuid })
        assertEquals(listOf(bulbasaur.uuid), targetActor.pokemonList.map { it.pokemon.uuid })
        assertEquals("pikachu", requesterActor.pokemonList.single().pokemon.species.id.path)
        assertEquals("bulbasaur", targetActor.pokemonList.single().pokemon.species.id.path)

        assertThrows(IllegalStateException::class.java) {
            BattleManager.startPvp(
                BattlePlayer(requesterId, "Ash", listOf(selections.first)),
                BattlePlayer(targetId, "Misty", listOf(selections.second)),
            )
        }

        assertTrue(
            await { requesterActor.mustChoose || battle.ended },
            "The real Showdown battle did not send a request",
        )
        if (!battle.ended) {
            battle.forfeit(requesterActor)
            assertTrue(await { battle.ended }, "The real Showdown battle did not end after forfeit")
        }
    }
}
