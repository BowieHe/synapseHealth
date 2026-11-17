package dev.garminhealthsync.ui

import dev.garminhealthsync.data.garmin.PersonalApiException
import java.io.IOException

fun syncErrorMessage(error: Throwable): String = when (error) {
    is PersonalApiException -> when (error.statusCode) {
        401, 403 -> "Garmin 密钥无效或已过期，请重新输入。"
        429 -> "Garmin 请求过于频繁，请稍后重试。"
        else -> "Garmin 服务暂时不可用，请稍后重试。"
    }
    is IOException -> "网络连接失败，请稍后重试。"
    is SecurityException -> "Health Connect 权限已撤销，请重新授权。"
    else -> "同步未完成，请检查连接和授权后重试。"
}