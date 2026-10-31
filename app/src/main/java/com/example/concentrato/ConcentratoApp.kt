package com.example.concentrato

import android.app.Application
import com.example.concentrato.data.TimerRepository
import com.example.concentrato.platform.Notifications
import com.example.concentrato.platform.TimerEffects
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ConcentratoApp : Application() {

    lateinit var repository: TimerRepository
        private set

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        repository = TimerRepository(this).also { it.effects = TimerEffects(this, it.clock) }
        // Whenever the process starts (launch, alarm, boot, tile), resolve anything that happened
        // while it was dead and re-post alarms and the ongoing notification.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            repository.refresh(reapplyEffects = true)
        }
    }
}
