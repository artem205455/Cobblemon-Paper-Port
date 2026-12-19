package com.cobblemon.paper.plugin.duel

import com.cobblemon.paper.duel.protocol.DuelProtocol
import com.cobblemon.paper.duel.state.DuelSession
import com.cobblemon.paper.engine.data.PokemonJsonCodec
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.storage.StoreType
import com.google.gson.JsonParser
import java.util.Locale
import java.util.UUID

/** Converts engine Pokémon selections into duel wire messages and back. */
object DuelPayloads {
    /** One player's selected Pokémon and the party/PC slot it came from. */
    data class Selection(
        val slotType: StoreType,
        val slot: Int,
        val pokemon: Pokemon,
        val summary: String,
    )

    fun selection(slotType: StoreType, slot: Int, pokemon: Pokemon): Selection =
        Selection(slotType, slot, pokemon, pokemon.describe())

    /** Builds the final REQUEST from a state machine session with both locked choices. */
    fun createRequest(session: DuelSession): DuelProtocol.DuelMessage {
        val requester = session.requesterSelection
            ?: throw IllegalArgumentException("The requester has not confirmed a Pokémon.")
        val target = session.targetSelection
            ?: throw IllegalArgumentException("The target has not confirmed a Pokémon.")
        return DuelProtocol.DuelMessage(
            type = DuelProtocol.Type.REQUEST,
            requestId = session.duelId,
            requesterId = session.requesterId,
            requesterName = session.requesterName,
            targetId = session.targetId,
            targetName = session.targetName,
            selectedSlotType = requester.slotType,
            selectedSlot = requester.slot,
            selectedPokemonJson = requester.pokemonJson,
            selectedSummary = requester.summary,
            targetSelectedSlotType = target.slotType,
            targetSelectedSlot = target.slot,
            targetSelectedPokemonJson = target.pokemonJson,
            targetSelectedSummary = target.summary,
        )
    }

    /** Builds a REQUEST carrying both players' selected Pokémon. */
    fun createRequest(
        requestId: UUID,
        requesterId: UUID,
        requesterName: String,
        targetId: UUID,
        targetName: String,
        requester: Selection,
        target: Selection,
        codec: PokemonJsonCodec,
    ): DuelProtocol.DuelMessage = DuelProtocol.DuelMessage(
        type = DuelProtocol.Type.REQUEST,
        requestId = requestId.toString(),
        requesterId = requesterId,
        requesterName = requesterName,
        targetId = targetId,
        targetName = targetName,
        selectedSlotType = requester.slotType.name.lowercase(Locale.ROOT),
        selectedSlot = requester.slot,
        selectedPokemonJson = codec.encode(requester.pokemon).toString(),
        selectedSummary = requester.summary,
        targetSelectedSlotType = target.slotType.name.lowercase(Locale.ROOT),
        targetSelectedSlot = target.slot,
        targetSelectedPokemonJson = codec.encode(target.pokemon).toString(),
        targetSelectedSummary = target.summary,
    )

    fun decodeSelections(
        message: DuelProtocol.DuelMessage,
        codec: PokemonJsonCodec,
    ): Pair<Pokemon, Pokemon> = decodeSelected(message, codec) to decodeTargetSelected(message, codec)

    fun decodeSelected(
        message: DuelProtocol.DuelMessage,
        codec: PokemonJsonCodec,
    ): Pokemon = decodePokemon(message.selectedPokemonJson, "Selected", codec)

    fun decodeTargetSelected(
        message: DuelProtocol.DuelMessage,
        codec: PokemonJsonCodec,
    ): Pokemon = decodePokemon(message.targetSelectedPokemonJson, "Target selected", codec)

    private fun decodePokemon(json: String, label: String, codec: PokemonJsonCodec): Pokemon {
        val parsed = try {
            JsonParser.parseString(json)
        } catch (e: RuntimeException) {
            throw IllegalArgumentException("Invalid $label Pokémon JSON", e)
        }
        require(parsed.isJsonObject) { "$label Pokémon payload must be a JSON object" }
        return codec.decode(parsed.asJsonObject)
    }
}
