/*
 * VLC Redesign: the TV layout's library as the design's window (Figma 6261:15078, 970:2703), the same page the
 * Samsung TV app draws at 1920 x 1080 (vlc-redesign-tizen app/css/shell.css): the title bar (40, the cone, the
 * menu, the window's title, the clock where a computer has the window buttons), the sidebar beside the page (in
 * TabletSidebar) and the library header over the page: back, forward, the address, the sort, the view, the search
 * field and the page's menu, the line under them. 1 design px = 1 dp at the TV's scale (RdTvDesignScale).
 *
 * The header is drawn from the activity's own menu: the toolbar stays the source (its items, their visibility as
 * each page sets them) but is not shown; the buttons run the same items.
 *
 * This program is free software; you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.
 */
package org.videolan.vlc.gui.tablet

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.Toolbar
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import com.google.android.material.appbar.AppBarLayout
import org.videolan.tools.Settings
import org.videolan.tools.dp
import org.videolan.tools.rdWidthDp
import org.videolan.vlc.R
import org.videolan.vlc.gui.dialogs.RdTvMenu
import org.videolan.vlc.gui.AudioPlayerContainerActivity
import org.videolan.vlc.gui.HeaderMediaListActivity
import org.videolan.vlc.gui.MainActivity
import org.videolan.vlc.gui.SearchActivity
import org.videolan.vlc.interfaces.Filterable

object RdTvWindow {

    /** The design's colours (VLCStyle.qml "redesign", dark): the page, the title bar, the sidebar, the line. */
    const val PAGE = 0xFF0E0E0E.toInt()
    const val TITLE_BAR = 0xFF1B1B1B.toInt()
    const val SIDEBAR = 0xFF191919.toInt()
    private const val LINE = 0xFF171717.toInt()
    private const val FIELD = 0xFF151515.toInt()
    const val FG_2 = 0xFF969696.toInt()
    const val ICON = 0xFF8F8F8F.toInt()
    private const val MUTED = 0xFF6B6B6B.toInt()
    private const val DISABLED = 0xFF404040.toInt()

    /** The design's sizes: the title bar, the main area's start (the sidebar 8 + 201), the header with its line. */
    const val TITLE_BAR_HEIGHT = 40
    const val MAIN_START = 209
    private const val HEADER_HEIGHT = 72

    /** The TV layout at the design's size: the design's own window (a 1920 dp page). */
    fun isOn(ctx: Context) = Settings.showTvUi && ctx.resources.configuration.screenWidthDp >= 1600

    private fun inter(ctx: Context): Typeface? = ResourcesCompat.getFont(ctx, R.font.inter)

    private fun text(ctx: Context, size: Float, color: Int) = TextView(ctx).apply {
        typeface = inter(ctx)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
        setTextColor(color)
        includeFontPadding = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    /**
     * An album's or a playlist's page: what the page is about, under the header: the cover (96, radius 6), the name,
     * the artist and the length, then Play and Shuffle for the remote. The words and the picture are those of the
     * page's own (hidden) banner, followed as they arrive; the buttons press the banner's.
     */
    private fun band(activity: HeaderMediaListActivity): View {
        val ctx: Context = activity
        fun from(id: Int) = activity.findViewById<View>(id)
        val cover = ImageView(ctx).apply {
            id = R.id.rd_tv_band_cover
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { cornerRadius = 6.dp.toFloat(); setColor(0xFF1A1A1A.toInt()) }
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val name = text(ctx, 22f, 0xFFE6E6E6.toInt())
        val about = text(ctx, 14f, FG_2)
        fun words() {
            name.text = (from(R.id.header_list_title) as? TextView)?.text
            about.text = listOf(R.id.header_list_artist, R.id.release_date, R.id.duration)
                    .mapNotNull { id -> (from(id) as? TextView)?.takeIf { it.visibility == View.VISIBLE }?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } }
                    .joinToString("  ·  ")
            about.visibility = if (about.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        for (id in intArrayOf(R.id.header_list_title, R.id.header_list_artist, R.id.release_date, R.id.duration)) (from(id) as? TextView)?.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { name.post { words() } }
        })
        words()
        fun button(label: CharSequence, primary: Boolean, target: Int) = text(ctx, 14f, if (primary) 0xFF0E0E0E.toInt() else 0xFFE6E6E6.toInt()).apply {
            text = label
            gravity = Gravity.CENTER
            setPadding(18.dp, 0, 18.dp, 0)
            minWidth = 96.dp
            isFocusable = true
            isClickable = true
            background = GradientDrawable().apply { cornerRadius = 6.dp.toFloat(); setColor(if (primary) org.videolan.vlc.gui.helpers.UiTools.getColorFromAttribute(ctx, androidx.appcompat.R.attr.colorPrimary) else 0xFF222222.toInt()) }
            setOnClickListener { from(target)?.performClick() }
        }
        val buttons = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(button(ctx.getString(R.string.play), true, R.id.play_btn), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 36.dp))
            addView(button(ctx.getString(R.string.shuffle_all_title), false, R.id.btn_shuffle), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 36.dp).apply { marginStart = 10.dp })
        }
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(about, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 6.dp })
            addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 14.dp })
        }
        return LinearLayout(ctx).apply {
            id = R.id.rd_tv_band
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(28.dp, 20.dp, 28.dp, 0)
            clipChildren = false
            clipToPadding = false
            addView(cover, LinearLayout.LayoutParams(112.dp, 112.dp))
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = 20.dp })
        }
    }

    /** The picture of an album's / a playlist's page, once found (see [band]). */
    fun bandCover(activity: HeaderMediaListActivity, picture: android.graphics.drawable.Drawable?) {
        if (picture != null) activity.findViewById<ImageView>(R.id.rd_tv_band_cover)?.setImageDrawable(picture)
    }

    /** An icon button of the header (.sh-ib): 32 x 32, the icon 24, radius 6, the hover colour on focus. */
    private fun iconButton(ctx: Context, icon: Int, tint: Int, desc: CharSequence?) = ImageView(ctx).apply {
        setImageResource(icon)
        setColorFilter(tint)
        setPadding(4.dp, 4.dp, 4.dp, 4.dp)
        contentDescription = desc
        isFocusable = true
        isClickable = true
        background = GradientDrawable().apply { cornerRadius = 6.dp.toFloat(); setColor(0) }
        onFocusChangeListener = View.OnFocusChangeListener { v, has ->
            (v.background as GradientDrawable).setColor(if (has) 0xFF222222.toInt() else 0)
        }
    }

    fun AudioPlayerContainerActivity.applyTvWindow() {
        if (!isOn(this)) return
        // the design's lists and grids have no letter headers (A, B, C...); the saved setting is kept for the other layouts
        org.videolan.tools.Settings.showHeaders = false
        val coordinator = findViewById<CoordinatorLayout>(R.id.coordinator) ?: return
        if (coordinator.findViewById<View>(R.id.rd_tv_titlebar) != null) return
        coordinator.setBackgroundColor(PAGE)
        window.decorView.setBackgroundColor(PAGE)
        coordinator.addView(titleBar(this), 0, CoordinatorLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, TITLE_BAR_HEIGHT.dp).apply { gravity = Gravity.TOP })

        // the page and its header beside the sidebar, under the title bar
        val appbar = findViewById<AppBarLayout>(R.id.appbar)
        appbar.setBackgroundColor(PAGE)
        // (The remote: the bar's own style, Widget.Design.AppBarLayout, has touchscreenBlocksFocus. On a device that
        // reports a touchscreen (a tablet with a remote or a keyboard, an emulator) its buttons then refuse a focus
        // that comes from outside the bar: Up from the page went past Back, Sort and View to the search box, the one
        // view there that takes the focus in touch mode, and an album's Play could not be reached from its tracks.)
        appbar.touchscreenBlocksFocus = false
        // (flat as the design: the bar's elevation drew a shadow under the music pages' tabs)
        appbar.stateListAnimator = null
        appbar.elevation = 0f
        (appbar.layoutParams as ViewGroup.MarginLayoutParams).apply { marginStart = MAIN_START.dp; topMargin = TITLE_BAR_HEIGHT.dp }
        findViewById<Toolbar>(R.id.main_toolbar).visibility = View.GONE
        val header = header(this)
        appbar.addView(header, 0, AppBarLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, HEADER_HEIGHT.dp).apply { scrollFlags = 0 })
        // a playlist's or an album's page (HeaderMediaListActivity): the library's header instead of its cover's
        findViewById<View>(R.id.collapsing_toolbar)?.visibility = View.GONE
        // (its cover, artist, length and Play under the header: the page was one line of small text on an empty page)
        if (this is HeaderMediaListActivity) appbar.addView(band(this), 1, AppBarLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { scrollFlags = 0 })
        pageView(this)?.let { ph ->
            (ph.layoutParams as ViewGroup.MarginLayoutParams).apply { marginStart = MAIN_START.dp }
            // (a screen over the library had the Leanback TV's margins and no scrolling behaviour)
            if (this !is MainActivity) (ph.layoutParams as CoordinatorLayout.LayoutParams).apply {
                // (the title bar's height at the bottom: the scrolling behaviour does not count the header's top
                // margin, the page ended that much below the screen)
                topMargin = 0; marginStart = MAIN_START.dp; marginEnd = 0; bottomMargin = TITLE_BAR_HEIGHT.dp
                behavior = AppBarLayout.ScrollingViewBehavior()
            }
        }
        if (this !is MainActivity) coordinator.addView(sidebar(this), 1, CoordinatorLayout.LayoutParams(201.dp, ViewGroup.LayoutParams.MATCH_PARENT).apply {
            gravity = Gravity.START
            setMargins(0, (TITLE_BAR_HEIGHT + 8).dp, 0, 8.dp); marginStart = 8.dp
        })
        if (this is MainActivity) backHome()
        // the library's pages made ahead while the window is idle (their first visit took one long frame)
        if (this is MainActivity) RdTvPrebuild.start(this)
        // the first focus on the current page's row, once the sidebar is laid out
        // (again a little later: the library's first page may take its focus after the window is laid out)
        // (a playlist's / an album's page: its first track, as a page opened from the library)
        // (any screen over the library, a group, an artist or a folder opened with OK: its first item, not the
        // sidebar's row; the sidebar only while the page has none yet, its first item then once it is there)
        var sidebarGiven: View? = null
        for ((i, delay) in longArrayOf(400, 900, 1500, 3000).withIndex()) coordinator.postDelayed({
            val f = currentFocus
            if (f == null || f.id == R.id.rd_tv_title_menu || (f === sidebarGiven && this !is MainActivity)) {
                val first = if (this !is MainActivity) pageView(this)?.let { mainList(it) }?.getChildAt(0) else null
                if (first?.requestFocus() == true) sidebarGiven = null
                else if (f !== sidebarGiven && (this is MainActivity || i >= 1)) { focusSidebar(this); sidebarGiven = currentFocus }
            }
        }, delay)
        // the header follows the page's menu and title as each page sets them
        // (once a frame at most: a scrolling list lays out many times)
        var syncPending = false
        window.decorView.viewTreeObserver.addOnGlobalLayoutListener {
            if (!syncPending) {
                syncPending = true
                window.decorView.postOnAnimation {
                    syncPending = false
                    if (!isDestroyed) sync(this, header)
                }
            }
        }
        // (and once a sideways move ends: a tab slides in without any layout, the header kept the count of the tab
        // before: "15 items" over five genres)
        val settled = Runnable { if (!isDestroyed) sync(this, header) }
        window.decorView.viewTreeObserver.addOnScrollChangedListener {
            window.decorView.removeCallbacks(settled)
            window.decorView.postDelayed(settled, 300)
        }
    }

    /** The title bar (Figma "topbar"): #1B1B1B, 40; the cone 13,8; the menu 51,6; the title in the middle; the clock. */
    private fun titleBar(activity: AudioPlayerContainerActivity): View {
        val ctx = activity
        val bar = FrameLayout(ctx).apply {
            id = R.id.rd_tv_titlebar
            setBackgroundColor(TITLE_BAR)
        }
        bar.addView(ImageView(ctx).apply {
            setImageResource(R.drawable.rd_ic_logo)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(24.dp, 24.dp).apply { marginStart = 13.dp; topMargin = 8.dp })
        val menu = iconButton(ctx, R.drawable.rd_tvd_more, ICON, ctx.getString(R.string.more)).apply {
            setPadding(2.dp, 2.dp, 2.dp, 2.dp)
            id = R.id.rd_tv_title_menu
            // the app's menu (the desktop's ⋯ of the title bar, the Samsung TV app's: shell.js mainMenu)
            setOnClickListener { v -> appMenu(activity, v) }
        }
        // (start and end, not left and right: in Hebrew or Arabic the window is mirrored, its edges kept)
        bar.addView(menu, FrameLayout.LayoutParams(28.dp, 28.dp).apply { marginStart = 51.dp; topMargin = 6.dp })
        bar.addView(text(ctx, 14f, ICON).apply {
            id = R.id.rd_tv_title_text
            gravity = Gravity.CENTER
            text = ctx.getString(R.string.app_name)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 40.dp).apply {
            // (the design's 400 on its 1920 page; at a larger interface size as much as leaves the name its room,
            // clear of the menu and of the clock)
            val side = ((ctx.resources.configuration.rdWidthDp - 520) / 2).coerceIn(110, 400)
            marginStart = side.dp; marginEnd = side.dp; topMargin = 1.dp
        })
        bar.addView(TextClock(ctx).apply {
            typeface = inter(ctx)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(ICON)
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 40.dp, Gravity.END).apply { marginEnd = 16.dp })
        return bar
    }

    private fun openMore(activity: AudioPlayerContainerActivity) {
        open(activity, R.id.nav_more)
    }

    /**
     * The title bar's menu (the desktop's main menu as the TV has it): Open Network Stream, Recent, Playlists, Edit
     * Sidebar, Settings, About, and More (the page with the rest).
     */
    private fun appMenu(activity: AudioPlayerContainerActivity, anchor: View) {
        fun secondary(fragment: String) = activity.startActivity(android.content.Intent(activity, org.videolan.vlc.gui.SecondaryActivity::class.java).putExtra("fragment", fragment))
        val entries = mutableListOf<RdTvMenu.Entry>()
        fun add(title: Int, icon: String, separator: Boolean = false, action: () -> Unit) =
                entries.add(RdTvMenu.Entry(activity.getString(title), icon, separatorBefore = separator, action = action))
        add(R.string.rd_open_network_stream, "streaming") { RdTvNetworkDialog.show(activity) }
        add(R.string.rd_recent, "recent") { secondary(org.videolan.vlc.gui.SecondaryActivity.HISTORY) }
        add(R.string.rd_tv_playlists, "playlist") { open(activity, R.id.nav_playlists) }
        if (activity is MainActivity) add(R.string.rd_tv_edit_sidebar, "ui", true) { org.videolan.vlc.gui.livetv.TvNavigation.editSidebar(activity) }
        add(R.string.rd_settings, "settings", activity !is MainActivity) {
            activity.startActivityForResult(android.content.Intent(activity, org.videolan.vlc.gui.preferences.PreferencesActivity::class.java), org.videolan.resources.ACTIVITY_RESULT_PREFERENCES)
        }
        add(R.string.rd_set_about, "info") { secondary(org.videolan.vlc.gui.SecondaryActivity.ABOUT) }
        add(R.string.more, "lists") { openMore(activity) }
        // the desktop's main menu: 375 wide, under the title bar's button
        RdTvMenu.show(activity, anchor, entries, width = 375, below = true)
    }

    /**
     * Back in the library on a page other than Home goes Home first (the TV's way; the desktop has no Back), then
     * leaves as before.
     */
    private fun MainActivity.backHome() {
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val rail = findViewById<com.google.android.material.navigationrail.NavigationRailView>(R.id.navigation_rail)
                // (the page shown, not the rail's checked item: More is in no rail of this window)
                val page = currentFragmentId
                // (with Home taken out of the sidebar (Edit Sidebar) there is no Home to go to: Back leaves, as
                // before; it opened nothing and was swallowed for good)
                val home = rail?.menu?.findItem(R.id.nav_home) != null
                if (home && supportFragmentManager.backStackEntryCount == 0 && !isAudioPlayerExpanded && page != 0 && page != R.id.nav_home) {
                    // (the remote's focus to the sidebar's Home first: left in the page that goes, the window gave
                    // it to the title bar's ⋯)
                    if (!window.decorView.isInTouchMode) findViewById<ViewGroup>(R.id.rd_tablet_sidebar)?.let { s ->
                        (0 until s.childCount).map { s.getChildAt(it) }.firstOrNull { it.getTag(R.id.rd_tablet_sidebar_label) == R.id.nav_home }?.requestFocus()
                    }
                    open(this@backHome, R.id.nav_home)
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })
    }

    /** The page of the library's sidebar last shown (a screen over it shows it as current, and as its first crumb) */
    var lastPage = R.id.nav_home
        private set
    private var lastPageTitle: String? = null
    /** A page asked from a screen over the library: the library opens it when it comes back */
    private var pendingPage = 0

    /** Opens a page of the sidebar: in the library, or back to it from a screen over it */
    fun open(activity: AudioPlayerContainerActivity, id: Int) {
        if (activity is MainActivity) {
            val rail = activity.findViewById<com.google.android.material.navigationrail.NavigationRailView>(R.id.navigation_rail)
            if (rail?.menu?.findItem(id) != null) rail.selectedItemId = id else activity.openPage(id)
        } else {
            pendingPage = id
            activity.finish()
        }
    }

    /** The library back from a screen over it: the page asked there */
    fun MainActivity.applyPendingPage() {
        val id = pendingPage.takeIf { it != 0 } ?: return
        pendingPage = 0
        open(this, id)
        // (the remote: on that page's row of the sidebar, not on the row of the screen that was left, where the
        // focus had stayed: Recent's row was marked while Network was shown)
        window.decorView.postDelayed({ if (!isFinishing && !window.decorView.isInTouchMode) focusSidebar(this) }, 200)
    }

    /**
     * The design's sidebar on a screen over the library (a folder, a group, the history): the library's pages, Recent
     * and Add item, the page it was opened from as the current one; a row goes back to the library on that page.
     */
    private fun sidebar(activity: AudioPlayerContainerActivity): View {
        val ctx = activity
        val side = LinearLayout(ctx).apply {
            id = R.id.rd_tablet_sidebar
            orientation = LinearLayout.VERTICAL
            setPadding(6.dp, 5.dp, 6.dp, 0)
            background = GradientDrawable().apply { cornerRadius = 6.dp.toFloat(); setColor(SIDEBAR) }
            if (android.os.Build.VERSION.SDK_INT >= 26) isKeyboardNavigationCluster = true
        }
        val accent = org.videolan.vlc.gui.helpers.UiTools.getColorFromAttribute(ctx, androidx.appcompat.R.attr.colorPrimary)
        fun row(icon: Int, label: String, current: Boolean, onClick: () -> Unit) {
            val r = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                isClickable = true
                contentDescription = label
                background = GradientDrawable().apply { cornerRadius = 6.dp.toFloat(); setColor(0) }
                onFocusChangeListener = View.OnFocusChangeListener { v, has -> (v.background as GradientDrawable).setColor(if (has) 0xFF222222.toInt() else 0) }
                setOnClickListener { onClick() }
            }
            r.addView(ImageView(ctx).apply {
                setImageResource(icon)
                setColorFilter(if (current) accent else ICON)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(24.dp, 24.dp).apply { marginStart = 13.dp; marginEnd = 11.dp })
            r.addView(text(ctx, 14f, if (current) 0xFFC6C6C6.toInt() else ICON).apply { text = label }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (current) r.setTag(R.id.rd_tv_header_view, true)
            side.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 46.dp))
        }
        val own = ownPage(activity)
        for (p in org.videolan.vlc.gui.livetv.TvNavigation.shown(ctx)) {
            val current = own == null && p.id == lastPage
            row(TabletSidebar.designIcon(p.id, current).takeIf { it != 0 } ?: p.icon, ctx.getString(p.title), current) { open(activity, p.id) }
        }
        row(if (own == R.string.rd_recent) R.drawable.rd_tvd_recent_active else R.drawable.rd_tvd_recent, ctx.getString(R.string.rd_recent), own == R.string.rd_recent) {
            activity.startActivity(android.content.Intent(activity, org.videolan.vlc.gui.SecondaryActivity::class.java).putExtra("fragment", org.videolan.vlc.gui.SecondaryActivity.HISTORY))
        }
        row(R.drawable.rd_tvd_add, ctx.getString(R.string.rd_add_item), own == R.string.rd_open_network_stream) { RdTvNetworkDialog.show(activity) }
        return side
    }

    /** The library header (.sh-head, .sh-line): the row of 34 at 20 from the top, 28 from the sidebar, 20 from the end. */
    private fun header(activity: AudioPlayerContainerActivity): View {
        val ctx = activity
        val box = FrameLayout(ctx).apply { id = R.id.rd_tv_header }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // (the back button starts 4 before the row, its arrow on the page's edge: not cut there)
        row.clipChildren = false
        box.clipChildren = false
        box.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 34.dp).apply { marginStart = 28.dp; marginEnd = 20.dp; topMargin = 20.dp })
        box.addView(View(ctx).apply { setBackgroundColor(LINE) },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 2.dp).apply { marginStart = 28.dp; marginEnd = 20.dp; topMargin = 70.dp })

        // (a right-to-left language: the row mirrored, its gaps on the same sides of each control; the count
        // touched the sort button, the search's hint ran under its icon)
        fun lp(start: Int, end: Int, w: Int = 32, h: Int = 32) = LinearLayout.LayoutParams(w.dp, h.dp).apply { marginStart = start.dp; marginEnd = end.dp }
        row.addView(iconButton(ctx, R.drawable.rd_tvd_arrow_left, ICON, ctx.getString(androidx.appcompat.R.string.abc_action_bar_up_description)).apply {
            id = R.id.rd_tv_header_back
            setOnClickListener { activity.onBackPressedDispatcher.onBackPressed() }
        }, lp(-4, -4))
        row.addView(iconButton(ctx, R.drawable.rd_tvd_arrow_right, DISABLED, null).apply {
            isFocusable = false
            isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp(8, -4))
        row.addView(text(ctx, 16f, FG_2).apply {
            id = R.id.rd_tv_header_crumb
            // the current crumb in bold (a span), the earlier ones regular
            typeface = inter(ctx)
            setPadding(2.dp, 0, 2.dp, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = 7.dp })
        row.addView(text(ctx, 14f, MUTED).apply { id = R.id.rd_tv_header_count; visibility = View.GONE },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = 20.dp })
        row.addView(iconButton(ctx, R.drawable.rd_tvd_sort, MUTED, ctx.getString(R.string.sortby)).apply {
            id = R.id.rd_tv_header_sort
            setOnClickListener { v ->
                // the sort's choices, or the page's display options that hold them
                val sort = menu(activity)?.findItem(R.id.ml_menu_sortby)
                if (visible(sort)) popup(activity, v, R.id.ml_menu_sortby)
                else if (!sortPopup(activity, v)) menu(activity)?.findItem(R.id.ml_menu_display_options)?.let {
                    // (the page answers this one: through the window's own dispatch, as the menu's items)
                    activity.onMenuItemSelected(android.view.Window.FEATURE_OPTIONS_PANEL, it)
                }
            }
        }, lp(-4, -4))
        row.addView(iconButton(ctx, R.drawable.rd_tvd_grid, MUTED, ctx.getString(R.string.display_settings)).apply {
            id = R.id.rd_tv_header_view
            setOnClickListener { toggleView(activity) }
        }, lp(16, -4))
        row.addView(searchField(activity), LinearLayout.LayoutParams(325.dp, 34.dp).apply { marginStart = 20.dp })
        row.addView(iconButton(ctx, R.drawable.rd_tvd_more, MUTED, ctx.getString(R.string.more)).apply {
            id = R.id.rd_tv_header_more
            setOnClickListener { v -> popup(activity, v, 0) }
        }, lp(8, -4))
        return box
    }

    /** The search field (.sh-search): 325 x 34, #151515, radius 6; the icon at 7,4; the text at 41. */
    private fun searchField(activity: AudioPlayerContainerActivity): View {
        val ctx = activity
        val field = FrameLayout(ctx).apply {
            id = R.id.rd_tv_header_search
            background = GradientDrawable().apply { cornerRadius = 6.dp.toFloat(); setColor(FIELD) }
        }
        field.addView(ImageView(ctx).apply {
            setImageResource(R.drawable.rd_tvd_search)
            setColorFilter(DISABLED)
        }, FrameLayout.LayoutParams(24.dp, 24.dp).apply { marginStart = 7.dp; topMargin = 5.dp })
        val edit = EditText(ctx).apply {
            id = R.id.rd_tv_header_search_text
            background = null
            setPadding(0, 0, 0, 0)
            typeface = inter(ctx)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(ICON)
            setHintTextColor(DISABLED)
            hint = ctx.getString(R.string.search)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val f = activity.supportFragmentManager.findFragmentById(R.id.fragment_placeholder) as? Filterable ?: activity as? Filterable ?: return
                    val q = s?.toString().orEmpty()
                    if (q.isEmpty()) f.restoreList() else f.filter(q)
                }
            })
            setOnEditorActionListener { v, action, event ->
                if (action == EditorInfo.IME_ACTION_SEARCH || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                    // a page without a filter: the whole library's search, as the desktop's
                    if (activity.supportFragmentManager.findFragmentById(R.id.fragment_placeholder) !is Filterable && activity !is Filterable)
                        activity.startActivity(Intent(Intent.ACTION_SEARCH, null, activity, SearchActivity::class.java)
                                .putExtra(android.app.SearchManager.QUERY, v.text.toString()))
                    true
                } else false
            }
        }
        field.addView(edit, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { marginStart = 41.dp; marginEnd = 8.dp })
        return field
    }

    private fun menu(activity: AudioPlayerContainerActivity): Menu? = activity.findViewById<Toolbar>(R.id.main_toolbar)?.menu

    private fun visible(item: MenuItem?) = item != null && item.isVisible && item.isEnabled

    /** A screen that is a row of the sidebar itself (Recent, Add item): its name, the title of its own row */
    private fun ownPage(activity: AudioPlayerContainerActivity): Int? = when (activity.intent?.getStringExtra("fragment")) {
        org.videolan.vlc.gui.SecondaryActivity.HISTORY -> R.string.rd_recent
        org.videolan.vlc.gui.SecondaryActivity.STREAMS -> R.string.rd_open_network_stream
        else -> null
    }

    /** "Videos › The Wand": the earlier crumbs in FG/A2, the separator in #404040 (.sh-sep), the current one bold */
    private fun crumbsOf(first: String?, current: String): CharSequence {
        val b = android.text.SpannableStringBuilder()
        // (a page with no name of its own: the page it came from alone, not "Home ›" with nothing after the arrow)
        if (current.isBlank() && !first.isNullOrEmpty()) return crumbsOf(null, first)
        if (first.isNullOrEmpty()) return b.append(current, android.text.style.StyleSpan(Typeface.BOLD), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        b.append(first, android.text.style.StyleSpan(Typeface.NORMAL), 0)
        b.setSpan(android.text.style.ForegroundColorSpan(ICON), 0, b.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val sep = b.length
        b.append("   \u203A   ")
        b.setSpan(android.text.style.ForegroundColorSpan(DISABLED), sep, b.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        b.append(current, android.text.style.StyleSpan(Typeface.BOLD), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return b
    }

    /**
     * The remote in the design's window (the Samsung TV app's focus rules): Up from the top of the page goes to the
     * header's control above it (not to the sidebar), Down from the header goes into the page. True when handled.
     */
    /** When the remote's last arrow was pressed (uptime): a focus that moves right after it was moved by the user */
    @Volatile
    var lastArrowAt = 0L
        private set

    fun dispatchKey(activity: AudioPlayerContainerActivity, event: android.view.KeyEvent): Boolean {
        if (!isOn(activity)) return false
        if (event.action == android.view.KeyEvent.ACTION_DOWN) when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN,
            android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> lastArrowAt = android.os.SystemClock.uptimeMillis()
        }
        RdTvPrebuild.onKey()
        val focused = activity.currentFocus ?: return false
        val page = pageView(activity) ?: return false
        val header = activity.findViewById<ViewGroup>(R.id.rd_tv_header) ?: return false
        fun inside(v: View?, parent: View): Boolean {
            var p: View? = v
            while (p != null) { if (p === parent) return true; p = p.parent as? View }
            return false
        }
        if (itemKeys(activity, event, focused, page)) return true
        if (event.action != android.view.KeyEvent.ACTION_DOWN) return false
        val root = activity.window.decorView as ViewGroup
        val side = activity.findViewById<View>(R.id.rd_tablet_sidebar)
        // (the sidebar is at the start: on the left, on the right in Hebrew or Arabic; Left there went from the page
        // to the sidebar on the other side)
        val rtl = root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val toSidebar = if (rtl) android.view.KeyEvent.KEYCODE_DPAD_RIGHT else android.view.KeyEvent.KEYCODE_DPAD_LEFT
        val intoPage = if (rtl) android.view.KeyEvent.KEYCODE_DPAD_LEFT else android.view.KeyEvent.KEYCODE_DPAD_RIGHT
        val mini = root.findViewById<View>(R.id.rd_tv_mini)?.takeIf { it.isShown }
        when (event.keyCode) {
            toSidebar -> {
                // from the page's start back to the current page's row of the sidebar
                if (!inside(focused, page)) return false
                // (the guide moves through the time with Left and Right in every language: its key, not the sidebar's;
                // Up leaves it for the page's buttons and the sidebar)
                if (focused is org.videolan.vlc.gui.livetv.TvGuideView) return false
                // (a row that can still scroll back toward its start: its earlier cards are recycled, so nothing is
                // found on that side and the focus jumped to the sidebar; the row's own key goes on, one card back)
                var row: View? = focused
                while (row != null && row !== page) {
                    if (row is androidx.recyclerview.widget.RecyclerView && row.canScrollHorizontally(if (rtl) 1 else -1)) return false
                    row = row.parent as? View
                }
                val next = android.view.FocusFinder.getInstance().findNextFocus(root, focused, if (rtl) View.FOCUS_RIGHT else View.FOCUS_LEFT)
                if (next != null && inside(next, page) && !inside(focused, next)) return false
                focusSidebar(activity)
                return activity.currentFocus !== focused
            }
            intoPage -> {
                // from the sidebar into the page (not along the header)
                if (side == null || !inside(focused, side)) return false
                val into = page.getFocusables(if (rtl) View.FOCUS_LEFT else View.FOCUS_RIGHT).filter { it.isShown }
                // (a folder's page: its first row, as when the page opens, not the path over the rows; the path
                // when the folder has no row yet)
                val path = page.findViewById<View>(R.id.ariane)
                val first = into.firstOrNull { path == null || !inside(it, path) } ?: into.firstOrNull() ?: return false
                first.requestFocus()
                return true
            }
            android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                // the mini player: from its queue button to the card, from the card back to where the focus came from
                if (mini != null && inside(focused, mini)) {
                    if (focused !== mini) return mini.requestFocus()
                    val back = miniFrom?.get()?.takeIf { it.isShown && it.isAttachedToWindow && inside(it, page) }
                            ?: page.getFocusables(View.FOCUS_UP).lastOrNull { it.isShown }
                    return back?.requestFocus() == true
                }
                // Sections stacked as lists of their own (Network: Favorites over Storages): from the first row of
                // one to the row straight above in the one before. The views' own search took the list itself as
                // the nearest view above, and the focus ended in the header's search box, past those rows.
                if (inside(focused, page)) sectionRowAbove(page, focused)?.let { if (it.requestFocus(View.FOCUS_UP)) return true }
                // (an album's / a playlist's page: its Play and Shuffle are between the rows and the header)
                val band = root.findViewById<View>(R.id.rd_tv_band)?.takeIf { it.isShown }
                val inBand = band != null && inside(focused, band)
                if (!inBand && !inside(focused, page)) return false
                val next = if (inBand) null else android.view.FocusFinder.getInstance().findNextFocus(root, focused, View.FOCUS_UP)
                // (a scrolling container of the focused view itself is not "above" it)
                if (next != null && inside(next, page) && !inside(focused, next)) return false
                if (band != null && !inBand && band.getFocusables(View.FOCUS_UP).firstOrNull { it.isShown }?.requestFocus() == true) return true
                // the header's control nearest above
                val at = IntArray(2).also { focused.getLocationOnScreen(it) }
                val x = at[0] + focused.width / 2
                val candidates = header.getFocusables(View.FOCUS_UP).filter { it.isShown }.sortedBy { v ->
                    val p = IntArray(2).also { v.getLocationOnScreen(it) }
                    kotlin.math.abs(p[0] + v.width / 2 - x)
                }
                val ok = candidates.any { it.requestFocus(View.FOCUS_UP) }
                if (!ok) return false
                return true
            }
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                // the mini player (over the page's bottom end): Down on the card goes to its queue button, the last stop
                if (mini != null && inside(focused, mini)) {
                    if (focused === mini) mini.findViewById<View>(R.id.rd_tv_mini_queue)?.requestFocus()
                    return true
                }
                // the page's last row: Down goes to the mini player while something plays, else it stays there (it
                // went to the sidebar's row below, Recent, out of the page)
                if (side != null && inside(focused, page)) {
                    val next = focused.focusSearch(View.FOCUS_DOWN)
                    if (mini != null && (next == null || !inside(next, page))) {
                        miniFrom = java.lang.ref.WeakReference(focused)
                        return mini.requestFocus()
                    }
                    return next != null && inside(next, side)
                }
                val band = root.findViewById<View>(R.id.rd_tv_band)?.takeIf { it.isShown }
                if (band != null && inside(focused, band)) return page.getFocusables(View.FOCUS_DOWN).firstOrNull { it.isShown }?.requestFocus() == true
                if (!inside(focused, header)) return false
                if (band != null && band.getFocusables(View.FOCUS_DOWN).firstOrNull { it.isShown }?.requestFocus() == true) return true
                // an empty page's button (New Playlist): the empty list under it took the search and kept the focus above
                page.findViewById<View>(R.id.noMediaButton)?.takeIf { it.isShown && it.isFocusable }?.let { if (it.requestFocus()) return true }
                val next = android.view.FocusFinder.getInstance().findNextFocus(root, focused, View.FOCUS_DOWN)
                if (next != null && inside(next, page)) return false
                val first = page.getFocusables(View.FOCUS_DOWN).firstOrNull { it.isShown } ?: return false
                first.requestFocus()
                return true
            }
        }
        return false
    }

    /**
     * From a row at the top of a section's list (org.videolan.vlc.gui.view.TitleListView), the row of the nearest
     * section above that is straight above it; null when the row has rows of its own list above, or no section is.
     */
    private fun sectionRowAbove(page: View, focused: View): View? {
        var row: View = focused
        var own: androidx.recyclerview.widget.RecyclerView? = null
        var p = focused.parent
        while (p is View) {
            if (p is androidx.recyclerview.widget.RecyclerView) { own = p; break }
            row = p
            p = p.parent
        }
        val list = own ?: return null
        fun section(v: View): org.videolan.vlc.gui.view.TitleListView? {
            var q = v.parent
            while (q is View) { if (q is org.videolan.vlc.gui.view.TitleListView) return q; q = q.parent }
            return null
        }
        section(list) ?: return null
        if (list.canScrollVertically(-1)) return null
        val at = IntArray(2)
        row.getLocationOnScreen(at)
        val top = at[1]
        val middle = at[0] + row.width / 2
        for (i in 0 until list.childCount) {
            val other = list.getChildAt(i)
            if (other === row) continue
            other.getLocationOnScreen(at)
            if (at[1] + other.height <= top) return null
        }
        val lists = ArrayList<androidx.recyclerview.widget.RecyclerView>()
        fun collect(v: View) {
            if (v is androidx.recyclerview.widget.RecyclerView) {
                if (v !== list && v.isShown && v.childCount > 0 && section(v) != null) lists.add(v)
            } else if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i))
        }
        collect(page)
        var best: View? = null
        var bestBottom = Int.MIN_VALUE
        var bestAway = Int.MAX_VALUE
        for (l in lists) for (i in 0 until l.childCount) {
            val item = l.getChildAt(i)
            if (!item.isShown) continue
            item.getLocationOnScreen(at)
            val bottom = at[1] + item.height
            if (bottom > top) continue
            val away = kotlin.math.abs(at[0] + item.width / 2 - middle)
            // (a row lower on the screen wins; in the same row, the item nearest in the line of the columns)
            val sameRow = kotlin.math.abs(bottom - bestBottom) <= item.height / 2
            if ((!sameRow && bottom > bestBottom) || (sameRow && away < bestAway)) {
                best = item
                bestBottom = if (sameRow) maxOf(bottom, bestBottom) else bottom
                bestAway = away
            }
        }
        val item = best ?: return null
        return (item.findViewById<View>(R.id.browser_container) ?: item).takeIf { it.isFocusable && it.isShown }
    }

    /** the page's item the focus left for the mini player: Up on the mini player goes back to it */
    private var miniFrom: java.lang.ref.WeakReference<View>? = null

    private var okTarget: java.lang.ref.WeakReference<View>? = null
    private var okLong = false

    /** The item of a list that [v] is in (the list's own child), or null */
    private fun itemOf(v: View): View? {
        var c: View = v
        while (true) {
            val p = c.parent as? View ?: return null
            if (p is androidx.recyclerview.widget.RecyclerView) return c
            c = p
        }
    }

    /** The item's menu (the design's context menu): its menu button's, else its context click */
    private fun itemMenu(item: View) {
        val more = item.findViewById<View>(R.id.item_more)
        if (more == null || !more.performClick()) {
            // (a context click is Android 6; a long click before)
            // (an item with a long click only, a card of Home: its long click, or the remote's long OK did nothing)
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M || !item.performContextClick()) item.performLongClick()
        }
    }

    /**
     * The remote on the items of the page (the Samsung TV app's): OK opens or plays, a long OK or the Menu key opens
     * the item's menu (not the phone's selection). True when handled.
     */
    private fun itemKeys(activity: AudioPlayerContainerActivity, event: android.view.KeyEvent, focused: View, page: View): Boolean {
        val code = event.keyCode
        val ok = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_ENTER || code == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
        if (!ok && code != android.view.KeyEvent.KEYCODE_MENU) return false
        if (focused is EditText) return false
        var p: View? = focused
        var inPage = false
        while (p != null) { if (p === page) { inPage = true; break }; p = p.parent as? View }
        if (!inPage) return false
        val item = itemOf(focused) ?: return false
        if (code == android.view.KeyEvent.KEYCODE_MENU) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) itemMenu(item)
            return true
        }
        when (event.action) {
            android.view.KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) { okTarget = java.lang.ref.WeakReference(focused); okLong = false }
                else if (!okLong && (event.isLongPress || event.eventTime - event.downTime >= android.view.ViewConfiguration.getLongPressTimeout())) {
                    okLong = true
                    itemMenu(item)
                }
                return true
            }
            android.view.KeyEvent.ACTION_UP -> {
                val target = okTarget?.get()
                okTarget = null
                if (target === focused && !okLong && !event.isCanceled) focused.performClick()
                return true
            }
        }
        return false
    }

    /**
     * A list as the design's rows (Figma 970:3308, shell.css .sh-rows): rows of 32, 10 apart, in four columns from 28
     * after the sidebar, the first 29 under the header's line. False when not in the TV layout.
     */
    fun rows(list: androidx.recyclerview.widget.RecyclerView): Boolean {
        if (!isOn(list.context)) return false
        // only in the library's window (not in a picker over it)
        val activity = generateSequence(list.context) { (it as? android.content.ContextWrapper)?.baseContext }.firstOrNull { it is android.app.Activity }
        if (activity !is AudioPlayerContainerActivity) return false
        list.layoutManager = androidx.recyclerview.widget.GridLayoutManager(list.context, 4)
        while (list.itemDecorationCount > 0) list.removeItemDecorationAt(0)
        list.addItemDecoration(org.videolan.vlc.gui.helpers.ItemOffsetDecoration(0, 5.dp))
        list.setPaddingRelative(28.dp, 24.dp, 19.dp, 40.dp)
        list.clipToPadding = false
        return true
    }

    /** The first focus of the library: the current row of the sidebar (not the title bar's menu) */
    fun focusSidebar(activity: AudioPlayerContainerActivity) {
        val side = activity.findViewById<LinearLayout>(R.id.rd_tablet_sidebar) ?: return
        val row = (0 until side.childCount).map { side.getChildAt(it) }.firstOrNull { (it.isSelected || it.getTag(R.id.rd_tv_header_view) == true) && it.isFocusable }
                ?: (0 until side.childCount).map { side.getChildAt(it) }.firstOrNull { it.isFocusable } ?: return
        row.requestFocus()
    }

    /** The page: the library's fragment, or the list of a playlist's / an album's page */
    private fun pageView(activity: AudioPlayerContainerActivity): ViewGroup? =
            activity.findViewById(R.id.fragment_placeholder) ?: activity.findViewById(R.id.swipeLayout)

    /** The page's main list: the first vertical list in it (a grid or the rows of a library page) */
    private fun mainList(v: View): androidx.recyclerview.widget.RecyclerView? {
        // (really on the screen: the pager's neighbouring tabs are "shown" too, beside the screen, and the count in
        // the header was another tab's: "0 items" over a page of albums)
        if (v is androidx.recyclerview.widget.RecyclerView && v.isShown && v.getGlobalVisibleRect(android.graphics.Rect())) {
            val lm = v.layoutManager
            val vertical = (lm as? androidx.recyclerview.widget.LinearLayoutManager)?.orientation != androidx.recyclerview.widget.RecyclerView.HORIZONTAL
            if (vertical) return v
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) mainList(v.getChildAt(i))?.let { return it }
        return null
    }

    /** The header's sort ([id] = the sort item: its choices) or menu ([id] = 0: the page's other items). */
    private fun popup(activity: AudioPlayerContainerActivity, anchor: View, id: Int) {
        val menu = menu(activity)
        val items: List<MenuItem> = when {
            menu == null -> emptyList()
            id != 0 -> {
                val sub = menu.findItem(id)?.subMenu ?: return
                (0 until sub.size()).map { sub.getItem(it) }.filter { visible(it) }
            }
            else -> (0 until menu.size()).map { menu.getItem(it) }.filter { visible(it) && it.itemId !in HEADER_ITEMS && !it.hasSubMenu() }
        }
        // the design's Sorting Options (no icons, the accent's check on the chosen) or the page's menu
        val entries = items.map { item ->
            // (through the window's own way to a pressed item: the activity first, then the page. Called on the
            // activity alone, an item the page answers did nothing: Play all, Add to / Remove from favorites)
            RdTvMenu.Entry(item.title ?: "", checked = item.isCheckable && item.isChecked) {
                activity.onMenuItemSelected(android.view.Window.FEATURE_OPTIONS_PANEL, item)
            }
        }.toMutableList()
        // the Playlists page: New Playlist first (the desktop's, Figma 6259:14954)
        if (id == 0 && playlistsPage(activity)) entries.add(0, RdTvMenu.Entry(activity.getString(R.string.rd_new_playlist), "add") {
            RdTvNewPlaylistDialog.show(activity)
        })
        // a playlist's / an album's page: its header's buttons (Play, Shuffle, Add to Playlist, Favorite) as the menu's
        if (id == 0 && activity is HeaderMediaListActivity) {
            val own = listOf(R.id.play_btn to "play", R.id.btn_shuffle to "shuffle", R.id.btn_add_playlist to "playlist", R.id.btn_favorite to "favorite")
                    .mapNotNull { (bid, icon) ->
                        activity.findViewById<View>(bid)?.takeIf { it.visibility == View.VISIBLE }?.let { b ->
                            val label = (b as? TextView)?.text?.toString()?.takeIf { it.isNotBlank() } ?: b.contentDescription?.toString().orEmpty()
                            RdTvMenu.Entry(label, icon) { b.performClick() }
                        }
                    }
            entries.addAll(0, own)
        }
        if (entries.isEmpty()) return
        RdTvMenu.show(activity, anchor, entries, below = true)
    }

    private fun playlistsPage(activity: AudioPlayerContainerActivity) =
            activity.supportFragmentManager.findFragmentById(R.id.fragment_placeholder) is org.videolan.vlc.gui.PlaylistFragment

    /** The shown page that switches between the grid and the rows (the deepest one shown) */
    private fun viewPage(fm: androidx.fragment.app.FragmentManager): org.videolan.vlc.gui.browser.MediaBrowserFragment<*>? {
        for (f in fm.fragments.reversed()) {
            if (!f.isAdded || f.view?.isShown != true) continue
            viewPage(f.childFragmentManager)?.let { return it }
            if (f is org.videolan.vlc.gui.browser.MediaBrowserFragment<*>) return f
        }
        return null
    }

    /** The media folders' page, when it is the tab on the screen */
    private fun foldersPage(fm: androidx.fragment.app.FragmentManager): org.videolan.vlc.gui.RdMediaFoldersFragment? =
            fm.fragments.filter { it.isAdded }.firstNotNullOfOrNull { f ->
                (f as? org.videolan.vlc.gui.RdMediaFoldersFragment)?.takeIf { it.onScreen() } ?: foldersPage(f.childFragmentManager)
            }

    /** The page's list is in the grid (its cards are taller than the design's rows of 32) */
    private fun inGrid(activity: AudioPlayerContainerActivity): Boolean? {
        val page = viewPage(activity.supportFragmentManager) ?: return null
        val list = page.view?.let { mainList(it) } ?: return null
        val child = list.getChildAt(0) ?: return null
        return child.height > 100.dp
    }

    /**
     * The design's Sorting Options (Figma 856:2215): each order the page can take as its own entry ("Name A → Z",
     * "Name Z → A", "Insertion date Newest first"...), the current one with the accent's check. False without a page.
     */
    private fun sortPopup(activity: AudioPlayerContainerActivity, anchor: View): Boolean {
        // (the page of folders inside Videos and Music has its own orders)
        foldersPage(activity.supportFragmentManager)?.let {
            it.chooseSort()
            return true
        }
        val page = viewPage(activity.supportFragmentManager) ?: return false
        val model = runCatching { page.viewModel }.getOrNull() ?: return false
        val library = page.shownProvider
        fun s(id: Int) = activity.getString(id)
        // (sort, its name, the ascending order's name, the descending order's name)
        val orders = listOf(
                org.videolan.medialibrary.interfaces.Medialibrary.SORT_ALPHA to Triple(s(R.string.sortby_name), s(R.string.sort_alpha_asc), s(R.string.sort_alpha_desc)),
                org.videolan.medialibrary.interfaces.Medialibrary.SORT_FILENAME to Triple(s(R.string.sortby_filename), s(R.string.sort_alpha_asc), s(R.string.sort_alpha_desc)),
                org.videolan.medialibrary.interfaces.Medialibrary.SORT_ARTIST to Triple(s(R.string.sortby_artist_name), s(R.string.sort_alpha_asc), s(R.string.sort_alpha_desc)),
                org.videolan.medialibrary.interfaces.Medialibrary.SORT_ALBUM to Triple(s(R.string.sortby_album_name), s(R.string.sort_alpha_asc), s(R.string.sort_alpha_desc)),
                org.videolan.medialibrary.interfaces.Medialibrary.SORT_DURATION to Triple(s(R.string.sortby_length), s(R.string.sortby_length_asc), s(R.string.sortby_length_desc)),
                org.videolan.medialibrary.interfaces.Medialibrary.SORT_INSERTIONDATE to Triple(s(R.string.sortby_date_insertion), s(R.string.sort_date_asc), s(R.string.sort_date_desc)),
                org.videolan.medialibrary.interfaces.Medialibrary.SORT_LASTMODIFICATIONDATE to Triple(s(R.string.rd_modified), s(R.string.sort_date_asc), s(R.string.sort_date_desc)),
                org.videolan.medialibrary.interfaces.Medialibrary.SORT_FILESIZE to Triple(s(R.string.file_size), s(R.string.rd_sort_smallest), s(R.string.rd_sort_largest)),
                org.videolan.medialibrary.interfaces.Medialibrary.SORT_RELEASEDATE to Triple(s(R.string.sortby_date_release), s(R.string.sort_date_asc), s(R.string.sort_date_desc)),
                org.videolan.medialibrary.interfaces.Medialibrary.NbMedia to Triple(s(R.string.sortby_number), s(R.string.sortby_number_asc), s(R.string.sortby_number_desc)),
        ).filter { (library ?: model).canSortBy(it.first) }
        if (orders.isEmpty()) return false
        // (a folder's list keeps its own order: the one saved may be of another kind of folder)
        val files = (model as? org.videolan.vlc.viewmodels.browser.BrowserModel)?.provider
        val sort = library?.sort ?: files?.sort ?: model.sort
        val own = orders.any { it.first == sort }
        val current = if (own) sort else if (files != null && sort != org.videolan.medialibrary.interfaces.Medialibrary.SORT_DEFAULT) org.videolan.medialibrary.interfaces.Medialibrary.SORT_FILENAME else org.videolan.medialibrary.interfaces.Medialibrary.SORT_ALPHA
        val shownDesc = (library?.desc ?: files?.desc ?: model.desc) && (own || sort == org.videolan.medialibrary.interfaces.Medialibrary.SORT_DEFAULT)
        val entries = orders.flatMap { (sort, names) ->
            listOf(false, true).map { desc ->
                RdTvMenu.Entry("${names.first} ${if (desc) names.third else names.second}", checked = current == sort && shownDesc == desc) {
                    page.onDisplaySettingChanged(org.videolan.vlc.gui.dialogs.CURRENT_SORT, sort to desc)
                }
            }
        }
        RdTvMenu.show(activity, anchor, entries, below = true)
        return true
    }

    /** The header's view button: the grid or the rows at once (the desktop's), not the display settings */
    private fun toggleView(activity: AudioPlayerContainerActivity) {
        val page = viewPage(activity.supportFragmentManager)
        val grid = inGrid(activity)
        if (page != null && grid != null) {
            page.onDisplaySettingChanged(org.videolan.vlc.gui.dialogs.DISPLAY_IN_CARDS, !grid)
            activity.invalidateOptionsMenu()
            return
        }
        val menu = menu(activity) ?: return
        val target = listOf(R.id.ml_menu_display_grid, R.id.ml_menu_display_list, R.id.ml_menu_display_options)
                .firstNotNullOfOrNull { id -> menu.findItem(id)?.takeIf { visible(it) } } ?: return
        // (as a choice of the menu: the window first, then its pages. Asked of the window alone, a page that holds
        // the item itself never heard of it: the TV page's cards and list could not be changed with the remote)
        activity.onMenuItemSelected(android.view.Window.FEATURE_OPTIONS_PANEL, target)
    }

    /** The items the header shows as its own buttons (not in its menu). */
    private val HEADER_ITEMS = setOf(R.id.ml_menu_sortby, R.id.ml_menu_display_grid, R.id.ml_menu_display_list,
            R.id.ml_menu_display_options, R.id.ml_menu_filter, R.id.ml_menu_search, R.id.ml_menu_renderers)

    /**
     * The views [sync] reads, found once per window: it runs after every layout pass (each frame of a scrolling
     * list), and the window's lookups walked its whole tree each time (the rail after the page's views).
     */
    private class Parts(activity: AudioPlayerContainerActivity, header: View) {
        val crumb: TextView = header.findViewById(R.id.rd_tv_header_crumb)
        val count: TextView = header.findViewById(R.id.rd_tv_header_count)
        val sort: View = header.findViewById(R.id.rd_tv_header_sort)
        val view: ImageView = header.findViewById(R.id.rd_tv_header_view)
        val more: View = header.findViewById(R.id.rd_tv_header_more)
        val toolbar: Toolbar? = activity.findViewById(R.id.main_toolbar)
        val rail: com.google.android.material.navigationrail.NavigationRailView? = activity.findViewById(R.id.navigation_rail)
        val page: ViewGroup? = pageView(activity)
        val listTitle: TextView? = activity.findViewById(R.id.header_list_title)
    }

    /** The header as the page set its title and menu. */
    private fun sync(activity: AudioPlayerContainerActivity, header: View) {
        val parts = header.getTag(R.id.rd_tv_header) as? Parts ?: Parts(activity, header).also { header.setTag(R.id.rd_tv_header, it) }
        val menu = parts.toolbar?.menu
        parts.crumb.let { crumb ->
            // the page's own title (the library's pages don't set the activity's)
            val page = activity.supportFragmentManager.findFragmentById(R.id.fragment_placeholder)
            // a page of the sidebar: its name there (Videos, Music); a page opened from it: its own title
            val rail = parts.rail
            val railTitle = rail?.menu?.let { m -> (0 until m.size()).map { m.getItem(it) }.firstOrNull { it.isChecked }?.title?.toString() }
            val title = if (activity is HeaderMediaListActivity) parts.listTitle?.text?.toString().orEmpty()
                else if (page is org.videolan.vlc.gui.MoreFragment) activity.getString(R.string.more)
                else if (activity.supportFragmentManager.backStackEntryCount == 0 && railTitle != null) railTitle
                else ((page as? org.videolan.vlc.gui.BaseFragment)?.let { runCatching { it.getTitle() }.getOrNull() } ?: activity.title?.toString().orEmpty())
                        // (About has no title of its own: its name in the menu)
                        .ifBlank { if (page is org.videolan.vlc.gui.AboutFragment) activity.getString(R.string.rd_set_about) else "" }
            val crumbs: CharSequence = if (activity is MainActivity) {
                lastPage = rail?.menu?.let { m -> (0 until m.size()).map { m.getItem(it) }.firstOrNull { it.isChecked }?.itemId } ?: lastPage
                lastPageTitle = railTitle ?: lastPageTitle
                crumbsOf(null, title)
            } else ownPage(activity)?.let { crumbsOf(null, activity.getString(it)) } ?: crumbsOf(lastPageTitle, title)
            if (crumb.text.toString() != crumbs.toString()) crumb.text = crumbs
        }
        fun show(v: View, on: Boolean) { if (v.isVisible != on) v.isVisible = on }
        // the page's count of items (the desktop's "110 items"): the main list of a library page
        val shownPage = activity.supportFragmentManager.findFragmentById(R.id.fragment_placeholder)
        // (another page: its own search starts empty. The words typed for the page before stayed in the field over a
        // page they no longer filtered)
        header.findViewById<EditText>(R.id.rd_tv_header_search_text)?.let { field ->
            val now = shownPage?.let { System.identityHashCode(it) } ?: 0
            if (field.tag != now) {
                if (field.tag != null && !field.text.isNullOrEmpty()) field.setText("")
                field.tag = now
            }
        }
        val mainList = if (shownPage is org.videolan.vlc.gui.HomeFragment) null else (shownPage?.view ?: parts.page)?.let { mainList(it) }
        val count = mainList?.adapter?.itemCount
        parts.count.let { c ->
            val text = count?.let { activity.resources.getQuantityString(R.plurals.rd_items_count, it, it) }
            if (c.text?.toString() != text) c.text = text
            show(c, text != null)
        }
        val options = visible(menu?.findItem(R.id.ml_menu_display_options))
        // (a playlist's / an album's page: the design's has no sort nor view, as the Samsung TV app's playlist page)
        val own = activity is HeaderMediaListActivity
        show(parts.sort, !own && (visible(menu?.findItem(R.id.ml_menu_sortby)) || options || viewPage(activity.supportFragmentManager) != null))
        val grid = visible(menu?.findItem(R.id.ml_menu_display_grid))
        val list = visible(menu?.findItem(R.id.ml_menu_display_list))
        show(parts.view, !own && (grid || list || visible(menu?.findItem(R.id.ml_menu_display_options))))
        parts.view.let { v ->
            // the view the page is in (the desktop shows the grid's icon in the grid view, the list's in the rows)
            val icon = when (inGrid(activity)) {
                true -> R.drawable.rd_tvd_grid
                false -> R.drawable.rd_tvd_list
                null -> if (grid) R.drawable.rd_tvd_list else R.drawable.rd_tvd_grid
            }
            if (v.getTag(R.id.rd_tv_header_view) != icon) { v.setTag(R.id.rd_tv_header_view, icon); v.setImageResource(icon) }
        }
        val more = playlistsPage(activity) || activity is HeaderMediaListActivity || menu != null && (0 until menu.size()).any { menu.getItem(it).let { i -> visible(i) && i.itemId !in HEADER_ITEMS && !i.hasSubMenu() } }
        show(parts.more, more)
    }
}
