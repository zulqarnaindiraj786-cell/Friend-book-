package com.friendbook.social.core

import android.content.Context
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.initialization.InitializationStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.function.Consumer

/** Starts GMA initialization away from the UI thread; the SDK callback owns readiness. */
object AdsSdkBootstrap {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @JvmStatic
    fun initialize(context: Context, onReady: Consumer<InitializationStatus>) {
        val appContext = context.applicationContext
        scope.launch {
            MobileAds.initialize(appContext) { status -> onReady.accept(status) }
        }
    }
}
