package com.aistudio.sevenzipmobile

import android.app.Application
import com.aistudio.sevenzipmobile.data.saf.SafFileGateway
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class SevenZipApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var fileGateway: SafFileGateway

    override fun onCreate() {
        super.onCreate()
        kotlin.concurrent.thread(name = "LocalZIP document recovery") { fileGateway.recoverPendingWrites() }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()
}
