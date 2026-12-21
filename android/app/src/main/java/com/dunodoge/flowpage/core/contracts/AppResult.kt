package com.dunodoge.flowpage.core.contracts

/**
 * Typed result of a fallible operation (design 2.4 / D19). Callers branch on [Success] / [Failure];
 * no raw exception or transport response ever escapes through this type.
 */
sealed interface AppResult<out T> {

    data class Success<T>(val value: T) : AppResult<T>

    data class Failure(val error: AppError) : AppResult<Nothing>
}

/** Returns the success value, or null on failure. */
fun <T> AppResult<T>.getOrNull(): T? = when (this) {
    is AppResult.Success -> value
    is AppResult.Failure -> null
}