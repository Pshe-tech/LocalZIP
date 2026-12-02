package com.aistudio.sevenzipmobile.domain.model

sealed class ArchiveResult<out T> {
    data class Success<out T>(val data: T) : ArchiveResult<T>()
    data class Error(val error: ArchiveError) : ArchiveResult<Nothing>()

    val isSuccess: Boolean get() = this is Success
    val isError: Boolean get() = this is Error

    fun getOrNull(): T? = (this as? Success)?.data
    fun errorOrNull(): ArchiveError? = (this as? Error)?.error

    inline fun <R> map(transform: (T) -> R): ArchiveResult<R> = when (this) {
        is Success -> Success(transform(data))
        is Error -> this
    }

    inline fun <R> fold(
        onSuccess: (T) -> R,
        onError: (ArchiveError) -> R,
    ): R = when (this) {
        is Success -> onSuccess(data)
        is Error -> onError(error)
    }
}
