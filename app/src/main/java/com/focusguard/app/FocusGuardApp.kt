package com.focusguard.app

import android.app.Application
import com.focusguard.app.data.goals.GoalsRepository
import com.focusguard.app.data.repo.FocusRepository
import com.focusguard.app.work.HealthWorker
import com.focusguard.app.work.Notifier
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class FocusGuardApp : Application() {
    @Inject lateinit var repository: FocusRepository
    @Inject lateinit var goals: GoalsRepository

    override fun onCreate() {
        super.onCreate()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            repository.seedDefaultsIfNeeded()
            goals.seedDefaults()
        }
        Notifier.ensureChannels(this)
        HealthWorker.schedule(this) // offline background checks: service health, app updates, weekly report
        com.focusguard.app.service.GuardService.start(this) // keep the process alive when swiped from Recents
    }
}
