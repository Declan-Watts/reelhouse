package dev.wattz.plexui.ui.title

internal enum class RequestStatus {
    Available,
    Requesting,
    Requested,
    ConfirmingCancel,
    Cancelling;

    val isRequested: Boolean get() = this == Requested || this == ConfirmingCancel || this == Cancelling
    val isUpdating: Boolean get() = this == Requesting || this == Cancelling

    fun press(): RequestStatus = when (this) {
        Available -> Requesting
        Requested -> ConfirmingCancel
        else -> this
    }

    fun answerCancel(confirm: Boolean): RequestStatus = when {
        this != ConfirmingCancel -> this
        confirm -> Cancelling
        else -> Requested
    }

    fun finish(success: Boolean): RequestStatus = when (this) {
        Requesting -> if (success) Requested else Available
        Cancelling -> if (success) Available else Requested
        else -> this
    }
}
