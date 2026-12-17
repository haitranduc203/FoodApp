package com.example.foodapp.data.repository

import com.google.android.gms.tasks.Task
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

internal suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        if (!cont.isActive) return@addOnCompleteListener
        val exception = task.exception
        when {
            exception != null -> cont.resumeWithException(exception)
            task.isCanceled -> cont.cancel()
            else -> cont.resume(task.result)
        }
    }
}
