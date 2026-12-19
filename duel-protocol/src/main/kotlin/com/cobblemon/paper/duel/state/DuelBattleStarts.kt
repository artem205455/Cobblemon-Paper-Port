package com.cobblemon.paper.duel.state

/**
 * One-shot claims for forwarded START messages so a duplicate delivery cannot
 * start a second battle for the same duel. Claims survive only for the latest
 * [capacity] requests to keep memory bounded.
 */
class DuelBattleStarts(private val capacity: Int = DEFAULT_CAPACITY) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val claimed = LinkedHashSet<String>()

    @Synchronized
    fun claim(requestId: String): Boolean {
        require(requestId.isNotBlank()) { "requestId must not be blank" }
        if (!claimed.add(requestId)) return false
        while (claimed.size > capacity) {
            val iterator = claimed.iterator()
            iterator.next()
            iterator.remove()
        }
        return true
    }

    @Synchronized
    fun release(requestId: String) {
        claimed.remove(requestId)
    }

    @Synchronized
    fun contains(requestId: String): Boolean = requestId in claimed

    @Synchronized
    fun size(): Int = claimed.size

    @Synchronized
    fun clear() {
        claimed.clear()
    }

    companion object {
        const val DEFAULT_CAPACITY = 512
    }
}
