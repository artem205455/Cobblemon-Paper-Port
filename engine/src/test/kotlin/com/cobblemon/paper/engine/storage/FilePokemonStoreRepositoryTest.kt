package com.cobblemon.paper.engine.storage

import com.cobblemon.paper.engine.core.Identifier
import com.google.gson.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

class FilePokemonStoreRepositoryTest {
    private fun open(directory: Path): FilePokemonStoreRepository =
        FilePokemonStoreRepository.open(directory).get(30, TimeUnit.SECONDS)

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

    private fun freshStores(owner: UUID): StoredPlayerStores = StoredPlayerStores(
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

    @Test
    fun `load returns fresh empty stores with revision zero`(@TempDir directory: Path) {
        val repository = open(directory)
        try {
            val owner = UUID.randomUUID()
            val loaded = repository.load(owner).await()

            assertEquals(owner, loaded.owner)
            assertEquals(0L, loaded.party.revision)
            assertEquals(0L, loaded.pc.revision)
            assertEquals(0L, loaded.pokedex.revision)
            assertEquals(0L, loaded.pcBoxes.revision)
            assertTrue(loaded.party.slots.isEmpty())
            assertTrue(loaded.pc.slots.isEmpty())
            assertEquals(StorageSizes.defaultStoreUuid(owner, StoreType.PARTY), loaded.party.uuid)
            assertEquals(StorageSizes.defaultStoreUuid(owner, StoreType.PC), loaded.pc.uuid)
        } finally {
            repository.close()
        }
    }

    @Test
    fun `save and load round trips stores and payloads`(@TempDir directory: Path) {
        val owner = UUID.randomUUID()
        val partyA = storedPokemon("pikachu", 25)
        val partyB = storedPokemon("bulbasaur", 5)
        val pcA = storedPokemon("eevee", 12)
        val toSave = freshStores(owner)
            .withPartySlots(mapOf(0 to partyA, 5 to partyB))
            .withPcSlots(mapOf(10 to pcA))
            .copy(
                pokedex = StoredPokedex(
                    owner = owner,
                    payload = JsonObject().apply { addProperty("seen", 3) },
                ),
                pcBoxes = StoredPcBoxes(
                    owner = owner,
                    payload = JsonObject().apply { addProperty("box1", "Forest") },
                ),
            )

        val first = open(directory)
        try {
            val saved = first.save(toSave).await()
            assertEquals(1L, saved.party.revision)
            assertEquals(1L, saved.pc.revision)
            assertEquals(1L, saved.pokedex.revision)
            assertEquals(1L, saved.pcBoxes.revision)
            assertEquals(toSave.party.slots, saved.party.slots)
            assertEquals(toSave.pc.slots, saved.pc.slots)
        } finally {
            first.close()
        }

        val second = open(directory)
        try {
            val loaded = second.load(owner).await()
            assertEquals(1L, loaded.party.revision)
            assertEquals(1L, loaded.pc.revision)
            assertEquals("party", loaded.party.position)
            assertEquals("pc", loaded.pc.position)
            assertEquals(toSave.party.slots, loaded.party.slots)
            assertEquals(toSave.pc.slots, loaded.pc.slots)
            assertEquals("payload-pikachu-25", loaded.party.get(0)?.payload?.get("note")?.asString)
            assertEquals(3, loaded.pokedex.payload.get("seen").asInt)
            assertEquals("Forest", loaded.pcBoxes.payload.get("box1").asString)
        } finally {
            second.close()
        }
    }

    @Test
    fun `stale revisions are rejected and write nothing`(@TempDir directory: Path) {
        val owner = UUID.randomUUID()
        val repository = open(directory)
        try {
            val member = storedPokemon("pikachu", 25)
            repository.save(freshStores(owner).withPartySlots(mapOf(0 to member))).await()
            val stale = repository.load(owner).await()
            val next = stale.copy(party = stale.party.copy(slots = stale.party.slots + (1 to storedPokemon("bulbasaur", 5))))
            val savedNext = repository.save(next).await()
            assertEquals(2L, savedNext.party.revision)

            val error = assertThrows(ExecutionException::class.java) {
                repository.save(next).await()
            }
            assertTrue(error.cause is StorageConflictException)

            val pokedexError = assertThrows(ExecutionException::class.java) {
                val fresh = repository.load(owner).await()
                repository.save(
                    fresh.copy(pokedex = fresh.pokedex.copy(revision = fresh.pokedex.revision - 1))
                ).await()
            }
            assertTrue(pokedexError.cause is StorageConflictException)

            val loaded = repository.load(owner).await()
            assertEquals(2L, loaded.party.revision)
            assertEquals(2, loaded.party.slots.size)
        } finally {
            repository.close()
        }
    }

    @Test
    fun `malformed storage file is reported as a storage error`(@TempDir directory: Path) {
        val owner = UUID.randomUUID()
        Files.writeString(directory.resolve("$owner.json"), "{not json", StandardCharsets.UTF_8)
        val repository = open(directory)
        try {
            val error = assertThrows(ExecutionException::class.java) {
                repository.load(owner).await()
            }
            assertTrue(error.cause is StorageException)
        } finally {
            repository.close()
        }
    }
}
