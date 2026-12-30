package uy.kohesive.injekt.api

import java.lang.reflect.Array
import java.lang.reflect.GenericArrayType
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.TypeVariable
import java.lang.reflect.WildcardType

interface TypeReference<T> {
    val type: Type
}

abstract class FullTypeReference<T> protected constructor() : TypeReference<T> {
    override val type: Type = javaClass.getGenericSuperclass().let { superClass ->
        if (superClass is Class<*>) {
            throw IllegalArgumentException(
                "Internal error: TypeReference constructed without actual type information",
            )
        }
        (superClass as ParameterizedType).getActualTypeArguments()[0]
    }
}

inline fun <reified T : Any> typeRef(): FullTypeReference<T> = object : FullTypeReference<T>() {}

inline fun <reified T : Any> fullType(): FullTypeReference<T> = object : FullTypeReference<T>() {}

@Suppress("UNCHECKED_CAST")
fun Type.erasedType(): Class<Any> {
    return when (this) {
        is Class<*> -> this as Class<Any>
        is ParameterizedType -> getRawType().erasedType()
        is GenericArrayType -> {
            val elementType = getGenericComponentType().erasedType()
            Array.newInstance(elementType, 0).javaClass as Class<Any>
        }
        is TypeVariable<*> -> throw IllegalStateException("Not sure what to do here yet")
        is WildcardType -> getUpperBounds()[0].erasedType()
        else -> throw IllegalStateException("Should not get here.")
    }
}
