@file:Suppress("NOTHING_TO_INLINE")

package uy.kohesive.injekt

import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.fullType

/**
 * Global Injekt scope, mirroring upstream kohesive Injekt's top-level var.
 *
 * Extensions instantiate against `Injekt.get<NetworkHelper>()` etc., so the
 * host MUST register its singletons (Context, Application, NetworkHelper)
 * in `InjektRegistry` before instantiating extension sources. Lookups are
 * lazy (`by injectLazy()`), so registering late still fails only on use.
 */
@Volatile
var Injekt: InjektScope = InjektScope()

inline fun <reified T : Any> injectLazy(): Lazy<T> {
    return lazy { Injekt.getInstance(fullType<T>().type) }
}

inline fun <reified T : Any> injectValue(): Lazy<T> {
    return lazyOf(Injekt.getInstance(fullType<T>().type))
}

// Keyed injectLazy(key) / injectLogger() delegates from upstream are omitted.
