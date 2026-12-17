package com.cobblemon.paper.plugin.audio

import com.google.gson.JsonParser
import net.kyori.adventure.key.Key
import net.kyori.adventure.sound.Sound
import org.bukkit.Location
import org.bukkit.entity.Player

/**
 * Plays the original Cobblemon sound events (from the original `sounds.json`
 * shipped in the generated resource pack). Unknown events are ignored.
 */
object CobblemonSounds {
    private const val SOUNDS_JSON = "data/cobblemon/port-assets/assets/cobblemon/sounds.json"
    private val events: Set<String>? by lazy {
        val stream = CobblemonSounds::class.java.classLoader.getResourceAsStream(SOUNDS_JSON)
            ?: return@lazy null
        try {
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                JsonParser.parseReader(reader).asJsonObject.keySet().toSet()
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    fun has(event: String): Boolean {
        val keys = events ?: return true
        return event in keys || "cobblemon.$event" in keys
    }

    fun play(player: Player, event: String, volume: Float = 0.7F, pitch: Float = 1F) {
        if (!has(event)) return
        try {
            val sound = Sound.sound(Key.key("cobblemon:$event"), Sound.Source.PLAYER, volume, pitch)
            player.playSound(sound)
        } catch (_: RuntimeException) {
            // A client without the resource pack simply does not hear the sound.
        }
    }

    fun playAt(player: Player, event: String, location: Location, volume: Float = 0.7F, pitch: Float = 1F) {
        if (!has(event)) return
        try {
            val sound = Sound.sound(Key.key("cobblemon:$event"), Sound.Source.PLAYER, volume, pitch)
            player.playSound(sound, location.x, location.y, location.z)
        } catch (_: RuntimeException) {
            // A client without the resource pack simply does not hear the sound.
        }
    }
}
