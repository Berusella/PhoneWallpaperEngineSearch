package io.github.berusella.wesearch.log

import `in`.dragonbra.javasteam.util.log.LogListener

/** Forwards selected JavaSteam log lines (see [JavaSteamLogFilter]) to [AppLog]. */
object JavaSteamLogBridge : LogListener {
    override fun onLog(clazz: Class<*>, message: String?, throwable: Throwable?) {
        if (JavaSteamLogFilter.accept(clazz.name, message, isError = false)) {
            AppLog.i("[${clazz.simpleName}] ${message?.trim()}")
        }
    }

    override fun onError(clazz: Class<*>, message: String?, throwable: Throwable?) {
        val text = "[${clazz.simpleName}] ${message?.trim().orEmpty()}"
        if (throwable != null) AppLog.e(text, throwable) else AppLog.i("ERROR $text")
    }
}
