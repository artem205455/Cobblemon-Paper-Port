package com.cobblemon.paper.plugin.duel

import com.cobblemon.paper.duel.protocol.DuelProtocol
import com.cobblemon.paper.engine.data.PokemonJsonCodec
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.storage.StoreType
import com.google.gson.JsonParser
import java.util.Locale
import java.util.UUID

/** Converts an engine Pokémon into the duel wire message and back. */
object DuelPayloads {
    fun createRequest(
        requestId: UUID,
        requesterId: UUID,
        requesterName: String,
        targetId: UUID,
        targetName: String,
        slotType: StoreType,
        slot: Int,
        pokemon: Pokemon,
        codec: PokemonJsonCodec,
    ): DuelProtocol.DuelMessage = DuelProtocol.DuelMessage(
        type = DuelProtocol.Type.REQUEST,
        requestId = requestId.toString(),
        requesterId = requesterId,
        requesterName = requesterName,
        targetId = targetId,
        targetName = targetName,
        selectedSlotType = slotType.name.lowercase(Locale.ROOT),
        selectedSlot = slot,
        selectedPokemonJson = codec.encode(pokemon).toString(),
        selectedSummary = pokemon.describe(),
    )

    fun decodeSelected(
        message: DuelProtocol.DuelMessage,
        codec: PokemonJsonCodec,
    ): Pokemon {
        val parsed = try {
            JsonParser.parseString(message.selectedPokemonJson)
        } catch (e: RuntimeException) {
            throw IllegalArgumentException("Invalid selected Pokémon JSON", e)
        }
        require(parsed.isJsonObject) { "Selected Pokémon payload must be a JSON object" }
        return codec.decode(parsed.asJsonObject)
    }
}
