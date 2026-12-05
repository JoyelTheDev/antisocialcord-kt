package night.milkyway.antisocialcord.internal.utils

internal class FrameQueue(private val capacity: Int) {
    internal data class Entry(val frame: String, val onDropped: (() -> Unit)? = null)

    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val frames = ArrayDeque<Entry>()

    @Synchronized
    fun add(entry: Entry): Entry? {
        val dropped = if (frames.size >= capacity) frames.removeFirst() else null
        frames.addLast(entry)
        return dropped
    }

    @Synchronized
    fun drain(send: (String) -> Boolean) {
        while (true) {
            val entry = frames.firstOrNull() ?: return
            if (!send(entry.frame)) return
            frames.removeFirst()
        }
    }

    @Synchronized
    fun clear(): List<Entry> {
        val entries = frames.toList()
        frames.clear()
        return entries
    }
}
