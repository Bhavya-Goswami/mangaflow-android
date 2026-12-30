@file:Suppress("NOTHING_TO_INLINE")

package uy.kohesive.injekt.api

import java.lang.reflect.Type

/**
 * The global scope behind `uy.kohesive.injekt.Injekt`. Delegates to
 * [InjektRegistry]; registration is host-only (before sources are created).
 */
open class InjektScope : InjektFactory {

    override fun <R : Any> getInstance(forType: Type): R {
        return InjektRegistry.getInstance<R>(forType)
            ?: throw InjektionException("$forType is not registered in Injekt (MangaFlow host)")
    }

    override fun <R : Any> getInstanceOrElse(forType: Type, default: R): R =
        InjektRegistry.getInstance<R>(forType) ?: default

    override fun <R : Any> getInstanceOrElse(forType: Type, default: () -> R): R =
        InjektRegistry.getInstance<R>(forType) ?: default()

    override fun <R : Any> getInstanceOrNull(forType: Type): R? =
        InjektRegistry.getInstance<R>(forType)

    fun register(type: Class<*>, instance: Any) = InjektRegistry.register(type, instance)

    fun register(type: Type, instance: Any) = InjektRegistry.register(type, instance)

    fun <T : Any> addSingleton(forType: TypeReference<T>, instance: T) {
        InjektRegistry.register(forType.type, instance)
    }

    inline fun <reified T : Any> addSingleton(instance: T) {
        InjektRegistry.register(fullType<T>().type, instance)
    }

    inline fun <reified T : Any> injectLazy(): Lazy<T> {
        return lazy { getInstance(fullType<T>().type) }
    }

    inline fun <reified T : Any> injectValue(): Lazy<T> {
        return lazyOf(getInstance(fullType<T>().type))
    }
}
