package com.wearfile.mcl

import android.app.Application

class WearFileApp : Application() {
    companion object {
        lateinit var instance: WearFileApp
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }
}
