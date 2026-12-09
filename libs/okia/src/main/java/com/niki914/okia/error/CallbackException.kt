package com.niki914.okia.error

// WHY: wraps non-cancellation exceptions from host onEvent callbacks so the loop maps them to non-retryable HookFailed instead of Transport.
class CallbackException(cause: Throwable) : Exception(cause)
