package com.gymusic.app.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 覆盖安装完成后清掉缓存里的旧安装包，避免占着几百兆不放。 */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            context.cacheDir.resolve("updates").deleteRecursively()
        }
    }
}
