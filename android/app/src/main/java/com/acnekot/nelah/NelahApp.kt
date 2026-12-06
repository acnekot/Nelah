package com.acnekot.nelah

import android.app.Application
import com.acnekot.nelah.core.CoreManager
import com.acnekot.nelah.core.Profiles
import com.acnekot.nelah.core.SettingsStore

class NelahApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SettingsStore.init(this)
        Profiles.init(this)
        CoreManager.init(this)
    }
}
