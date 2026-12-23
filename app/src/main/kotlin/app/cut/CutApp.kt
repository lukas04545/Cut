package app.cut

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import app.cut.data.Settings
import app.cut.data.Store
import app.cut.work.Jobs

class CutApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Settings.init(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(Jobs.CHANNEL, "Progress", NotificationManager.IMPORTANCE_LOW),
        )
    }
}
