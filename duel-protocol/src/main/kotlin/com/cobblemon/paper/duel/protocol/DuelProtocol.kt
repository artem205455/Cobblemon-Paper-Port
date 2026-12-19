package com.cobblemon.paper.duel.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.util.Locale
import java.util.UUID

/**
 * Binary wire format shared by the Paper duel commands and the Velocity duel
 * router. Paper sends a [Type.REQUEST] through plugin messaging; Velocity
 * validates it, stores it while both players switch to the Duels server and
 * forwards a [Type.START] message to that server with the selected Pokémon
 * payload.
 */
object DuelProtocol {
    const val CHANNEL = "cobblemonpaper:duel"
    const val VERSION = 1
    const val MAX_MESSAGE_BYTES = 32_767
    private const val MAX_FIELD_BYTES = 1_000_000
    private const val MAGIC = "cobblemonpaper-duel"
    private const val MINECRAFT_PLAYER_NAME = 32
    private const val MAX_SUMMARY_LENGTH = 256

    enum class Type(val id: Int) {
        REQUEST(1),
        START(2);

        companion object {
            fun fromId(id: Int): Type? = entries.firstOrNull { it.id == id }
        }
    }

    data class DuelMessage(
        val type: Type,
        val requestId: String,
        val requesterId: UUID,
        val requesterName: String,
        val targetId: UUID,
        val targetName: String,
        val selectedSlotType: String,
        val selectedSlot: Int,
        val selectedPokemonJson: String,
        val selectedSummary: String,
    )

    fun encode(message: DuelMessage): ByteArray {
        validate(message)
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeInt(VERSION)
            writeString(out, MAGIC)
            out.writeInt(message.type.id)
            writeString(out, message.requestId)
            writeString(out, message.requesterId.toString())
            writeString(out, message.requesterName)
            writeString(out, message.targetId.toString())
            writeString(out, message.targetName)
            writeString(out, message.selectedSlotType)
            out.writeInt(message.selectedSlot)
            writeString(out, message.selectedPokemonJson)
            writeString(out, message.selectedSummary)
        }
        val bytes = buffer.toByteArray()
        require(bytes.size <= MAX_MESSAGE_BYTES) {
            "Duel message is ${bytes.size} bytes; maximum is $MAX_MESSAGE_BYTES"
        }
        return bytes
    }

    fun decode(data: ByteArray): DuelMessage {
        require(data.isNotEmpty()) { "Empty duel message" }
        val input = DataInputStream(ByteArrayInputStream(data))
        try {
            val version = input.readInt()
            require(version == VERSION) { "Unsupported duel protocol version $version" }
            val magic = readString(input, "header")
            require(magic == MAGIC) { "Unexpected duel message header" }
            val typeId = input.readInt()
            val type = Type.fromId(typeId)
                ?: throw IllegalArgumentException("Unknown duel message type $typeId")
            val requestId = readString(input, "requestId")
            val requesterId = readUuid(readString(input, "requesterId"), "requesterId")
            val requesterName = readString(input, "requesterName")
            val targetId = readUuid(readString(input, "targetId"), "targetId")
            val targetName = readString(input, "targetName")
            val selectedSlotType = readString(input, "selectedSlotType")
            val selectedSlot = input.readInt()
            val selectedPokemonJson = readString(input, "selectedPokemonJson")
            val selectedSummary = readString(input, "selectedSummary")
            require(input.available() == 0) { "Duel message has trailing bytes" }
            val message = DuelMessage(
                type = type,
                requestId = requestId,
                requesterId = requesterId,
                requesterName = requesterName,
                targetId = targetId,
                targetName = targetName,
                selectedSlotType = selectedSlotType,
                selectedSlot = selectedSlot,
                selectedPokemonJson = selectedPokemonJson,
                selectedSummary = selectedSummary,
            )
            validate(message)
            return message
        } catch (e: EOFException) {
            throw IllegalArgumentException("Truncated duel message", e)
        }
    }

    fun validate(message: DuelMessage) {
        validateUuid(message.requestId, "requestId")
        require(message.requesterId != message.targetId) { "A player cannot duel themselves" }
        validateName(message.requesterName, "requesterName")
        validateName(message.targetName, "targetName")
        val slotType = message.selectedSlotType.lowercase(Locale.ROOT)
        require(slotType == "party" || slotType == "pc") {
            "selectedSlotType must be 'party' or 'pc'"
        }
        require(message.selectedSlot >= 0) { "selectedSlot must not be negative" }
        if (slotType == "party") {
            require(message.selectedSlot < 6) { "Party slot must be in 0..5" }
        } else {
            require(message.selectedSlot < 900) { "PC slot must be in 0..899" }
        }
        require(message.selectedPokemonJson.isNotBlank()) { "selectedPokemonJson must not be blank" }
        require(message.selectedSummary.isNotBlank()) { "selectedSummary must not be blank" }
        require(message.selectedSummary.length <= MAX_SUMMARY_LENGTH) {
            "selectedSummary is too long"
        }
    }

    private fun validateUuid(value: String, field: String) {
        require(value.isNotBlank()) { "$field must not be blank" }
        try {
            UUID.fromString(value)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid $field '$value'", e)
        }
    }

    private fun validateName(value: String, field: String) {
        require(value.isNotBlank()) { "$field must not be blank" }
        require(value.length <= MINECRAFT_PLAYER_NAME) { "$field is too long" }
    }

    private fun readUuid(value: String, field: String): UUID {
        validateUuid(value, field)
        return UUID.fromString(value)
    }

    private fun writeString(out: DataOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readString(input: DataInputStream, field: String): String {
        val size = input.readInt()
        require(size in 0..MAX_FIELD_BYTES) { "$field has invalid length $size" }
        val bytes = ByteArray(size)
        input.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }
}
