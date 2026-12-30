package uy.kohesive.injekt.api

import java.lang.reflect.Type

/**
 * MangaFlow's minimal Injekt registry (Mihon source-api host stub).
 *
 * Upstream Mihon bundles the kohesive Injekt library; extensions only ever
 * *read* from it (`Injekt.get<T>()`, `by injectLazy()`). Only the host writes
 * to it, so this is deliberately a tiny singleton/factory map:
 * register everything (Context, Application, NetworkHelper, ...) before
 * instantiating any extension source.
 */
object InjektRegistry {

    private val lock = Any()
    private val instances = HashMap<Class<*>, Any>()
    private val typeInstances = HashMap<Type, Any>()
    private val factories = HashMap<Type, () -> Any>()

    fun register(type: Class<*>, instance: Any) {
        synchronized(lock) {
            instances[type] = instance
            typeInstances[type] = instance
        }
    }

    fun register(type: Type, instance: Any) {
        synchronized(lock) {
            typeInstances[type] = instance
        }
    }

    fun registerFactory(type: Type, factory: () -> Any) {
        synchronized(lock) {
            factories[type] = factory
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> getInstance(type: Class<T>): T? {
        synchronized(lock) {
            (instances[type] ?: typeInstances[type])?.let { return it as T }
            val factory = factories[type] ?: return null
            val created = factory() as T
            instances[type] = created as Any
            typeInstances[type] = created as Any
            return created
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> getInstance(type: Type): T? {
        synchronized(lock) {
            (typeInstances[type] ?: instances[type])?.let { return it as T }
            val factory = factories[type] ?: return null
            val created = factory() as T
            typeInstances[type] = created
            return created
        }
    }

    fun hasInstance(type: Type): Boolean = synchronized(lock) {
        typeInstances.containsKey(type) || instances.containsKey(type) || factories.containsKey(type)
    }

    /** Host/test convenience; not part of upstream Injekt. */
    fun clear() {
        synchronized(lock) {
            instances.clear()
            typeInstances.clear()
            factories.clear()
        }
    }
}
