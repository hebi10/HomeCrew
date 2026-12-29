package com.hebi.homecrew.data.cloud

import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

private const val FRIENDS_PROJECT = "homecrew-friends"

internal object FriendsIntegrity {
    private var installed: FirebaseApp? = null
    @Synchronized fun install(app: FirebaseApp) {
        if (app.options.projectId != FRIENDS_PROJECT || installed === app) return
        check(app.applicationContext.packageName == "com.hebi.homecrew.friends")
        FirebaseAppCheck.getInstance(app).installAppCheckProviderFactory(
            PlayIntegrityAppCheckProviderFactory.getInstance()
        )
        installed = app
    }
}

// The isolated Friends deployment has one authenticated, allowlisted entry point.
// Preserve the existing emulator contract and never redirect a call to a different Firebase app.
internal suspend fun FirebaseFunctions.sharedCall(name: String, data: Any, seconds: Long = 60L): Any? {
    val app = FirebaseApp.getInstance()
    val friends = app.options.projectId == FRIENDS_PROJECT
    if (friends) FriendsIntegrity.install(app)
    val payload = if (friends) mapOf("operation" to name, "payload" to data) else data
    return getHttpsCallable(if (friends) "sharedSpace" else name)
        .withTimeout(seconds, TimeUnit.SECONDS).call(payload).await().data
}
