/*****************************************************************************
 * VideoPlayerActivity.java
 *
 * Copyright © 2011-2017 VLC authors and VideoLAN
 *
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 2 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston MA 02110-1301, USA.
 */

package org.videolan.vlc.gui.video

import org.videolan.vlc.gui.helpers.applyAccent
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.Activity
import android.app.KeyguardManager
import android.app.PictureInPictureParams
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothHeadset
import android.content.BroadcastReceiver
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Parcelable
import android.os.PowerManager
import android.text.Editable
import android.text.TextWatcher
import android.util.DisplayMetrics
import android.util.Log
import android.util.Rational
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.View.OnClickListener
import android.view.View.OnLongClickListener
import android.view.WindowManager
import android.view.animation.Animation
import android.view.animation.AnimationSet
import android.view.animation.DecelerateInterpolator
import android.view.animation.RotateAnimation
import android.view.inputmethod.BaseInputConnection
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.SeekBar.OnSeekBarChangeListener
import android.widget.TextView
import org.videolan.vlc.util.RdToast as Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.app.BaseContextWrappingDelegate
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.constraintlayout.widget.Guideline
import androidx.core.content.edit
import androidx.core.content.getSystemService
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.databinding.BindingAdapter
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.vectordrawable.graphics.drawable.AnimatedVectorDrawableCompat
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.libvlc.Dialog
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.AndroidUtil
import org.videolan.libvlc.util.DisplayManager
import org.videolan.libvlc.util.VLCVideoLayout
import org.videolan.medialibrary.MLServiceLocator
import org.videolan.medialibrary.Tools
import org.videolan.medialibrary.interfaces.Medialibrary
import org.videolan.medialibrary.interfaces.media.Bookmark
import org.videolan.medialibrary.interfaces.media.MediaWrapper
import org.videolan.medialibrary.media.MediaLibraryItem
import org.videolan.resources.AndroidDevices
import org.videolan.resources.AppContextProvider
import org.videolan.resources.EXIT_PLAYER
import org.videolan.resources.MOBILE_MAIN_ACTIVITY
import org.videolan.resources.PLAYLIST_TYPE_ALL
import org.videolan.resources.PLAY_DISABLE_HARDWARE
import org.videolan.resources.PLAY_EXTRA_FROM_START
import org.videolan.resources.PLAY_EXTRA_ITEM_LOCATION
import org.videolan.resources.PLAY_EXTRA_ITEM_TITLE
import org.videolan.resources.PLAY_EXTRA_OPENED_POSITION
import org.videolan.resources.PLAY_EXTRA_START_TIME
import org.videolan.resources.PLAY_EXTRA_SUBTITLES_LOCATION
import org.videolan.resources.PLAY_FROM_SERVICE
import org.videolan.resources.PLAY_FROM_VIDEOGRID
import org.videolan.resources.TV_AUDIOPLAYER_ACTIVITY
import org.videolan.resources.buildPkgString
import org.videolan.resources.util.parcelable
import org.videolan.resources.util.parcelableList
import org.videolan.resources.util.getFromMl
import org.videolan.tools.BRIGHTNESS_VALUE
import org.videolan.tools.DISPLAY_UNDER_NOTCH
import org.videolan.tools.ENABLE_BRIGHTNESS_GESTURE
import org.videolan.tools.ENABLE_DOUBLE_TAP_PLAY
import org.videolan.tools.ENABLE_DOUBLE_TAP_SEEK
import org.videolan.tools.ENABLE_FASTPLAY
import org.videolan.tools.ENABLE_SCALE_GESTURE
import org.videolan.tools.ENABLE_SEEK_BUTTONS
import org.videolan.tools.ENABLE_SWIPE_SEEK
import org.videolan.tools.ENABLE_VOLUME_GESTURE
import org.videolan.tools.KEY_AUDIO_BOOST
import org.videolan.tools.KEY_AUDIO_PREFERRED_LANGUAGE
import org.videolan.tools.KEY_ENABLE_CLONE_MODE
import org.videolan.tools.KEY_SUBTITLE_PREFERRED_LANGUAGE
import org.videolan.tools.KEY_VIDEO_APP_SWITCH
import org.videolan.tools.KEY_VIDEO_CONFIRM_RESUME
import org.videolan.tools.KEY_VIDEO_MATCH_FRAME_RATE
import org.videolan.tools.LAST_LOCK_ORIENTATION
import org.videolan.tools.LOCK_USE_SENSOR
import org.videolan.tools.POPUP_FORCE_LEGACY
import org.videolan.tools.PREF_TIPS_SHOWN
import org.videolan.tools.SAVE_BRIGHTNESS
import org.videolan.tools.SCREENSHOT_MODE
import org.videolan.tools.SCREEN_ORIENTATION
import org.videolan.tools.Settings
import org.videolan.tools.VIDEO_PAUSED
import org.videolan.tools.VIDEO_RATIO
import org.videolan.tools.VIDEO_RESUME_TIME
import org.videolan.tools.VIDEO_RESUME_URI
import org.videolan.tools.VIDEO_TRANSITION_SHOW
import org.videolan.tools.dp
import org.videolan.tools.getContextWithLocale
import org.videolan.tools.withRdOverrides
import org.videolan.vlc.gui.helpers.rdTvDesignScale
import org.videolan.tools.isStarted
import org.videolan.tools.isVisible
import org.videolan.tools.putSingle
import org.videolan.tools.setGone
import org.videolan.tools.setInvisible
import org.videolan.tools.setVisible
import org.videolan.vlc.BuildConfig
import org.videolan.vlc.PlaybackService
import org.videolan.vlc.R
import org.videolan.vlc.VlcMigrationHelper
import org.videolan.vlc.cast.CastState
import org.videolan.vlc.getAllTracks
import org.videolan.vlc.getSelectedVideoTrack
import org.videolan.vlc.gui.DialogActivity
import org.videolan.vlc.gui.HeaderMediaListActivity
import org.videolan.vlc.gui.HeaderMediaListActivity.Companion.ARTIST_FROM_ALBUM
import org.videolan.vlc.gui.SecondaryActivity
import org.videolan.vlc.gui.audio.AudioBrowserFragment
import org.videolan.vlc.gui.audio.PlaylistAdapter
import org.videolan.vlc.gui.browser.EXTRA_MRL
import org.videolan.vlc.gui.dialogs.CONFIRM_BOOKMARK_RENAME_DIALOG_RESULT
import org.videolan.vlc.gui.dialogs.CtxActionReceiver
import org.videolan.vlc.gui.dialogs.EqualizerFragmentDialog
import org.videolan.vlc.gui.dialogs.PlaybackSpeedDialog
import org.videolan.vlc.gui.dialogs.RENAME_DIALOG_MEDIA
import org.videolan.vlc.gui.dialogs.RENAME_DIALOG_NEW_NAME
import org.videolan.vlc.gui.dialogs.CastSheet
import org.videolan.vlc.gui.dialogs.SleepTimerDialog
import org.videolan.vlc.gui.dialogs.VLCBottomSheetDialogFragment.Companion.shouldInterceptRemote
import org.videolan.vlc.gui.dialogs.adapters.VlcTrack
import org.videolan.vlc.gui.dialogs.showContext
import org.videolan.vlc.gui.helpers.BitmapUtil
import org.videolan.vlc.gui.helpers.KeycodeListener
import org.videolan.vlc.gui.helpers.PlayerKeyListenerDelegate
import org.videolan.vlc.gui.helpers.PlayerOptionsDelegate
import org.videolan.vlc.gui.helpers.UiTools
import org.videolan.vlc.gui.helpers.UiTools.addToPlaylist
import org.videolan.vlc.gui.helpers.UiTools.showPinIfNeeded
import org.videolan.vlc.gui.livetv.TvPlayerHook
import org.videolan.vlc.gui.helpers.hf.StoragePermissionsDelegate
import org.videolan.vlc.interfaces.IPlaybackSettingsController
import org.videolan.vlc.media.NO_LENGTH_PROGRESS_MAX
import org.videolan.vlc.media.PlaylistManager
import org.videolan.vlc.media.WaitConfirmation
import org.videolan.vlc.media.persistence.ResumeStatus
import org.videolan.vlc.repository.ExternalSubRepository
import org.videolan.vlc.repository.SlaveRepository
import org.videolan.vlc.util.ContextOption
import org.videolan.vlc.util.ContextOption.CTX_ADD_TO_PLAYLIST
import org.videolan.vlc.util.ContextOption.CTX_FAV_ADD
import org.videolan.vlc.util.ContextOption.CTX_FAV_REMOVE
import org.videolan.vlc.util.ContextOption.CTX_GO_TO_ALBUM
import org.videolan.vlc.util.ContextOption.CTX_GO_TO_ARTIST
import org.videolan.vlc.util.ContextOption.CTX_REMOVE_FROM_PLAYLIST
import org.videolan.vlc.util.ContextOption.CTX_SHARE
import org.videolan.vlc.util.ContextOption.CTX_STOP_AFTER_THIS
import org.videolan.vlc.util.DialogDelegate
import org.videolan.vlc.util.FileUtils
import org.videolan.vlc.util.FileUtils.getUri
import org.videolan.vlc.util.FlagSet
import org.videolan.vlc.util.FrameRateManager
import org.videolan.vlc.util.IDialogManager
import org.videolan.vlc.util.LocaleUtil
import org.videolan.vlc.util.LocaleUtil.localeEquivalent
import org.videolan.vlc.util.Permissions
import org.videolan.vlc.util.isPrivateFile
import org.videolan.vlc.util.Util
import org.videolan.vlc.util.hasNotch
import org.videolan.vlc.util.isTalkbackIsEnabled
import org.videolan.vlc.util.share
import org.videolan.vlc.viewmodels.BookmarkModel
import org.videolan.vlc.viewmodels.PlaylistModel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.roundToInt


open class VideoPlayerActivity : AppCompatActivity(), PlaybackService.Callback, PlaylistAdapter.IPlayer, OnClickListener, OnLongClickListener, StoragePermissionsDelegate.CustomActionController, TextWatcher, IDialogManager, KeycodeListener {

    var hasPhysicalNotch: Boolean = false
    private var subtitlesExtraPath: String? = null
    private lateinit var startedScope: CoroutineScope
    private var videoRemoteJob: Job? = null
    var service: PlaybackService? = null
    /** VLC Redesign, casting: the casting screen's card */
    internal val castingCard = CastingCardDelegate(this)
    lateinit var medialibrary: Medialibrary
    var videoLayout: VLCVideoLayout? = null
    lateinit var displayManager: DisplayManager
    var rootView: View? = null
    var videoUri: Uri? = null
    var savedMediaList: ArrayList<MediaWrapper>? = null
    var savedMediaIndex: Int = 0
    private var askResume = true

    var playlistModel: PlaylistModel? = null

    lateinit var settings: SharedPreferences

    private var isDragging: Boolean = false
    var isShowing: Boolean = false
    var isShowingDialog: Boolean = false
    internal var isLoading: Boolean = false
        private set
    private var isPlaying = false
    private var loadingImageView: ImageView? = null
    // VLC Redesign: the designer's cat while a video has no picture yet
    private var idleScene: View? = null
    private var vouts = 0
    var enableCloneMode: Boolean = false
    lateinit var orientationMode: PlayerOrientationMode

    private var currentAudioTrack = "-2"
    private var currentSpuTrack = "-2"

    var isLocked = false

    /* -1 is a valid track (Disable) */
    private var lastAudioTrack = "-2"
    private var lastSpuTrack = "-2"
    var lockBackButton = false
    private var wasPaused = false
    private var savedTime: Long = -1

    // VLC Redesign: null until the window tracker answers (a key opening the options before it crashed the player)
    var windowLayoutInfo: WindowLayoutInfo? = null
    private var currentConfirmationDialog: AlertDialog? = null
    val resumeDialogObserver: (t: WaitConfirmation?) -> Unit = {
        if (it != null)
            showConfirmResumeDialog(it)
        else
            currentConfirmationDialog?.dismiss()
    }

    /**
     * For uninterrupted switching between audio and video mode
     */
    private var switchingView: Boolean = false
    private var switchToPopup: Boolean = false
    /** the system's small window was asked for and is opening ([isInPictureInPictureMode] says it only once it is open) */
    private var pipOpening = false

    //Volume
    internal lateinit var audiomanager: AudioManager
        private set
    internal var audioMax: Int = 0
        private set
    internal var isAudioBoostEnabled: Boolean = false
        private set
    internal var isMute = false
        private set
    private var volSave: Int = 0
    internal var volume: Float = 0.toFloat()
    internal var originalVol: Float = 0.toFloat()
    private var warningToast: Toast? = null

    internal var fov: Float = 0.toFloat()
    lateinit var touchDelegate: VideoTouchDelegate
    val statsDelegate: VideoStatsDelegate by lazy(LazyThreadSafetyMode.NONE) { VideoStatsDelegate(this, { overlayDelegate.showOverlayTimeout(OVERLAY_INFINITE) }, { overlayDelegate.showOverlay(true) }) }
    val delayDelegate: VideoDelayDelegate by lazy(LazyThreadSafetyMode.NONE) { VideoDelayDelegate(this@VideoPlayerActivity) }
    val screenshotDelegate: VideoPlayerScreenshotDelegate by lazy(LazyThreadSafetyMode.NONE) { VideoPlayerScreenshotDelegate(this@VideoPlayerActivity) }
    val overlayDelegate: VideoPlayerOverlayDelegate by lazy(LazyThreadSafetyMode.NONE) { VideoPlayerOverlayDelegate(this@VideoPlayerActivity) }
    val resizeDelegate: VideoPlayerResizeDelegate by lazy(LazyThreadSafetyMode.NONE) { VideoPlayerResizeDelegate(this@VideoPlayerActivity) }
    val customAspect: RdCustomAspect by lazy(LazyThreadSafetyMode.NONE) { RdCustomAspect(this@VideoPlayerActivity) }
    val orientationDelegate: VideoPlayerOrientationDelegate by lazy(LazyThreadSafetyMode.NONE) { VideoPlayerOrientationDelegate(this@VideoPlayerActivity) }
    private val playerKeyListenerDelegate: PlayerKeyListenerDelegate by lazy(LazyThreadSafetyMode.NONE) { PlayerKeyListenerDelegate(this@VideoPlayerActivity) }
    val tipsDelegate: VideoTipsDelegate by lazy(LazyThreadSafetyMode.NONE) { VideoTipsDelegate(this@VideoPlayerActivity) }
    var isTv: Boolean = false

    /** VLC Redesign (#72): what a key, the remote or a gesture shows instead of the controls (the setting) */
    internal val keyFeedback by lazy { RdKeyFeedback(this) }

    private val dialogsDelegate = DialogDelegate()
    private var baseContextWrappingDelegate: AppCompatDelegate? = null
    var waitingForPin = false

    /**
     * Flag to indicate whether the media should be paused once loaded
     * (e.g. lock screen, or to restore the pause state)
     */
    private var playbackStarted = false

    // Navigation handling (DVD, Blu-Ray...)
    var menuIdx = -1
    var isNavMenu = false

    /* for getTime and seek */
    private var forcedTime: Long = -1
    private var lastTime: Long = -1

    private var alertDialog: AlertDialog? = null

    var isBenchmark = false

    private val addedExternalSubs = ArrayList<org.videolan.vlc.mediadb.models.ExternalSub>()
    private var downloadedSubtitleLiveData: LiveData<List<org.videolan.vlc.mediadb.models.ExternalSub>>? = null
    private var previousMediaPath: String? = null

    private val isInteractive: Boolean
        @TargetApi(Build.VERSION_CODES.KITKAT_WATCH)
        get() {
            val pm = applicationContext.getSystemService<PowerManager>()!!
            return if (VlcMigrationHelper.isLolliPopOrLater) pm.isInteractive else pm.isScreenOn
        }

    val playlistObserver = Observer<List<MediaWrapper>> { mediaWrappers -> if (mediaWrappers != null) overlayDelegate.playlistAdapter.update(mediaWrappers) }

    private var addNextTrack = false

    internal val isPlaybackSettingActive: Boolean
        get() = delayDelegate.playbackSetting != IPlaybackSettingsController.DelayState.OFF

    /**
     * Handle resize of the surface and the overlay
     */
    val handler: Handler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            service?.run {
                when (msg.what) {
                    FADE_OUT -> overlayDelegate.hideOverlay(false)
                    FADE_OUT_INFO -> overlayDelegate.fadeOutInfo(overlayDelegate.overlayInfo)
                    FADE_OUT_BRIGHTNESS_INFO -> overlayDelegate.fadeOutInfo(overlayDelegate.getOverlayBrightness())
                    FADE_OUT_VOLUME_INFO -> overlayDelegate.fadeOutInfo(overlayDelegate.getOverlayVolume())
                    START_PLAYBACK -> startPlayback()
                    AUDIO_SERVICE_CONNECTION_FAILED -> exit(RESULT_CONNECTION_FAILED)
                    RESET_BACK_LOCK -> lockBackButton = true
                    CHECK_VIDEO_TRACKS -> if (videoTracksCount < 1 && audioTracksCount > 0) {
                        Log.i(TAG, "No video track, open in audio mode")
                        switchToAudioMode(true)
                    }
                    LOADING_ANIMATION -> startLoading()
                    HIDE_INFO -> overlayDelegate.hideOverlay(true)
                    SHOW_INFO -> overlayDelegate.showOverlay()
                    HIDE_SEEK -> touchDelegate.hideSeekOverlay()
                    HIDE_SETTINGS -> delayDelegate.endPlaybackSetting()
                    FADE_OUT_SCREENSHOT -> screenshotDelegate.hide()
                    else -> {
                    }
                }
            }
        }
    }

    private val switchAudioRunnable = Runnable {
        if (displayManager.isPrimary && service?.hasMedia() == true && service?.videoTracksCount == 0) {
            // VLC Redesign, Live TV: a channel being switched has no picture for a moment, it stays in the player
            if (org.videolan.vlc.livetv.TvPlayback.isCurrent(service?.currentMediaLocation)) return@Runnable
            Log.i(TAG, "Video track lost, switching to audio")
            switchingView = true
            exit(RESULT_VIDEO_TRACK_LOST)
        }
    }

    /**
     * handle changes of the seekbar (slicer)
     */
    // VLC Redesign: the frame of the time under the finger while the seek bar is dragged (local videos)
    private val seekPreview by lazy(LazyThreadSafetyMode.NONE) { SeekPreview(this) }
    private var seekPreviewShown = false

    val seekListener = object : OnSeekBarChangeListener {

        override fun onStartTrackingTouch(seekBar: SeekBar) {
            isDragging = true
            overlayDelegate.showOverlayTimeout(OVERLAY_INFINITE)
            seekPreviewShown = !isBenchmark && !displayManager.isOnRenderer &&
                    seekPreview.start(service?.currentMediaWrapper?.uri, (service?.videoTracksCount ?: 0) > 0)
            if (seekPreviewShown) seekPreview.move(seekBar, seekBar.progress.toLong())
        }

        override fun onStopTrackingTouch(seekBar: SeekBar) {
            isDragging = false
            if (seekPreviewShown) seekPreview.stop()
            seekPreviewShown = false
            overlayDelegate.showOverlay(true)
            seek(seekBar.progress.toLong(), fromUser = true, fast = false)
        }

        override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
            if (!isFinishing && fromUser && service?.isSeekable == true) {
                seek(progress.toLong(), fromUser, isDragging)
                // (the preview shows the time itself)
                if (isDragging && seekPreviewShown) seekPreview.move(seekBar, progress.toLong())
                else if (service?.length != 0L) overlayDelegate.showInfo(Tools.millisToString(progress.toLong()), 1000)
            }
            if (fromUser) {
                overlayDelegate.showOverlay(true)
                overlayDelegate.hudBinding.playerOverlaySeekbar.forceAccessibilityUpdate()
            }
        }
    }

    internal val isOnPrimaryDisplay: Boolean
        get() = displayManager.isPrimary

    val currentScaleType: MediaPlayer.ScaleType
        get() = service?.mediaplayer?.videoScale ?: MediaPlayer.ScaleType.SURFACE_BEST_FIT

    private val isOptionsListShowing: Boolean
        get() = optionsDelegate?.isShowing() == true

    /* XXX: After a seek, playbackService.getTime can return the position before or after
             * the seek position. Therefore we return forcedTime in order to avoid the seekBar
             * to move between seek position and the actual position.
             * We have to wait for a valid position (that is after the seek position).
             * to re-init lastTime and forcedTime to -1 and return the actual position.
             */
    val time: Long
        get() {
            var time = service?.getTime() ?: 0L
            if (forcedTime != -1L && lastTime != -1L) {
                if (lastTime > forcedTime) {
                    if (time in (forcedTime + 1)..lastTime || time > lastTime) {
                        forcedTime = -1
                        lastTime = forcedTime
                    }
                } else {
                    if (time > forcedTime) {
                        forcedTime = -1
                        lastTime = forcedTime
                    }
                }
            } else if (time == 0L) service?.currentMediaWrapper?.time?.let { time = it }
            return if (forcedTime == -1L) time else forcedTime
        }

    private val downloadedSubtitleObserver = Observer<List<org.videolan.vlc.mediadb.models.ExternalSub>> { externalSubs ->
        for (externalSub in externalSubs) {
            if (!addedExternalSubs.contains(externalSub)) {
                val select = currentSpuTrack == "-2"
                rdExpectSubtitle(rdDownloadedSource(externalSub.idSubtitle, externalSub.subtitlePath, externalSub.subLanguageID))
                // (a subtitle downloaded by the app is UTF-8 already: added as it is; another one read on a
                // background thread: on every play, its read and conversion ran on the main thread)
                if (externalSub.subtitlePath.startsWith(filesDir.path + "/subtitles/")) service?.addUtf8SubtitleTrack(externalSub.subtitlePath, select)
                else lifecycleScope.launch { service?.addSubtitleTrackAsync(Uri.fromFile(java.io.File(externalSub.subtitlePath)), select) }
                addedExternalSubs.add(externalSub)
            }
        }
    }

    private val screenRotation: Int
        get() {
            val wm = applicationContext.getSystemService<WindowManager>()!!
            return wm.defaultDisplay?.rotation ?: Surface.ROTATION_0
        }

    private var optionsDelegate: PlayerOptionsDelegate? = null

    lateinit var bookmarkModel: BookmarkModel
    val isPlaylistVisible: Boolean
        get() = overlayDelegate.playlistContainer.visibility == View.VISIBLE

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent == null) return
            service?.let { service ->
                when (intent.action) {
                    BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED, BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                        val savedDelay = settings.getLong(KEY_BLUETOOTH_DELAY, 0L)
                        val currentDelay = service.audioDelay
                        if (savedDelay != 0L) {
                            val connected = intent.getIntExtra(BluetoothA2dp.EXTRA_STATE, -1) == BluetoothA2dp.STATE_CONNECTED
                            if (connected && currentDelay == 0L)
                                toggleBtDelay(true)
                            else if (!connected && savedDelay == currentDelay)
                                toggleBtDelay(false)
                        }
                    }
                }
            }
        }
    }

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == PLAY_FROM_SERVICE) onNewIntent(intent)
            else if (intent.action == EXIT_PLAYER) exitOK()
        }
    }

    override fun getApplicationContext(): Context {
        return super.getApplicationContext().getContextWithLocale(AppContextProvider.locale)
    }

    override fun getDelegate() = baseContextWrappingDelegate
            ?: BaseContextWrappingDelegate(super.getDelegate()).apply { baseContextWrappingDelegate = this }

    override fun createConfigurationContext(overrideConfiguration: Configuration) = super.createConfigurationContext(overrideConfiguration).getContextWithLocale(AppContextProvider.locale).withRdOverrides()

    // VLC Redesign: the player is always dark, set before the base context is made: AppCompat then builds a
    // configuration context of its own. Set in onCreate() it went through Resources.updateConfiguration() (the
    // activity handles uiMode itself), which changed the resources it shares with the library: back from a video
    // in a light theme, the library's new cards were drawn with the night colours (white titles on light grey)
    override fun attachBaseContext(newBase: Context) {
        delegate.localNightMode = androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
        // VLC Redesign: in the TV layout, the player's bar at the design's size on the TV (RdTvDesignScale)
        super.attachBaseContext(newBase.rdTvDesignScale())
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    override fun onCreate(savedInstanceState: Bundle?) {
        // VLC Redesign: the accent chosen in Settings (the player is not a BaseActivity)
        applyAccent(alwaysDark = true)
        // VLC Redesign: the player is always dark (as the desktop's): its panels and sheets read the night colours
        // too, also when the app or the system is light (they were light cards and toggles over the video); the
        // night mode itself is set in attachBaseContext()
        super.onCreate(savedInstanceState)
        // with a light system, the night mode above rebuilds the theme in super.onCreate() and drops the accent
        // (the player was orange with the blue accent in light mode only): applied again before the views
        applyAccent(alwaysDark = true)

        dialogsDelegate.observeDialogs(this, this)
        Util.checkCpuCompatibility(this)
        // VLC Redesign (#10): the button of an open sheet / dialog shows it (RdActiveState)
        supportFragmentManager.registerFragmentLifecycleCallbacks(object : androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentStarted(fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment) {
                surfaceKey(f)?.let { setSurfaceOpen(it, true) }
                // (a dialog given a size of its own stays inside the screen)
                (f as? androidx.fragment.app.DialogFragment)?.dialog?.window?.let { org.videolan.vlc.gui.helpers.RdFit.dialog(it) }
            }
            override fun onFragmentStopped(fm: androidx.fragment.app.FragmentManager, f: androidx.fragment.app.Fragment) {
                surfaceKey(f)?.let { setSurfaceOpen(it, false) }
            }
        }, false)

        settings = Settings.getInstance(this)

        /* Services and miscellaneous */
        audiomanager = applicationContext.getSystemService<AudioManager>()!!
        audioMax = audiomanager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        isAudioBoostEnabled = settings.getBoolean(KEY_AUDIO_BOOST, true)

        enableCloneMode = clone ?: settings.getBoolean(KEY_ENABLE_CLONE_MODE, false)
        displayManager = DisplayManager(this, PlaybackService.renderer, false, enableCloneMode, isBenchmark)
        setContentView(if (displayManager.isPrimary) R.layout.player else R.layout.player_remote_control)
        // VLC Redesign, casting: the devices are looked for while the player shows; the casting screen's card
        org.videolan.vlc.RendererDelegate.observe(this)
        castingCard.bind()
        org.videolan.vlc.cast.CastController.notice.observe(this) { message ->
            // (the player's message on the video)
            if (!message.isNullOrEmpty()) overlayDelegate.showInfo(message, 5000, notice = true)
        }


        rootView = findViewById(R.id.player_root)


        overlayDelegate.playlist = findViewById(R.id.video_playlist)
        overlayDelegate.playlistSearchText = findViewById(R.id.playlist_search_text)
        overlayDelegate.playlistContainer = findViewById(R.id.video_playlist_container)
        overlayDelegate.closeButton = findViewById(R.id.close_button)
        overlayDelegate.hingeArrowRight = findViewById(R.id.hinge_go_right)
        overlayDelegate.hingeArrowLeft = findViewById(R.id.hinge_go_left)
        overlayDelegate.playlistSearchText.editText?.addTextChangedListener(this)

        overlayDelegate.playerUiContainer = findViewById(R.id.player_ui_container)

        val screenOrientationSetting = Integer.valueOf(settings.getString(SCREEN_ORIENTATION, "99" /*SCREEN ORIENTATION SENSOR*/)!!)
        val sensor = settings.getBoolean(LOCK_USE_SENSOR, true)
        orientationMode = orientationModeFromSettings()

        videoLayout = findViewById(R.id.video_layout)

        /* Loading view */
        loadingImageView = findViewById(R.id.player_overlay_loading)
        idleScene = findViewById(R.id.player_idle_scene)
        overlayDelegate.dimStatusBar(true)
        handler.sendEmptyMessageDelayed(LOADING_ANIMATION, LOADING_ANIMATION_DELAY.toLong())

        switchingView = false

        askResume = settings.getString(KEY_VIDEO_CONFIRM_RESUME, "0") == "2"
        sDisplayRemainingTime = settings.getBoolean(KEY_REMAINING_TIME_DISPLAY, false)
        // Clear the resume time, since it is only used for resumes in external
        // videos.
        settings.putSingle(VIDEO_RESUME_TIME, -1L)
        // Paused flag - per session too, like the subs list.
        this.volumeControlStream = AudioManager.STREAM_MUSIC

        // 100 is the value for screen_orientation_start_lock
        try {
            requestedOrientation = getScreenOrientation(orientationMode)
            //as there is no ActivityInfo.SCREEN_ORIENTATION_SENSOR_REVERSE_LANDSCAPE, now that we are in reverse landscape, enable the sensor if needed
            if (screenOrientationSetting == 103 && sensor){
                orientationMode = PlayerOrientationMode(true,ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
                requestedOrientation = getScreenOrientation(orientationMode)
            }

            if (orientationMode.locked) settings.putSingle(LAST_LOCK_ORIENTATION, requestedOrientation)
        } catch (ignored: IllegalStateException) {
            Log.w(TAG, "onCreate: failed to set orientation")
        }
        overlayDelegate.updateOrientationIcon()

        // Extra initialization when no secondary display is detected
        isTv = Settings.showTvUi
        if (displayManager.isPrimary) {
            // Orientation
            // Tips
            if (!BuildConfig.DEBUG && !isTv && !settings.getBoolean(PREF_TIPS_SHOWN, false)
                && !isBenchmark
            ) {
                tipsDelegate.init()
            }
        }


        medialibrary = Medialibrary.getInstance()
        val dm = DisplayMetrics()
        windowManager.defaultDisplay.getMetrics(dm)
        val yRange = dm.widthPixels.coerceAtMost(dm.heightPixels)
        val xRange = dm.widthPixels.coerceAtLeast(dm.heightPixels)
        val sc = ScreenConfig(dm, xRange, yRange, resources.configuration.orientation)
        touchDelegate = VideoTouchDelegate(this, generateTouchFlags(), sc, isTv)
        UiTools.setRotationAnimation(this)
        if (savedInstanceState != null) {
            savedTime = savedInstanceState.getLong(KEY_TIME)
            savedMediaList = savedInstanceState.parcelableList(KEY_MEDIA_LIST)
            savedMediaIndex = savedInstanceState.getInt(KEY_MEDIA_INDEX)
            val list = savedInstanceState.getBoolean(KEY_LIST, false)
            if (list) {
                intent.removeExtra(PLAY_EXTRA_ITEM_LOCATION)
            } else {
                videoUri = savedInstanceState.parcelable<Parcelable>(KEY_URI) as Uri?
            }
        }

        bookmarkModel = BookmarkModel.get(this)
        overlayDelegate.playToPause = AnimatedVectorDrawableCompat.create(this, R.drawable.anim_play_pause_video)!!
        overlayDelegate.pauseToPlay = AnimatedVectorDrawableCompat.create(this, R.drawable.anim_pause_play_video)!!

        ViewCompat.getWindowInsetsController(window.decorView)?.let { windowInsetsController ->
            windowInsetsController.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_BARS_BY_SWIPE
        }

        lifecycleScope.launch(Dispatchers.Main) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                WindowInfoTracker.getOrCreate(this@VideoPlayerActivity)
                        .windowLayoutInfo(this@VideoPlayerActivity)
                        .collect { layoutInfo ->
                            overlayDelegate.foldingFeature = layoutInfo.displayFeatures
                                    .firstOrNull() as? FoldingFeature
                            windowLayoutInfo = layoutInfo
                        }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (optionsDelegate?.isShowing() == true) {
                    optionsDelegate?.hide()
                } else if (resizeDelegate.isShowing()) {
                    resizeDelegate.hideResizeOverlay()
                } else if (orientationDelegate.isShowing()) {
                    orientationDelegate.hideOrientationOverlay()
                } else if (lockBackButton) {
                    lockBackButton = false
                    handler.sendEmptyMessageDelayed(RESET_BACK_LOCK, 2000)
                    Toast.makeText(applicationContext, getString(R.string.back_quit_lock), Toast.LENGTH_SHORT).show()
                } else if (isPlaylistVisible) {
                    overlayDelegate.togglePlaylist()
                } else if (isPlaybackSettingActive) {
                    delayDelegate.endPlaybackSetting()
                } else if (isShowing && service?.playlistManager?.videoStatsOn?.value == true) {
                    //hides video stats if they are displayed
                    service?.playlistManager?.videoStatsOn?.postValue(false)
                } else if (overlayDelegate.isBookmarkShown()) {
                    overlayDelegate.hideBookmarks()
                } else if ((AndroidDevices.isAndroidTv || isTalkbackIsEnabled()) && isShowing && !isLocked) {
                    overlayDelegate.hideOverlay(true)
                } else {
                    exitOK()
                }
            }
        })
        supportFragmentManager.setFragmentResultListener(CONFIRM_BOOKMARK_RENAME_DIALOG_RESULT, this) { requestKey, bundle ->
            val media = bundle.parcelable<MediaLibraryItem>(RENAME_DIALOG_MEDIA) ?: return@setFragmentResultListener
            val name = bundle.getString(RENAME_DIALOG_NEW_NAME) ?: return@setFragmentResultListener
            overlayDelegate.bookmarkListDelegate?.renameBookmark(media as Bookmark, name)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        hasPhysicalNotch = hasNotch()
        if (hasPhysicalNotch) {
            window.attributes.layoutInDisplayCutoutMode = settings.getInt(DISPLAY_UNDER_NOTCH, WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES)
        }
    }

    /**
     * Generates the touch flags for the [overlayDelegate] based on the controls settings
     *
     * @return the flag corresponding to the gesture the user wants to use
     */
    private fun generateTouchFlags() = if (!isTv) {
        val audioTouch = (!VlcMigrationHelper.isLolliPopOrLater || !audiomanager.isVolumeFixed) && settings.getBoolean(ENABLE_VOLUME_GESTURE, true)
        val brightnessTouch = !AndroidDevices.isChromeBook && settings.getBoolean(ENABLE_BRIGHTNESS_GESTURE, true)
        ((if (audioTouch) TOUCH_FLAG_AUDIO_VOLUME else 0)
                + (if (brightnessTouch) TOUCH_FLAG_BRIGHTNESS else 0)
                + (if (settings.getBoolean(ENABLE_DOUBLE_TAP_SEEK, true)) TOUCH_FLAG_DOUBLE_TAP_SEEK else 0)
                + (if (settings.getBoolean(ENABLE_DOUBLE_TAP_PLAY, true)) TOUCH_FLAG_PLAY else 0)
                + (if (settings.getBoolean(ENABLE_SWIPE_SEEK, true)) TOUCH_FLAG_SWIPE_SEEK else 0)
                + (if (settings.getString(SCREENSHOT_MODE, "0") in arrayOf("2", "3")) TOUCH_FLAG_SCREENSHOT else 0)
                + (if (settings.getBoolean(ENABLE_SCALE_GESTURE, true)) TOUCH_FLAG_SCALE else 0)
                + (if (settings.getBoolean(ENABLE_FASTPLAY, false) && PlaybackService.renderer.value == null) TOUCH_FLAG_FASTPLAY else 0))
    } else 0

    override fun fireDialog(dialog: Dialog) {
        DialogActivity.dialog = dialog
        startActivity(Intent(DialogActivity.KEY_DIALOG, null, this, DialogActivity::class.java))
    }

    override fun dialogCanceled(dialog: Dialog?) {
        (dialog?.context as? DialogFragment)?.dismiss()
    }

    override fun afterTextChanged(s: Editable?) {
    }

    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
    }

    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {

        if (s == null) return
        val length = s.length
        if (length > 0) {
            playlistModel?.filter(s)
        } else {
            playlistModel?.filter(null)
        }
    }

    override fun onResume() {
        overridePendingTransition(0, 0)
        super.onResume()
        pipOpening = false
        isShowingDialog = false
        waitingForPin = false

        /*
         * Set listeners here to avoid NPE when activity is closing
         */
        overlayDelegate.setListeners(true)

        if (isLocked && !orientationMode.locked) requestedOrientation = orientationMode.orientation
        overlayDelegate.updateOrientationIcon()
        arrayOf(FADE_OUT_VOLUME_INFO, FADE_OUT_BRIGHTNESS_INFO, FADE_OUT, FADE_OUT_INFO, FADE_OUT_SCREENSHOT).forEach {
            handler.removeMessages(it)
            handler.sendEmptyMessage(it)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (playbackStarted) service?.run {
            if (overlayDelegate.isHudRightBindingInitialized()) {
                overlayDelegate.setTitle(currentMediaWrapper?.title)
                        ?: return@run
            }
            var uri: Uri? = if (intent.hasExtra(PLAY_EXTRA_ITEM_LOCATION)) {
                intent.extras?.parcelable<Uri>(PLAY_EXTRA_ITEM_LOCATION)
            } else intent.data
            if (uri == null || uri == videoUri || uri.isPrivateFile(this@VideoPlayerActivity)) return
            if ("file" == uri.scheme && uri.path?.startsWith("/sdcard") == true) {
                val convertedUri = FileUtils.convertLocalUri(uri)
                if (convertedUri == videoUri) return
                else uri = convertedUri
            }
            videoUri = uri
            resetOrientationForNewSession()
            if (isPlaylistVisible) {
                overlayDelegate.playlistAdapter.currentIndex = currentMediaPosition
                overlayDelegate.playlistContainer.setGone()
            }
            if (settings.getBoolean(VIDEO_TRANSITION_SHOW, true)) showTitle()
            initUI()
            lastTime = -1
            forcedTime = lastTime
            enableSubs()
            // (cast: also over one that is paused there, or that the device could not play)
            if (this.isPlaying || hasRenderer()) loadMedia(forceUsingNew = true)
        }
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    override fun onPause() {
        val finishing = isFinishing
        if (finishing)
            overridePendingTransition(0, 0)
        else
            overlayDelegate.hideOverlay(true)
        super.onPause()
        overlayDelegate.setListeners(false)

        /* Stop the earliest possible to avoid vout error */

        if (!isInPictureInPictureMode
                && (finishing || (AndroidUtil.isNougatOrLater && !AndroidUtil.isOOrLater //Video on background on Nougat Android TVs
                        && AndroidDevices.isAndroidTv && !requestVisibleBehind(true))))
            stopPlayback()
    }

    @TargetApi(Build.VERSION_CODES.O)
    override fun onUserLeaveHint() {
        if (!isFinishing && !isInPictureInPictureMode && displayManager.isPrimary && !isShowingDialog &&
                "2" == settings.getString(KEY_VIDEO_APP_SWITCH, "0") && isInteractive && service?.hasRenderer() == false)
            switchToPopup()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (videoUri != null && "content" != videoUri?.scheme) {
            outState.putLong(KEY_TIME, savedTime)
            if (playlistModel == null) outState.putParcelable(KEY_URI, videoUri)
        }
        val mediaList = service?.playlistManager?.getMediaList() ?: savedMediaList
        val mediaIndex = service?.playlistManager?.currentIndex ?: savedMediaIndex
        if (mediaList != null) {
            val (list, index) = rdQueueToSave(mediaList, mediaIndex)
            outState.putParcelableArrayList(KEY_MEDIA_LIST, ArrayList(list))
            outState.putInt(KEY_MEDIA_INDEX, index)
            savedMediaList = null
        }
        videoUri = null
        outState.putBoolean(KEY_LIST, overlayDelegate.hasPlaylist)
    }

    /** the video in a small window: the system's, else the app's own one; false when none opened (the user is told why) */
    @TargetApi(Build.VERSION_CODES.O)
    fun switchToPopup(): Boolean {
        if (isBenchmark) return false
        // (the menu opened it and went home, which asks for it again: the app's own window would close it)
        if (pipOpening) return true
        optionsDelegate?.hide()
        //look for dialogs and close them
        supportFragmentManager.fragments.forEach { (it as? DialogFragment)?.dismiss() }
        val mw = service?.currentMediaWrapper
        if (mw == null || !AndroidDevices.pipAllowed || !isStarted()) return false

        // (never the app's own window on a TV: a remote can't reach it)
        val forceLegacy = !AndroidDevices.isAndroidTv && Settings.getInstance(this).getBoolean(POPUP_FORCE_LEGACY, false)
        if (AndroidDevices.hasPiP && !forceLegacy) {
            if (!AndroidUtil.isOOrLater) {
                enterPictureInPictureMode()
                pipOpening = true
                return true
            }
            val track = service?.playlistManager?.player?.mediaplayer?.getSelectedVideoTrack()
            if (track == null) {
                UiTools.snacker(this, R.string.no_video)
                return false
            }
            val width = track.getWidth()
            val height = track.getHeight()
            val paramBuilder = PictureInPictureParams.Builder()
            if (width != 0 && height != 0 && (width.toFloat() / height.toFloat()) in 0.418410f..2.39f)
                paramBuilder.setAspectRatio(Rational(width, height))
            paramBuilder.setActions(listOf())
            service?.updateWidgetState()
            // (refused with these parameters: once more with the default ones)
            if (startPiP(paramBuilder.build()) || startPiP(PictureInPictureParams.Builder().build())) {
                pipOpening = true
                return true
            }
            // the system's window is off for the app, and so is the app's own one
            if (AndroidDevices.isAndroidTv || !Permissions.canDrawOverlays(this) && !Permissions.isPiPAllowed(this)) {
                if (Permissions.isPiPAllowed(this)) UiTools.snacker(this, R.string.unknown_error)
                else Permissions.checkPiPPermission(this)
                return false
            }
        }
        if (Permissions.checkDrawOverlaysPermission(this)) return false
        switchingView = true
        switchToPopup = true
        if (service?.isPlaying != true) mw.addFlags(MediaWrapper.MEDIA_PAUSED)
        cleanUI()
        exitOK()
        return true
    }

    @TargetApi(Build.VERSION_CODES.O)
    private fun startPiP(params: PictureInPictureParams) = try {
        enterPictureInPictureMode(params)
    } catch (e: RuntimeException) { // wrong parameters, or no small window on this device after all
        Log.w(TAG, e.message, e)
        false
    }

    override fun onVisibleBehindCanceled() {
        super.onVisibleBehindCanceled()
        stopPlayback()
        exitOK()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        this.resources.configuration.orientation = newConfig.orientation
        super.onConfigurationChanged(newConfig)

        if (::touchDelegate.isInitialized) {
            val dm = DisplayMetrics()
            windowManager.defaultDisplay.getMetrics(dm)
            val sc = ScreenConfig(dm,
                    dm.widthPixels.coerceAtLeast(dm.heightPixels),
                    dm.widthPixels.coerceAtMost(dm.heightPixels),
                    newConfig.orientation)
            touchDelegate.screenConfig = sc
        }
        overlayDelegate.resetHudLayout()
        overlayDelegate.showControls(isShowing)
        statsDelegate.onConfigurationChanged()
        overlayDelegate.updateHudMargins()
        overlayDelegate.updateTitleConstraints()
        overlayDelegate.rotateBookmarks()
        screenshotDelegate.hide()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus)
            WindowCompat.getInsetsController(window, window.decorView).systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        super.onWindowFocusChanged(hasFocus)
    }

    private fun simulateKeyPress(context: Context, key: Int) {
        val a = context as Activity
        a.window.decorView.rootView
        val inputConnection = BaseInputConnection(
            a.window.decorView.rootView,
            true
        )
        val downEvent = KeyEvent(KeyEvent.ACTION_DOWN, key)
        val upEvent = KeyEvent(KeyEvent.ACTION_UP, key)
        inputConnection.sendKeyEvent(downEvent)
        inputConnection.sendKeyEvent(upEvent)
    }

    override fun onStart() {
        medialibrary.pauseBackgroundOperations()
        super.onStart()
        visibleCount++
        startedScope = MainScope()
        PlaybackService.start(this)
        PlaybackService.serviceFlow.onEach { onServiceChanged(it) }.launchIn(startedScope)
        videoRemoteJob = lifecycleScope.launch {
            videoRemoteFlow.collect { action ->
                when (action) {
                    "up" -> KeyEvent.KEYCODE_DPAD_UP
                    "down" -> KeyEvent.KEYCODE_DPAD_DOWN
                    "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
                    "left" -> KeyEvent.KEYCODE_DPAD_LEFT
                    "center" -> KeyEvent.KEYCODE_DPAD_CENTER
                    "back" -> KeyEvent.KEYCODE_BACK
                    "skip-next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                    "skip-previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    "pip" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    "play", "pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    else -> null
                }?.let { keyCode ->
                    if (shouldInterceptRemote.value == true) return@let
                    simulateKeyPress(this@VideoPlayerActivity, keyCode)
                    videoRemoteFlow.emit(null)
                }


            }
        }
        restoreBrightness()
        val filter = IntentFilter(PLAY_FROM_SERVICE)
        filter.addAction(EXIT_PLAYER)
        LocalBroadcastManager.getInstance(this).registerReceiver(
                serviceReceiver, filter)
        val btFilter = IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
        btFilter.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
        registerReceiver(btReceiver, btFilter)
        overlayDelegate.overlayInfo.setInvisible()
    }

    @TargetApi(Build.VERSION_CODES.JELLY_BEAN_MR1)
    override fun onStop() {
        super.onStop()
        rdDualSubtitles.stop()
        if (visibleCount > 0) visibleCount--
        service?.playlistManager?.let {
            savedMediaList = ArrayList(it.getMediaList())
            savedMediaIndex = it.currentIndex
        }
        startedScope.cancel()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(serviceReceiver)

        unregisterReceiver(btReceiver)
        alertDialog?.dismiss()
        val isPlayingPopup = service?.isPlayingPopup == true
        val isSystemPip = (service?.isInPiPMode?.value == true) && !isPlayingPopup
        if (displayManager.isPrimary && !isFinishing && service?.isPlaying == true
                && "1" == settings.getString(KEY_VIDEO_APP_SWITCH, "0") && !PlaybackService.hasRenderer()
                && (!isSystemPip || !isInteractive)) {
            switchToAudioMode(false)
        }
        cleanUI()
        stopPlayback()
        service?.playlistManager?.videoStatsOn?.postValue(false)
        if ((isInteractive || isFinishing) && !isPlayingPopup)
            service?.isInPiPMode?.value = false

        if (savedTime != -1L) settings.putSingle(VIDEO_RESUME_TIME, savedTime)

        saveBrightness()
        service?.playlistManager?.resetResumeStatus()

        service?.removeCallback(this)
        service = null
        // Clear Intent to restore playlist on activity restart
        intent = Intent()
        handler.removeCallbacksAndMessages(null)
        removeDownloadedSubtitlesObserver()
        previousMediaPath = null
        addedExternalSubs.clear()
        medialibrary.resumeBackgroundOperations()
        videoRemoteJob?.cancel()
    }

    private fun saveBrightness() {
        // Save brightness if user wants to
        if (settings.getBoolean(SAVE_BRIGHTNESS, false)) {
            val brightness = window.attributes.screenBrightness
            if (brightness != -1f) settings.putSingle(BRIGHTNESS_VALUE, brightness)
        }
    }

    private fun restoreBrightness() {
        if (settings.getBoolean(SAVE_BRIGHTNESS, false)) {
            val brightness = settings.getFloat(BRIGHTNESS_VALUE, -1f)
            if (brightness != -1f) setWindowBrightness(brightness)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        customAspect.detach()
        if (seekPreviewShown) seekPreview.stop()
        seekPreview.release()
        castingCard.release()
        playlistModel?.run {
            dataset.removeObserver(playlistObserver)
            onCleared()
        }
        optionsDelegate = null
        overlayDelegate.onDestroy()

        // Dismiss the presentation when the activity is not visible.
        displayManager.release()
    }

    /**
     * VLC Redesign: the video effects (Effects dialog) are libvlc options in libvlc 3: libvlc and the media player
     * are started again (as the benchmark does on a hardware failure), the views attached to the new player and the
     * video opened again where it was.
     */
    fun reloadForEffects() {
        val s = service ?: return
        if (!s.isVideoPlaying || displayManager.isOnRenderer || isLoadingEffects) return
        isLoadingEffects = true
        val scale = s.mediaplayer.videoScale
        lifecycleScope.launch {
            try {
                s.vout?.detachViews()
                s.playlistManager.restartForEffects { mp ->
                    videoLayout?.let {
                        mp.attachViews(it, displayManager, true, false)
                        mp.videoScale = scale
                    }
                }
            } finally {
                isLoadingEffects = false
            }
        }
    }
    private var isLoadingEffects = false

    /**
     * VLC Redesign (#10): the panels, sheets and dialogs of the player that are open, by the key of the bar's
     * control that opens them (PlayerBarLayout: tracks, settings, aspect, speed, sleep, jump, bookmarks, equalizer,
     * queue; cast for the renderers; chapters, effects, customize from the menu). Their buttons show it
     * (VideoPlayerOverlayDelegate.refreshActiveButtons). A sheet opened from the bar keeps the bar shown while it is
     * open (the click hid it), so that the open button can be seen beside a side sheet; it fades as usual after.
     */
    val openSurfaces = LinkedHashSet<String>()

    fun setSurfaceOpen(key: String, open: Boolean) {
        val changed = if (open) openSurfaces.add(key) else openSurfaces.remove(key)
        if (!changed) return
        fun canShowBar() = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) && !isInPictureInPictureMode && !isLocked
        if (open && key != "queue") {
            // after the caller is done: the settings menu hides the bar right after it shows (showAdvancedOptions)
            handler.post {
                if (key in openSurfaces && canShowBar() && android.os.SystemClock.uptimeMillis() - overlayDelegate.lastHideTime < 1000L)
                    overlayDelegate.showOverlayTimeout(OVERLAY_INFINITE)
            }
        } else if (!open && openSurfaces.isEmpty() && isShowing && canShowBar())
            overlayDelegate.showOverlayTimeout(Settings.videoHudDelay * 1000)
        overlayDelegate.refreshActiveButtons()
    }

    /**
     * VLC Redesign (#10): the subtitle size in percent (SubtitleScale, 25 to 500), kept in the settings
     * (KEY_SUBTITLES_TEXT_SCALE) and given to libvlc as "--sub-text-scale" (VLCOptions). libvlc 3 cannot change it
     * on a playing video (no API reaches the video output's variable): as for the video effects, libvlc and the media
     * player start again and the video opens again where it was ([reloadForEffects]), once the size stops changing
     * (600 ms), and only when a subtitle is shown; else on the next subtitle chosen ([onSubtitleTrackChosen]).
     * [osd]: the message "Subtitle size 120 %" over the video.
     */
    fun setSubtitleScale(scale: Int, osd: Boolean = true) {
        val value = org.videolan.tools.SubtitleScale.clamp(scale)
        val old = org.videolan.tools.SubtitleScale.get(settings)
        Log.i(TAG, "subtitle size $old -> $value %")
        if (osd) overlayDelegate.showInfo("${getString(R.string.rd_subtitle_size)} \u2066$value %\u2069", 1500)
        if (value == old) return
        settings.putSingle(org.videolan.tools.KEY_SUBTITLES_TEXT_SCALE, value)
        subtitleScalePending = true
        handler.removeCallbacks(subtitleScaleReload)
        handler.postDelayed(subtitleScaleReload, 600L)
    }

    /** VLC Redesign: the subtitles' position (Settings › Subtitles' vertical position, the panel's Position): libvlc 3
     *  reads it when it starts, the video is opened again in place a moment after the last change, as for the size */
    fun setSubtitleMargin(px: Int) {
        val value = px.coerceIn(0, 400)
        if (value == settings.getInt("rd_sub_margin", 0)) return
        settings.putSingle("rd_sub_margin", value)
        subtitleScalePending = true
        handler.removeCallbacks(subtitleScaleReload)
        handler.postDelayed(subtitleScaleReload, 600L)
    }

    private var subtitleScalePending = false
    private val subtitleScaleReload = Runnable {
        val s = service ?: return@Runnable
        if (s.spuTracksCount > 0 && s.spuTrack != "-1") {
            subtitleScalePending = false
            reloadForEffects()
        }
    }

    /** A subtitle track was chosen: the size changed while none was shown is taken now (#10) */
    fun onSubtitleTrackChosen(trackId: String) {
        // (the lift above the bar follows: the picture never moves for subtitles switched off)
        handler.post { overlayDelegate.rdSubtitleTrackChanged() }
        if (subtitleScalePending && trackId != "-1") handler.postDelayed(subtitleScaleReload, 300L)
        // VLC Redesign: the language of a subtitle the user chose joins Settings › Subtitles › Languages to search
        // (off until turned on there)
        if (trackId != "-1") try {
            val language = getCurrentMediaTracks().firstOrNull { it.type == IMedia.Track.Type.Text && it.id.toString() == trackId }?.language
                ?.takeIf { org.videolan.vlc.util.OnlineSubtitles.normalize(it).isNotEmpty() }
                ?: service?.spuTracks?.firstOrNull { it.getId() == trackId }?.getName()?.let { name ->
                    rdTrackLanguageRe.find(name)?.groupValues?.get(1)?.let { org.videolan.vlc.util.OnlineSubtitles.fromEnglishName(it) }
                }
            org.videolan.vlc.util.OnlineSubtitles.learnLanguage(applicationContext, language)
        } catch (e: Exception) {
            Log.w(TAG, "onSubtitleTrackChosen: ${e.message}")
        }
    }

    // "Track 2 - [Hebrew]": the language in its name (every bracket escaped: Android's ICU)
    private val rdTrackLanguageRe = Regex("""\[([^\]]+)\]""")

    private fun surfaceKey(f: androidx.fragment.app.Fragment): String? = when (f) {
        is org.videolan.vlc.gui.dialogs.VideoTracksDialog -> "tracks"
        is org.videolan.vlc.gui.dialogs.PlaybackSpeedDialog -> "speed"
        is org.videolan.vlc.gui.dialogs.SleepTimerDialog -> "sleep"
        is org.videolan.vlc.gui.dialogs.JumpToTimeDialog -> "jump"
        is org.videolan.vlc.gui.dialogs.SelectChapterDialog -> "chapters"
        is org.videolan.vlc.gui.dialogs.EqualizerFragmentDialog -> "equalizer"
        is org.videolan.vlc.gui.dialogs.RdEffectsDialog -> "effects"
        is org.videolan.vlc.gui.dialogs.CustomizePlayerDialog -> "customize"
        is org.videolan.vlc.gui.dialogs.CastSheet -> "cast"
        else -> null
    }

    @TargetApi(Build.VERSION_CODES.JELLY_BEAN_MR1)
    private fun startPlayback() {
        /* start playback only when audio service and both surfaces are ready */
        if (playbackStarted) return

        service?.run {
            playbackStarted = true

            val vlcVout = vout
            if (vlcVout != null && vlcVout.areViewsAttached()) {
                if (isPlayingPopup) {
                    stop(video = true)
                } else
                    vlcVout.detachViews()
            }
            val mediaPlayer = mediaplayer
            if (!displayManager.isOnRenderer) videoLayout?.let {
                mediaPlayer.attachViews(it, displayManager, true, false)
                val size = if (isBenchmark) MediaPlayer.ScaleType.SURFACE_FILL else MediaPlayer.ScaleType.entries[settings.getInt(VIDEO_RATIO, MediaPlayer.ScaleType.SURFACE_BEST_FIT.ordinal)]
                mediaPlayer.videoScale = size
                // a custom aspect ratio of Settings > Video > Framing chosen in the player
                customAspect.attach(it)
                if (!isBenchmark) customAspect.set(RdCustomAspect.saved(this@VideoPlayerActivity), persist = false)
            }

            initUI()

            loadMedia()
        }
    }

    private fun initUI() {

        /* Listen for changes to media routes. */
        if (!isBenchmark) displayManager.setMediaRouterCallback()

        rootView?.run { keepScreenOn = true }
    }

    private fun setPlaybackParameters() {
        service?.run {
            if (audioDelay != 0L && audioDelay != audioDelay) setAudioDelay(audioDelay)
            else if (audiomanager.isBluetoothA2dpOn || audiomanager.isBluetoothScoOn) toggleBtDelay(true)
            if (spuDelay != 0L && spuDelay != spuDelay) setSpuDelay(spuDelay)
        }
    }

    private fun stopPlayback() {
        if (!playbackStarted) return

        // VLC Redesign, casting: the media goes on on the device, when the player turns into its casting screen
        // (it is made again for it: stopping here broke the connection being made and opened the media twice)
        // and when the casting screen is left (the mini player and the notification keep it)
        if (PlaybackService.hasRenderer() && service != null) {
            service?.vout?.let { if (it.areViewsAttached()) it.detachViews() }
            playbackStarted = false
            return
        }
        if (!displayManager.isPrimary && !isFinishing || service == null) {
            playbackStarted = false
            return
        }
        service?.run {
            val tv = Settings.showTvUi
            val interactive = isInteractive
            wasPaused = !isPlaying || (!tv && !interactive)
            if (wasPaused && !playQueueFinished) settings.putSingle(VIDEO_PAUSED, true)
            if (!isFinishing) {
                currentAudioTrack = audioTrack
                currentSpuTrack = spuTrack
                if (tv && !waitingForPin) finish() // Leave player on TV, restauration can be difficult
            }

            if (isMute) mute(false)

            playbackStarted = false

            handler.removeCallbacksAndMessages(null)
            if (hasMedia() && switchingView) {
                if (BuildConfig.DEBUG) Log.d(TAG, "mLocation = \"$videoUri\"")
                if (switchToPopup)
                    switchToPopup(currentMediaPosition)
                else {
                    mediaplayer.detachViews()
                    currentMediaWrapper?.addFlags(MediaWrapper.MEDIA_FORCE_AUDIO)
                    showWithoutParse(currentMediaPosition)
                }
                return
            }

            if (isSeekable) {
                savedTime = time
                val length = length
                //remove saved position if in the last 5 seconds
                if (length - savedTime < 5000)
                    savedTime = 0
                else
                    savedTime -= 2000 // go back 2 seconds, to compensate loading time
            }
            stop(video = true)
        }
    }

    /**
     * Takes a screenshot from the surface view and forwards it to the [screenshotDelegate]
     *
     */
    fun takeScreenshot() {
        // (the picture is copied with PixelCopy, Android 7 and later: before, a snapshot crashed the player)
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) {
            UiTools.snacker(this, R.string.screenshot_error)
            return
        }
        if (AndroidUtil.isOOrLater && !Permissions.canWriteStorage(this)) {
            Permissions.askWriteStoragePermission(this, false){}
            return
        }
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                videoLayout?.findViewById<FrameLayout>(R.id.player_surface_frame)?.let {
                    val surfaceView = it.findViewById<SurfaceView>(R.id.surface_video)
                    surfaceView?.let { surface ->
                        var width = 0
                        var height = 0
                        service?.currentVideoTrack?.let {
                            width = it.getWidth()
                            height = it.getHeight()
                        }
                        if (width == 0) width = surface.width
                        if (height == 0) height = surface.height
                        try {
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

                            PixelCopy.request(surface, bitmap, { copyResult ->
                                if (copyResult != 0) {
                                    UiTools.snacker(this@VideoPlayerActivity, R.string.screenshot_error)
                                    return@request
                                }
                                val coords = IntArray(2)
                                surfaceView.getLocationOnScreen(coords)
                                // VLC Redesign: the desktop's Snapshots settings (RdSnapshot): folder, name, format, size, preview
                                lifecycleScope.launch {
                                    val dst = withContext(Dispatchers.IO) { RdSnapshot.save(this@VideoPlayerActivity, RdSnapshot.scaled(bitmap, settings), settings) }
                                    when {
                                        dst == null -> UiTools.snacker(this@VideoPlayerActivity, R.string.screenshot_error)
                                        settings.getBoolean(RdSnapshot.KEY_PREVIEW, true) -> screenshotDelegate.takeScreenshot(dst, bitmap, coords, surface.width, surface.height)
                                        else -> overlayDelegate.showInfo(getString(R.string.rd_snapshot_saved, RdSnapshot.relativeDir(settings).replace("/", " › ")), 2000, notice = true)
                                    }
                                }
                            }, Handler(Looper.getMainLooper()))
                        } catch (e: Exception) {
                            Log.e(TAG, e.message, e)
                            UiTools.snacker(this@VideoPlayerActivity, R.string.screenshot_error)
                        }
                    }
                }

            }
        }

    }

    private fun cleanUI() {

        rootView?.run { keepScreenOn = false }

        /* Stop listening for changes to media routes. */
        if (!isBenchmark) displayManager.removeMediaRouterCallback()

        if (!displayManager.isSecondary) service?.mediaplayer?.detachViews()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (data == null) return

        // VLC Redesign: Add Audio Track (VideoPlayerOverlayDelegate.pickAudioTrack)
        if (requestCode == RD_PICK_AUDIO && data.hasExtra(EXTRA_MRL)) {
            rdAddAudioTrack(data.getStringExtra(EXTRA_MRL)!!)
            return
        }
        if (data.hasExtra(EXTRA_MRL)) {
            val subtitleUri = data.getStringExtra(EXTRA_MRL)!!.toUri()
            val picked = getUri(subtitleUri) ?: subtitleUri
            rdAddOpenedSubtitle(picked, (subtitleUri.lastPathSegment ?: "").substringAfterLast('/'), data.getStringExtra(EXTRA_MRL)!!)
        } else if (BuildConfig.DEBUG) Log.d(TAG, "Subtitle selection dialog was cancelled")
    }

    /** VLC Redesign: the desktop's Add Audio Track: the sound file played with the video, chosen at once and kept for
     *  it (its slave). The player stopped while the picker covered it: added once its queue is back. */
    private fun rdAddAudioTrack(mrl: String) {
        lifecycleScope.launch {
            var waited = 0L
            while ((!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                            || service?.playlistManager?.hasCurrentMedia() != true) && waited < 8000L) {
                kotlinx.coroutines.delay(100L)
                waited += 100L
            }
            kotlinx.coroutines.delay(300L)
            val s = service ?: return@launch
            val uri = getUri(mrl.toUri()) ?: mrl.toUri()
            val added = s.playlistManager.player.addAudioTrack(uri, true)
            if (added) s.currentMediaWrapper?.let {
                SlaveRepository.getInstance(this@VideoPlayerActivity).saveSlave(it.location, IMedia.Slave.Type.Audio, 2, mrl)
            }
            overlayDelegate.showInfo(if (added) getString(R.string.rd_audio_track_added, (mrl.toUri().lastPathSegment ?: "").substringAfterLast('/'))
                    else getString(R.string.rd_audio_track_failed), 3000, notice = true)
        }
    }

    /** VLC Redesign: a subtitle file the user opened (a file of the device, a link downloaded): added, chosen when it
     *  comes (whatever track was on), kept for this media (its slave), and "Opened · its name" in the Subtitles panel */
    fun rdAddOpenedSubtitle(uri: Uri, name: String, slaveMrl: String = uri.toString()) {
        rdExpectSubtitle(org.videolan.vlc.util.RdSubtitleChoices.Source(org.videolan.vlc.util.RdSubtitleChoices.Kind.OPENED, name,
            language = org.videolan.vlc.util.OnlineSubtitles.languageOfSubtitleFile(name)))
        addNextTrack = true
        lifecycleScope.launch { if (service?.addSubtitleTrackAsync(uri, false) != true) addNextTrack = false }
        service?.currentMediaWrapper?.let {
            SlaveRepository.getInstance(this).saveSlave(it.location, IMedia.Slave.Type.Subtitle, 2, slaveMrl)
        }
    }

    open fun exit(resultCode: Int) {
        if (isFinishing) return
        val resultIntent = Intent(ACTION_RESULT)
        videoUri?.let { uri ->
            service?.run {
                if (AndroidUtil.isNougatOrLater)
                    resultIntent.putExtra(EXTRA_URI, uri.toString())
                else
                    resultIntent.data = videoUri
                resultIntent.putExtra(EXTRA_POSITION, time)
                resultIntent.putExtra(EXTRA_DURATION, length)
            }
        }
        setResult(resultCode, resultIntent)
        finish()
    }

    private fun exitOK() {
        exit(RESULT_OK)
    }

    override fun onTrackballEvent(event: MotionEvent): Boolean {
        if (isLoading) return false
        overlayDelegate.showOverlay()
        return true
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        // VLC Redesign (#10): Ctrl + mouse wheel over the video changes the subtitle size, as the classic desktop
        // VLC's (a plain wheel keeps what it did)
        if (event.action == MotionEvent.ACTION_SCROLL && event.metaState and KeyEvent.META_CTRL_ON != 0
                && service != null && !isLoading && !isLocked && !isPlaylistVisible && !isOptionsListShowing) {
            val v = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (v != 0f) {
                setSubtitleScale(org.videolan.tools.SubtitleScale.step(org.videolan.tools.SubtitleScale.get(settings), v > 0f))
                return true
            }
        }
        val result = !isLoading && ::touchDelegate.isInitialized && touchDelegate.dispatchGenericMotionEvent(event)
        return if (result) true else super.dispatchGenericMotionEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // (VLC Redesign: the remote in use, nothing made ahead for a moment)
        org.videolan.vlc.gui.tablet.RdTvPrebuild.onKey()
        if (service == null || keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_BUTTON_B)
            return super.onKeyDown(keyCode, event)
        if (isOptionsListShowing) return false
        if (isPlaybackSettingActive && keyCode != KeyEvent.KEYCODE_J && keyCode != KeyEvent.KEYCODE_K
                && keyCode != KeyEvent.KEYCODE_G && keyCode != KeyEvent.KEYCODE_H) return false
        if (isLoading) {
            when (keyCode) {
                KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_MEDIA_STOP -> {
                    exitOK()
                    return true
                }
            }
            return false
        }
        if (isShowing || fov == 0f && keyCode == KeyEvent.KEYCODE_DPAD_DOWN && !overlayDelegate.playlistContainer.isVisible())
            overlayDelegate.showOverlayTimeout(Settings.videoHudDelay * 1000)
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                touchDelegate.seekDelta(Settings.videoDoubleTapJumpDelay * 1000)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                touchDelegate.seekDelta(-Settings.videoDoubleTapJumpDelay * 1000)
                return true
            }
            KeyEvent.KEYCODE_BUTTON_A -> {
                if (overlayDelegate.isHudBindingInitialized() && overlayDelegate.hudBinding.progressOverlay.isVisible())
                    return false
                when {
                    isNavMenu -> return navigateDvdMenu(keyCode)
                    keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                        //prevent conflict with remote control
                    -> return super.onKeyDown(keyCode, event)
                    else -> doPlayPause()
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                when {
                    isNavMenu -> return navigateDvdMenu(keyCode)
                    // VLC Redesign (#72): no controls, the pill says it
                    keyFeedback.active -> {
                        val playing = service?.isPlaying == true
                        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY && playing || keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE && !playing) keyFeedback.paused(!playing)
                        else doPlayPause(quiet = true)
                    }
                    keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> return super.onKeyDown(keyCode, event)
                    else -> doPlayPause()
                }
                return true
            }
            KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK, KeyEvent.KEYCODE_BUTTON_X -> {
                onAudioSubClick(if (overlayDelegate.isHudBindingInitialized()) overlayDelegate.hudBinding.playerOverlayTracks else null)
                return true
            }
            KeyEvent.KEYCODE_A -> {
                resizeVideo()
                return true
            }
            KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_VOLUME_MUTE -> {
                updateMute()
                return true
            }
            // VLC Redesign: the desktop's Shift+S snapshot and Shift+R record
            KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_MEDIA_STOP -> {
                if (keyCode == KeyEvent.KEYCODE_S && event.isShiftPressed) takeScreenshot() else exitOK()
                return true
            }
            KeyEvent.KEYCODE_R -> if (event.isShiftPressed) {
                ensureOptionsDelegate()
                optionsDelegate?.performAction("record")
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (isNavMenu)
                    return navigateDvdMenu(keyCode)
                else if (isLocked) {
                    overlayDelegate.showOverlayTimeout(Settings.videoHudDelay * 1000)
                } else if (!isShowing && !overlayDelegate.playlistContainer.isVisible() && !resizeDelegate.isShowing()) {
                    // VLC Redesign: the desktop's skips and keys (Settings › Controls › Skip Amounts): Shift very short,
                    // Alt short, Ctrl medium, Ctrl+Alt long
                    if (event.isAltPressed && event.isCtrlPressed) {
                        touchDelegate.seekDelta(-Settings.videoLongJumpDelay * 1000)
                    } else if (event.isShiftPressed && event.isCtrlPressed) {
                        touchDelegate.seekDelta(-30000)
                    } else if (event.isShiftPressed) {
                        touchDelegate.seekDelta(-rdJump(KEY_RD_EXTRASHORT_JUMP, 3))
                    } else if (event.isCtrlPressed) {
                        touchDelegate.seekDelta(-rdJump(KEY_RD_MEDIUM_JUMP, 60))
                    } else if (event.isAltPressed) {
                        touchDelegate.seekDelta(-Settings.videoJumpDelay * 1000)
                    } else if (fov == 0f)
                        touchDelegate.seekDelta(-Settings.videoDoubleTapJumpDelay * 1000)
                    else
                        service?.updateViewpoint(-5f, 0f, 0f, 0f, false)
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (isNavMenu)
                    return navigateDvdMenu(keyCode)
                else if (isLocked) {
                    overlayDelegate.showOverlayTimeout(Settings.videoHudDelay * 1000)
                } else if (!isShowing && !overlayDelegate.playlistContainer.isVisible() && !resizeDelegate.isShowing()) {
                    // VLC Redesign: the desktop's skips and keys (Settings › Controls › Skip Amounts): Shift very short,
                    // Alt short, Ctrl medium, Ctrl+Alt long
                    if (event.isAltPressed && event.isCtrlPressed) {
                        touchDelegate.seekDelta(Settings.videoLongJumpDelay * 1000)
                    } else if (event.isShiftPressed && event.isCtrlPressed) {
                        touchDelegate.seekDelta(30000)
                    } else if (event.isShiftPressed) {
                        touchDelegate.seekDelta(rdJump(KEY_RD_EXTRASHORT_JUMP, 3))
                    } else if (event.isCtrlPressed) {
                        touchDelegate.seekDelta(rdJump(KEY_RD_MEDIUM_JUMP, 60))
                    } else if (event.isAltPressed) {
                        touchDelegate.seekDelta(Settings.videoJumpDelay * 1000)
                    } else if (fov == 0f)
                        touchDelegate.seekDelta(Settings.videoDoubleTapJumpDelay * 1000)
                    else
                        service?.updateViewpoint(5f, 0f, 0f, 0f, false)
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (isNavMenu)
                    return navigateDvdMenu(keyCode)
                else if (isLocked) {
                    overlayDelegate.showOverlayTimeout(Settings.videoHudDelay * 1000)
                } else if (event.isCtrlPressed) {
                    volumeUp()
                    return true
                } else if (!isShowing && !overlayDelegate.playlistContainer.isVisible()) {
                    // VLC Redesign: in the TV layout Up shows the control bar (as the TV app's player); the options
                    // are its settings button
                    if (isTv && fov == 0f)
                        overlayDelegate.showOverlay(true)
                    else if (fov == 0f)
                        showAdvancedOptions()
                    else
                        service?.updateViewpoint(0f, -5f, 0f, 0f, false)
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (isNavMenu)
                    return navigateDvdMenu(keyCode)
                else if (isLocked) {
                    overlayDelegate.showOverlayTimeout(Settings.videoHudDelay * 1000)
                } else if (event.isCtrlPressed) {
                    volumeDown()
                    return true
                } else if (!isShowing && fov != 0f) {
                    service?.updateViewpoint(0f, 5f, 0f, 0f, false)
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (isNavMenu)
                    return navigateDvdMenu(keyCode)
                else if (isLocked) {
                    overlayDelegate.showOverlayTimeout(Settings.videoHudDelay * 1000)
                } else if (!isShowing && !resizeDelegate.isShowing()) {
                    // VLC Redesign (#72): the keys show their feedback; OK is how the controls are reached
                    if (keyFeedback.active) overlayDelegate.showOverlay() else doPlayPause()
                    return true
                }
            }
            KeyEvent.KEYCODE_ENTER -> return if (isNavMenu)
                navigateDvdMenu(keyCode)
            else
                super.onKeyDown(keyCode, event)
            KeyEvent.KEYCODE_J -> {
                // VLC Redesign: the desktop's sync by ear, Shift+H voice heard, Shift+J text seen, Shift+K apply
                if (event.isShiftPressed) return rdSyncByEar(keyCode, event)
                delayDelegate.delayAudioOrSpu(delta = -50000L, delayState = IPlaybackSettingsController.DelayState.AUDIO)
                handler.removeMessages(HIDE_SETTINGS)
                handler.sendEmptyMessageDelayed(HIDE_SETTINGS, 4000L)
                return true
            }
            KeyEvent.KEYCODE_K -> {
                if (event.isShiftPressed) return rdSyncByEar(keyCode, event)
                delayDelegate.showDelayControls()
                delayDelegate.delayAudioOrSpu(delta = 50000L, delayState = IPlaybackSettingsController.DelayState.AUDIO)
                handler.removeMessages(HIDE_SETTINGS)
                handler.sendEmptyMessageDelayed(HIDE_SETTINGS, 4000L)
                return true
            }
            KeyEvent.KEYCODE_G -> {
                delayDelegate.delayAudioOrSpu(delta = -50000L, delayState = IPlaybackSettingsController.DelayState.SUBS)
                handler.removeMessages(HIDE_SETTINGS)
                handler.sendEmptyMessageDelayed(HIDE_SETTINGS, 4000L)
                return true
            }
            KeyEvent.KEYCODE_T -> {
                overlayDelegate.showOverlay()
            }
            KeyEvent.KEYCODE_H -> {
                if (event.isShiftPressed) return rdSyncByEar(keyCode, event)
                if (event.isCtrlPressed) {
                    overlayDelegate.showOverlay()
                } else {
                    delayDelegate.delayAudioOrSpu(delta = 50000L, delayState = IPlaybackSettingsController.DelayState.SUBS)
                    handler.removeMessages(HIDE_SETTINGS)
                    handler.sendEmptyMessageDelayed(HIDE_SETTINGS, 4000L)
                }
                return true
            }
            KeyEvent.KEYCODE_Z -> {
                resizeVideo()
                return true
            }
            // VLC Redesign (#10): Ctrl + 0, the subtitle size back to 100 % (the desktop's subtitle-text-scale-normal)
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> if (event.isCtrlPressed) {
                setSubtitleScale(org.videolan.tools.SubtitleScale.DEFAULT)
                return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                // VLC Redesign, casting: the device's volume
                if (PlaybackService.hasRenderer() && org.videolan.vlc.cast.CastVolume.provider != null)
                    org.videolan.vlc.cast.CastVolume.step(-1) { castingCard.showVolume(it) }
                else volumeDown()
                return true
            }
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (PlaybackService.hasRenderer() && org.videolan.vlc.cast.CastVolume.provider != null)
                    org.videolan.vlc.cast.CastVolume.step(1) { castingCard.showVolume(it) }
                else volumeUp()
                return true
            }
            KeyEvent.KEYCODE_CAPTIONS -> {
                onAudioSubClick(if (overlayDelegate.isHudBindingInitialized()) overlayDelegate.hudBinding.playerOverlayTracks else null)
                return true
            }
            KeyEvent.KEYCODE_C -> {
                resizeVideo()
                return true
            }
        }
        if (playerKeyListenerDelegate.onKeyDown(keyCode, event)) return true
        return super.onKeyDown(keyCode, event)
    }

    /** VLC Redesign: the lines of the subtitle shown, marked on the seek bar (the desktop's option, RdSeekCueMarks) */
    private var rdCueMarks: RdSeekCueMarks? = null
    private var rdCueKey: String? = null

    fun rdUpdateCueMarks() {
        val s = service ?: return
        if (!overlayDelegate.isHudBindingInitialized()) return
        val bar = overlayDelegate.hudBinding.playerOverlaySeekbar
        // (a new bar after the controls were made again: the marks go on it)
        if (rdCueMarks == null || rdCueMarks?.let { it.bar !== bar } == true) {
            rdCueMarks?.detach()
            rdCueMarks = RdSeekCueMarks(bar) { (service?.spuDelay ?: 0L) / 1000L }
            rdCueKey = null
        }
        val marks = rdCueMarks ?: return
        val media = s.currentMediaWrapper
        val uri = media?.uri
        if (!settings.getBoolean(KEY_RD_SEEK_SUB_CUES, true) || media == null || uri == null || !s.isSeekable) {
            rdCueKey = null
            marks.set(emptyList(), 0L)
            return
        }
        val key = org.videolan.vlc.util.RdCueLoader.key(s, uri) + "|" + s.length
        if (key == rdCueKey) return
        rdCueKey = key
        lifecycleScope.launch {
            val cues = org.videolan.vlc.util.RdCueLoader.load(this@VideoPlayerActivity, s, media, uri) ?: emptyList()
            if (rdCueKey != key) return@launch
            marks.set(cues, s.length)
        }
    }

    /** A skip of Settings › Controls › Skip Amounts, in ms */
    private fun rdJump(key: String, default: Int) = settings.getInt(key, default).coerceIn(1, 3600) * 1000

    private var rdVoiceMark = -1L
    private var rdTextMark = -1L

    /**
     * The desktop's subtitle sync by ear (VLC's subsync keys): Shift+H when the voice is heard, Shift+J when the text
     * shows, Shift+K moves the subtitles by the difference, Ctrl+Shift+K puts them back
     */
    private fun rdSyncByEar(keyCode: Int, event: KeyEvent): Boolean {
        val s = service ?: return true
        when {
            keyCode == KeyEvent.KEYCODE_H -> {
                rdVoiceMark = s.getTime()
                overlayDelegate.showInfo(getString(R.string.rd_voice_marked), 1500)
            }
            keyCode == KeyEvent.KEYCODE_J -> {
                rdTextMark = s.getTime()
                overlayDelegate.showInfo(getString(R.string.rd_text_marked), 1500)
            }
            event.isCtrlPressed -> {
                rdVoiceMark = -1L
                rdTextMark = -1L
                s.setSpuDelay(0L)
                overlayDelegate.showInfo("${getString(R.string.spu_delay)}: 0 ms", 1500)
            }
            rdVoiceMark >= 0 && rdTextMark >= 0 -> {
                val delay = (s.spuDelay / 1000L + (rdVoiceMark - rdTextMark)).coerceIn(-600000L, 600000L)
                s.setSpuDelay(delay * 1000L)
                rdVoiceMark = -1L
                rdTextMark = -1L
                overlayDelegate.showInfo("${getString(R.string.spu_delay)}: $delay ms", 1500)
            }
            else -> overlayDelegate.showInfo(getString(R.string.rd_mark_voice_heard), 1500)
        }
        return true
    }

    override fun showEqualizer() {
        val newFragment = EqualizerFragmentDialog()
        newFragment.onDismissListener = DialogInterface.OnDismissListener { overlayDelegate.dimStatusBar(true) }
        newFragment.show(supportFragmentManager, "equalizer")
    }

    override fun next() {
        if (service?.hasNext() == true) {
            service?.next()
            if (keyFeedback.active) { keyFeedback.message(getString(R.string.next)); return }
            overlayDelegate.showInfo(getString(R.string.next), 1000)
            overlayDelegate.showOverlay()
        }
    }

    override fun previous() {
        service?.let { service ->
            service.previous(false)
            if (keyFeedback.active) { keyFeedback.message(getString(R.string.previous)); return }
            overlayDelegate.showInfo(getString(R.string.previous), 1000)
            overlayDelegate.showOverlay()
        }
    }

    override fun stop() {
        service?.let { service ->
            service.stop()
            overlayDelegate.showInfo(getString(R.string.stop), 1000)
        }
    }

    override fun seek(delta: Int) {
        touchDelegate.seekDelta(delta)
    }


    override fun togglePlayPause() {
        doPlayPause()
    }

    override fun increaseRate() {
        service?.increaseRate()
        if (keyFeedback.active) service?.let { keyFeedback.rate(it.rate) }
    }

    override fun decreaseRate() {
        service?.decreaseRate()
        if (keyFeedback.active) service?.let { keyFeedback.rate(it.rate) }
    }

    override fun resetRate() {
        service?.resetRate()
        if (keyFeedback.active) service?.let { keyFeedback.rate(it.rate) }
    }

    /** VLC Redesign: the player bar's Stop, Snapshot, Add bookmark, long jumps and Favorite (Customize Player,
     *  PlayerBarLayout) */
    fun rdBarAction(action: String) {
        when (action) {
            "stop" -> exitOK()
            "snapshot" -> takeScreenshot()
            "add_bookmark" -> bookmark()
            "backward_long" -> touchDelegate.seekDelta(-Settings.videoLongJumpDelay * 1000)
            "forward_long" -> touchDelegate.seekDelta(Settings.videoLongJumpDelay * 1000)
            "favorite" -> lifecycleScope.launch {
                // the media of the library playing: in the favorites, or out of them (as the library's menus)
                val mw = service?.currentMediaWrapper ?: return@launch
                // (a file or a stream the library does not have yet: added to it, as its history does; the library
                // started first when the player was opened by itself)
                val media = getFromMl { findMedia(mw)?.takeIf { it.id != 0L } ?: addMedia(mw.uri.toString(), mw.length) }
                if (media == null || media.id == 0L) return@launch
                val favorite = !media.isFavorite
                withContext(Dispatchers.IO) { media.isFavorite = favorite }
                if (BuildConfig.DEBUG) Log.d(TAG, "favorite: ${media.id} -> $favorite")
                overlayDelegate.showInfo(getString(if (favorite) R.string.favorite_added else R.string.favorite_removed), 1500)
            }
        }
    }

    override fun bookmark() {
        bookmarkModel.addBookmark(this)
        UiTools.snackerConfirm(this, getString(R.string.bookmark_added), confirmMessage = R.string.show) {
            overlayDelegate.showOverlay()
            overlayDelegate.showBookmarks()
        }
    }

    override fun isReady() = true

    // Directly managed here
    override fun isReadyForDirectional() = false

    private fun ensureOptionsDelegate() {
        if (optionsDelegate == null) service?.let {
            optionsDelegate = PlayerOptionsDelegate(this, it)
            optionsDelegate!!.setBookmarkClickedListener {
                lifecycleScope.launch { if (!showPinIfNeeded()) overlayDelegate.showBookmarks() else overlayDelegate.showOverlay() }
            }
        }
    }

    /** VLC Redesign: a control of the player's menu that Customize Player put in the bar. */
    fun onBarAction(action: String) {
        // the design's volume of the TV layout's bar: OK mutes and unmutes
        if (action == "volume") {
            updateMute()
            overlayDelegate.refreshTvVolume()
            return
        }
        if (action == "queue") {
            overlayDelegate.togglePlaylist()
            return
        }
        ensureOptionsDelegate()
        optionsDelegate?.performAction(action)
    }

    override fun showAdvancedOptions() {
        TvPlayerHook.closeList(this)
        ensureOptionsDelegate()
        optionsDelegate?.show()
        overlayDelegate.hideOverlay(fromUser = false, forceTalkback = true)
    }

    internal fun hideAdvancedOptions() {
        if (isOptionsListShowing) optionsDelegate?.hide()
    }

    /** A step of the volume from the TV layout's bar (up and down on its volume) */
    internal fun volumeStep(up: Boolean) {
        if (up) volumeUp() else volumeDown()
        overlayDelegate.refreshTvVolume()
    }

    private fun volumeUp() {
        if (isMute) {
            updateMute()
        } else service?.let { service ->
            var volume = if (audiomanager.getStreamVolume(AudioManager.STREAM_MUSIC) < audioMax)
                audiomanager.getStreamVolume(AudioManager.STREAM_MUSIC) + 1
            else
                (service.volume.toFloat() * audioMax / 100 + 1).roundToInt()
            volume = volume.coerceAtLeast(0).coerceAtMost(audioMax * if (isAudioBoostEnabled) 2 else 1)
            setAudioVolume(volume)
        }
    }

    private fun volumeDown() {
        service?.let { service ->
            var vol = if (service.volume > 100)
                (((service.volume * audioMax).div(100)) - 1)
            else
                audiomanager.getStreamVolume(AudioManager.STREAM_MUSIC) - 1
            vol = vol.coerceAtLeast(0).coerceAtMost(audioMax * if (isAudioBoostEnabled) 2 else 1)
            originalVol = vol.toFloat()
            setAudioVolume(vol)
        }
    }

    internal fun navigateDvdMenu(keyCode: Int): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                service?.navigate(MediaPlayer.Navigate.Up)
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                service?.navigate(MediaPlayer.Navigate.Down)
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                service?.navigate(MediaPlayer.Navigate.Left)
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                service?.navigate(MediaPlayer.Navigate.Right)
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_A -> {
                service?.navigate(MediaPlayer.Navigate.Activate)
                return true
            }
            else -> return false
        }
    }

    override fun update() {
        if (service == null || !overlayDelegate.isPlaylistAdapterInitialized()) return
        playlistModel?.update()
    }

    override fun onMediaEvent(event: IMedia.Event) {
        when (event.type) {
            IMedia.Event.ParsedChanged -> updateNavStatus()
            IMedia.Event.MetaChanged -> {
            }
        }
    }

    override fun onMediaPlayerEvent(event: MediaPlayer.Event) {
        service?.let { service ->
            when (event.type) {
                MediaPlayer.Event.Playing -> {
                    onPlaying()
                    rdUpdateCueMarks()
                }
                MediaPlayer.Event.Paused -> overlayDelegate.updateOverlayPausePlay()
                MediaPlayer.Event.Opening -> {
                    forcedTime = -1
                    // nothing to show until the first picture: the cat (not for a song, nor on a TV it is cast to)
                    showIdleScene(service.currentMediaWrapper?.type != MediaWrapper.TYPE_AUDIO && !displayManager.isOnRenderer)
                    if (!subtitlesExtraPath.isNullOrEmpty()) {
                        // (read and converted off the main thread)
                        val path = subtitlesExtraPath!!
                        lifecycleScope.launch { service.addSubtitleTrackAsync(Uri.fromFile(java.io.File(path)), true) }
                        subtitlesExtraPath = null
                    }
                }
                MediaPlayer.Event.Vout -> {
                    vouts = event.voutCount
                    updateNavStatus()
                    if (event.voutCount > 0) {
                        showIdleScene(false)
                        service.mediaplayer.updateVideoSurfaces()
                        // VideoHelper reset the aspect ratio: a custom one is laid over it again
                        customAspect.onVideoOutput()
                    }
                    if (menuIdx == -1)
                        handleVout(event.voutCount)
                }
                MediaPlayer.Event.ESAdded -> {
                    if (menuIdx == -1) {
                        val mw = service.currentMediaWrapper ?: return
                        if (event.esChangedType == IMedia.Track.Type.Audio) {
                            lifecycleScope.launch(Dispatchers.IO) {
                                val media = medialibrary.findMedia(mw)
                                var preferredTrack = "0"
                                val preferredAudioLang = settings.getString(KEY_AUDIO_PREFERRED_LANGUAGE, "")
                                if (!preferredAudioLang.isNullOrEmpty()) {
                                    /** ⚠️limitation: See [LocaleUtil] header comment */
                                    val allTracks = getCurrentMediaTracks()
                                    service.audioTracks?.iterator()?.let { audioTracks ->
                                        while (audioTracks.hasNext()) {
                                            val next = audioTracks.next()
                                            val realTrack = allTracks.find { it.id.toString() == next.getId() }
                                            if (LocaleUtil.getLocaleFromVLC(realTrack?.language
                                                            ?: "") == preferredAudioLang) {
                                                preferredTrack = next.getId()
                                                break
                                            }
                                        }
                                    }
                                }
                                // VLC Redesign: Settings › Playback › Default audio track (the desktop's audio-track) wins
                                // over the preferred language, as in VLC; a track chosen for this media wins over both
                                rdDefaultTrack("rd_audio_track", service.audioTracks)?.let { preferredTrack = it }
                                val audioTrack = when (val savedTrack = media.getMetaString(MediaWrapper.META_AUDIOTRACK)?.takeIf { it.isRestorableTrack() } ?: "0") {
                                    "0" -> preferredTrack
                                    else -> savedTrack
                                }
                                if (audioTrack != "0" || currentAudioTrack != "-2")
                                    service.setAudioTrack(audioTrack.toString())
                            }
                        } else if (event.esChangedType == IMedia.Track.Type.Text) {
                            // (where the new track comes from: the file added last of its language)
                            val locals = rdSubtitleLocals()
                            lifecycleScope.launch(Dispatchers.IO) {
                                val media = medialibrary.findMedia(mw)
                                var preferredTrack = "0"
                                val preferredSpuLang = settings.getString(KEY_SUBTITLE_PREFERRED_LANGUAGE, "")
                                if (!preferredSpuLang.isNullOrEmpty()) {
                                    val allTracks = getCurrentMediaTracks()
                                    service.spuTracks?.iterator()?.let { spuTracks ->
                                        while (spuTracks.hasNext()) {
                                            val next = spuTracks.next()
                                            val realTrack = allTracks.find { it.id.toString() == next.getId() }
                                            if (LocaleUtil.getLocaleFromVLC(realTrack?.language
                                                            ?: "") in preferredSpuLang.localeEquivalent()) {
                                                preferredTrack = next.getId()
                                                break
                                            }
                                        }
                                    }
                                }
                                // VLC Redesign: a subtitle file beside the video has no language in the media's tracks (libvlc
                                // 3 adds it later): the language of its name (".he.srt", the tracks panel's) is the one
                                if (preferredTrack == "0" && !preferredSpuLang.isNullOrEmpty()) {
                                    val wanted = org.videolan.vlc.util.OnlineSubtitles.normalize(preferredSpuLang)
                                    locals.firstOrNull { org.videolan.vlc.util.OnlineSubtitles.normalize(it.language) == wanted }?.let { preferredTrack = it.id }
                                }
                                // VLC Redesign: Settings › Playback › Default subtitle track (the desktop's sub-track), as above;
                                // Settings › Subtitles › Enable subtitles off: none chosen by itself (only one the user chose
                                // for this media, or turns on in the player)
                                rdDefaultTrack("rd_sub_track", service.spuTracks)?.let { preferredTrack = it }
                                if (!settings.getBoolean(KEY_RD_SPU, true)) preferredTrack = "0"
                                val spuTrack = when (val savedTrack = media.getMetaString(MediaWrapper.META_SUBTITLE_TRACK)?.takeIf { it.isRestorableTrack() } ?: "0") {
                                    "0" -> preferredTrack
                                    else -> savedTrack
                                }
                                if (addNextTrack) {
                                    val tracks = service.spuTracks
                                    @Suppress("UNCHECKED_CAST")
                                    if ((tracks as Array<VlcTrack>).isNotEmpty()) service.setSpuTrack(tracks[tracks.size - 1].getId())
                                    addNextTrack = false
                                } else if (spuTrack != "0" || currentSpuTrack != "-2") {
                                    service.setSpuTrack(spuTrack)
                                    lastSpuTrack = "-2"
                                }
                            }
                        }
                    }
                    if (menuIdx == -1 && event.esChangedType == IMedia.Track.Type.Video) {
                        handler.removeMessages(CHECK_VIDEO_TRACKS)
                        handler.sendEmptyMessageDelayed(CHECK_VIDEO_TRACKS, 1000)
                        lifecycleScope.launch(Dispatchers.IO) {
                            service.currentMediaWrapper?.let { mw ->
                                val media = medialibrary.findMedia(mw)
                                val videoTrack = media.getMetaString(MediaWrapper.META_VIDEOTRACK) ?: "0"
                                if (videoTrack != "0" && media.id != 0L) service.setVideoTrack(videoTrack)
                            }
                        }
                    }
                }
                MediaPlayer.Event.ESDeleted -> {
                    if (menuIdx == -1 && event.esChangedType == IMedia.Track.Type.Video) {
                        handler.removeMessages(CHECK_VIDEO_TRACKS)
                        handler.sendEmptyMessageDelayed(CHECK_VIDEO_TRACKS, 1000)
                    }
                }
                MediaPlayer.Event.ESSelected -> if (event.esChangedType == IMedia.Track.Type.Video) {
                    val vt = service.currentVideoTrack
                    if (vt != null)
                        fov = if (vt.getProjection() == IMedia.VideoTrack.Projection.Rectangular) 0f else DEFAULT_FOV
                } else if (event.esChangedType == IMedia.Track.Type.Text) rdUpdateCueMarks()
                MediaPlayer.Event.SeekableChanged -> overlayDelegate.updateSeekable(event.seekable)
                MediaPlayer.Event.PausableChanged -> overlayDelegate.updatePausable(event.pausable)
                MediaPlayer.Event.Buffering -> {
                    if (isPlaying) {
                        if (event.buffering == 100f)
                            stopLoading()
                        else if (!handler.hasMessages(LOADING_ANIMATION) && !isLoading
                                && (!::touchDelegate.isInitialized || !touchDelegate.isSeeking()) && !isDragging)
                            handler.sendEmptyMessageDelayed(LOADING_ANIMATION, LOADING_ANIMATION_DELAY.toLong())
                    }
                }
            }
        }
    }

    private var currentTracks: Pair<String, List<IMedia.Track>>? = null

    /**
     * Extract all the tracks from the current media
     * The tracks are also cached in [currentTracks] to avoid some native calls
     *
     * @return a list of [IMedia.Track]
     */
    private fun getCurrentMediaTracks():List<IMedia.Track> {

        service?.let { service ->
            val allTracks= ArrayList<IMedia.Track>()
            // getMedia() retains the media: released here (each call leaked a reference)
            service.mediaplayer.media?.let { media ->
                try {
                    if (currentTracks?.first == media.uri.toString()) return currentTracks!!.second
                    allTracks.addAll(media.getAllTracks())
                    currentTracks = Pair(media.uri.toString(), allTracks)
                } finally {
                    media.release()
                }
            }
            return allTracks
        }
        return listOf()
    }

    // VLC Redesign: the series preset of an episode (SeriesPreset), once per media, after its own saved tracks
    private var seriesPresetUri: Uri? = null

    private fun applySeriesPreset() {
        val uri = service?.currentMediaWrapper?.uri ?: return
        if (uri == seriesPresetUri) return
        seriesPresetUri = uri
        lifecycleScope.launch {
            kotlinx.coroutines.delay(1500L)
            val s = service ?: return@launch
            if (s.currentMediaWrapper?.uri != uri || isFinishing) return@launch
            val applied = org.videolan.vlc.util.SeriesPreset.apply(this@VideoPlayerActivity, s) ?: return@launch
            if (seriesPresetAgain != uri) overlayDelegate.showInfo(getString(applied.message), 3000, notice = true)
            seriesPresetAgain = null
            if (applied.subtitleSize > 0) {
                // the new size opens the video again in place: the tracks and the delay are set again then
                setSubtitleScale(applied.subtitleSize, osd = false)
                seriesPresetUri = null
                seriesPresetAgain = uri
            }
        }
    }
    private var seriesPresetAgain: Uri? = null

    /** VLC Redesign: a subtitle downloaded from the internet (OnlineSubtitles): added to the video, shown when
     *  select, and kept for the file (the downloaded subtitles of a media are added again when it plays) */
    fun rdAddOnlineSubtitle(file: java.io.File, result: org.videolan.vlc.util.OnlineSubtitles.Result, select: Boolean) {
        val s = service ?: return
        val mediaPath = s.currentMediaWrapper?.uri?.path ?: return
        val path = file.absolutePath
        rdExpectSubtitle(rdDownloadedSource(result.id, path, result.language))
        rdSubtitleFinder.markLoaded(result.id)
        s.addUtf8SubtitleTrack(path, select)
        addedExternalSubs.add(org.videolan.vlc.mediadb.models.ExternalSub(result.id, path, mediaPath, result.language, result.release, result.hearingImpaired))
        ExternalSubRepository.getInstance(this).saveDownloadedSubtitle(result.id, path, mediaPath, result.language, result.release, result.hearingImpaired)
    }

    /** VLC Redesign: the online subtitles of the video playing (the Subtitles panel's search, the automatic one's results) */
    val rdSubtitleFinder by lazy { RdSubtitleFinder(this) }

    // VLC Redesign: where each subtitle track comes from, said under it in the Subtitles panel as on the desktop ("In
    // the video", "Next to the video · name", "Downloaded from Wizdom", "Opened · name"). libvlc 3 names a track only
    // "Track 2 - [Hebrew]": the files added while the video plays become, in their order, its next new tracks.
    private var rdSubSourcesUri: Uri? = null
    private val rdSubSources = HashMap<String, org.videolan.vlc.util.RdSubtitleChoices.Source>()
    private val rdPendingSubSources = ArrayList<Pair<Long, org.videolan.vlc.util.RdSubtitleChoices.Source>>()
    private var rdSidecars: MutableList<Pair<String, String>>? = null

    private fun rdFollowSubSources() {
        val uri = service?.currentMediaWrapper?.uri
        if (uri == rdSubSourcesUri) return
        rdSubSourcesUri = uri
        rdSubSources.clear()
        rdPendingSubSources.clear()
        rdSidecars = null
    }

    /** a subtitle file about to be added to the video (its track comes a moment later) */
    fun rdExpectSubtitle(source: org.videolan.vlc.util.RdSubtitleChoices.Source) {
        // (the tracks there before are not this one)
        rdSubtitleLocals()
        rdPendingSubSources.add(Pair(android.os.SystemClock.elapsedRealtime(), source))
    }

    /** a subtitle downloaded by the app: its service (the result's id starts with it: "wizdom:123") */
    private fun rdDownloadedSource(id: String, path: String, language: String?) = org.videolan.vlc.util.RdSubtitleChoices.Source(
        org.videolan.vlc.util.RdSubtitleChoices.Kind.ONLINE, java.io.File(path).name,
        org.videolan.vlc.util.OnlineSubtitles.provider(id.substringBefore(':'))?.name.orEmpty(), org.videolan.vlc.util.OnlineSubtitles.normalize(language))

    /** the files beside a local video, as libvlc finds them by themselves: (name, language) */
    private fun rdSidecarFiles(): MutableList<Pair<String, String>> {
        rdSidecars?.let { return it }
        val uri = service?.currentMediaWrapper?.uri
        val list = ArrayList<Pair<String, String>>()
        if (uri?.scheme == "file") try {
            val video = java.io.File(uri.path ?: "")
            val base = video.nameWithoutExtension
            video.parentFile?.listFiles()?.filter {
                it.isFile && it.name.startsWith(base) && it.extension.lowercase(java.util.Locale.ROOT) in org.videolan.vlc.util.OnlineSubtitles.subtitleExtensions
            }?.sortedBy { it.name }?.forEach { list.add(Pair(it.name, org.videolan.vlc.util.OnlineSubtitles.languageOfSubtitleFile(it.name))) }
        } catch (e: Exception) {
        }
        rdSidecars = list
        return list
    }

    /**
     * The id of the track a Default audio / subtitle track setting names (1 is the first; the "Disable" entry is
     * not counted), or null when it is empty or the media has fewer tracks
     */
    private fun rdDefaultTrack(key: String, tracks: Array<out VlcTrack>?): String? {
        if (key == "rd_sub_track" && !settings.getBoolean(KEY_RD_SPU, true)) return null
        val n = settings.getString(key, "")?.trim()?.toIntOrNull()?.takeIf { it >= 1 } ?: return null
        return tracks?.filter { it.getId() != "-1" }?.getOrNull(n - 1)?.getId()
    }

    /** the video's subtitle tracks for the Subtitles panel: language, shown or not, where each comes from */
    fun rdSubtitleLocals(): List<org.videolan.vlc.util.RdSubtitleChoices.Local> {
        val s = service ?: return emptyList()
        rdFollowSubSources()
        val tracks = s.spuTracks?.filter { it.getId() != "-1" }.orEmpty()
        val media = getCurrentMediaTracks().filter { it.type == IMedia.Track.Type.Text }
        // (a file that never became a track: forgotten after a while)
        val now = android.os.SystemClock.elapsedRealtime()
        rdPendingSubSources.removeAll { now - it.first > 20_000L }
        val known = HashMap(rdSubSources)
        val languages = tracks.associate { t ->
            t.getId() to org.videolan.vlc.util.RdSubtitleChoices.languageOf(media.firstOrNull { it.id.toString() == t.getId() }?.language, t.getName(),
                known[t.getId()]?.language.orEmpty())
        }
        val pending = rdPendingSubSources.map { it.second }.toMutableList()
        val sources = org.videolan.vlc.util.RdSubtitleChoices.attribute(tracks.map { it.getId() }, languages, known, pending, rdSidecarFiles())
        rdPendingSubSources.retainAll { p -> pending.any { it === p.second } }
        rdSubSources.putAll(sources)
        val shown = s.spuTrack
        return tracks.map { t ->
            val source = sources[t.getId()] ?: org.videolan.vlc.util.RdSubtitleChoices.Source(org.videolan.vlc.util.RdSubtitleChoices.Kind.VIDEO)
            org.videolan.vlc.util.RdSubtitleChoices.Local(t.getId(), t.getName(), languages[t.getId()].orEmpty().ifEmpty { source.language },
                t.getId() == shown, source)
        }
    }

    /** the ids of the online results this video has as tracks already (downloaded before or now) */
    fun rdLoadedSubtitleIds(): Set<String> = addedExternalSubs.map { it.idSubtitle }.toSet() + rdSubtitleFinder.loadedIds

    /** VLC Redesign: the second language drawn above the first one (the desktop's dual subtitles) */
    private val rdDualSubtitles by lazy { RdDualSubtitleOverlay(this) }

    /** how far the subtitles are lifted now, in pixels (the control bar shows: VideoPlayerOverlayDelegate.rdLiftSubtitles) */
    var rdSubtitleLift = 0

    /** the subtitles downloaded for the video playing: (file, language) */
    fun rdDownloadedSubtitleFiles(): List<Pair<String, String>> =
        addedExternalSubs.map { Pair(it.subtitlePath, org.videolan.vlc.util.OnlineSubtitles.normalize(it.subLanguageID)) }

    /** the subtitle files of a local video: beside it, then in its Subs folder: (file, language); blocking */
    fun rdLocalSubtitleFiles(): List<Pair<String, String>> {
        val uri = service?.currentMediaWrapper?.uri ?: return emptyList()
        if (uri.scheme != "file") return emptyList()
        return try {
            val video = java.io.File(uri.path ?: return emptyList())
            val dir = video.parentFile ?: return emptyList()
            val base = video.nameWithoutExtension
            val subtitle = { f: java.io.File -> f.isFile && f.extension.lowercase(java.util.Locale.ROOT) in org.videolan.vlc.util.OnlineSubtitles.subtitleExtensions }
            val beside = dir.listFiles()?.filter { subtitle(it) && it.name.startsWith(base) }?.sortedBy { it.name }.orEmpty()
            val folder = org.videolan.vlc.util.OnlineSubtitles.SUBS_FOLDERS.asSequence().map { java.io.File(dir, it) }.firstOrNull { it.isDirectory }
                ?.listFiles()?.filter { subtitle(it) }?.sortedBy { it.name }.orEmpty()
            (beside + folder).map { Pair(it.absolutePath, org.videolan.vlc.util.OnlineSubtitles.languageOfSubtitleFile(it.name)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // VLC Redesign: the desktop's automatic search (SubtitleFinder::autoPick), once per media: when a video starts
    // without subtitles in the user's language, the best one found online loads by itself (of that language, else
    // of the second one), if the user said so (the welcome's privacy step, Settings › Subtitles). Files, shares and
    // links to a video with a length (#73: a link was never searched by itself); not a Live TV channel nor a live
    // stream: their names are no film's.
    private var rdOnlineAutoUri: Uri? = null

    private fun rdAutoOnlineSubtitles() {
        val ctx = applicationContext
        // (the search by itself only when the user said so; a subtitles folder's file of the user's language is read
        // whatever the switch: nothing goes online for it)
        val auto = org.videolan.vlc.util.OnlineSubtitles.searchesByItself(ctx)
        // Settings › Subtitles › Enable subtitles off: a video starts without any, none is looked for by itself
        if (!Settings.getInstance(ctx).getBoolean(KEY_RD_SPU, true)) return
        val mw = service?.currentMediaWrapper ?: return
        val uri = mw.uri ?: return
        if (uri == rdOnlineAutoUri) return
        rdOnlineAutoUri = uri
        val scheme = uri.scheme?.lowercase(java.util.Locale.ROOT)
        // (a link opened is a stream to the library, a video all the same: its video track tells, below)
        if (mw.type == MediaWrapper.TYPE_AUDIO || scheme !in setOf("file", "content", "smb", "nfs", "ftp", "sftp", "upnp", "http", "https")) return
        lifecycleScope.launch {
            kotlinx.coroutines.delay(1500L)
            val s = service ?: return@launch
            if (s.currentMediaWrapper?.uri != uri || isFinishing) return@launch
            // (a video on a share or behind a link: its length comes once enough of it is read, slower than a file's)
            var waited = 0L
            while (s.length <= 0 && scheme != "file" && scheme != "content" && waited < 10_000L) {
                kotlinx.coroutines.delay(500L)
                waited += 500L
                if (s.currentMediaWrapper?.uri != uri || isFinishing) return@launch
            }
            // (a Live TV channel, a live stream: no length; their names are no film's)
            if (org.videolan.vlc.util.OnlineSubtitles.isLive(scheme, s.length, org.videolan.vlc.livetv.TvPlayback.isCurrent(uri.toString()))) {
                Log.i(TAG, "online subtitles: a channel or a live stream, no search")
                return@launch
            }
            // (the picture can come late, a big film opened cold or a slow share: waited for, as the desktop's; music,
            // a radio: no picture, no subtitles)
            var pictureWaited = 0L
            while (s.videoTracksCount == 0 && pictureWaited < 10_000L) {
                if (pictureWaited == 0L) Log.i(TAG, "online subtitles: waiting for the picture")
                kotlinx.coroutines.delay(500L)
                pictureWaited += 500L
                if (s.currentMediaWrapper?.uri != uri || isFinishing) return@launch
            }
            if (s.videoTracksCount == 0) {
                Log.i(TAG, "online subtitles: no picture (music, a radio), no search")
                return@launch
            }
            // the user's own Hebrew / Arabic file beside the video, its marks written for left-to-right players: a
            // fixed copy shown in its place
            if (scheme == "file") rdSidecarRtlFix(uri)
            val wanted = org.videolan.vlc.util.OnlineSubtitles.wantedLanguages(ctx)
            if (wanted.isEmpty()) {
                Log.i(TAG, "online subtitles: no language to look for")
                return@launch
            }
            val local = rdLocalSubtitleLanguages(wanted, uri)
            if (wanted[0] in local) {
                Log.i(TAG, "online subtitles: has ${wanted[0]} already, no search")
                return@launch
            }
            // a release's subtitles folder beside the only video of its folder ("Subs/Hebrew.heb.srt"): the user's
            // language from there, no search
            if (scheme == "file" && rdSubsFolderSubtitle(uri, wanted.take(2).filter { it !in local })) return@launch
            if (!auto) {
                Log.i(TAG, "online subtitles: automatic search off")
                return@launch
            }
            val second = wanted.getOrNull(1)
            val (media, kept) = withContext(Dispatchers.IO) {
                val m = org.videolan.vlc.util.OnlineSubtitles.mediaOf(uri, mw.title, context = ctx)
                Pair(m, wanted.take(2).filter { org.videolan.vlc.util.OnlineSubtitles.hasDownloaded(ctx, m, it) })
            }
            // the one chosen for this video before, in the user's language: shown again from the app's storage (the
            // downloaded subtitles of a media are added as it plays), no search; one in the second language only:
            // the first one is looked for again, as on the desktop
            if (wanted[0] in kept) {
                Log.i(TAG, "online subtitles: the one kept for this video, no search (remembered)")
                return@launch
            }
            Log.i(TAG, "online subtitles: searching by itself (${wanted.joinToString()})")
            val outcome = org.videolan.vlc.util.OnlineSubtitles.searchAll(ctx, media)
            // (the Subtitles panel shows them at once)
            rdSubtitleFinder.adopt(uri, media, outcome)
            val pick =outcome.bestOf(wanted[0]) ?: second?.takeIf { it !in local && it !in kept }?.let { outcome.bestOf(it) }
            if (pick == null) {
                // (a guess of the title, nothing made for this file: none loads by itself; the search shows them)
                Log.i(TAG, "online subtitles: ${outcome.results.size} found, none sure enough to load by itself")
                return@launch
            }
            if (service?.currentMediaWrapper?.uri != uri || isFinishing) return@launch
            val (file, _) = org.videolan.vlc.util.OnlineSubtitles.download(ctx, pick.result, media)
            if (file == null || service?.currentMediaWrapper?.uri != uri || isFinishing) return@launch
            Log.i(TAG, "online subtitles: ${pick.result.language} of ${pick.result.provider} loaded by itself")
            rdAddOnlineSubtitle(file, pick.result, select = true)
            overlayDelegate.showInfo(org.videolan.vlc.gui.dialogs.RdOnlineSubtitlesSheet.loadedText(ctx, pick.result), 3000, notice = true)
        }
    }

    /**
     * The subtitle files beside a video (its name, .srt / .vtt) whose Hebrew or Arabic lines have their marks written
     * for left-to-right players (".שלום", "?מה-"): a fixed copy in the app's cache, added and shown in place of the
     * file (the user's file untouched; the copy is kept with the video's other subtitles, not added twice).
     */
    private suspend fun rdSidecarRtlFix(uri: Uri) {
        val fixes = withContext(Dispatchers.IO) {
            try {
                val video = java.io.File(uri.path ?: return@withContext emptyList())
                val base = video.nameWithoutExtension
                video.parentFile?.listFiles()?.filter {
                    it.isFile && it.name.startsWith(base) && it.extension.lowercase(java.util.Locale.ROOT) in setOf("srt", "vtt")
                }.orEmpty().mapNotNull { f ->
                    val copy = org.videolan.vlc.util.OnlineSubtitles.rtlFixedCopy(applicationContext, f)
                    if (copy != f) f to copy else null
                }
            } catch (e: Exception) {
                emptyList()
            }
        }
        if (fixes.isEmpty()) return
        val s = service ?: return
        if (s.currentMediaWrapper?.uri != uri || isFinishing) return
        val loaded = s.currentMediaWrapper?.slaves?.mapNotNull { it.uri }.orEmpty()
        for ((original, copy) in fixes) {
            val copyUri = Uri.fromFile(copy).toString()
            if (loaded.any { it == copyUri || it == copy.absolutePath }) continue
            // shown when the file's track is the one shown (the only file beside it, or its language's track)
            val lang = org.videolan.vlc.util.OnlineSubtitles.languageOfSubtitleFile(original.name)
            val english = if (lang.isEmpty()) "" else java.util.Locale(lang.substringBefore('-')).getDisplayLanguage(java.util.Locale.ENGLISH)
            val shownName = s.spuTracks?.firstOrNull { it.getId() == s.spuTrack }?.getName().orEmpty()
            val select = fixes.size == 1 || (english.isNotEmpty() && shownName.contains(english, ignoreCase = true))
            rdExpectSubtitle(org.videolan.vlc.util.RdSubtitleChoices.Source(org.videolan.vlc.util.RdSubtitleChoices.Kind.FILE, original.name, language = lang))
            s.addSubtitleTrackAsync(Uri.fromFile(copy), select) { s.currentMediaWrapper?.uri == uri && !isFinishing }
            Log.i(TAG, "online subtitles: ${original.name} has its marks written left to right, a fixed copy shown")
        }
    }

    /**
     * A subtitles folder's file of the user's language beside the only video of its folder (a release's "Subs/
     * Hebrew.heb.srt"), the first language before the second: added and shown. False when there is none (or the
     * folder can't be read: no access to the storage).
     */
    private suspend fun rdSubsFolderSubtitle(uri: Uri, languages: List<String>): Boolean {
        if (languages.isEmpty()) return false
        val minutes = (service?.length ?: 0L) / 60_000.0
        val found = withContext(Dispatchers.IO) {
            try {
                val video = java.io.File(uri.path ?: return@withContext null)
                val dir = video.parentFile ?: return@withContext null
                val videos = dir.listFiles()?.count { it.isFile && it.extension.lowercase(java.util.Locale.ROOT) in org.videolan.vlc.util.OnlineSubtitles.videoExtensions } ?: 0
                if (videos != 1) return@withContext null
                for (name in org.videolan.vlc.util.OnlineSubtitles.SUBS_FOLDERS) {
                    val folder = java.io.File(dir, name)
                    if (!folder.isDirectory) continue
                    val files = folder.listFiles()?.filter { it.isFile && it.extension.lowercase(java.util.Locale.ROOT) in org.videolan.vlc.util.OnlineSubtitles.subtitleExtensions }
                        ?.map { org.videolan.vlc.util.OnlineSubtitles.SubFile(it.name, rdCuesOf(it)) } ?: continue
                    for (lang in languages) org.videolan.vlc.util.OnlineSubtitles.subsFolderPick(files, lang, minutes)?.let {
                        // (its Hebrew / Arabic marks at the right end: a fixed copy when the file has them reversed)
                        return@withContext Triple(lang, name, org.videolan.vlc.util.OnlineSubtitles.rtlFixedCopy(applicationContext, java.io.File(folder, it)))
                    }
                }
                null
            } catch (e: Exception) {
                null
            }
        } ?: return false
        val s = service ?: return false
        if (s.currentMediaWrapper?.uri != uri || isFinishing) return false
        rdExpectSubtitle(org.videolan.vlc.util.RdSubtitleChoices.Source(org.videolan.vlc.util.RdSubtitleChoices.Kind.OPENED, found.third.name, language = found.first))
        s.addSubtitleTrackAsync(Uri.fromFile(found.third), true) { s.currentMediaWrapper?.uri == uri && !isFinishing }
        Log.i(TAG, "online subtitles: ${found.first} from the folder ${found.second} (${found.third.name}), no search")
        return true
    }

    /** a subtitle file's cues (the first 4 MB of it; -1 when unread or not counted) */
    private fun rdCuesOf(file: java.io.File): Int = try {
        val bytes = file.inputStream().use { input -> val b = ByteArray(minOf(file.length(), 4L shl 20).toInt()); var n = 0; while (n < b.size) { val r = input.read(b, n, b.size - n); if (r < 0) break; n += r }; b.copyOf(n) }
        org.videolan.vlc.util.OnlineSubtitles.countCues(file.name, bytes)
    } catch (e: Exception) {
        -1
    }

    /**
     * The user's languages the video has subtitles of already: its tracks' languages, or their names. A file beside
     * a video that is only forced lines, or an advert's few lines (fewer cues than one per 5 minutes of a film of
     * 20 minutes or more), doesn't count, as on the desktop: its language is still looked for.
     */
    private suspend fun rdLocalSubtitleLanguages(wanted: List<String>, uri: Uri? = null): Set<String> {
        val found = HashSet<String>()
        for (track in getCurrentMediaTracks()) {
            if (track.type != IMedia.Track.Type.Text) continue
            org.videolan.vlc.util.OnlineSubtitles.normalize(track.language).takeIf { it.isNotEmpty() }?.let { found.add(it) }
        }
        for (sub in addedExternalSubs) found.add(org.videolan.vlc.util.OnlineSubtitles.normalize(sub.subLanguageID))
        // a file next to the video ("Track 2 - [Hebrew]", "Sintel.he.srt")
        service?.spuTracks?.forEach { t ->
            val name = t.getName().lowercase(java.util.Locale.ROOT)
            for (code in wanted) {
                val english = java.util.Locale(code.substringBefore('-')).getDisplayLanguage(java.util.Locale.ENGLISH).lowercase(java.util.Locale.ROOT)
                val native = org.videolan.vlc.util.OnlineSubtitles.nativeName(code).lowercase(java.util.Locale.ROOT)
                if ((english.isNotEmpty() && english in name) || (native.isNotEmpty() && native in name)) found.add(code)
            }
        }
        // (the partial files beside a file: a language they alone give is not had)
        if (uri?.scheme == "file" && found.isNotEmpty()) {
            val minutes = (service?.length ?: 0L) / 60_000.0
            val tracks = getCurrentMediaTracks().filter { it.type == IMedia.Track.Type.Text }.map { org.videolan.vlc.util.OnlineSubtitles.normalize(it.language) }
            val langs = found.toList()
            // (the folder listed and each file read on a background thread: up to 4 MB each, the picture stuttered)
            val partialOnly = withContext(Dispatchers.IO) {
                try {
                    val video = java.io.File(uri.path ?: "")
                    val base = video.nameWithoutExtension
                    val beside = video.parentFile?.listFiles()?.filter {
                        it.isFile && it.name.startsWith(base) && it.extension.lowercase(java.util.Locale.ROOT) in org.videolan.vlc.util.OnlineSubtitles.subtitleExtensions
                    }.orEmpty()
                    langs.filter { lang ->
                        val ofLang = beside.filter { org.videolan.vlc.util.OnlineSubtitles.languageOfSubtitleFile(it.name) == lang }
                        val partial = ofLang.count { org.videolan.vlc.util.OnlineSubtitles.isPartialSubtitleFile(it.name, rdCuesOf(it), minutes) }
                        partial > 0 && partial == ofLang.size && tracks.count { it == lang } <= partial
                    }
                } catch (e: Exception) {
                    emptyList()
                }
            }
            for (lang in partialOnly) {
                found.remove(lang)
                Log.i(TAG, "online subtitles: the $lang file beside the video is partial (an advert, forced lines), not counted")
            }
        }
        return found
    }

    private fun onPlaying() {
        val mw = service?.currentMediaWrapper ?: return
        isPlaying = true
        // the picture kept from the previous video, or no video in it after all (a radio, a song: the audio
        // player comes): no cat
        if (vouts > 0 || service?.videoTracksCount == 0) showIdleScene(false)
        overlayDelegate.hasPlaylist = service?.hasPlaylist() == true
        setPlaybackParameters()
        stopLoading()
        // the second language above the first one, when the user shows both (Settings › Subtitles)
        rdDualSubtitles.start()
        overlayDelegate.updateOverlayPausePlay()
        updateNavStatus()
        // VLC Redesign, the TV layout: the controls' bars made ahead while the video plays (their first show
        // inflated both in that frame; gui/tablet/RdTvPrebuild)
        org.videolan.vlc.gui.tablet.RdTvPrebuild.stubsAhead(this, R.id.player_hud_right_stub, R.id.player_hud_stub)
        if (!mw.hasFlag(MediaWrapper.MEDIA_PAUSED) && Settings.videoHudDelay != -1)
            handler.sendEmptyMessageDelayed(FADE_OUT, Settings.videoHudDelay.toLong() * 1000)
        else {
            mw.removeFlags(MediaWrapper.MEDIA_PAUSED)
            wasPaused = false
        }
        setESTracks()
        applySeriesPreset()
        rdAutoOnlineSubtitles()
        if (overlayDelegate.isHudRightBindingInitialized() && (overlayDelegate.hudRightBinding.playerOverlayTitle.length() == 0 || PlaybackService.hasRenderer()))
            overlayDelegate.setTitle(mw.title)
        // Get possible subtitles
        observeDownloadedSubtitles()
        optionsDelegate?.setup()
        settings.edit { remove(VIDEO_PAUSED) }
        if (isInPictureInPictureMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val track = service?.playlistManager?.player?.mediaplayer?.getSelectedVideoTrack() ?: return
            val ar =
                Rational(track.getWidth().coerceAtMost((track.getHeight() * 2.39f).toInt()), track.getHeight())
            if (ar.isFinite && !ar.isZero) {
                setPictureInPictureParams(
                    PictureInPictureParams.Builder().setAspectRatio(ar).build()
                )
            }
        }
        if (tipsDelegate.currentTip != null) pause()

        //if possible, match display with content frame rate
        val preferMatchFrameRate =
            settings.getBoolean(KEY_VIDEO_MATCH_FRAME_RATE, false)
        if (preferMatchFrameRate) {
            val surfaceView = rootView?.findViewById<View>(R.id.surface_video) as SurfaceView
            FrameRateManager(this, service!!).matchFrameRate(surfaceView, window)
        }
        overlayDelegate.updatePlaybackSpeedChip()
    }

    private fun handleVout(voutCount: Int) {
        handler.removeCallbacks(switchAudioRunnable)

        val vlcVout = service?.vout ?: return
        if (displayManager.isPrimary && vlcVout.areViewsAttached() && voutCount == 0) {
            handler.postDelayed(switchAudioRunnable, 4000)
        }
    }

    override fun recreate() {
        handler.removeCallbacks(switchAudioRunnable)
        super.recreate()
    }

    fun switchToAudioMode(showUI: Boolean) {
        if (service == null) return
        showIdleScene(false)
        switchingView = true
        PlaylistManager.playingAsAudio = showUI
        // Show the MainActivity if it is not in background.
        if (showUI && intent.getBooleanExtra(FROM_EXTERNAL, false)) {
            val i = Intent().apply {
                setClassName(applicationContext, MOBILE_MAIN_ACTIVITY)
            }
            startActivity(i)
        }
        exitOK()
    }

    override fun isInPictureInPictureMode(): Boolean {
        return service?.isInPiPMode?.value == true
    }

    override fun setPictureInPictureParams(params: PictureInPictureParams) {
        try {
            super.setPictureInPictureParams(params)
        } catch (e: IllegalArgumentException) {
            if (BuildConfig.DEBUG) throw e
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode)
        pipOpening = false
        service?.isInPiPMode?.value = isInPictureInPictureMode
        service?.mediaplayer?.updateVideoSurfaces()
        // its small window was closed (not made full again): no stopped player stays behind, the next video would open in it
        // (a moment later: made full from a stopped state, it is told so before it starts)
        if (!isInPictureInPictureMode) lifecycleScope.launch {
            delay(300)
            if (isFinishing || lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return@launch
            // (a cast goes on: the end of a task may stop it)
            if (PlaybackService.hasRenderer()) finish() else finishAndRemoveTask()
        }
    }

    internal fun sendMouseEvent(action: Int, x: Int, y: Int) {
        service?.vout?.sendMouseEvent(action, 0, x, y)
    }

    /**
     * show/hide the overlay
     */

    override fun onTouchEvent(event: MotionEvent): Boolean {
        return service != null && touchDelegate.onTouchEvent(event)
    }

    internal fun updateViewpoint(yaw: Float, pitch: Float, fov: Float): Boolean {
        return service?.updateViewpoint(yaw, pitch, 0f, fov, false) == true
    }

    internal fun initAudioVolume() = service?.let { service ->
        if (service.volume <= 100) {
            volume = audiomanager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
            originalVol = audiomanager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
        } else {
            volume = service.volume.toFloat() * audioMax / 100
        }
    }

    //Toast that appears only once
    fun displayWarningToast() {
        warningToast?.cancel()
        warningToast = Toast.makeText(application, R.string.audio_boost_warning, Toast.LENGTH_SHORT).apply {
            setGravity(Gravity.LEFT or Gravity.BOTTOM, 16.dp, 0)
            show()
        }
    }

    internal fun setAudioVolume(volume: Int) {
        var vol = volume
        if (AndroidUtil.isNougatOrLater && (vol <= 0) xor isMute) {
            mute(!isMute)
            return  //Android N+ throws "SecurityException: Not allowed to change Do Not Disturb state"
        }

        /* Since android 4.3, the safe volume warning dialog is displayed only with the FLAG_SHOW_UI flag.
         * We don't want to always show the default UI volume, so show it only when volume is not set. */
        service?.let { service ->
            if (vol <= audioMax) {
                service.setVolume(100)
                if (vol != audiomanager.getStreamVolume(AudioManager.STREAM_MUSIC)) {
                    try {
                        audiomanager.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0)
                        // High Volume warning can block volume setting
                        if (audiomanager.getStreamVolume(AudioManager.STREAM_MUSIC) != vol)
                            audiomanager.setStreamVolume(AudioManager.STREAM_MUSIC, vol, AudioManager.FLAG_SHOW_UI)
                    } catch (ignored: RuntimeException) {
                    }
                    //Some device won't allow us to change volume
                }
                vol = (vol * 100 / audioMax.toFloat()).roundToInt()
            } else {
                vol = (vol * 100 / audioMax.toFloat()).roundToInt()
                service.setVolume(vol.toFloat().roundToInt())
            }
            overlayDelegate.showVolumeBar(vol)
            volSave = service.volume
        }
    }

    private fun mute(mute: Boolean) {
        service?.let { service ->
            isMute = mute
            if (isMute) volSave = service.volume
            service.setVolume(if (isMute) 0 else volSave)
        }
    }

    private fun updateMute() {
        mute(!isMute)
        if (keyFeedback.active) keyFeedback.message(getString(if (isMute) R.string.sound_off else R.string.sound_on))
        else overlayDelegate.showInfo(if (isMute) R.string.sound_off else R.string.sound_on, 1000)
    }

    internal fun changeBrightness(delta: Float) {
        // Estimate and adjust Brightness
        val lp = window.attributes
        var brightness = (lp.screenBrightness + delta).coerceIn(0.01f, 1f)
        setWindowBrightness(brightness)
        brightness = (brightness * 100).roundToInt().toFloat()
        overlayDelegate.showBrightnessBar(brightness.toInt())
    }

    private fun setWindowBrightness(brightness: Float) {
        val lp = window.attributes
        lp.screenBrightness = brightness
        // Set Brightness
        window.attributes = lp
    }

    open fun onAudioSubClick(anchor: View?) {
        overlayDelegate.showTracks()
        overlayDelegate.hideOverlay(false)
    }

    private val ctxReceiver: CtxActionReceiver = object : CtxActionReceiver {
        override fun onCtxAction(position: Int, option: ContextOption) {
            if (position in 0 until overlayDelegate.playlistAdapter.itemCount) when (option) {
                CTX_ADD_TO_PLAYLIST -> {
                    val mw = overlayDelegate.playlistAdapter.getItem(position)
                    addToPlaylist(listOf(mw))
                }
                CTX_REMOVE_FROM_PLAYLIST -> service?.run {
                    remove(position)
                }
                CTX_STOP_AFTER_THIS -> {
                    val pos = if (playlistModel?.service?.playlistManager?.stopAfter != position) position else -1
                    playlistModel?.stopAfter(pos)
                    overlayDelegate.playlistAdapter.stopAfter = pos
                }
                CTX_GO_TO_ALBUM -> {
                    val i = Intent(this@VideoPlayerActivity, HeaderMediaListActivity::class.java)
                    i.putExtra(AudioBrowserFragment.TAG_ITEM, overlayDelegate.playlistAdapter.getItem(position).album)
                    startActivity(i)
                }
                CTX_GO_TO_ARTIST -> lifecycleScope.launch(Dispatchers.IO) {
                    val artist = overlayDelegate.playlistAdapter.getItem(position).artist
                    val i = Intent(this@VideoPlayerActivity, SecondaryActivity::class.java)
                    i.putExtra(SecondaryActivity.KEY_FRAGMENT, SecondaryActivity.ALBUMS_SONGS)
                    i.putExtra(AudioBrowserFragment.TAG_ITEM, artist)
                    i.putExtra(ARTIST_FROM_ALBUM, true)
                    i.flags = i.flags or Intent.FLAG_ACTIVITY_NO_HISTORY
                    startActivity(i)
                }
                CTX_FAV_ADD, CTX_FAV_REMOVE -> lifecycleScope.launch {
                    overlayDelegate.playlistAdapter.getItem(position).isFavorite = option == CTX_FAV_ADD
                    overlayDelegate.playlistAdapter.notifyItemChanged(position)
                }
                CTX_SHARE -> lifecycleScope.launch { share(overlayDelegate.playlistAdapter.getItem(position)) }
                else -> {}
            }
        }
    }

    override fun onPopupMenu(view: View, position: Int, item: MediaWrapper?) {
        val flags = FlagSet(ContextOption::class.java).apply {
            addAll(CTX_REMOVE_FROM_PLAYLIST, CTX_STOP_AFTER_THIS)
            if (item?.uri?.scheme != "content") addAll(CTX_ADD_TO_PLAYLIST,  CTX_SHARE)
            if (item?.album != null) add(CTX_GO_TO_ALBUM)
            if (item?.artist != null) add(CTX_GO_TO_ARTIST)
            if (item?.isFavorite == true) add(CTX_FAV_REMOVE) else add(CTX_FAV_ADD)
        }
        showContext(this, ctxReceiver, position, item, flags)
    }

    override fun getLifeCycle() = this.lifecycle

    override fun onSelectionSet(position: Int) = overlayDelegate.playlist.scrollToPosition(position)

    override fun playItem(position: Int, item: MediaWrapper) {
        service?.saveMediaMeta()
        service?.playlistManager?.getMedia(position)
        service?.playlistManager?.getMediaList()?.let {
            if (it[position] == item)  service?.playIndex(position)
            else {
                for ((index, media) in it.withIndex()) if (item == media) {
                    service?.playIndex(index)
                }
            }
        }
        overlayDelegate.togglePlaylist()
    }

    fun jump (forward:Boolean, long: Boolean) {
        val jumpDelay = if (long) Settings.videoLongJumpDelay else Settings.videoJumpDelay
        val delay = if (forward) jumpDelay * 1000 else -(jumpDelay * 1000)
        touchDelegate.seekDelta(if (LocaleUtil.isRtl()) -delay  else delay)
    }

    override fun onClick(v: View) {
        when (v.id) {
            R.id.orientation_toggle -> toggleOrientationLock()
            R.id.playlist_toggle -> overlayDelegate.togglePlaylist()
            R.id.player_overlay_forward -> {
                jump(forward = true, long = false)
                overlayDelegate.showOverlay()
            }
            R.id.player_overlay_rewind -> {
                jump(forward = false, long = false)
                overlayDelegate.showOverlay()
            }
            R.id.ab_repeat_add_marker -> service?.playlistManager?.setABRepeatValue(
                service?.playlistManager?.getCurrentMedia(), overlayDelegate.hudBinding.playerOverlaySeekbar.progress.toLong())
            R.id.ab_repeat_reset -> service?.playlistManager?.resetABRepeatValues(service?.playlistManager?.getCurrentMedia())
            R.id.ab_repeat_stop -> {
                service?.playlistManager?.resetABRepeatValues(service?.playlistManager?.getCurrentMedia())
                service?.playlistManager?.clearABRepeat()
            }
            R.id.player_overlay_navmenu -> showNavMenu()
            R.id.player_overlay_length, R.id.player_overlay_time -> toggleTimeDisplay()
            R.id.video_renderer -> CastSheet.show(supportFragmentManager)
            R.id.video_secondary_display -> {
                clone = displayManager.isSecondary
                recreate()
            }
            R.id.playback_speed_quick_action -> {
                val newFragment = PlaybackSpeedDialog.newInstance()
                newFragment.onDismissListener = DialogInterface.OnDismissListener { overlayDelegate.dimStatusBar(true) }
                newFragment.show(supportFragmentManager, "playback_speed")
                overlayDelegate.hideOverlay(false)
            }
            R.id.sleep_quick_action -> {
                val newFragment = SleepTimerDialog.newInstance()
                newFragment.onDismissListener = DialogInterface.OnDismissListener { overlayDelegate.dimStatusBar(true) }
                newFragment.show(supportFragmentManager, "time")
                overlayDelegate.hideOverlay(false)
            }
            R.id.audio_delay_quick_action -> {
                delayDelegate.showAudioDelaySetting()
                overlayDelegate.hideOverlay(false)
            }
            R.id.spu_delay_quick_action -> {
                delayDelegate.showSubsDelaySetting()
                overlayDelegate.hideOverlay(false)
            }
            R.id.player_screenshot -> {
                overlayDelegate.hideOverlay(false)
                takeScreenshot()
            }
            R.id.orientation_quick_action -> {
                overlayDelegate.nextOrientation()
            }
            R.id.player_overlay_title_warning -> {
                val snackbar = UiTools.snackerMessageInfinite(this, getString(R.string.player_title_fd_warning))
                snackbar?.setAction(R.string.ok) {
                    snackbar.dismiss()
                }
                snackbar?.show()
            }
        }
    }

    override fun onLongClick(v: View): Boolean {
        when (v.id) {
            R.id.orientation_toggle -> {
                orientationDelegate.displayOrientation()
                return true
            }
            R.id.player_overlay_forward -> {
                jump(forward = true, long = true)
                return true
            }
            R.id.player_overlay_rewind -> {
                jump(forward = false, long = true)
                return true
            }
        }
        return false
    }

    fun toggleTimeDisplay() {
        sDisplayRemainingTime = !sDisplayRemainingTime
        overlayDelegate.showOverlay()
        settings.putSingle(KEY_REMAINING_TIME_DISPLAY, sDisplayRemainingTime)
    }

    fun toggleLock() {
        if (isLocked)
            overlayDelegate.unlockScreen()
        else
            overlayDelegate.lockScreen()
        overlayDelegate.updateRendererVisibility()
    }

    override fun onStorageAccessGranted() {
        handler.sendEmptyMessage(START_PLAYBACK)
    }

    private fun showNavMenu() {
        if (menuIdx >= 0) service?.titleIdx = menuIdx
    }

    /** [quiet]: a key or a gesture with the setting's feedback (#72): paused without the controls, the pill says it */
    @JvmOverloads
    fun doPlayPause(quiet: Boolean = false) {
        if (service?.isPausable != true) return
        if (quiet && keyFeedback.active) {
            val playing = service?.isPlaying == true
            if (playing) pause() else play()
            keyFeedback.paused(playing)
            return
        }
        if (service?.isPlaying == true) {
            overlayDelegate.showOverlayTimeout(OVERLAY_INFINITE)
            pause()
        } else {
            if (Settings.videoHudDelay != -1) handler.sendEmptyMessageDelayed(FADE_OUT, 800L)
            play()
        }
    }

    fun seek(position: Long, fromUser: Boolean = false) {
        service?.let { seek(position, it.length, fromUser) }
    }

    fun seek(position: Long, fromUser: Boolean = false, fast:Boolean = false) {
        service?.let { seek(position, it.length, fromUser, fast) }
    }

    internal fun seek(position: Long, length: Long, fromUser: Boolean = false, fast:Boolean = false) {
        service?.let { service ->
            forcedTime = position
            lastTime = service.getTime()
            service.seek(position, length.toDouble(), fromUser, fast)
            service.playlistManager.player.updateProgress(position)
        }
    }

    fun resizeVideo() = resizeDelegate.resizeVideo()

    fun displayResize() = resizeDelegate.displayResize()

    private fun showTitle() {
        if (isNavMenu) return

        var visibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        var navbar = View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        navbar = navbar or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION

        if (AndroidDevices.hasNavBar) visibility = visibility or navbar
        window.decorView.systemUiVisibility = visibility
    }

    /** a track kept for the media: "-1" (none) or a track's id; "-2" and "0" are nothing kept */
    private fun String.isRestorableTrack() = isNotEmpty() && this != "-2" && this != "0"

    private fun setESTracks() {
        // VLC Redesign: the ids are strings: ">= \"-1\"" was true for "-2" (nothing to restore) and "0" (nothing
        // saved), and set that track: the subtitles were off for a file opened from Streams or Recent
        if (lastAudioTrack.isRestorableTrack()) {
            service?.setAudioTrack(lastAudioTrack)
            lastAudioTrack = "-2"
        }
        if (lastSpuTrack.isRestorableTrack()) {
            service?.setSpuTrack(lastSpuTrack)
            lastSpuTrack = "-2"
        }
    }

    /**
     *
     */
    fun play() {
        service?.play()
        rootView?.run { keepScreenOn = true }
    }

    /**
     *
     */
    private fun pause() {
        service?.pause()
        rootView?.run { keepScreenOn = false }
    }


    /**
     * External extras:
     * - position (long) - position of the video to start with (in ms)
     * - subtitles_location (String) - location of a subtitles file to load
     * - from_start (boolean) - Whether playback should start from start or from resume point
     * - title (String) - video title, will be guessed from file if not set.
     */
    @SuppressLint("SdCardPath")
    @TargetApi(12)
    protected open fun loadMedia(fromStart: Boolean = false, forceUsingNew:Boolean = false) {
        if (fromStart) {
            askResume = false
            intent.putExtra(PLAY_EXTRA_FROM_START, fromStart)
        }
        service?.let { service ->
            isPlaying = false
            var title: String? = null
            var fromStart = settings.getString(KEY_VIDEO_CONFIRM_RESUME, "0") == "1"
            var itemTitle: String? = null
            var positionInPlaylist = -1
            val intent = intent
            val extras = intent.extras
            var startTime = 0L
            val currentMedia = service.currentMediaWrapper
            val hasMedia = currentMedia != null
            val isPlaying = service.isPlaying
            /*
         * If the activity has been paused by pressing the power button, then
         * pressing it again will show the lock screen.
         * But onResume will also be called, even if vlc-android is still in
         * the background.
         * To workaround this, pause playback if the lockscreen is displayed.
         */
            val km = applicationContext.getSystemService<KeyguardManager>()!!
            if (km.inKeyguardRestrictedInputMode())
                wasPaused = true
            if (wasPaused && BuildConfig.DEBUG)
                Log.d(TAG, "Video was previously paused, resuming in paused mode")
            intent.data?.let {
                val translatedPath = try {
                    FileUtils.getPathFromURI(it)
                } catch (e: IllegalStateException) {
                    ""
                }
                val opened = if (translatedPath.isNotEmpty()) translatedPath.toUri() else it
                if (!opened.isPrivateFile(this)) videoUri = opened
            }
            if (extras != null) {
                if (intent.hasExtra(PLAY_EXTRA_ITEM_LOCATION)) {
                    videoUri = extras.parcelable<Uri>(PLAY_EXTRA_ITEM_LOCATION)?.takeUnless { it.isPrivateFile(this) }
                    intent.removeExtra(PLAY_EXTRA_ITEM_LOCATION)
                }
                fromStart = fromStart or extras.getBoolean(PLAY_EXTRA_FROM_START, false)
                // Consume fromStart option after first use to prevent
                // restarting again when playback is paused.
                intent.putExtra(PLAY_EXTRA_FROM_START, false)
                askResume = askResume and !fromStart
                startTime = if (fromStart) 0L else extras.getLong(PLAY_EXTRA_START_TIME) // position passed in by intent (ms)
                if (!fromStart && startTime == 0L) {
                    startTime = extras.getInt(PLAY_EXTRA_START_TIME).toLong()
                }
                positionInPlaylist = extras.getInt(PLAY_EXTRA_OPENED_POSITION, -1)

                subtitlesExtraPath = extras.getString(PLAY_EXTRA_SUBTITLES_LOCATION)?.takeUnless { java.io.File(it).isPrivateFile(this) }
                subtitlesExtraPath?.takeIf { it.isNotEmpty() }?.let { path -> lifecycleScope.launch { service.addSubtitleTrackAsync(Uri.fromFile(java.io.File(path)), true) } }
                if (intent.hasExtra(PLAY_EXTRA_ITEM_TITLE))
                    itemTitle = extras.getString(PLAY_EXTRA_ITEM_TITLE)
            }
            val restorePlayback = hasMedia && currentMedia?.uri == videoUri
            if (startTime == 0L && savedTime > 0L && restorePlayback) startTime = savedTime

            var openedMedia: MediaWrapper? = null
            val resumePlaylist = service.isValidIndex(positionInPlaylist)
            // VLC Redesign, casting: the service has opened it on the device already, paused too (opened again here, a
            // video cast while paused started to play there, from its beginning)
            val onDevice = resumePlaylist && CastState.state.value.status.let { it == CastState.Status.CONNECTING || it == CastState.Status.PLAYING }
            val continueplayback = (isPlaying || onDevice) && (restorePlayback || positionInPlaylist == service.currentMediaPosition)
            if (resumePlaylist) {
                // Provided externally from AudioService
                if (BuildConfig.DEBUG) Log.v(TAG, "Continuing playback from PlaybackService at index $positionInPlaylist")
                openedMedia = service.media[positionInPlaylist]
                itemTitle = openedMedia.title
                overlayDelegate.updateSeekable(service.isSeekable)
                overlayDelegate.updatePausable(service.isPausable)
            }
            if (videoUri != null) {
                var uri = videoUri ?: return
                var media: MediaWrapper? = null
                if (!continueplayback) {
                    if (!resumePlaylist) {
                        // restore last position
                        media = medialibrary.getMedia(uri)
                        if (media == null && uri.scheme == "file" &&
                                uri.path?.startsWith("/sdcard") == true) {
                            uri = FileUtils.convertLocalUri(uri)
                            videoUri = uri
                            media = medialibrary.getMedia(uri)
                        }
                    } else media = openedMedia
                    if (media != null) {
                        // in media library

                        lastAudioTrack = media.audioTrack.toString()
                        lastSpuTrack = media.spuTrack.toString()
                    } else if (!fromStart) {
                        // not in media library
                            val rTime = settings.getLong(VIDEO_RESUME_TIME, -1L)
                            val lastUri = settings.getString(VIDEO_RESUME_URI, "")
                            if (rTime > 0 && service.currentMediaLocation == lastUri) {
                                    settings.putSingle(VIDEO_RESUME_TIME, -1L)
                                    startTime = rTime
                            }
                    }
                }

                // Start playback & seek
                /* prepare playback */
                val medialoaded = media != null
                // VLC Redesign: what plays is kept only when it is the media opened: a video opened from a file manager
                // (not in the library) while a song played was replaced by the song, and the player went to audio mode
                if (!medialoaded) media = if (hasMedia && !forceUsingNew && currentMedia?.uri == uri) currentMedia else MLServiceLocator.getAbstractMediaWrapper(uri)
                itemTitle?.let { media?.title = Uri.decode(it) }
                if (wasPaused) media?.addFlags(MediaWrapper.MEDIA_PAUSED)
                if (intent.hasExtra(PLAY_DISABLE_HARDWARE)) media?.addFlags(MediaWrapper.MEDIA_NO_HWACCEL)
                media!!.removeFlags(MediaWrapper.MEDIA_FORCE_AUDIO)
                media.addFlags(MediaWrapper.MEDIA_VIDEO)
                if (fromStart) media.addFlags(MediaWrapper.MEDIA_FROM_START)

                // Set resume point
                if (!continueplayback && !fromStart) {
                    if (startTime <= 0L && media.time > 0L) startTime = media.time
                    if (startTime > 0L) service.saveStartTime(startTime)
                }

                // Handle playback
                if (resumePlaylist) {
                    if (continueplayback) {
                        if (displayManager.isPrimary) service.flush()
                        onPlaying()
                    } else service.playIndex(positionInPlaylist)
                } else service.load(media)

                // Get the title
                if (itemTitle == null && "content" != uri.scheme) title = uri.lastPathSegment
            } else if (service.hasMedia() && !displayManager.isPrimary) {
                onPlaying()
            } else {
                service.loadLastPlaylist(PLAYLIST_TYPE_ALL)
            }
            if (itemTitle != null) title = itemTitle
            if (overlayDelegate.isHudRightBindingInitialized()) {
                overlayDelegate.setTitle(title)
            }

            if (wasPaused) {
                // XXX: Workaround to update the seekbar position
                forcedTime = startTime
                forcedTime = -1
                overlayDelegate.showOverlay(true)
            }
            enableSubs()
        }
    }

    private fun enableSubs() {
        videoUri?.let {
            val lastPath = it.lastPathSegment ?: return
            overlayDelegate.enableSubs = (lastPath.isNotEmpty() && !lastPath.endsWith(".ts") && !lastPath.endsWith(".m2ts")
                    && !lastPath.endsWith(".TS") && !lastPath.endsWith(".M2TS"))
        }
    }

    private fun removeDownloadedSubtitlesObserver() {
        downloadedSubtitleLiveData?.removeObserver(downloadedSubtitleObserver)
        downloadedSubtitleLiveData = null
    }

    private fun observeDownloadedSubtitles() {
        service?.let { service ->
            val uri = service.currentMediaWrapper?.uri ?: return
            val path = uri.path ?: return
            if (previousMediaPath == null || path != previousMediaPath) {
                previousMediaPath = path
                removeDownloadedSubtitlesObserver()
                downloadedSubtitleLiveData = ExternalSubRepository.getInstance(this).getDownloadedSubtitles(uri).apply {
                    observe(this@VideoPlayerActivity, downloadedSubtitleObserver)
                }
            }
        }
    }

    @TargetApi(Build.VERSION_CODES.JELLY_BEAN_MR2)
    fun getScreenOrientation(mode: PlayerOrientationMode): Int {
        return if (!mode.locked) {
            if (VlcMigrationHelper.isJellyBeanMR2OrLater)
                ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            else
                ActivityInfo.SCREEN_ORIENTATION_SENSOR
        } else {
            mode.orientation
        }
    }

    private fun getOrientationForLock(): Int {
        val wm = applicationContext.getSystemService<WindowManager>()!!
        val display = wm.defaultDisplay
        val rot = screenRotation
        /*
         * Since getRotation() returns the screen's "natural" orientation,
         * which is not guaranteed to be SCREEN_ORIENTATION_PORTRAIT,
         * we have to invert the SCREEN_ORIENTATION value if it is "naturally"
         * landscape.
         */
        var defaultWide = display.width > display.height
        if (rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270)
            defaultWide = !defaultWide
        return if (defaultWide) {
            when (rot) {
                Surface.ROTATION_0 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                Surface.ROTATION_90 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                Surface.ROTATION_180 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                else -> 0
            }
        } else {
            when (rot) {
                Surface.ROTATION_0 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                Surface.ROTATION_90 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                Surface.ROTATION_180 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else -> 0
            }
        }
    }

    private fun showConfirmResumeDialog(confirmation: WaitConfirmation) {
        if (isFinishing) return
        if (isInPictureInPictureMode) {
            lifecycleScope.launch { service?.playlistManager?.playIndex(confirmation.index, confirmation.flags, forceResume = true) }
            return
        }
        service?.pause()
        PlaybackService.waitConfirmation.postValue(confirmation.title)
        val inflater = this.layoutInflater
        val dialogView = inflater.inflate(R.layout.dialog_video_resume, null)
        val resumeAllCheck = dialogView.findViewById<CheckBox>(R.id.video_resume_checkbox)
        alertDialog = AlertDialog.Builder(this@VideoPlayerActivity)
                .setTitle(confirmation.title)
                .setView(dialogView)
                .setPositiveButton(R.string.resume) { _, _ ->
                    if (resumeAllCheck.isChecked) service?.playlistManager?.videoResumeStatus = ResumeStatus.ALWAYS
                    lifecycleScope.launch { service?.playlistManager?.playIndex(confirmation.index, confirmation.flags, forceResume = true) }
                }
                .setNegativeButton(R.string.no) { _, _ ->
                    if (resumeAllCheck.isChecked) service?.playlistManager?.videoResumeStatus = ResumeStatus.NEVER
                    lifecycleScope.launch { service?.playlistManager?.playIndex(confirmation.index, confirmation.flags, forceRestart = true) }
                }
                .setOnDismissListener {
                    currentConfirmationDialog = null
                    PlaybackService.waitConfirmation.postValue(null)
                }
                .create().apply {
                    setCancelable(false)
                    setOnKeyListener { dialog, keyCode, _ ->
                        if (keyCode == KeyEvent.KEYCODE_BACK) {
                            dialog.dismiss()
                            finish()
                            true
                        } else false
                    }
                currentConfirmationDialog = this
                    show()
                }
    }

    /**
     * The orientation a playback session starts with: the one of Settings > Video screen orientation. A lock set in
     * the player is for the current playback only (as the desktop and upstream): the next session starts from the
     * setting again, unless the setting is "Last locked orientation".
     */
    private fun orientationModeFromSettings(): PlayerOrientationMode {
        val sensor = settings.getBoolean(LOCK_USE_SENSOR, true)
        return when (Integer.valueOf(settings.getString(SCREEN_ORIENTATION, "99" /*SCREEN ORIENTATION SENSOR*/)!!)) {
            99 -> PlayerOrientationMode(false)
            101 -> PlayerOrientationMode(true, if (sensor) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            102 -> PlayerOrientationMode(true, if (sensor) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            // reverse landscape, then the sensor if allowed: there is no SCREEN_ORIENTATION_SENSOR_REVERSE_LANDSCAPE
            103 -> PlayerOrientationMode(true, ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE)
            98 -> PlayerOrientationMode(true, settings.getInt(LAST_LOCK_ORIENTATION, ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE))
            else -> PlayerOrientationMode(true, getOrientationForLock())
        }
    }

    /**
     * A new playback in the same player (singleTask: a video opened while the player is still alive): the lock
     * of the previous playback does not carry over.
     */
    private fun resetOrientationForNewSession() {
        if (isLocked) return // the screen lock holds its own orientation until unlocked
        val mode = orientationModeFromSettings()
        if (mode == orientationMode) return
        orientationMode = mode
        try {
            requestedOrientation = getScreenOrientation(orientationMode)
        } catch (ignored: IllegalStateException) {
            Log.w(TAG, "resetOrientationForNewSession: failed to set orientation")
        }
        overlayDelegate.updateOrientationIcon()
    }

    fun toggleOrientationLock() {
        orientationMode.locked = !orientationMode.locked
        orientationMode.orientation = getOrientationForLock()

        requestedOrientation = getScreenOrientation(orientationMode)
        if (orientationMode.locked) settings.putSingle(LAST_LOCK_ORIENTATION, requestedOrientation)
        overlayDelegate.updateOrientationIcon()
    }

    private fun toggleBtDelay(connected: Boolean) {
        service?.setAudioDelay(if (connected) settings.getLong(KEY_BLUETOOTH_DELAY, 0) else 0L)
    }

    fun setOrientation(value: Int) {
        if (BuildConfig.DEBUG) Log.d(this::class.java.simpleName, "setOrientation: $value")
        if (value == -1) {
            if (orientationMode.locked) toggleOrientationLock()
            return
        }
        orientationMode.locked = true
        orientationMode.orientation = value
        requestedOrientation = value
        if (BuildConfig.DEBUG) Log.d(this::class.java.simpleName, "setOrientation requestedOrientation: $requestedOrientation")
        overlayDelegate.updateOrientationIcon()
    }

    private fun showIdleScene(on: Boolean) {
        idleScene?.visibility = if (on) View.VISIBLE else View.GONE
        // the loading cone would sit on the cat's face: it waits for the cat to go
        if (on) { loadingImageView?.clearAnimation(); loadingImageView.setInvisible() }
        else if (isLoading) { isLoading = false; startLoading() }
    }

    /**
     * Start the video loading animation.
     */
    private fun startLoading() {
        if (isLoading) return
        isLoading = true
        if (idleScene?.visibility == View.VISIBLE) return
        val anim = AnimationSet(true)
        val rotate = RotateAnimation(0f, 360f, Animation.RELATIVE_TO_SELF, 0.5f, Animation.RELATIVE_TO_SELF, 0.5f)
        rotate.duration = 800
        rotate.interpolator = DecelerateInterpolator()
        rotate.repeatCount = RotateAnimation.INFINITE
        anim.addAnimation(rotate)
        loadingImageView.setVisible()
        loadingImageView?.startAnimation(anim)
    }

    /**
     * Stop the video loading animation.
     */
    private fun stopLoading() {
        handler.removeMessages(LOADING_ANIMATION)
        if (!isLoading) return
        isLoading = false
        loadingImageView.setInvisible()
        loadingImageView?.clearAnimation()
    }

    fun onClickDismissTips(@Suppress("UNUSED_PARAMETER") v: View) {
        tipsDelegate.close()
    }

    fun onClickNextTips(@Suppress("UNUSED_PARAMETER") v: View?) {
        tipsDelegate.next()
    }

    fun updateNavStatus() {
        if (service == null) return
        menuIdx = -1
        lifecycleScope.launchWhenStarted {
            val titles = withContext(Dispatchers.IO) { service?.titles }
            if (isFinishing) return@launchWhenStarted
            isNavMenu = false
            if (titles != null) {
                val currentIdx = service?.titleIdx ?: return@launchWhenStarted
                for (i in titles.indices) {
                    val title = titles[i]
                    if (title.isMenu) {
                        menuIdx = i
                        break
                    }
                }
                val interactive = service?.mediaplayer?.let {
                    try {
                        (it.titles[it.title])?.isInteractive == true
                    } catch (e: NullPointerException) {
                        false
                    }
                } == true
                isNavMenu = menuIdx == currentIdx || interactive
            }

            if (isNavMenu) {
                /*
                         * Keep the overlay hidden in order to have touch events directly
                         * transmitted to navigation handling.
                         */
                overlayDelegate.hideOverlay(false)
            } else if (menuIdx != -1) setESTracks()

            if (overlayDelegate.isHudRightBindingInitialized()) overlayDelegate.hudRightBinding.playerOverlayNavmenu.setVisibility(if (menuIdx >= 0) View.VISIBLE else View.GONE)
            supportInvalidateOptionsMenu()
        }
    }

    open fun onServiceChanged(service: PlaybackService?) {
        if (service != null) {
            this.service = service
            if (savedMediaList != null && service.currentMediaWrapper == null) {
                service.append(savedMediaList!!, savedMediaIndex)
                savedMediaList = null
            }
            //We may not have the permission to access files
            if (!switchingView)
                handler.sendEmptyMessage(START_PLAYBACK)
            switchingView = false
            handler.post {
                // delay mediaplayer loading, prevent ANR
                if (service.volume > 100 && !isAudioBoostEnabled) service.setVolume(100)
                if (volSave > 100 && service.volume != volSave) service.setVolume(volSave)
            }
            service.addCallback(this)
            service.playlistManager.waitForConfirmation.observe(this, resumeDialogObserver)
            //if (isTalkbackIsEnabled()) overlayDelegate.showOverlayTimeout(OVERLAY_INFINITE)
        } else if (this.service != null) {
            this.service?.removeCallback(this)
            this.service?.playlistManager?.waitForConfirmation?.removeObserver(resumeDialogObserver)
            this.service = null
            handler.sendEmptyMessage(AUDIO_SERVICE_CONNECTION_FAILED)
            removeDownloadedSubtitlesObserver()
            previousMediaPath = null
        }
    }

    /**
     * Callback called when a Control setting has been changed in the advanced options
     */
    fun onChangedControlSetting(key: String) = when(key) {
        KEY_AUDIO_BOOST -> isAudioBoostEnabled = settings.getBoolean(KEY_AUDIO_BOOST, true)
        ENABLE_VOLUME_GESTURE, ENABLE_BRIGHTNESS_GESTURE, ENABLE_DOUBLE_TAP_SEEK, ENABLE_DOUBLE_TAP_PLAY, ENABLE_SWIPE_SEEK, ENABLE_SCALE_GESTURE, ENABLE_FASTPLAY -> touchDelegate.touchControls = generateTouchFlags()
        SCREENSHOT_MODE -> {
            touchDelegate.touchControls = generateTouchFlags()
            overlayDelegate.updateScreenshotButton()
        }
        ENABLE_SEEK_BUTTONS -> overlayDelegate.seekButtons = settings.getBoolean(ENABLE_SEEK_BUTTONS, false)
        else -> {}
    }

    companion object {
        /** VLC Redesign, casting: the video player shows (back from a device, the video comes back here) */
        private var visibleCount = 0
        val visible get() = visibleCount > 0


        private const val TAG = "VLC/VideoPlayerActivity"
        /** VLC Redesign: the request of Add Audio Track's file picker (the subtitles' is 0) */
        const val RD_PICK_AUDIO = 4723

        private val ACTION_RESULT = "player.result".buildPkgString()
        private const val EXTRA_POSITION = "extra_position"
        private const val EXTRA_DURATION = "extra_duration"
        private const val EXTRA_URI = "extra_uri"
        const val FROM_EXTERNAL = "from_external"
        private const val RESULT_CONNECTION_FAILED = RESULT_FIRST_USER + 1
        private const val RESULT_PLAYBACK_ERROR = RESULT_FIRST_USER + 2
        private const val RESULT_VIDEO_TRACK_LOST = RESULT_FIRST_USER + 3
        internal const val DEFAULT_FOV = 80f
        private const val KEY_TIME = "saved_time"
        private const val KEY_LIST = "saved_list"
        private const val KEY_MEDIA_LIST = "media_list"
        private const val KEY_MEDIA_INDEX = "media_index"
        private const val KEY_URI = "saved_uri"
        const val OVERLAY_INFINITE = -1
        const val FADE_OUT = 1
        const val FADE_OUT_INFO = 2
        private const val START_PLAYBACK = 3
        private const val AUDIO_SERVICE_CONNECTION_FAILED = 4
        private const val RESET_BACK_LOCK = 5
        private const val CHECK_VIDEO_TRACKS = 6
        private const val LOADING_ANIMATION = 7
        internal const val SHOW_INFO = 8
        internal const val HIDE_INFO = 9
        internal const val HIDE_SEEK = 10
        internal const val HIDE_SETTINGS = 11
        const val FADE_OUT_BRIGHTNESS_INFO = 12
        const val FADE_OUT_VOLUME_INFO = 13
        const val FADE_OUT_SCREENSHOT = 14
        private const val KEY_REMAINING_TIME_DISPLAY = "remaining_time_display"
        const val KEY_BLUETOOTH_DELAY = "key_bluetooth_delay"
        val videoRemoteFlow = MutableStateFlow<String?>(null)

        private const val LOADING_ANIMATION_DELAY = 1000

        @Volatile
        internal var sDisplayRemainingTime: Boolean = false

        private var clone: Boolean? = null

        fun start(context: Context, uri: Uri) {
            start(context, uri, null, false, -1)
        }

        fun start(context: Context, uri: Uri, fromStart: Boolean) {
            start(context, uri, null, fromStart, -1)
        }

        fun start(context: Context, uri: Uri, title: String) {
            start(context, uri, title, false, -1)
        }

        fun startOpened(context: Context, uri: Uri, openedPosition: Int) {
            start(context, uri, null, false, openedPosition)
        }

        private fun start(context: Context, uri: Uri, title: String?, fromStart: Boolean, openedPosition: Int) {
            val intent = getIntent(context, uri, title, fromStart, openedPosition)
            context.startActivity(intent, Util.getFullScreenBundle())
        }

        fun getIntent(action: String, mw: MediaWrapper, fromStart: Boolean, openedPosition: Int): Intent {
            return getIntent(action, AppContextProvider.appContext, mw.uri, mw.title, fromStart, openedPosition)
        }

        fun getIntent(context: Context, uri: Uri, title: String?, fromStart: Boolean, openedPosition: Int): Intent {
            return getIntent(PLAY_FROM_VIDEOGRID, context, uri, title, fromStart, openedPosition)
        }

        fun getIntent(action: String, context: Context, uri: Uri, title: String?, fromStart: Boolean, openedPosition: Int): Intent {
            val intent = Intent(context, VideoPlayerActivity::class.java)
            intent.action = action
            intent.putExtra(PLAY_EXTRA_ITEM_LOCATION, uri)
            intent.putExtra(PLAY_EXTRA_ITEM_TITLE, title)
            intent.putExtra(PLAY_EXTRA_FROM_START, fromStart)

            if (openedPosition != -1 || context !is Activity) {
                if (openedPosition != -1)
                    intent.putExtra(PLAY_EXTRA_OPENED_POSITION, openedPosition)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return intent
        }
    }
}

data class PlayerOrientationMode(
        var locked: Boolean = false,
        var orientation: Int = -1
)

@BindingAdapter("length", "time")
fun setPlaybackTime(view: TextView, length: Long, time: Long) {
    view.text = if (VideoPlayerActivity.sDisplayRemainingTime && length > 0)
        "-" + PlayerBarTime.format(length - time)
    else
        PlayerBarTime.format(length)
}

/**
 * VLC Redesign: the times of the control bar as the desktop writes them, hours, minutes and seconds of two digits
 * each ("00:02:10"), in Latin digits in every language.
 */
object PlayerBarTime {
    @JvmStatic
    fun format(millis: Long): String {
        val seconds = (if (millis < 0) -millis else millis) / 1000
        val text = String.format(java.util.Locale.US, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
        return if (millis < 0) "-$text" else text
    }
}

@BindingAdapter("constraintPercent")
fun setConstraintPercent(view: Guideline, percent: Float) {
    val constraintLayout = view.parent as ConstraintLayout
    val constraintSet = ConstraintSet()
    constraintSet.clone(constraintLayout)
    constraintSet.setGuidelinePercent(view.id, percent)
    constraintSet.applyTo(constraintLayout)
}

@BindingAdapter("mediamax")
fun setProgressMax(view: SeekBar, length: Long) {
    view.max =  if (length == 0L) NO_LENGTH_PROGRESS_MAX else length.toInt()
}

/**
 * VLC Redesign: the queue kept while the system closes the player: a very long one is over what Android takes (1 MB
 * for everything the app keeps) and closed the app, so only the video playing is kept of it.
 * shortcut: counts items, not bytes; measure the parcel if a queue of 100 ever turns out too large
 */
internal fun <T> rdQueueToSave(queue: List<T>, index: Int, max: Int = 100): Pair<List<T>, Int> =
    if (queue.size <= max) Pair(queue, index) else Pair(listOf(queue[index.coerceIn(queue.indices)]), 0)

/** VLC Redesign, Settings > Subtitles > Enable subtitles (the desktop's spu): off, a video starts without subtitles */
const val KEY_RD_SPU = "rd_spu"

/** VLC Redesign, Settings > Controls > Skip Amounts: the desktop's very short and medium skips, in seconds */
const val KEY_RD_EXTRASHORT_JUMP = "rd_extrashort_jump"
const val KEY_RD_MEDIUM_JUMP = "rd_medium_jump"

/** VLC Redesign, Settings > Subtitles > Show subtitle lines on the seek bar (the desktop's qt-seek-subtitle-cues, on) */
const val KEY_RD_SEEK_SUB_CUES = "rd_seek_sub_cues"
