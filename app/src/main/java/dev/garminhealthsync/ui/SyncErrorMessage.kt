package dev.garminhealthsync.ui

import androidx.annotation.StringRes
import dev.garminhealthsync.R
import dev.garminhealthsync.data.garmin.PersonalApiException
import java.io.IOException

@StringRes
fun syncErrorMessageRes(error: Throwable): Int = when (error) {
    is PersonalApiException -> when (error.statusCode) {
        401, 403 -> R.string.error_key_invalid
        429 -> R.string.error_rate_limited
        else -> R.string.error_garmin_unavailable
    }
    is IOException -> R.string.error_network
    is SecurityException -> R.string.error_permission_revoked
    else -> R.string.error_generic
}
