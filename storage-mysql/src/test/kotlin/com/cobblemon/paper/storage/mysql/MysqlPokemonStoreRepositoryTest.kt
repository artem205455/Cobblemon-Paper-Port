package com.cobblemon.paper.storage.mysql

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.storage.StorageConflictException
import com.cobblemon.paper.engine.storage.StorageException
import com.cobblemon.paper.engine.storage.StorageSizes
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.engine.storage.StoredPcBoxes
import com.cobblemon.paper.engine.storage.StoredPlayerStores
import com.cobblemon.paper.engine.storage.StoredPokedex
import com.cobblemon.paper.engine.storage.StoredPokemon
import com.cobblemon.paper.engine.storage.StoredStore
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.testcontainers.containers.MySQLContainer
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class MysqlPokemonStoreRepositoryTest {
    companion object {
        lateinit var mysql: MySQLContainer<*>
        lateinit var repository: MysqlPokemonStoreRepository

        @JvmStatic
        @BeforeAll
        fun openRepository() {
            mysql = MySQLContainer<Nothing>("mysql:8.4").apply {
                withDatabaseName("cobblemon")
                withUsername("cobblemon")
                withPassword("test-password")
                start()
            }
            val config = MysqlConfig(
                host = mysql.host,
                port = mysql.getMappedPort(3306),
                database = mysql.databaseName,
                username = mysql.username,
                password = mysql.password,
                maximumPoolSize = 4,
                minimumIdle = 1,
                connectionTimeoutMs = 15_000,
                ioThreads = 2,
            )
            repository = MysqlPokemonStoreRepository.open(config).get(60, TimeUnit.SECONDS)
        }

        @JvmStatic
        @AfterAll
        fun closeRepository() {
            try {
                if (::repository.isInitialized) {
                    repository.close()
                }
            } finally {
                if (::mysql.isInitialized) {
                    mysql.stop()
                }
            }
        }
    }

    private fun storedPokemon(species: String, level: Int): StoredPokemon =
        StoredPokemon(
            uuid = UUID.randomUUID(),
            species = Identifier.cobblemon(species),
            form = "Normal",
            level = level,
            payload = JsonObject().apply {
                addProperty("species", species)
                addProperty("level", level)
                addProperty("note", "payload-$species-$level")
            },
        )

    private fun emptyStores(owner: UUID): StoredPlayerStores = StoredPlayerStores(
        owner = owner,
        party = StoredStore(
            uuid = StorageSizes.defaultStoreUuid(owner, StoreType.PARTY),
            owner = owner,
            type = StoreType.PARTY,
            position = "party",
            capacity = StorageSizes.PARTY_SLOTS,
            revision = 0L,
        ),
        pc = StoredStore(
            uuid = StorageSizes.defaultStoreUuid(owner, StoreType.PC),
            owner = owner,
            type = StoreType.PC,
            position = "pc",
            capacity = StorageSizes.PC_SLOTS,
            revision = 0L,
        ),
    )

    private fun StoredPlayerStores.withPartySlots(slots: Map<Int, StoredPokemon>): StoredPlayerStores =
        copy(party = party.copy(slots = slots))

    private fun StoredPlayerStores.withPcSlots(slots: Map<Int, StoredPokemon>): StoredPlayerStores =
        copy(pc = pc.copy(slots = slots))

    private fun <T> CompletableFuture<T>.await(): T = get(30, TimeUnit.SECONDS)

    private fun countRows(table: String, column: String, value: UUID): Int {
        mysql.createConnection("").use { connection ->
            connection.prepareStatement("SELECT COUNT(*) FROM $table WHERE $column = ?").use { statement ->
                statement.setBytes(1, Uuids.toBytes(value))
                statement.executeQuery().use { result ->
                    result.next()
                    return result.getInt(1)
                }
            }
        }
    }

    private fun playerName(owner: UUID): String? {
        mysql.createConnection("").use { connection ->
            connection.prepareStatement("SELECT name FROM players WHERE uuid = ?").use { statement ->
                statement.setBytes(1, Uuids.toBytes(owner))
                statement.executeQuery().use { result ->
                    if (!result.next()) return null
                    return result.getString(1)
                }
            }
        }
    }

    @Test
    fun `player name is stored and only replaced by a new non-null name`() {
        val owner = UUID.randomUUID()

        repository.save(emptyStores(owner), "Ash").await()
        assertEquals("Ash", playerName(owner))

        repository.save(repository.load(owner).await(), "Misty").await()
        assertEquals("Misty", playerName(owner))

        repository.save(repository.load(owner).await()).await()
        assertEquals("Misty", playerName(owner))
        assertEquals(1, countRows("players", "uuid", owner))
    }

    @Test
    fun `schema migrations can be reapplied after an interrupted migration`() {
        mysql.createConnection("").use { connection ->
            connection.prepareStatement("DELETE FROM schema_migrations WHERE version = ?").use { statement ->
                statement.setInt(1, 2)
                statement.executeUpdate()
            }
            SchemaMigrations.apply(connection)
        }
    }

    @Test
    fun `load returns fresh empty stores with revision zero`() {
        val owner = UUID.randomUUID()

        val loaded = repository.load(owner).await()

        assertEquals(owner, loaded.owner)
        assertEquals(0L, loaded.party.revision)
        assertEquals(0L, loaded.pc.revision)
        assertEquals(StorageSizes.PARTY_SLOTS, loaded.party.capacity)
        assertEquals(StorageSizes.PC_SLOTS, loaded.pc.capacity)
        assertTrue(loaded.party.slots.isEmpty())
        assertTrue(loaded.pc.slots.isEmpty())
        assertEquals(StorageSizes.defaultStoreUuid(owner, StoreType.PARTY), loaded.party.uuid)
        assertEquals(StorageSizes.defaultStoreUuid(owner, StoreType.PC), loaded.pc.uuid)
    }

    @Test
    fun `save and load round trips party and pc`() {
        val owner = UUID.randomUUID()
        val partyA = storedPokemon("pikachu", 25)
        val partyB = storedPokemon("bulbasaur", 5)
        val pcA = storedPokemon("eevee", 12)
        val pcB = storedPokemon("mew", 100)
        val toSave = emptyStores(owner)
            .withPartySlots(mapOf(0 to partyA, 5 to partyB))
            .withPcSlots(mapOf(10 to pcA, 29 to pcB))

        val saved = repository.save(toSave).await()
        assertEquals(1L, saved.party.revision)
        assertEquals(1L, saved.pc.revision)
        assertEquals(toSave.party.slots, saved.party.slots)
        assertEquals(toSave.pc.slots, saved.pc.slots)

        val loaded = repository.load(owner).await()
        assertEquals(1L, loaded.party.revision)
        assertEquals(1L, loaded.pc.revision)
        assertEquals("party", loaded.party.position)
        assertEquals("pc", loaded.pc.position)
        assertEquals(toSave.party.slots, loaded.party.slots)
        assertEquals(toSave.pc.slots, loaded.pc.slots)
        assertEquals("payload-pikachu-25", loaded.party.get(0)?.payload?.get("note")?.asString)
        assertEquals(StoredPokemon.CURRENT_PAYLOAD_VERSION, loaded.party.get(0)?.payloadVersion)
        assertEquals(2, countRows("store_slots", "store_uuid", loaded.party.uuid))
        assertEquals(2, countRows("store_slots", "store_uuid", loaded.pc.uuid))
    }

    @Test
    fun `stale revision is rejected and writes nothing`() {
        val owner = UUID.randomUUID()
        val member = storedPokemon("pikachu", 25)
        repository.save(emptyStores(owner).withPartySlots(mapOf(0 to member))).await()

        val stale = repository.load(owner).await()
        val next = stale.copy(party = stale.party.copy(slots = stale.party.slots + (1 to storedPokemon("bulbasaur", 5))))
        val savedNext = repository.save(next).await()
        assertEquals(2L, savedNext.party.revision)
        assertEquals(2L, savedNext.pc.revision)

        val conflicting = stale.copy(
            party = stale.party.copy(slots = stale.party.slots + (2 to storedPokemon("charmander", 7))),
            pc = stale.pc.copy(slots = mapOf(0 to storedPokemon("squirtle", 8))),
        )
        val failure = assertThrows(ExecutionException::class.java) {
            repository.save(conflicting).await()
        }
        val conflict = failure.cause
        assertTrue(conflict is StorageConflictException, "expected StorageConflictException, got $conflict")
        conflict as StorageConflictException
        assertEquals(1L, conflict.expectedRevision)
        assertEquals(2L, conflict.actualRevision)

        val after = repository.load(owner).await()
        assertEquals(2L, after.party.revision)
        assertEquals(2L, after.pc.revision)
        assertEquals(savedNext.party.slots, after.party.slots)
        assertNull(after.party.get(2))
        assertTrue(after.pc.slots.isEmpty())
    }

    @Test
    fun `moving a pokemon between stores is atomic and removes orphans`() {
        val owner = UUID.randomUUID()
        val member = storedPokemon("pikachu", 25)
        repository.save(emptyStores(owner).withPartySlots(mapOf(2 to member))).await()

        val loaded = repository.load(owner).await()
        val moved = loaded.copy(
            party = loaded.party.copy(slots = emptyMap()),
            pc = loaded.pc.copy(slots = mapOf(7 to member)),
        )
        val saved = repository.save(moved).await()
        assertEquals(2L, saved.party.revision)
        assertEquals(2L, saved.pc.revision)

        val afterMove = repository.load(owner).await()
        assertTrue(afterMove.party.slots.isEmpty())
        assertEquals(member, afterMove.pc.get(7))
        assertEquals(1, countRows("pokemon", "uuid", member.uuid))
        assertEquals(0, countRows("store_slots", "store_uuid", afterMove.party.uuid))
        assertEquals(1, countRows("store_slots", "store_uuid", afterMove.pc.uuid))

        val released = afterMove.copy(pc = afterMove.pc.copy(slots = emptyMap()))
        repository.save(released).await()

        val afterRelease = repository.load(owner).await()
        assertTrue(afterRelease.party.slots.isEmpty())
        assertTrue(afterRelease.pc.slots.isEmpty())
        assertEquals(0, countRows("pokemon", "uuid", member.uuid))
        assertEquals(0, countRows("store_slots", "store_uuid", afterRelease.pc.uuid))
    }

    @Test
    fun `saving unchanged content is repeatable and keeps one store row per type`() {
        val owner = UUID.randomUUID()
        val first = repository.save(emptyStores(owner)).await()

        val second = repository.save(first).await()
        assertEquals(2L, second.party.revision)
        assertEquals(2L, second.pc.revision)

        val third = repository.save(second).await()
        assertEquals(3L, third.party.revision)
        assertEquals(3L, third.pc.revision)

        assertEquals(1, countRows("players", "uuid", owner))
        assertEquals(2, countRows("stores", "owner_uuid", owner))
        val loaded = repository.load(owner).await()
        assertEquals(3L, loaded.party.revision)
        assertEquals(3L, loaded.pc.revision)
        assertTrue(loaded.party.slots.isEmpty())
        assertTrue(loaded.pc.slots.isEmpty())
    }

    @Test
    fun `a pokemon cannot be referenced by two stores`() {
        val ownerA = UUID.randomUUID()
        val ownerB = UUID.randomUUID()
        val member = storedPokemon("pikachu", 25)
        repository.save(emptyStores(ownerA).withPartySlots(mapOf(0 to member))).await()

        val failure = assertThrows(ExecutionException::class.java) {
            repository.save(emptyStores(ownerB).withPartySlots(mapOf(0 to member))).await()
        }

        assertTrue(failure.cause is StorageException, "got ${failure.cause}")
        assertTrue(failure.cause !is StorageConflictException)
        val after = repository.load(ownerB).await()
        assertTrue(after.party.slots.isEmpty())
        assertEquals(0, countRows("store_slots", "store_uuid", after.party.uuid))
        val original = repository.load(ownerA).await()
        assertEquals(member, original.party.get(0))
    }

    @Test
    fun `two saves of the same revision cannot both succeed`() {
        val owner = UUID.randomUUID()
        val initial = emptyStores(owner).withPartySlots(mapOf(0 to storedPokemon("pikachu", 25)))

        val first = repository.save(initial)
        val second = repository.save(initial)
        val outcomes = listOf(first, second).map { future ->
            runCatching { future.get(30, TimeUnit.SECONDS) }
        }

        assertEquals(1, outcomes.count { it.isSuccess })
        val failure = outcomes.first { it.isFailure }.exceptionOrNull()
        assertTrue(failure is ExecutionException)
        assertTrue((failure as ExecutionException).cause is StorageConflictException)

        val loaded = repository.load(owner).await()
        assertEquals(1L, loaded.party.revision)
        assertEquals(1L, loaded.pc.revision)
        assertEquals(initial.party.slots, loaded.party.slots)
    }

    @Test
    fun `player pokedex is saved and loaded atomically with stores`() {
        val owner = UUID.randomUUID()
        val payload = JsonObject().apply {
            add("records", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("key", "cobblemon:pikachu|Normal|")
                    addProperty("seen", true)
                    addProperty("caught", true)
                })
            })
        }
        val initial = emptyStores(owner).copy(pokedex = StoredPokedex(owner, payload, revision = 0))

        val saved = repository.save(initial).await()
        assertEquals(1L, saved.pokedex.revision)
        assertEquals(payload, saved.pokedex.payload)

        val loaded = repository.load(owner).await()
        assertEquals(1L, loaded.pokedex.revision)
        assertEquals(payload, loaded.pokedex.payload)
        assertEquals(StoredPokedex.CURRENT_PAYLOAD_VERSION, loaded.pokedex.payloadVersion)

        val updatedPayload = payload.deepCopy().apply { addProperty("note", "updated") }
        val next = loaded.copy(
            party = loaded.party.copy(slots = mapOf(0 to storedPokemon("pikachu", 25))),
            pokedex = loaded.pokedex.copy(payload = updatedPayload),
        )
        val nextSaved = repository.save(next).await()
        assertEquals(2L, nextSaved.pokedex.revision)
        val after = repository.load(owner).await()
        assertEquals(updatedPayload, after.pokedex.payload)
        assertEquals(25, after.party.get(0)?.level)
    }

    @Test
    fun `stale pokedex revision is rejected and writes nothing`() {
        val owner = UUID.randomUUID()
        val payload = JsonObject().apply { addProperty("seen", "cobblemon:pikachu") }
        val initial = emptyStores(owner).copy(pokedex = StoredPokedex(owner, payload))
        val saved = repository.save(initial).await()
        assertEquals(1L, saved.pokedex.revision)

        val current = repository.load(owner).await()
        val nextPayload = JsonObject().apply { addProperty("seen", "cobblemon:bulbasaur") }
        val next = current.copy(pokedex = current.pokedex.copy(payload = nextPayload))
        val nextSaved = repository.save(next).await()
        assertEquals(2L, nextSaved.pokedex.revision)

        val stale = nextSaved.copy(
            party = nextSaved.party.copy(slots = mapOf(0 to storedPokemon("pikachu", 25))),
            pokedex = nextSaved.pokedex.copy(
                payload = JsonObject().apply { addProperty("seen", "stale") },
                revision = 1L,
            ),
        )
        val failure = assertThrows(ExecutionException::class.java) {
            repository.save(stale).await()
        }
        assertTrue(failure.cause is StorageConflictException, "got ${failure.cause}")

        val after = repository.load(owner).await()
        assertEquals(2L, after.pokedex.revision)
        assertEquals(nextPayload, after.pokedex.payload)
        assertTrue(after.party.slots.isEmpty())
    }

    @Test
    fun `pc box configuration is saved and loaded atomically with stores`() {
        val owner = UUID.randomUUID()
        val payload = JsonObject().apply {
            add("boxes", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("index", 2)
                    addProperty("name", "Team")
                    addProperty("wallpaper", "forest")
                })
            })
        }
        val initial = emptyStores(owner).copy(pcBoxes = StoredPcBoxes(owner, payload, revision = 0))
        val saved = repository.save(initial).await()
        assertEquals(1L, saved.pcBoxes.revision)
        assertEquals(payload, saved.pcBoxes.payload)

        val loaded = repository.load(owner).await()
        assertEquals(1L, loaded.pcBoxes.revision)
        assertEquals(payload, loaded.pcBoxes.payload)
        assertEquals(StoredPcBoxes.CURRENT_PAYLOAD_VERSION, loaded.pcBoxes.payloadVersion)

        val stale = loaded.copy(
            party = loaded.party.copy(slots = mapOf(0 to storedPokemon("pikachu", 25))),
            pcBoxes = loaded.pcBoxes.copy(revision = 0),
        )
        val failure = assertThrows(ExecutionException::class.java) {
            repository.save(stale).await()
        }
        assertTrue(failure.cause is StorageConflictException, "got ${failure.cause}")
        val after = repository.load(owner).await()
        assertEquals(1L, after.pcBoxes.revision)
        assertEquals(payload, after.pcBoxes.payload)
        assertTrue(after.party.slots.isEmpty())
    }
}
