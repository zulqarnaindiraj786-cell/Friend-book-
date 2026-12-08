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
            // This work runs asynchronously: the caller's try/catch cannot catch SDK
            // exceptions thrown after launch has returned. Keep SDK startup failures
            // from reaching the process uncaught-exception handler (which closes the app).
            try {
                MobileAds.initialize(appContext) { status ->
                    try {
                        onReady.accept(status)
                    } catch (error: Throwable) {
                        android.util.Log.e("FriendBookAds", "Ad SDK ready callback failed", error)
                    }
                }
            } catch (error: Throwable) {
                android.util.Log.e("FriendBookAds", "MobileAds initialization failed", error)
            }
        }
    }
}
