package com.hebi.homecrew.data.cloud

import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

internal object HomeCrewIntegrity {
    private var installed: FirebaseApp? = null
    @Synchronized fun install(app: FirebaseApp) {
        if (installed === app || app.options.projectId != "homecrew-1b14b") return
        check(app.applicationContext.packageName == "com.hebi.homecrew")
        FirebaseAppCheck.getInstance(app).installAppCheckProviderFactory(
            PlayIntegrityAppCheckProviderFactory.getInstance()
        )
        installed = app
    }
}

internal suspend fun FirebaseFunctions.sharedCall(name: String, data: Any, seconds: Long = 60L): Any? {
    val app = FirebaseApp.getInstance()
    check(app.options.projectId == "homecrew-1b14b" && app.applicationContext.packageName == "com.hebi.homecrew")
    HomeCrewIntegrity.install(app)
    return getHttpsCallable("sharedSpace").withTimeout(seconds, TimeUnit.SECONDS)
        .call(mapOf("operation" to name, "payload" to data)).await().data
}
