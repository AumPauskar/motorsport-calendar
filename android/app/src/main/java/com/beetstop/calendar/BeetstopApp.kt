package com.beetstop.calendar

import android.app.Application
import com.beetstop.calendar.data.RaceRepository
import com.beetstop.calendar.data.SettingsStore

class BeetstopApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val settings = SettingsStore.load(this)
        SettingsStore.applyThemeMode(settings.themeMode)
        RaceRepository.schedulePeriodicSync(this)
    }
}
