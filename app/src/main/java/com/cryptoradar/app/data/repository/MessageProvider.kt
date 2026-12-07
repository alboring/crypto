package com.cryptoradar.app.data.repository

import android.content.Context
import androidx.annotation.StringRes

/**
 * Indirection that lets data-layer and ViewModel code emit localized strings without holding a
 * [Context], keeping unit tests free of Android framework stubs.
 */
fun interface MessageProvider {
    fun get(@StringRes resId: Int, vararg args: Any): String
}

class AndroidMessageProvider(context: Context) : MessageProvider {
    private val appContext = context.applicationContext

    override fun get(@StringRes resId: Int, vararg args: Any): String =
        if (args.isEmpty()) appContext.getString(resId) else appContext.getString(resId, *args)
}
