package com.nuvio.app.livetv.data

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * A thread-safe map that keeps only the [maxSize] most recently used entries, so remembered
 * lookups (posters, matches, details) can't grow without limit over a long session.
 */
internal fun <K, V> boundedCache(maxSize: Int): MutableMap<K, V> = LruMap(maxSize)

/** The set version of [boundedCache]. */
internal fun <K> boundedSet(maxSize: Int): MutableSet<K> = LruSet(maxSize)

private class LruMap<K, V>(private val maxSize: Int) : MutableMap<K, V> {
    private val lock = SynchronizedObject()
    private val map = LinkedHashMap<K, V>()

    private fun getLocked(key: K): V? {
        if (!map.containsKey(key)) return null
        val value = map.remove(key)
        @Suppress("UNCHECKED_CAST")
        map[key] = value as V
        return value
    }

    private fun putLocked(key: K, value: V): V? {
        val old = if (map.containsKey(key)) map.remove(key) else null
        map[key] = value
        if (map.size > maxSize) map.remove(map.keys.first())
        return old
    }

    override val size: Int get() = synchronized(lock) { map.size }
    override fun isEmpty(): Boolean = synchronized(lock) { map.isEmpty() }
    override fun containsKey(key: K): Boolean = synchronized(lock) { map.containsKey(key) }
    override fun containsValue(value: V): Boolean = synchronized(lock) { map.containsValue(value) }
    override fun get(key: K): V? = synchronized(lock) { getLocked(key) }
    override fun put(key: K, value: V): V? = synchronized(lock) { putLocked(key, value) }
    override fun remove(key: K): V? = synchronized(lock) { map.remove(key) }
    override fun putAll(from: Map<out K, V>) {
        synchronized(lock) { from.forEach { (key, value) -> putLocked(key, value) } }
    }
    override fun clear() { synchronized(lock) { map.clear() } }

    override val keys: MutableSet<K> get() = LruKeys()
    override val values: MutableCollection<V> get() = LruValues()
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> get() = LruEntries()

    private inner class LruKeys : MutableSet<K> {
        override val size: Int get() = synchronized(lock) { map.size }
        override fun isEmpty(): Boolean = synchronized(lock) { map.isEmpty() }
        override fun contains(element: K): Boolean = synchronized(lock) { map.containsKey(element) }
        override fun containsAll(elements: Collection<K>): Boolean = synchronized(lock) { map.keys.containsAll(elements) }
        override fun iterator(): MutableIterator<K> {
            val snapshot = synchronized(lock) { map.keys.toList() }
            return RemovingIterator(snapshot) { key -> synchronized(lock) { map.remove(key) != null } }
        }
        override fun add(element: K): Boolean = unsupported()
        override fun addAll(elements: Collection<K>): Boolean = unsupported()
        override fun remove(element: K): Boolean = synchronized(lock) { map.remove(element) != null }
        override fun removeAll(elements: Collection<K>): Boolean = synchronized(lock) {
            var changed = false
            for (element in elements) if (map.remove(element) != null) changed = true
            changed
        }
        override fun retainAll(elements: Collection<K>): Boolean = synchronized(lock) {
            val keep = elements.toSet()
            val before = map.size
            map.keys.retainAll(keep)
            map.size != before
        }
        override fun clear() { synchronized(lock) { map.clear() } }
    }

    private inner class LruValues : MutableCollection<V> {
        override val size: Int get() = synchronized(lock) { map.size }
        override fun isEmpty(): Boolean = synchronized(lock) { map.isEmpty() }
        override fun contains(element: V): Boolean = synchronized(lock) { map.containsValue(element) }
        override fun containsAll(elements: Collection<V>): Boolean = synchronized(lock) { map.values.containsAll(elements) }
        override fun iterator(): MutableIterator<V> {
            val snapshot = synchronized(lock) { map.entries.map { it.key to it.value } }
            val inner = RemovingIterator(snapshot) { (key, _) -> synchronized(lock) { map.remove(key) != null } }
            return object : MutableIterator<V> {
                override fun hasNext(): Boolean = inner.hasNext()
                override fun next(): V = inner.next().second
                override fun remove() = inner.remove()
            }
        }
        override fun add(element: V): Boolean = unsupported()
        override fun addAll(elements: Collection<V>): Boolean = unsupported()
        override fun remove(element: V): Boolean = synchronized(lock) {
            val key = map.entries.firstOrNull { it.value == element }?.key ?: return@synchronized false
            map.remove(key) != null
        }
        override fun removeAll(elements: Collection<V>): Boolean = synchronized(lock) {
            val remove = elements.toSet()
            var changed = false
            for (key in map.keys.toList()) {
                if (remove.any { it == map[key] } && map.remove(key) != null) changed = true
            }
            changed
        }
        override fun retainAll(elements: Collection<V>): Boolean = synchronized(lock) {
            val keep = elements.toSet()
            var changed = false
            for (key in map.keys.toList()) {
                if (keep.none { it == map[key] } && map.remove(key) != null) changed = true
            }
            changed
        }
        override fun clear() { synchronized(lock) { map.clear() } }
    }

    private inner class LruEntries : MutableSet<MutableMap.MutableEntry<K, V>> {
        override val size: Int get() = synchronized(lock) { map.size }
        override fun isEmpty(): Boolean = synchronized(lock) { map.isEmpty() }
        override fun contains(element: MutableMap.MutableEntry<K, V>): Boolean = synchronized(lock) {
            map.containsKey(element.key) && map[element.key] == element.value
        }
        override fun containsAll(elements: Collection<MutableMap.MutableEntry<K, V>>): Boolean = elements.all { contains(it) }
        override fun iterator(): MutableIterator<MutableMap.MutableEntry<K, V>> {
            @Suppress("UNCHECKED_CAST")
            val snapshot = synchronized(lock) {
                map.entries.map { it.key to it.value }.toMutableList()
            }
            return object : MutableIterator<MutableMap.MutableEntry<K, V>> {
                private var index = 0
                private var last: MutableMap.MutableEntry<K, V>? = null
                override fun hasNext(): Boolean = index < snapshot.size
                override fun next(): MutableMap.MutableEntry<K, V> {
                    if (index >= snapshot.size) throw NoSuchElementException()
                    val (key, value) = snapshot[index++]
                    val entry = ViewEntry(key, value)
                    last = entry
                    return entry
                }
                override fun remove() {
                    val entry = last ?: throw IllegalStateException()
                    synchronized(lock) { map.remove(entry.key) }
                    last = null
                }
            }
        }
        override fun add(element: MutableMap.MutableEntry<K, V>): Boolean = unsupported()
        override fun addAll(elements: Collection<MutableMap.MutableEntry<K, V>>): Boolean = unsupported()
        override fun remove(element: MutableMap.MutableEntry<K, V>): Boolean = synchronized(lock) {
            if (map.containsKey(element.key) && map[element.key] == element.value) map.remove(element.key) != null else false
        }
        override fun removeAll(elements: Collection<MutableMap.MutableEntry<K, V>>): Boolean = synchronized(lock) {
            var changed = false
            for (element in elements) {
                if (map.containsKey(element.key) && map[element.key] == element.value && map.remove(element.key) != null) changed = true
            }
            changed
        }
        override fun retainAll(elements: Collection<MutableMap.MutableEntry<K, V>>): Boolean = synchronized(lock) {
            val keep = elements.map { it.key to it.value }
            var changed = false
            for (key in map.keys.toList()) {
                if (keep.none { (k, v) -> k == key && v == map[key] } && map.remove(key) != null) changed = true
            }
            changed
        }
        override fun clear() { synchronized(lock) { map.clear() } }
    }

    private inner class ViewEntry(override val key: K, private var current: V) : MutableMap.MutableEntry<K, V> {
        @Suppress("UNCHECKED_CAST")
        override val value: V get() = synchronized(lock) { if (map.containsKey(key)) map[key] as V else current }
        override fun setValue(newValue: V): V {
            val old = value
            current = newValue
            put(key, newValue)
            return old
        }
    }

    private fun unsupported(): Boolean =
        throw UnsupportedOperationException("Adding to a map view is not supported")
}

private class LruSet<K>(private val maxSize: Int) : MutableSet<K> {
    private val lock = SynchronizedObject()
    private val items = LinkedHashSet<K>()

    private fun addLocked(element: K): Boolean {
        if (element in items) {
            items.remove(element)
            items.add(element)
            return false
        }
        items.add(element)
        if (items.size > maxSize) items.remove(items.first())
        return true
    }

    override val size: Int get() = synchronized(lock) { items.size }
    override fun isEmpty(): Boolean = synchronized(lock) { items.isEmpty() }
    override fun contains(element: K): Boolean = synchronized(lock) { items.contains(element) }
    override fun containsAll(elements: Collection<K>): Boolean = synchronized(lock) { items.containsAll(elements) }
    override fun add(element: K): Boolean = synchronized(lock) { addLocked(element) }
    override fun addAll(elements: Collection<K>): Boolean = synchronized(lock) {
        var changed = false
        for (element in elements) if (addLocked(element)) changed = true
        changed
    }
    override fun remove(element: K): Boolean = synchronized(lock) { items.remove(element) }
    override fun removeAll(elements: Collection<K>): Boolean = synchronized(lock) {
        var changed = false
        for (element in elements) if (items.remove(element)) changed = true
        changed
    }
    override fun retainAll(elements: Collection<K>): Boolean = synchronized(lock) {
        items.retainAll(elements.toSet())
    }
    override fun clear() { synchronized(lock) { items.clear() } }
    override fun iterator(): MutableIterator<K> {
        val snapshot = synchronized(lock) { items.toList() }
        return RemovingIterator(snapshot) { element -> synchronized(lock) { items.remove(element) } }
    }
}

private class RemovingIterator<T>(
    private val items: List<T>,
    private val onRemove: (T) -> Boolean
) : MutableIterator<T> {
    private var index = 0
    private var last: T? = null
    private var hasLast = false

    override fun hasNext(): Boolean = index < items.size

    override fun next(): T {
        if (index >= items.size) throw NoSuchElementException()
        val item = items[index++]
        last = item
        hasLast = true
        return item
    }

    override fun remove() {
        if (!hasLast) throw IllegalStateException()
        @Suppress("UNCHECKED_CAST")
        onRemove(last as T)
        last = null
        hasLast = false
    }
}
