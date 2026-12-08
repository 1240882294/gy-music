package com.gymusic.app.player

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.gymusic.app.MainActivity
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

        // 流式接口要鉴权。这里必须每次请求现取 token：
        // Service 往往在用户登录之前就被 MediaController 拉起，
        // 若在 onCreate 里把 token 快照进 header，登录后仍然是空的，播放会一直 401。
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val t = Store.token
                val req = chain.request()
                chain.proceed(
                    if (t.isBlank()) req
                    else req.newBuilder().header("Authorization", "Bearer $t").build(),
                )
            }
            .build()
        // 关键：必须用 DefaultDataSource 包一层，它会按 scheme 分派。
        //
        // 以前这里直接把 OkHttpDataSource 交给 DefaultMediaSourceFactory，等于让所有
        // 媒体地址都走 OkHttp。OkHttp 只认 http/https，碰到 file:// 会直接抛
        // IllegalArgumentException("Expected URL scheme 'http' or 'https'")，
        // 于是「已下载到本地」的歌点了没反应、进度停在 0:00，而没下载的歌拉流却正常。
        // 包上 DefaultDataSource 后：http(s) 仍走 OkHttp（鉴权头照旧生效），
        // file/content/asset 交给本地 FileDataSource。
        val upstream = OkHttpDataSource.Factory(client)
        val dataSource = DefaultDataSource.Factory(this, upstream)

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

        // 点系统媒体卡片（灵动岛/锁屏/耳机卡片）要能回到 App。
        // 不设 sessionActivity 时，各家系统给的 PendingIntent 是空的，
        // 表现就是「点了卡片毫无反应」。
        val open = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        session = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivity)
            .build()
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
