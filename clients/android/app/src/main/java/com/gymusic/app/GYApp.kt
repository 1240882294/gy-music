package com.gymusic.app

import android.app.Application
import com.gymusic.app.data.Store

class GYApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
    }
}
