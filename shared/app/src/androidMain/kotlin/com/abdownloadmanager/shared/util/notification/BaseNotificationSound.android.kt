package com.abdownloadmanager.shared.util.notification


import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import com.abdownloadmanager.shared.ui.widget.NotificationType
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject


actual fun platformNotificationSound(): INotificationSound = AndroidNotificationSound

internal object AndroidNotificationSound : BaseNotificationSound(), KoinComponent {
    private val context: Context by inject()
    private val notificationSoundSettings: INotificationSettingsStorage by inject()

    override fun getNotificationSoundSettingsStorage(): INotificationSettingsStorage {
        return notificationSoundSettings
    }

    private var previousRingtone: android.media.Ringtone? = null
    private var customPlayer: android.media.MediaPlayer? = null
    private val audioHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    @Synchronized
    private fun stopCustomPlayer() {
        customPlayer?.let { runCatching { it.release() } }
        customPlayer=null
    }

    private fun playCustom(source: Uri) {
        // Prepare asynchronously and bound playback even if provider metadata changes.
        var created: android.media.MediaPlayer? = null
        try {
            val player=android.media.MediaPlayer()
            created=player
            player.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            player.setDataSource(context,source)
            customPlayer=player
            player.setOnPreparedListener { p ->
                synchronized(this) {
                    if (customPlayer !== p) return@setOnPreparedListener
                    if (p.duration !in 100..10000 || isInDNDMode(context) || isInSilentMode(context)) {
                        stopCustomPlayer()
                        return@setOnPreparedListener
                    }
                    p.start()
                    audioHandler.postDelayed({ synchronized(this) {
                        if (customPlayer===p) stopCustomPlayer()
                    } },10500L)
                }
            }
            player.setOnCompletionListener { p -> synchronized(this) {
                if (customPlayer===p) stopCustomPlayer()
            } }
            player.setOnErrorListener { p,_,_ ->
                synchronized(this) { if (customPlayer===p) stopCustomPlayer() }
                true
            }
            player.prepareAsync()
            audioHandler.postDelayed({ synchronized(this) {
                if (customPlayer===player) stopCustomPlayer()
            } },15000L)
        } catch (_: Exception) {
            if (customPlayer===created) customPlayer=null
            created?.let { runCatching { it.release() } }
        }
    }

    @Synchronized
    override fun actualPlay(audioSource: String) {
        if (isInDNDMode(context) || isInSilentMode(context)) return
        previousRingtone?.let { runCatching { it.stop() } }
        previousRingtone = null
        stopCustomPlayer()
        if (audioSource.startsWith(HyperGetSoundPack.PREFIX)) {
            HyperGetSoundPack.play(audioSource)
            return
        }
        HyperGetSoundPack.stop()
        val uri = getAudioSourceUri(audioSource)
        // default system notification
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: return

        // MediaStore/system ringtones retain platform playback. SAF document
        // sources use MediaPlayer; they never fall back to an unrelated tone.
        if (uri.scheme == "content" && android.provider.DocumentsContract.isDocumentUri(context,uri)) {
            playCustom(uri)
            return
        }
        val ringtone = RingtoneManager
            .getRingtone(context, uri)
            ?: return

        ringtone.audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        previousRingtone = ringtone
        ringtone.play()
        return
    }

    override fun shouldPlay(type: NotificationType): Boolean {
        if (!super.shouldPlay(type)) {
            return false
        }
        if (isInDNDMode(context)) {
            return false
        }
        if (isInSilentMode(context)) {
            return false
        }
        return true
    }

    private fun getAudioSourceUri(audioSource: String): Uri? {
        if (audioSource.isBlank()) {
            return null
        }
        return runCatching {
            audioSource.toUri()
        }.getOrNull()
    }


    private fun isInDNDMode(context: Context): Boolean {
        val notificationManager = context.getSystemService<NotificationManager>() ?: return false
        return notificationManager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
    }

    private fun isInSilentMode(context: Context): Boolean {
        val audioManager = context.getSystemService<AudioManager>() ?: return false
        val volume = audioManager.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
        return audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL || volume == 0
    }
}
