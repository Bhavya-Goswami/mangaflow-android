@file:Suppress("NOTHING_TO_INLINE")

package uy.kohesive.injekt.api

import uy.kohesive.injekt.Injekt
import java.lang.reflect.Type

/**
 * Minimal subset of upstream kohesive Injekt's `InjektFactory`.
 *
 * Keyed/per-key and logger lookups from upstream are intentionally omitted:
 * Mihon extensions in the wild use plain `Injekt.get<T>()` and
 * `by injectLazy()` only. Add them here if a hosted extension needs them.
 */
interface InjektFactory {
    fun <R : Any> getInstance(forType: Type): R
    fun <R : Any> getInstanceOrElse(forType: Type, default: R): R
    fun <R : Any> getInstanceOrElse(forType: Type, default: () -> R): R
    fun <R : Any> getInstanceOrNull(forType: Type): R?
}

inline fun <R : Any> InjektFactory.get(forType: TypeReference<R>): R = getInstance(forType.type)

inline fun <reified R : Any> InjektFactory.get(): R = getInstance(fullType<R>().type)

inline fun <reified R : Any> InjektFactory.getOrNull(): R? = getInstanceOrNull(fullType<R>().type)

inline fun <reified R : Any> InjektFactory.getOrElse(default: R): R =
    getInstanceOrElse(fullType<R>().type, default)

inline fun <reified R : Any> InjektFactory.getOrElse(noinline default: () -> R): R =
    getInstanceOrElse(fullType<R>().type, default)

inline operator fun <reified R : Any> InjektFactory.invoke(): R = getInstance(fullType<R>().type)

// Free-function forms (extensions commonly `import uy.kohesive.injekt.api.get`).

inline fun <reified T : Any> get(): T = Injekt.get()

inline fun <reified T : Any> getOrNull(): T? = Injekt.getOrNull()
