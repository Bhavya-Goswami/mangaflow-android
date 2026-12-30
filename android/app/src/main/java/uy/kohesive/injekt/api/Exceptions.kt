package uy.kohesive.injekt.api

/** Thrown when a type was looked up in Injekt but nothing was registered for it. */
class InjektionException(message: String) : RuntimeException(message)
