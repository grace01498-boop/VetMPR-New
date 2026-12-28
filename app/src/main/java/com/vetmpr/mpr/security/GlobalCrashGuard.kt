package com.vetmpr.mpr.security

import android.content.Context
import com.vetmpr.mpr.data.AuditCategory
import com.vetmpr.mpr.data.AuditLogStore

/**
 * Global uncaught exception handler that captures a redacted local crash report
 * before handing control back to the OS default handler.
 */
object GlobalCrashGuard {
    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            AuditLogStore.saveCrashReport(appCtx, thread.name, throwable)
            AuditLogStore.log(
                appCtx,
                AuditCategory.ERROR,
                "App crash captured",
                "${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}"
            )
            previous?.uncaughtException(thread, throwable)
        }
    }
}
