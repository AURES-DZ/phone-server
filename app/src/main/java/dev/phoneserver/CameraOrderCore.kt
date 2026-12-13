package dev.phoneserver

/**
 * The IPCam gallery order: the user's saved order first, then everything the user has not placed
 * yet (newest name first, which is how Android writes capture names). Pure so the ordering can be
 * tested without a phone, and stable so polling never reshuffles the grid under the reader.
 */
object CameraOrderCore {
    /** [names] arranged by [saved]. Unknown names keep their incoming order at the end. */
    fun arrange(names: List<String>, saved: List<String>): List<String> {
        val present = names.toSet()
        val head = saved.filter { it in present }.distinct()
        val seen = head.toSet()
        return head + names.filterNot { it in seen }
    }

    /** The saved list with the names that no longer exist removed (after a delete). */
    fun keepExisting(saved: List<String>, names: List<String>): List<String> {
        val present = names.toSet()
        return saved.filter { it in present }.distinct()
    }

    /** [names] with [name] moved by [delta] (-1 up, +1 down) inside its own bounds. */
    fun move(names: List<String>, name: String, delta: Int): List<String> {
        val list = names.toMutableList()
        val at = list.indexOf(name)
        if (at < 0) return names
        val to = (at + delta).coerceIn(0, list.lastIndex)
        if (to == at) return names
        list.removeAt(at)
        list.add(to, name)
        return list
    }
}
