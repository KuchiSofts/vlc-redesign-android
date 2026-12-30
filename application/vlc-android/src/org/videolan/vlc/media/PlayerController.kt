package org.videolan.vlc.media

import android.content.Context
import android.net.Uri
import android.util.Log
import android.support.v4.media.session.PlaybackStateCompat
import org.videolan.vlc.cast.CastController
import org.videolan.vlc.cast.CastState
import org.videolan.vlc.cast.DlnaFileServer
import org.videolan.vlc.cast.DlnaPlayback
import org.videolan.vlc.cast.DlnaRelay
import org.videolan.vlc.cast.FakeCastResponder
import org.videolan.vlc.util.RdToast as Toast
import androidx.annotation.MainThread
import androidx.core.net.toUri
import androidx.lifecycle.MutableLiveData
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.videolan.BuildConfig
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.DlnaRenderer
import org.videolan.libvlc.RendererItem
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.interfaces.IMediaList
import org.videolan.libvlc.interfaces.IVLCVout
import org.videolan.medialibrary.interfaces.media.MediaWrapper
import org.videolan.resources.VLCInstance
import org.videolan.resources.VLCOptions
import org.videolan.tools.KEY_EQUALIZER_ENABLED
import org.videolan.vlc.livetv.TvPlayback
import org.videolan.vlc.util.updateFrom
import org.videolan.tools.*
import org.videolan.vlc.*
import org.videolan.vlc.gui.dialogs.VideoTracksDialog
import org.videolan.vlc.gui.dialogs.adapters.VlcTrack
import org.videolan.vlc.repository.EqualizerRepository
import org.videolan.vlc.repository.SlaveRepository
import kotlin.math.absoluteValue

class PlayerController(val context: Context) : IVLCVout.Callback, MediaPlayer.EventListener, CoroutineScope {
    override val coroutineContext = Dispatchers.Main.immediate + SupervisorJob()

    //    private val exceptionHandler by lazy(LazyThreadSafetyMode.NONE) { CoroutineExceptionHandler { _, _ -> onPlayerError() } }
    private val playerContext by lazy(LazyThreadSafetyMode.NONE) { newSingleThreadContext("vlc-player") }
    private val settings by lazy(LazyThreadSafetyMode.NONE) { Settings.getInstance(context) }
    val progress by lazy(LazyThreadSafetyMode.NONE) { MutableLiveData<Progress>().apply { value = Progress() } }
    val speed by lazy(LazyThreadSafetyMode.NONE) { MutableLiveData<Float>().apply { value = 1.0F } }
    private val slaveRepository by lazy { SlaveRepository.getInstance(context) }

    var mediaplayer = newMediaPlayer()
        private set
    var switchToVideo = false
    var seekable = false
    var pausable = false
    var previousMediaStats: IMedia.Stats? = null
        private set
    @Volatile var hasRenderer = false
        private set

    fun getVout(): IVLCVout? = mediaplayer.vlcVout

    fun canDoPassthrough() = mediaplayer.hasMedia() && !mediaplayer.isReleased && mediaplayer.canDoPassthrough()

    fun getMedia(): IMedia? = mediaplayer.media

    fun play() {
        // (it could not play it: asked again)
        dlna?.let { return if (castFailed) CastController.retry() else it.play() }
        if (mediaplayer.hasMedia() && !mediaplayer.isReleased) mediaplayer.play()
    }

    fun pause(): Boolean {
        if (isPlaying() && mediaplayer.hasMedia() && pausable) {
            // (after a failure nothing is open there to say it)
            if (dlna != null && castFailed) onEvent(DlnaEvent(MediaPlayer.Event.Paused))
            else dlna?.pause() ?: mediaplayer.pause()
            return true
        }
        return false
    }

    fun stop() {
        opening++
        dlna?.stop()
        if (mediaplayer.hasMedia() && !mediaplayer.isReleased) mediaplayer.stop()
        setPlaybackStopped()
    }

    private fun releaseMedia() = mediaplayer.media?.let {
        it.setEventListener(null)
        it.release()
    }

    private var mediaplayerEventListener: MediaPlayerEventListener? = null
    internal suspend fun startPlayback(media: IMedia, listener: MediaPlayerEventListener, time: Long, source: Uri? = null, title: String? = null) {
        val id = ++opening
        val device = dlna
        // (what the one before still says there is not this one's)
        device?.stop()
        mediaplayerEventListener = listener
        resetPlaybackState(time, media.duration)
        mediaplayer.setEventListener(null)
        withContext(Dispatchers.IO) {
            if (!mediaplayer.isReleased) {
                mediaplayer.media = media.apply { if (hasRenderer) parse() }
                // (the previous media stopped with the media set: the device takes this one from its start)
                if (pendingRenderer) {
                    mediaplayer.setRenderer(native(renderer))
                    pendingRenderer = false
                }
            }
        }
        if (device != null) {
            val list = hasSubItems()
            // (stopped, brought back here, or another one opened, while this one was read)
            if (id != opening || device !== dlna) return
            // (the media is open here for its length and its names; the TV plays it)
            if (media.duration > 0L) updateProgress(newLength = media.duration)
            // (a file of another app is open here by a number: the TV's server opens its address)
            val uri = if (media.uri.scheme == "fd") source ?: media.uri else media.uri
            if (list) {
                // (a playlist file or a folder: over at once, as in the media player, and its items come next)
                device.stop()
                dlnaEvents.ended()
            } else if (uri.scheme !in listOf(null, "fd", "missing")) {
                val file = if (uri.scheme == "file" || uri.scheme == "content") withContext(Dispatchers.IO) { dlnaMedia(media, uri) }
                else dlnaStream(uri, title, id)
                if (id != opening || device !== dlna) return
                updateProgress(newTime = time)
                onEvent(DlnaEvent(MediaPlayer.Event.Opening))
                device.open(file, time, openPaused)
            } else {
                // (another app's file whose address is not known any more)
                device.stop()
                CastController.notForDevice()
            }
            return
        }
        mediaplayer.setEventListener(this@PlayerController)
        if (!mediaplayer.isReleased) {
            if (Settings.getInstance(context).getBoolean(KEY_EQUALIZER_ENABLED, false)) withContext(Dispatchers.IO) {
                val repository = EqualizerRepository.getInstance(context)
                mediaplayer.setEqualizer(repository.getCurrentEqualizer(context).getEqualizer())
            } else {
                mediaplayer.setEqualizer(null)
            }
            // VLC Redesign: Settings > Subtitles > Show filename when a video starts (the desktop's video-title-show),
            // for its time (video-title-timeout, 5 s) at its place (video-title-position, at the top as the desktop)
            if (settings.getBoolean("rd_video_title", false))
                mediaplayer.setVideoTitleDisplay(titlePosition(settings.getString("rd_video_title_position", "4")),
                        settings.getInt("rd_video_title_timeout", 5).coerceIn(1, 10) * 1000)
            else mediaplayer.setVideoTitleDisplay(MediaPlayer.Position.Disable, 0)
            mediaplayer.play()
        }
    }

    private fun resetPlaybackState(time: Long, duration: Long) {
        seekable = true
        pausable = true
        lastTime = time
        updateProgress(time, duration)
    }

    @MainThread
    fun restart() {
        openPaused = false
        val mp = mediaplayer
        val volume:Int? = if (!mp.isReleased) mp.volume else null
        mediaplayer = newMediaPlayer()
        volume?.let {
            if (it > 100) {
                mediaplayer.volume = it
            }
        }
        release(mp)
    }

    fun setPosition(position: Float) {
        // (without a length there is no such place)
        if (dlna != null) return if (getLength() > 0L) setTime((getLength() * position).toLong()) else Unit
        if (seekable && mediaplayer.hasMedia() && !mediaplayer.isReleased) mediaplayer.position = position
    }

    fun setTime(time: Long, fast:Boolean = false) {
        dlna?.let {
            it.seek(time)
            // (the bar goes there at once: the TV's own time comes a second later)
            updateProgress(newTime = time)
            return
        }
        if (seekable && mediaplayer.hasMedia() && !mediaplayer.isReleased) mediaplayer.setTime(time, fast)
    }

    fun isPlaying() = playbackState == PlaybackStateCompat.STATE_PLAYING

    fun isPaused() = playbackState == PlaybackStateCompat.STATE_PAUSED

    fun isVideoPlaying() = !mediaplayer.isReleased && mediaplayer.vlcVout.areViewsAttached()

    fun canSwitchToVideo() = getVideoTracksCount() > 0

    fun getVideoTracksCount() = if (!mediaplayer.isReleased && mediaplayer.hasMedia()) mediaplayer.getVideoTracksCount() else 0

    fun getVideoTracks(): Array<out VlcTrack> = if (!mediaplayer.isReleased && mediaplayer.hasMedia()) mediaplayer.getAllVideoTracks() else emptyArray()

    fun getVideoTrack():String = if (!mediaplayer.isReleased && mediaplayer.hasMedia()) mediaplayer.getSelectedVideoTrack()?.getId() ?: "-1" else "-1"

    fun getCurrentVideoTrack(): VlcTrack? = if (!mediaplayer.isReleased && mediaplayer.hasMedia()) mediaplayer.getSelectedVideoTrack() else null

    fun getAudioTracksCount() = if (!mediaplayer.isReleased && mediaplayer.hasMedia()) mediaplayer.getAudioTracksCount() else 0

    fun getAudioTracks(): Array<out VlcTrack>? = if (!mediaplayer.isReleased && mediaplayer.hasMedia()) mediaplayer.getAllAudioTracks() else emptyArray()

    fun getAudioTrack():String = if (!mediaplayer.isReleased && mediaplayer.hasMedia()) mediaplayer.getSelectedAudioTrack()?.getId() ?: "-1" else "-1"

    fun setVideoTrack(index: String) = !mediaplayer.isReleased && mediaplayer.hasMedia() && mediaplayer.setVideoTrack(index)

    fun setAudioTrack(index: String) = !mediaplayer.isReleased && mediaplayer.hasMedia() && mediaplayer.setAudioTrack(index)

    fun unselectTrackType(trackType: VideoTracksDialog.TrackType) {
        val vlcTrackType = when(trackType) {
            VideoTracksDialog.TrackType.VIDEO -> 1
            VideoTracksDialog.TrackType.AUDIO -> 0
            VideoTracksDialog.TrackType.SPU -> 2
        }
        if (!mediaplayer.isReleased && mediaplayer.hasMedia()) mediaplayer.unselectTrackType(vlcTrackType)
    }

    fun setAudioDigitalOutputEnabled(enabled: Boolean) = !mediaplayer.isReleased && mediaplayer.setAudioDigitalOutputEnabled(enabled)

    fun getAudioDelay() = if (mediaplayer.hasMedia() && !mediaplayer.isReleased) mediaplayer.audioDelay else 0L

    fun getSpuDelay() = if (mediaplayer.hasMedia() && !mediaplayer.isReleased) mediaplayer.spuDelay else 0L

    fun getRate() = if (dlna != null) 1.0f else if (mediaplayer.hasMedia() && !mediaplayer.isReleased && playbackState != PlaybackStateCompat.STATE_STOPPED) mediaplayer.rate else 1.0f

    fun setSpuDelay(delay: Long) = !mediaplayer.isReleased && mediaplayer.hasMedia() && mediaplayer.setSpuDelay(delay)

    fun setVideoTrackEnabled(enabled: Boolean) = mediaplayer.setVideoTrackEnabled(enabled)

    fun addSubtitleTrack(path: String, select: Boolean) = addSubtitleTrack(Uri.fromFile(java.io.File(path)), select)

    /** VLC Redesign: the desktop's Add Audio Track */
    fun addAudioTrack(uri: Uri, select: Boolean): Boolean = (!mediaplayer.isReleased && mediaplayer.addSlave(IMedia.Slave.Type.Audio, uri, select))
            .also { if (it) rdAudioSlave = true }

    /** VLC Redesign: the media playing has a sound file of its own added (Add Audio Tracks): VLC gives the media the
     *  title and artist of that file, so they are not taken (the video keeps its own name) */
    @Volatile
    var rdAudioSlave = false

    // VLC Redesign: a subtitle file that is not Unicode is read from a UTF-8 copy (libvlc 3 would read it as
    // Windows-1252)
    fun addSubtitleTrack(uri: Uri, select: Boolean): Boolean = mediaplayer.addSlave(IMedia.Slave.Type.Subtitle, utf8Target(uri), select)

    /** the file the player reads: the subtitle, or its UTF-8 copy (a read, a detection, maybe a write: not on the
     *  main thread, see [addSubtitleTrackAsync]) */
    private fun utf8Target(uri: Uri): Uri {
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: ""
        val settings = org.videolan.tools.Settings.getInstance(context)
        val hints = org.videolan.vlc.util.SubtitleCharset.appHints(settings.getString(org.videolan.tools.KEY_SUBTITLE_PREFERRED_LANGUAGE, null),
                settings.getString(org.videolan.tools.KEY_SET_LOCALE, null))
        return org.videolan.vlc.util.SubtitleCharset.utf8Copy(context, uri, name, hints) ?: uri
    }

    /** VLC Redesign: [addSubtitleTrack] with its file read on a background thread (on the main thread, a large
     *  ASS file's direction pass took up to a second) */
    suspend fun addSubtitleTrackAsync(uri: Uri, select: Boolean, still: () -> Boolean = { true }): Boolean {
        val target = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { utf8Target(uri) }
        // (still: the media it is for still plays once the file is read; not the next one's)
        return !mediaplayer.isReleased && still() && mediaplayer.addSlave(IMedia.Slave.Type.Subtitle, target, select)
    }

    /** VLC Redesign: a subtitle known to be UTF-8 already (downloaded by OnlineSubtitles): added as it is, with no
     *  read of it on the calling thread */
    fun addUtf8SubtitleTrack(path: String, select: Boolean) = mediaplayer.addSlave(IMedia.Slave.Type.Subtitle, Uri.fromFile(java.io.File(path)), select)

    fun getSpuTracks(): Array<out VlcTrack>? = if (!mediaplayer.isReleased && mediaplayer.hasMedia()) mediaplayer.getAllSpuTracks() else emptyArray()

    fun getSpuTrack() = if (!mediaplayer.isReleased && mediaplayer.hasMedia()) mediaplayer.getSelectedSpuTrack()?.getId() ?: "-1" else "-1"

    fun setSpuTrack(index: String) = !mediaplayer.isReleased && mediaplayer.hasMedia() && mediaplayer.setSpuTrack(index)

    fun getSpuTracksCount() = if (!mediaplayer.isReleased && mediaplayer.hasMedia()) mediaplayer.getSpuTracksCount() else 0

    fun setAudioDelay(delay: Long) = mediaplayer.setAudioDelay(delay)

    fun setEqualizer(equalizer: MediaPlayer.Equalizer?) = mediaplayer.setEqualizer(equalizer)

    @MainThread
    fun setVideoScale(scale: Float) {
        mediaplayer.scale = scale
    }

    fun setVideoAspectRatio(aspect: String?) {
        mediaplayer.aspectRatio = aspect
    }

    /** VLC Redesign, casting: the device the media player casts to */
    var renderer: RendererItem? = null
        private set

    /** VLC Redesign, casting: the device is for the next media (set with it), not under the playing one */
    private var pendingRenderer = false

    /**
     * [live]: the playing media changes its output at once; else the device takes the next media opened (libvlc 3
     * moves only the sound of a playing video to a device, and the change under it fights the media opened again)
     */
    fun setRenderer(renderer: RendererItem?, live: Boolean = true) {
        if (live || !mediaplayer.hasMedia()) {
            if (!mediaplayer.isReleased) mediaplayer.setRenderer(native(renderer))
            pendingRenderer = false
        } else pendingRenderer = true
        hasRenderer = renderer !== null
        this.renderer = renderer
        dlna?.close()
        dlna = (renderer as? DlnaRenderer)?.let { DlnaPlayback(it.device, dlnaEvents, FakeCastResponder.dlnaAddress(context)) }
        wifiLock(dlna != null)
    }

    /** VLC Redesign, casting to a DLNA TV: it plays the media itself, libvlc's player only holds it */
    private var dlna: DlnaPlayback? = null

    /** a DLNA TV is the device */
    val onDlna get() = dlna != null

    private val castFailed get() = CastState.state.value.status == CastState.Status.FAILED

    /** which media is being opened: what an older one still does is dropped */
    private var opening = 0

    /** the device could not play the media: it does not start it later either */
    fun stopDevice() {
        dlna?.stop()
    }

    /** the service ends: so does the cast */
    fun closeDevice() {
        opening++
        dlna?.close()
        dlna = null
        wifiLock(false)
    }

    /** the TV reads the file from here: Wi-Fi stays awake with the screen off */
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
    @Suppress("DEPRECATION")
    private fun wifiLock(hold: Boolean) {
        try {
            if (hold && wifiLock == null) wifiLock = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager)
                    ?.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "VLC:cast")?.apply { setReferenceCounted(false); acquire() }
            else if (!hold) {
                wifiLock?.release()
                wifiLock = null
            }
        } catch (e: Exception) {
            Log.w("VLC/PlayerController", "no Wi-Fi lock: $e")
        }
    }

    /** VLC Redesign, casting: the media opened next waits for Play (PlaybackController sets it) */
    var openPaused = false

    /** the time of the media, wherever it plays */
    val mediaTime get() = if (dlna != null) getCurrentTime() else mediaplayer.time

    /** (libvlc has nothing for a DLNA TV: its player keeps playing here, and is not started) */
    private fun native(renderer: RendererItem?) = renderer.takeUnless { it is DlnaRenderer }

    /** what a DLNA TV says, as the media player says it: the queue, the service and the screens need nothing else */
    private class DlnaEvent : MediaPlayer.Event {
        constructor(type: Int) : super(type)
        constructor(type: Int, value: Long) : super(type, value)
        constructor(type: Int, value: Float) : super(type, value)
    }

    private val dlnaEvents = object : DlnaPlayback.Listener {
        override fun playing() = onEvent(DlnaEvent(MediaPlayer.Event.Playing))
        override fun paused() = onEvent(DlnaEvent(MediaPlayer.Event.Paused))
        override fun length(ms: Long) = onEvent(DlnaEvent(MediaPlayer.Event.LengthChanged, ms))
        override fun time(ms: Long) {
            onEvent(DlnaEvent(MediaPlayer.Event.TimeChanged, ms))
            val length = getLength()
            if (length > 0L) onEvent(DlnaEvent(MediaPlayer.Event.PositionChanged, ms.toFloat() / length))
        }
        override fun ended() = onEvent(DlnaEvent(MediaPlayer.Event.EndReached))
        override fun lost() = onEvent(DlnaEvent(MediaPlayer.Event.EncounteredError))
    }

    /** the file of [media], one on this device, for the TV */
    private fun dlnaMedia(media: IMedia, uri: Uri): DlnaPlayback.Media {
        val name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        val resolver = context.applicationContext.contentResolver
        val content = uri.scheme == "content"
        val title = media.getMeta(IMedia.Meta.Title)?.takeIf { it.isNotBlank() } ?: name
        return DlnaPlayback.Media(title, name, if (content) resolver.getType(uri) else null, media.duration) {
            if (content) DlnaFile { android.os.ParcelFileDescriptor.AutoCloseInputStream(resolver.openFileDescriptor(uri, "r") ?: throw java.io.IOException("no file")) }
            else DlnaFile { java.io.FileInputStream(java.io.File(uri.path ?: throw java.io.IOException("no path"))) }
        }
    }

    /** a network address (a channel, a film on a share) for the TV: libvlc reads it here, and the TV gets what it read */
    private fun dlnaStream(uri: Uri, known: String?, id: Int): DlnaPlayback.Media {
        val address = uri.toString()
        // (never the address: the last part of it only when it is a file's name, it may be a key of the account else)
        val name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        val title = (if (TvPlayback.isCurrent(address)) TvPlayback.channel()?.name else null)
                ?: known?.takeIf { it.isNotBlank() && "://" !in it && it != name && !address.endsWith(it) }
                ?: name.takeIf { it.matches(Regex(".+\\.[A-Za-z0-9]{2,4}")) } ?: "VLC"
        val options = listOfNotNull(settings.getString(HTTP_USER_AGENT, null)?.let { ":http-user-agent=$it" }) + TvPlayback.mediaOptions(address)
        // (HLS gives a channel the length of its last few pieces: it is none)
        val live = TvPlayback.isCurrent(address) && TvPlayback.catchup == null
        var listed = false
        lateinit var media: DlnaPlayback.Media
        media = DlnaPlayback.Media(title, "", null, 0L, true) { from ->
            DlnaRelay(VLCInstance.getInstance(context), uri, options, if (live) 0L else from,
                    length = { if (!live && !media.endless) media.length = it },
                    list = {
                        if (id == opening && dlna != null && !listed) {
                            listed = true
                            launch { opened(uri, options, id) }
                        }
                    },
                    // (the address does not open or broke off: not the TV's doing)
                    failed = { if (id == opening && dlna != null) CastController.notForDevice() })
        }
        return media
    }

    /** the address was a list (.m3u, a site's page): its items come next, as after any other list */
    private suspend fun opened(uri: Uri, options: List<String>, id: Int) {
        dlna?.stop()
        val list = withContext(Dispatchers.IO) {
            org.videolan.libvlc.Media(VLCInstance.getInstance(context), uri).apply {
                options.forEach { addOption(it) }
                parse(IMedia.Parse.ParseNetwork)
            }
        }
        // (on the main thread, as every other opening: none comes in between)
        val wanted = id == opening && dlna != null && !mediaplayer.isReleased
        if (wanted) mediaplayer.media = list
        list.release()
        if (wanted) dlnaEvents.ended()
    }

    private class DlnaFile(private val file: () -> java.io.FileInputStream) : DlnaFileServer.Source {
        override val size = file().use { it.channel.size() }.also { if (it <= 0L) throw java.io.IOException("empty file") }
        override fun open(from: Long): java.io.InputStream = file().also { it.channel.position(from) }
    }

    fun release(player: MediaPlayer = mediaplayer) {
        dlna?.stop()
        player.setEventListener(null)
        if (isVideoPlaying()) player.vlcVout.detachViews()
        releaseMedia()
        launch(Dispatchers.IO) {
            if (BuildConfig.DEBUG) { // Warn if player release is blocking
                try {
                    withTimeout(5000) { player.release() }
                } catch (exception: TimeoutCancellationException) {
                    Log.w("VLC/PlayerController", "media stop has timed out")
                }
            } else player.release()
        }
        setPlaybackStopped()
    }

    fun setSlaves(media: IMedia, mw: MediaWrapper) = launch {
        if (mediaplayer.isReleased) return@launch
        rdAudioSlave = false
        val slaves = mw.slaves
        slaves?.let { it.forEach { slave -> media.addSlave(slave) } }
        media.release()
        slaveRepository.getSlaves(mw.location).forEach { slave ->
            if (!slaves.contains(slave)) {
                mediaplayer.addSlave(slave.type, slave.uri.toUri(), false)
                if (slave.type == IMedia.Slave.Type.Audio) rdAudioSlave = true
            }
        }
        slaves?.let { slaveRepository.saveSlaves(mw) }
    }

    private fun newMediaPlayer() : MediaPlayer {
        return MediaPlayer(VLCInstance.getInstance(context)).apply {
            setAudioDigitalOutputEnabled(VLCOptions.isAudioDigitalOutputEnabled(settings))
            VLCOptions.getAout(settings)?.let { setAudioOutput(it) }
            setRenderer(native(PlaybackService.renderer.value))
            this.vlcVout.addCallback(this@PlayerController)
        }
    }

    override fun onSurfacesCreated(vlcVout: IVLCVout?) {}

    override fun onSurfacesDestroyed(vlcVout: IVLCVout?) {
        switchToVideo = false
    }

    fun getCurrentTime() = progress.value?.time ?: 0L

    fun getLength() = progress.value?.length ?: 0L

    fun setRate(rate: Float, save: Boolean) {
        // (a DLNA TV has one speed)
        if (dlna != null) return speed.postValue(1F)
        if (mediaplayer.isReleased) return
        mediaplayer.rate = rate
        speed.postValue(rate)
    }

    /**
     * Update current media meta and return true if player needs to be updated
     *
     * @param id of the Meta event received, -1 for none
     * @return true if UI needs to be updated
     */
    internal fun updateCurrentMeta(id: Int, mw: MediaWrapper?): Boolean {
        if (id == IMedia.Meta.Publisher) return false
        if (rdAudioSlave && mw?.type == MediaWrapper.TYPE_VIDEO) return false
        mw?.updateFrom(mediaplayer)
        return id != IMedia.Meta.NowPlaying || mw?.nowPlaying !== null
    }

    /**
     * When changing current media, setPreviousStats is called to store statistics related to the
     * media. SetCurrentStats is called in the case where repeating is set to
     * PlaybackStateCompat.REPEAT_MODE_ONE, and the current media should not be released, as
     * it is still in use.
     */
    fun setCurrentStats() {
        val media = mediaplayer.media ?: return
        previousMediaStats = media.stats
    }

    fun setPreviousStats() {
        val media = mediaplayer.media ?: return
        previousMediaStats = media.stats
        media.release()
    }

    fun updateViewpoint(yaw: Float, pitch: Float, roll: Float, fov: Float, absolute: Boolean) = mediaplayer.updateViewpoint(yaw, pitch, roll, fov, absolute)

    fun navigate(where: Int) = mediaplayer.navigate(where)

    fun getChapters(title: Int): Array<out MediaPlayer.Chapter>? = if (!mediaplayer.isReleased) mediaplayer.getChapters(title) else emptyArray()

    fun getTitles(): Array<out MediaPlayer.Title>? = if (!mediaplayer.isReleased) mediaplayer.titles else emptyArray()

    fun getChapterIdx() = if (!mediaplayer.isReleased) mediaplayer.chapter else -1

    fun setChapterIdx(chapter: Int) {
        if (!mediaplayer.isReleased) mediaplayer.chapter = chapter
    }

    fun getTitleIdx() = if (!mediaplayer.isReleased) mediaplayer.title else -1

    fun setTitleIdx(title: Int) {
        if (!mediaplayer.isReleased)  mediaplayer.title = title
    }

    fun getVolume() = if (!mediaplayer.isReleased) mediaplayer.volume else 100

    fun setVolume(volume: Int) = if (!mediaplayer.isReleased) mediaplayer.setVolume(volume) else -1

    /** True when the media that played is a playlist or a folder whose items come next (expand() opens them) */
    suspend fun hasSubItems(): Boolean = mediaplayer.media?.let {
        withContext(playerContext) {
            val items = it.subItems()
            val count = items.count
            items.release()
            it.release()
            count > 0
        }
    } ?: false

    suspend fun expand(): IMediaList? {
        return mediaplayer.media?.let {
            return withContext(playerContext) {
                mediaplayer.setEventListener(null)
                val items = it.subItems()
                it.release()
                mediaplayer.setEventListener(this@PlayerController)
                items
            }
        }
    }

    private var lastTime = 0L
    var lastPosition = 0F
    private val eventChannel = Channel<MediaPlayer.Event>(capacity = Channel.UNLIMITED)

    init {
        coroutineContext.job.invokeOnCompletion {
            eventChannel.close()
        }
        launch(Dispatchers.Main.immediate) {
            for (event in eventChannel) {
                when (event.type) {
                    MediaPlayer.Event.Playing -> playbackState = PlaybackStateCompat.STATE_PLAYING
                    MediaPlayer.Event.Paused -> playbackState = PlaybackStateCompat.STATE_PAUSED
                    MediaPlayer.Event.EncounteredError -> setPlaybackStopped()
                    MediaPlayer.Event.PausableChanged -> pausable = event.pausable
                    MediaPlayer.Event.SeekableChanged -> seekable = event.seekable
                    MediaPlayer.Event.LengthChanged -> updateProgress(newLength = event.lengthChanged)
                    MediaPlayer.Event.TimeChanged -> {
                        val time = event.timeChanged
                        if ((time - lastTime).absoluteValue > 950L) {
                            updateProgress(newTime = time)
                            lastTime = time
                        }
                    }
                    MediaPlayer.Event.PositionChanged -> {
                        lastPosition = event.positionChanged
                    }
                }
                mediaplayerEventListener?.onEvent(event)
            }
        }
    }

    @JvmOverloads
    fun updateProgress(newTime: Long = progress.value?.time ?: 0L, newLength: Long = progress.value?.length ?: 0L) {
        progress.value = progress.value?.apply { time = newTime; length = newLength }
    }

    override fun onEvent(event: MediaPlayer.Event?) {
        if (event != null) eventChannel.trySend(event)
    }

    private fun setPlaybackStopped() {
        playbackState = PlaybackStateCompat.STATE_STOPPED
        updateProgress(0L, 0L)
        lastTime = 0L
    }

    //    private fun onPlayerError() {
//        launch(UI) {
//            restart()
//            Toast.makeText(context, context.getString(R.string.feedback_player_crashed), Toast.LENGTH_LONG).show()
//        }
//    }
    companion object {
        @Volatile var playbackState = PlaybackStateCompat.STATE_NONE
            private set

        /** Settings › Subtitles › Position of the filename: VLC's alignment flags (video-title-position) */
        fun titlePosition(value: String?): Int = when (value?.toIntOrNull()) {
            0 -> MediaPlayer.Position.Center
            1 -> MediaPlayer.Position.Left
            2 -> MediaPlayer.Position.Right
            8 -> MediaPlayer.Position.Bottom
            5 -> MediaPlayer.Position.TopLeft
            6 -> MediaPlayer.Position.TopRight
            9 -> MediaPlayer.Position.BottomLeft
            10 -> MediaPlayer.Position.BottomRight
            else -> MediaPlayer.Position.Top
        }
    }
}

const val NO_LENGTH_PROGRESS_MAX = 1000
class Progress(var time: Long = 0L, var length: Long = 0L)

internal interface MediaPlayerEventListener {
    suspend fun onEvent(event: MediaPlayer.Event)
}

private fun Array<IMedia.Slave>?.contains(item: IMedia.Slave) : Boolean {
    if (this == null) return false
    for (slave in this) if (slave.uri == item.uri) return true
    return false
}