package com.astra.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.astra.app.data.AstraPrefs

class AstraApp : Application() {
    override fun onCreate() {
        super.onCreate()
        com.astra.app.field.FieldSettings.init(this)
        AstraPrefs.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_SESSION, "Capture sessions", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_PROCESS, "Processing", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Session alerts", NotificationManager.IMPORTANCE_HIGH))
    }

    companion object {
        const val CH_SESSION = "session"
        const val CH_PROCESS = "process"
        const val CH_ALERT = "alert"
    }
}
