package dev.omalauncher.widgets.runtime

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import dev.omalauncher.apps.AppLabels
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.lang.num
import dev.omalauncher.widgets.lang.textOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import java.util.concurrent.atomic.AtomicLong

/** Android requires notification access before an app may see other apps' media sessions. */
class MediaListener : NotificationListenerService() {
    override fun onListenerConnected() {
        connected = this
        NotificationDots.connected(this)
        VoipCalls.connected(this)
        changes.update { it + 1 }
    }

    override fun onListenerDisconnected() {
        gone()
        VoipCalls.disconnected(this)
        changes.update { it + 1 }
        rebindListener(this)
    }

    override fun onNotificationPosted(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
    ) {
        if (sbn != null && rankingMap != null) NotificationDots.posted(this, sbn, rankingMap)
        if (sbn != null) VoipCalls.posted(this, sbn)
        changes.update { it + 1 }
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
    ) {
        if (sbn != null) NotificationDots.removed(sbn.key)
        if (sbn != null) VoipCalls.removed(this, sbn)
        changes.update { it + 1 }
    }

    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) {
        if (rankingMap != null) NotificationDots.ranked(rankingMap)
        changes.update { it + 1 }
    }

    override fun onDestroy() {
        gone()
        super.onDestroy()
    }

    private fun gone() {
        if (connected !== this) return
        connected = null
        NotificationDots.disconnected()
    }

    companion object {
        @Volatile
        var connected: MediaListener? = null
            private set

        val changes = MutableStateFlow(0)
    }
}

internal fun rebindListener(context: Context) {
    val component = ComponentName(context, MediaListener::class.java)
    if (!context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)) return
    runCatching { NotificationListenerService.requestRebind(component) }.onFailure { Log.w("widgets", "rebind: ${it.message}") }
}

class Media(
    private val context: Context,
) {
    private val component = ComponentName(context, MediaListener::class.java)
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    val granted get() = notifications.isNotificationListenerAccessGranted(component)

    /** Android may not have bound the listener yet after a start, or may have let it go, though access is granted. */
    fun reconnect() = rebindListener(context)

    private val worker = Dispatchers.Default.limitedParallelism(1)

    private val artwork = MediaArtwork<List<Any?>, Bitmap>(usable = { !it.isRecycled }) { old, new -> old.sameAs(new) }
    private val detailsRevision = AtomicLong()

    fun art(src: String): Bitmap? = artwork.image(src)

    fun playingPackage(): String? = controller()?.packageName

    @Volatile
    private var shown: MediaSession.Token? = null

    private fun controller(prefer: MediaSession.Token? = null): MediaController? {
        if (!granted) return null
        val all = runCatching { sessions.getActiveSessions(component) }.getOrNull().orEmpty()
        return prefer?.let { t -> all.firstOrNull { it.sessionToken == t } }
            ?: all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: all.firstOrNull()
    }

    private data class Details(
        val title: Value,
        val artist: Value,
        val album: Value,
        val duration: Value,
        var bitmap: Bitmap?,
        val artKey: List<Any?>?,
        val reusable: Boolean,
    )

    private val backend = object : MediaBackend<MediaController, PlaybackState, MediaSession.Token, Details> {
        override fun granted() = runCatching { this@Media.granted }.getOrDefault(false)

        override fun active() = runCatching { sessions.getActiveSessions(component) }.getOrNull()

        override fun state(controller: MediaController) = runCatching { controller.playbackState }.getOrNull()

        override fun playing(state: PlaybackState?) = state?.state == PlaybackState.STATE_PLAYING

        override fun token(controller: MediaController) = controller.sessionToken

        override fun details(controller: MediaController) = this@Media.details(controller)

        override fun reusable(details: Details) = details.reusable

        override fun listenSessions(changed: () -> Unit): AutoCloseable? {
            val listener = MediaSessionManager.OnActiveSessionsChangedListener { changed() }
            return if (runCatching { sessions.addOnActiveSessionsChangedListener(listener, component, main) }.isSuccess) {
                AutoCloseable { runCatching { sessions.removeOnActiveSessionsChangedListener(listener) } }
            } else {
                null
            }
        }

        override fun listenController(
            controller: MediaController,
            changed: () -> Unit,
            metadataChanged: () -> Unit,
        ): AutoCloseable? {
            val callback =
                object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) = changed()

                    override fun onMetadataChanged(metadata: MediaMetadata?) = metadataChanged()

                    override fun onSessionDestroyed() = changed()
                }
            return if (runCatching { controller.registerCallback(callback, main) }.isSuccess) {
                AutoCloseable { runCatching { controller.unregisterCallback(callback) } }
            } else {
                null
            }
        }
    }

    private fun details(controller: MediaController): Details {
        val metadata = runCatching { controller.metadata }
        val m = metadata.getOrNull()
        val duration = m?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }?.let { Num(Math.floor(it / 1000.0)) } ?: Null
        val bitmap =
            m?.let {
                it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: it.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            }
        fun text(key: String) = m?.getString(key)?.takeIf { it.isNotBlank() }?.let(::Str) ?: Null
        // Android gives a fresh parcel with a fresh Bitmap for every c.metadata.
        val artKey =
            bitmap?.let { b ->
                val track = listOf(MediaMetadata.METADATA_KEY_MEDIA_ID, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM).map { m.getString(it) }
                listOf(controller.sessionToken, controller.packageName, track, b.width, b.height)
            }
        return Details(
            text(MediaMetadata.METADATA_KEY_TITLE).takeIf { it != Null } ?: text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
            text(MediaMetadata.METADATA_KEY_ARTIST).takeIf { it != Null } ?: text(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
            text(MediaMetadata.METADATA_KEY_ALBUM),
            duration,
            bitmap,
            artKey,
            metadata.isSuccess,
        )
    }

    private fun artSource(details: Details?): String? {
        val published = artwork.publish(details?.artKey, details?.bitmap)
        if (published != null && details != null) details.bitmap = published.bitmap
        return published?.source
    }

    fun value(): Value {
        val sample = sampleMedia(backend)
        val details = sample.controller?.let(backend::details)
        detailsRevision.incrementAndGet()
        if (details != null && !details.reusable && !backend.granted()) return value(MediaReading(MediaSelection(false, null, null), null))
        return value(MediaReading(sample, details))
    }

    private fun value(reading: MediaReading<MediaController, PlaybackState, Details>): Value {
        val c = reading.selection.controller
        shown = c?.sessionToken
        val details = reading.details
        val artSrc = artSource(details)
        if (c == null || details == null) return Obj(mapOf("available" to bool(reading.selection.granted), "playing" to bool(false)))
        val s = reading.selection.state
        val playing = backend.playing(s)
        val position =
            s?.let {
                val drift = if (playing && it.lastPositionUpdateTime > 0) (SystemClock.elapsedRealtime() - it.lastPositionUpdateTime) * it.playbackSpeed else 0f
                ((it.position + drift) / 1000.0).coerceAtLeast(0.0)
            }
        val app = labels[c.packageName]
        return Obj(
            mapOf(
                "available" to bool(true),
                "playing" to bool(playing),
                "title" to details.title,
                "artist" to details.artist,
                "album" to details.album,
                "app" to Str(app),
                "package" to Str(c.packageName),
                "position" to (position?.let { Num(Math.floor(it)) } ?: Null),
                "duration" to details.duration,
                "art" to (artSrc?.let(::Str) ?: Null),
                // Android's media notification shows a seek bar only for a session that can seek.
                "canSeek" to bool(s != null && s.actions and PlaybackState.ACTION_SEEK_TO != 0L),
                "speed" to (s?.playbackSpeed?.takeIf { it > 0f }?.let { Num(it.toDouble()) } ?: Null),
                "actions" to Lst(s?.customActions.orEmpty().map { Obj(mapOf("id" to Str(it.action), "title" to Str(it.name.toString()))) }),
            ),
        )
    }

    internal fun feeds(scope: CoroutineScope): MediaFeeds<Value> =
        MediaFeeds(scope) { demand ->
            mediaReadings(
                backend,
                SystemClock::elapsedRealtime,
                detailsRevision::get,
                MediaListener.changes.map { MediaListener.connected }.distinctUntilChanged().drop(1).map { Unit },
                demand,
            ).map { reading ->
                val full = if (reading.detailsEpoch != null) value(reading) else null
                if (full == null) {
                    val token = reading.selection.controller?.sessionToken
                    shown = token
                    artwork.invalidateUnless { token != null && it.firstOrNull() == token }
                }
                val playback =
                    if (full != null) onlyWhetherPlaying(full)
                    else Obj(mapOf("available" to bool(reading.selection.granted), "playing" to bool(backend.playing(reading.selection.state))))
                MediaUpdate(playback, full, reading.detailsEpoch)
            }.flowOn(worker)
        }

    fun control(
        command: String,
        value: Value? = null,
    ) {
        if (!granted) {
            openAccessSettings()
            return
        }
        val c = controller(shown) ?: return
        val t = c.transportControls
        val s = c.playbackState
        // A session left in an error state, or one that offers no play action, ignores play(): YouTube without
        // Premium keeps its session around with "Required premium account to perform action in background".
        val canPlay = s?.state != PlaybackState.STATE_ERROR && (s == null || s.actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE) != 0L)
        when (command) {
            "play" -> if (canPlay) play(c) else open(c)
            "pause" -> t.pause()
            "toggle" -> if (s?.state == PlaybackState.STATE_PLAYING) t.pause() else if (canPlay) play(c) else open(c)
            "next" -> t.skipToNext()
            "previous" -> t.skipToPrevious()
            // A session that can't seek ignores it.
            "seek" -> value?.num()?.takeIf { it.isFinite() }?.let { t.seekTo((it.coerceAtLeast(0.0) * 1000).toLong()) }
            "speed" -> value?.num()?.takeIf { it.isFinite() && it > 0 }?.let { t.setPlaybackSpeed(it.toFloat()) }
            // Players swap buttons (like and unlike) between reading the list and the tap.
            "action" -> s?.customActions?.firstOrNull { it.action == value.textOrNull() }?.let { t.sendCustomAction(it, null) }
            "open" -> open(c)
        }
    }

    // Android freezes an app paused for a while, and the play command waits until something thaws it, such as
    // opening the app (Spotify after a long pause).
    private fun play(c: MediaController) {
        c.transportControls.play()
        main.postDelayed({
            if (c.playbackState?.state !in starting) open(c)
        }, 2000)
    }

    private val starting = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING, PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_SKIPPING_TO_PREVIOUS, PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM)

    // A browser's session belongs to the browser, so its launch intent opens a tab, while the session's activity
    // and its media notification's intent bring up the window that plays, a web app's included.
    private fun open(c: MediaController) {
        if (send(c.sessionActivity) || send(notificationIntent(c))) return
        context.packageManager.getLaunchIntentForPackage(c.packageName)?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    // send() throws CanceledException, which isn't a RuntimeException.
    private fun send(intent: PendingIntent?) = intent != null && runCatching { intent.send(context, 0, null, null, null, null, allowLaunch()) }.isSuccess

    private fun notificationIntent(c: MediaController): PendingIntent? {
        val posted = MediaListener.connected?.let { runCatching { it.activeNotifications }.getOrNull() } ?: return null
        return posted.firstOrNull { sessionOf(it.notification) == c.sessionToken }?.notification?.contentIntent
    }

    // Another app's extras can fail to unparcel; such a notification just doesn't match.
    private fun sessionOf(n: Notification): MediaSession.Token? =
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                n.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
            } else {
                @Suppress("DEPRECATION")
                n.extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
            }
        }.getOrNull()

    // Since Android 14 a PendingIntent only starts an activity from a backgrounded app (the player is cached
    // by now) when the sender lends it its own right to: the launcher, on screen, has to opt in or it's blocked.
    private fun allowLaunch(): Bundle? {
        if (Build.VERSION.SDK_INT < 34) return null
        val mode = if (Build.VERSION.SDK_INT >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        return ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle()
    }

    fun openAccessSettings() {
        val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT < 30) return context.startActivity(list)
        // Some skins have only the list, not each app's own switch.
        val detail =
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(detail) }.onFailure { context.startActivity(list) }
    }

    private val labels = AppLabels(context)
}
