package com.khaled.mawja

import android.app.Application
import android.content.Context

class MawjaApp : Application() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Language.wrap(base))

    override fun onCreate() {
        super.onCreate()
        Power.start(this)
        Planner.start(this)
        Outages.start(this)
        Hold.start(this)
    }
}
