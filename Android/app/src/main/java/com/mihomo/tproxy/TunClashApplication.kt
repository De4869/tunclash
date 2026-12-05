package com.mihomo.tproxy

import android.app.Application
import android.content.Context
import com.mihomo.tproxy.data.CoreRepository
import com.mihomo.tproxy.data.ProfileRepository
import com.mihomo.tproxy.data.SettingsRepository

/** Manual dependency container shared across activities, screen ViewModels, and QuickTileService. */
class AppContainer(app: Application) {
    val settingsRepo: SettingsRepository = SettingsRepository(app)
    val profileRepo: ProfileRepository = ProfileRepository(settingsRepo)
    val coreRepo: CoreRepository = CoreRepository(app, settingsRepo, profileRepo)
}

class TunClashApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as TunClashApplication).container
