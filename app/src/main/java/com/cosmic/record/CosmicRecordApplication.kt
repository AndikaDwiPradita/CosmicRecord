package com.cosmic.record

import android.app.Application

class CosmicRecordApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: CosmicRecordApplication
            private set
    }
}
