package com.gymusic.app.player

import android.content.ComponentName
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.gymusic.app.data.Store
import okhttp3.OkHttpClient

/**
 * 播放服务。
 *
 * 用 MediaSessionService 而不是把 ExoPlayer 放在 Activity 里，换来三件必需的能力：
 *   - 后台播放不被系统回收
 *   - 锁屏 / 通知栏 / 蓝牙耳机按键控制
 *   - 车机与手表通过 MediaSession 接管
 */
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()

        val client = OkHttpClient.Builder().build()
        // 流式接口要鉴权，所以把 token 塞进每个请求头
        val headers = mapOf("Authorization" to "Bearer ${Store.token}")
        val dataSource = OkHttpDataSource.Factory(client)
            .setDefaultRequestProperties(headers)

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()

        session = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    companion object {
        val COMPONENT: ComponentName
            get() = ComponentName("com.gymusic.app", PlaybackService::class.java.name)
    }
}
