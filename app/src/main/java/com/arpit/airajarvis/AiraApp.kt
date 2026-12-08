package com.arpit.airajarvis

import android.app.Application

class AiraApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashGuard.install(this)
    }
}
