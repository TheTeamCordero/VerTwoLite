package com.parejaplay.ui

class ChatMessage(val mine: Boolean, val text: String, val at: Long)

/** Cola corta de mensajes que caducan solos. Lógica pura (sin Android): fácil de probar. */
class ChatBuffer(
    private val maxItems: Int,
    private val lifeMs: Long,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val items = ArrayDeque<ChatMessage>()

    val messages: List<ChatMessage> get() = items
    val isEmpty: Boolean get() = items.isEmpty()

    fun add(mine: Boolean, text: String) {
        items.addLast(ChatMessage(mine, text, clock()))
        while (items.size > maxItems) items.removeFirst()
    }

    /** Quita los mensajes vencidos. Devuelve true si cambió algo. */
    fun prune(): Boolean {
        val now = clock()
        return items.removeAll { now - it.at >= lifeMs }
    }

    fun clear() { items.clear() }
}
