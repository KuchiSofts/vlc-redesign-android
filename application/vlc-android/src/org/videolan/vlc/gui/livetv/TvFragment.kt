/*
 * VLC Redesign, Live TV in the library (the TV entry of the bottom bar and the rail, TvDisplay.qml): the
 * channels of the user's sources by group, with what is on and what is next, or the guide (channels by time),
 * or the films and series of an Xtream Codes account. The header: Channels | Guide (| Films | Series) and the
 * sources; the toolbar's search filters the channels (name or number), its List / Grid switches the view.
 * Only opened while the add-on is on.
 *
 * This program is free software; you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.
 */
package org.videolan.vlc.gui.livetv

import androidx.core.view.doOnNextLayout
import android.content.res.Configuration
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.view.ActionMode
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.videolan.tools.Settings
import org.videolan.vlc.R
import org.videolan.vlc.gui.BaseFragment
import org.videolan.vlc.interfaces.Filterable
import org.videolan.vlc.livetv.KEY_IPTV_ADULT
import org.videolan.vlc.livetv.KEY_IPTV_DESCRIPTIONS
import org.videolan.vlc.livetv.KEY_IPTV_NEXT
import org.videolan.vlc.livetv.KEY_IPTV_PROGRESS
import org.videolan.vlc.livetv.KEY_IPTV_GUIDE_HOURS
import org.videolan.vlc.livetv.KEY_IPTV_LANGUAGES
import org.videolan.vlc.livetv.LiveTv
import org.videolan.vlc.livetv.M3u
import org.videolan.vlc.livetv.RadioBrowser
import org.videolan.vlc.livetv.TvChannel
import org.videolan.vlc.livetv.TvPlayback
import org.videolan.vlc.livetv.TvState
import org.videolan.vlc.livetv.Xtream
import org.videolan.vlc.util.RdDeviceLocale

class TvFragment : BaseFragment(), Filterable {

    /** The Radio page: the stations (of the countries chosen, and of the user's playlists); the TV page has the rest */
    private val radio get() = arguments?.getBoolean(RADIO) == true
    /** a source or a channel of this page's kind */
    private var hasContent = false

    private val settings by lazy { Settings.getInstance(requireContext()) }
    private var view = "channels"
    private var group = ""
    private var search = ""
    private var grid = true

    /** the channel playing (else the one watched last) brought into view once, when the page first lists its channels */
    private var broughtToChannel = false

    private lateinit var segments: TvSegmented
    private lateinit var sourcesButton: View
    private lateinit var header: View
    private lateinit var chips: RecyclerView
    private lateinit var chipAdapter: TvChipAdapter
    private lateinit var status: TextView
    private lateinit var statusRow: LinearLayout
    private lateinit var stopButton: View
    private lateinit var list: RecyclerView
    private lateinit var adapter: TvChannelAdapter
    private lateinit var guideBox: LinearLayout
    private lateinit var guide: TvGuideView
    private lateinit var guideDay: TextView
    private lateinit var guideTools: LinearLayout
    private lateinit var libraryList: RecyclerView
    private lateinit var empty: View
    private lateinit var emptyList: TextView
    private lateinit var bodyBox: FrameLayout
    private lateinit var languageButton: com.google.android.material.button.MaterialButton
    private lateinit var descriptionsChip: FrameLayout
    private var shown: List<TvChannel> = emptyList()
    /** what the channels shown were made of (the list is made again only when it changes) */
    private var listKey: List<Any?>? = null

    override fun getTitle() = getString(if (radio) R.string.rd_nav_radio else R.string.rd_nav_tv)
    override fun hasFAB() = false
    override fun onCreateActionMode(mode: ActionMode, menu: Menu) = false
    override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = false
    override fun onDestroyActionMode(mode: ActionMode) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = requireContext().getSharedPreferences("livetv", 0)
        view = if (radio) "channels" else prefs.getString("view", "channels") ?: "channels"
        // (cards unless the list was chosen: the desktop's TV page)
        grid = prefs.getBoolean("grid", true)
        group = savedInstanceState?.getString("group") ?: ""
        LiveTv.init(requireContext())
        LiveTv.start()
        TvReminders.schedule(requireContext())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("group", group)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            // (the design's window on a TV: the page of every other page, not a lighter one)
            setBackgroundColor(if (org.videolan.vlc.gui.tablet.RdTvWindow.isOn(ctx)) org.videolan.vlc.gui.tablet.RdTvWindow.PAGE else ctx.tvColor(R.color.rd_bg_a4))
        }
        // Channels | Guide (| Films | Series), the sources at its end
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        segments = TvSegmented(ctx) { v -> setView(v) }.apply { if (radio) visibility = View.GONE }
        head.addView(HorizontalScrollView(ctx).apply { org.videolan.vlc.gui.helpers.RdFit.fade(this); isHorizontalScrollBarEnabled = false; isFocusable = !radio; addView(segments, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ctx.tvPx(34f))) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // Stop, while an update runs (the last guide kept): beside Sources, where the remote reaches it from the tabs
        stopButton = ctx.tvButton(getString(R.string.stop)) { LiveTv.stopUpdate() }.apply { visibility = View.GONE }
        head.addView(stopButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.tvPx(12f) })
        sourcesButton = if (radio) ctx.tvButton(getString(R.string.rd_tv_country)) { chooseCountries() }
            else ctx.tvButton(getString(R.string.rd_tv_sources)) { TvSourcesDialog.show(childFragmentManager, if (LiveTv.state.value.sources.isEmpty()) "link" else "sources") }
        head.addView(sourcesButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.tvPx(8f) })
        header = head
        root.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(ctx.tvPx(16f), ctx.tvPx(10f), ctx.tvPx(16f), 0) })
        // the groups: All, the favourites, the ones watched last, then the provider's
        chipAdapter = TvChipAdapter(ctx) { g -> group = g; refresh() }
        chips = RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false)
            adapter = chipAdapter
            org.videolan.vlc.gui.helpers.RdFit.fade(this)
            clipToPadding = false
            setPadding(ctx.tvPx(16f), 0, ctx.tvPx(16f), 0)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        root.addView(chips, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ctx.tvPx(32f)).apply { topMargin = ctx.tvPx(14f) })
        // what the add-on is doing (a guide of 30 MB takes a while)
        status = ctx.tvText("", 12f, ctx.tvColor(R.color.rd_fg_a3))
        statusRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(status, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(statusRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(ctx.tvPx(20f), ctx.tvPx(10f), ctx.tvPx(20f), 0) })
        bodyBox = FrameLayout(ctx)
        root.addView(bodyBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = ctx.tvPx(10f) })
        // the channels
        adapter = TvChannelAdapter(ctx, { c -> play(c) }, { c, v -> menu(c, v) })
        broughtToChannel = false
        list = RecyclerView(ctx).apply {
            this.adapter = this@TvFragment.adapter
            clipToPadding = false
            setPadding(ctx.tvPx(12f), 0, ctx.tvPx(12f), ctx.tvPx(20f))
            setHasFixedSize(true)
            isVerticalScrollBarEnabled = true
        }
        bodyBox.addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // (the cards of a row follow the page's real width: the side bar, the interface size, a window resized)
        list.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l != oldR - oldL) (list.layoutManager as? GridLayoutManager)?.let { m ->
                val columns = cardColumns(r - l)
                if (m.spanCount != columns) list.post { m.spanCount = columns; adapter.notifyItemRangeChanged(0, adapter.itemCount) }
            }
        }
        // the guide: the day and the way through the days, the languages, the descriptions
        guideBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        guideTools = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        guide = TvGuideView(ctx, { c -> play(c) }, { c, e -> TvProgrammeDialog.show(requireContext(), c, e) { guide.invalidate() } })
        guideDay = ctx.tvText("", 16f, ctx.tvColor(R.color.rd_fg_a1))
        // the day of what shows (a phone shows half of the hours): of now while now is in it (Now puts it a
        // quarter in: from 23:15 (23:38 on a phone) the middle was already past midnight, "Tomorrow" over tonight's shows), else of the middle
        guide.onTimeChanged = { t ->
            val w = (guide.shownHours * 3600).toLong()
            val now = System.currentTimeMillis() / 1000
            val d = TvTexts.day(ctx, if (now >= t && now < t + w) now else t + w / 2)
            if (guideDay.text != d) guideDay.text = d
        }
        guideTools.addView(ctx.tvButton(getString(R.string.rd_tv_now), accent = true) { guide.jumpToNow() })
        guideTools.addView(ctx.tvButton(getString(R.string.rd_tv_earlier)) { guide.earlier() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.tvPx(8f) })
        guideTools.addView(ctx.tvButton(getString(R.string.rd_tv_later)) { guide.later() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.tvPx(8f) })
        guideTools.addView(guideDay, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.tvPx(12f); marginEnd = ctx.tvPx(12f) })
        // the languages of the guides (when they give several) and the descriptions, as Settings > Live TV
        languageButton = ctx.tvButton(getString(R.string.rd_tv_language)) { v -> chooseLanguage(v) }
        guideTools.addView(languageButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = ctx.tvPx(8f) })
        descriptionsChip = FrameLayout(ctx)
        guideTools.addView(descriptionsChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ctx.tvPx(32f)))
        guideBox.addView(HorizontalScrollView(ctx).apply { org.videolan.vlc.gui.helpers.RdFit.fade(this); isHorizontalScrollBarEnabled = false; addView(guideTools) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(ctx.tvPx(16f), 0, ctx.tvPx(16f), 0) })
        guideBox.addView(guide, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { setMargins(ctx.tvPx(12f), ctx.tvPx(10f), ctx.tvPx(12f), 0) })
        bodyBox.addView(guideBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // films and series
        libraryList = RecyclerView(ctx).apply { clipToPadding = false; setPadding(ctx.tvPx(12f), 0, ctx.tvPx(12f), ctx.tvPx(20f)) }
        bodyBox.addView(libraryList, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        emptyList = ctx.tvText("", 16f, ctx.tvColor(R.color.rd_fg_a3), lines = 3).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
        bodyBox.addView(emptyList, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply { setMargins(ctx.tvPx(24f), 0, ctx.tvPx(24f), 0) })
        // no source yet: what Live TV is, and the way to add one
        empty = buildEmpty()
        root.addView(empty, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0f))
        return root
    }

    private fun buildEmpty(): View {
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(ctx.tvPx(24f), 0, ctx.tvPx(24f), 0) }
        box.addView(ImageView(ctx).apply { setImageResource(if (radio) R.drawable.rd_nav_radio else R.drawable.rd_ic_duo_tv) }, LinearLayout.LayoutParams(ctx.tvPx(48f), ctx.tvPx(48f)))
        box.addView(ctx.tvText(getString(if (radio) R.string.rd_nav_radio else R.string.rd_tv_watch_in_vlc), 18f, ctx.tvColor(R.color.rd_fg_2), medium = true).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.tvPx(16f) })
        box.addView(ctx.tvText(if (radio) "radio-browser.info" else getString(R.string.rd_tv_empty_help), 14f, ctx.tvColor(R.color.rd_fg_a3), lines = 0).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; setLineSpacing(0f, 1.3f); maxWidth = ctx.tvPx(520f) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.tvPx(16f) })
        val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val home = homeCountry()
        if (radio) {
            // (nothing is asked of the server before a country is chosen: the device's own is one tap away)
            if (home.isNotEmpty()) buttons.addView(ctx.tvButton(countryName(home), accent = true) { LiveTv.saveSource(RadioBrowser.source(home)) })
            buttons.addView(ctx.tvButton(getString(R.string.rd_tv_country) + "…", accent = home.isEmpty()) { chooseCountries() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.tvPx(12f) })
        } else buttons.addView(ctx.tvButton(getString(R.string.rd_tv_add_link), accent = true) { TvSourcesDialog.show(childFragmentManager, "link") })
        if (!radio) buttons.addView(ctx.tvButton(getString(R.string.rd_tv_browse_catalog)) { TvSourcesDialog.show(childFragmentManager, "catalog") },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.tvPx(12f) })
        box.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.tvPx(16f) })
        return box
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        applyLayout()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    // (the toolbar's Cards / List and search too once the sources are known: a page opened before
                    // they were read kept a header without them until its tab was changed)
                    var had: Boolean? = null
                    LiveTv.state.collect {
                        refresh(it)
                        val has = hasContent
                        if (had != has) { had = has; activity?.invalidateOptionsMenu() }
                    }
                }
                launch { LiveTv.favorites.collect { refresh() } }
                launch { TvPlayback.current.collect { adapter.tick(); guide.invalidate() } }
                launch {
                    LiveTv.messages.collect { m ->
                        if (m != null && android.os.SystemClock.elapsedRealtime() - m.first < 3000) activity?.let { a -> org.videolan.vlc.gui.helpers.UiTools.snacker(a, m.second) }
                    }
                }
                // the clock: what is on and its progress
                launch { while (true) { delay(30_000); adapter.tick(); guide.invalidate() } }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // the add-on switched off while the page was away: back home
        if (!LiveTv.enabled) (activity as? org.videolan.vlc.gui.MainActivity)?.let { TvNavigation.goHome(it) }
        guide.hours = settings.getInt(KEY_IPTV_GUIDE_HOURS, 3)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyLayout()
    }

    private fun applyLayout() {
        val ctx = requireContext()
        val widthDp = (resources.configuration.screenWidthDp / org.videolan.tools.rdPageScale).toInt()
        adapter.wide = widthDp >= 600
        // (the channel at the top stays there when the cards and the list change places)
        val top = (list.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition() ?: RecyclerView.NO_POSITION
        if (grid) {
            // the desktop's grid: 20 before the first card and after the last (half of it is each card's own)
            list.setPadding(ctx.tvPx(10f), 0, ctx.tvPx(10f), ctx.tvPx(20f))
            list.layoutManager = GridLayoutManager(ctx, cardColumns(list.width.takeIf { it > 0 } ?: (widthDp * resources.displayMetrics.density).toInt()))
        } else {
            list.setPadding(ctx.tvPx(12f), 0, ctx.tvPx(12f), ctx.tvPx(20f))
            list.layoutManager = LinearLayoutManager(ctx)
        }
        adapter.grid = grid
        if (top > 0) list.scrollToPosition(top)
        libraryList.layoutManager = GridLayoutManager(ctx, maxOf(2, (widthDp - 24) / 140))
    }

    /**
     * The cards in a row of the desktop's grid: as many of the design's 196 wide, 20 apart, as the page holds, which
     * then grow to fill the row (two at least: a phone held upright shows two smaller ones rather than one giant).
     */
    private fun cardColumns(widthPx: Int): Int {
        val ctx = requireContext()
        return maxOf(2, (widthPx - ctx.tvPx(20f)) / ctx.tvPx(216f))
    }

    private fun setView(v: String) {
        view = v
        requireContext().getSharedPreferences("livetv", 0).edit { putString("view", v) }
        refresh()
        activity?.invalidateOptionsMenu()
    }

    private fun play(c: TvChannel) {
        TvPlayback.play(requireContext(), c.key, shown.map { it.key })
    }

    private fun menu(c: TvChannel, anchor: View) {
        val ctx = requireContext()
        val now = c.now(System.currentTimeMillis() / 1000)
        val m = PopupMenu(ctx, anchor)
        m.menu.add(0, 1, 1, if (radio) R.string.play else R.string.rd_tv_watch)
        if (c.catchupDays > 0 && now != null) m.menu.add(0, 2, 2, R.string.rd_tv_watch_from_start)
        m.menu.add(0, 3, 3, if (LiveTv.isFavorite(c.key)) R.string.rd_tv_unfavorite else R.string.rd_tv_favorite)
        if (!radio) {
            m.menu.add(0, 4, 4, R.string.rd_tv_show_in_guide)
            m.menu.add(0, 5, 5, R.string.rd_tv_whats_on).isEnabled = now != null
            // its id in the guide, given by the user (it wins over the matching), and forgotten
            val given = LiveTv.guideIds()[c.key]
            m.menu.add(0, 6, 6, R.string.rd_tv_its_guide_id)
            if (!given.isNullOrEmpty()) m.menu.add(0, 7, 7, R.string.rd_tv_forget_guide_id)
        }
        m.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> play(c)
                2 -> now?.let { TvPlayback.playCatchup(ctx, c.key, it.start, it.stop, it.title) }
                3 -> LiveTv.toggleFavorite(c.key)
                4 -> { setView("guide"); guide.post { guide.showChannel(c.key) } }
                5 -> now?.let { TvProgrammeDialog.show(ctx, c, it) }
                6 -> editGuideId(c)
                7 -> LiveTv.setGuideId(c.key, "")
            }
            true
        }
        m.show()
    }

    /** "The id of BBC One in the guide": the channel's id as its guide names it ("BBCOne.uk") */
    private var openDialog: android.app.Dialog? = null

    override fun onDestroyView() {
        openDialog?.dismiss()
        openDialog = null
        listKey = null
        libraryKind = ""
        super.onDestroyView()
    }

    override fun onDestroy() {
        // the page left for another one, or the app closed: the update running stops (the last guides kept), a TV
        // read a guide of 500 MB on its own long after
        // (between TV and Radio it goes on: both show what it brings)
        val next = if (isRemoving && activity?.isFinishing != true) parentFragmentManager.findFragmentById(R.id.fragment_placeholder) else null
        if ((isRemoving || activity?.isFinishing == true) && next !is TvFragment) LiveTv.stopUpdate()
        super.onDestroy()
    }

    private fun editGuideId(c: TvChannel) {
        val ctx = requireContext()
        val field = ctx.tvField(c.channel.tvgId.takeIf { it.isNotEmpty() && !c.channel.radio } ?: "BBCOne.uk").apply {
            setText(LiveTv.guideIds()[c.key] ?: "")
            textDirection = View.TEXT_DIRECTION_LTR
        }
        val box = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(ctx.tvPx(20f), ctx.tvPx(8f), ctx.tvPx(20f), 0)
            addView(ctx.tvText(getString(R.string.rd_tv_guide_id_of, c.name), 13f, ctx.tvColor(R.color.rd_fg_a3), lines = 0))
            addView(field)
        }
        val d = androidx.appcompat.app.AlertDialog.Builder(ctx)
            .setTitle(R.string.rd_tv_its_guide_id)
            .setView(box)
            .setPositiveButton(R.string.rd_tv_save) { _, _ -> LiveTv.setGuideId(c.key, field.text.toString()) }
            .setNegativeButton(R.string.cancel, null)
            .show()
        org.videolan.vlc.gui.helpers.RdTvFocusRing.attach(d.window)
        // (closed with the page: a rotation leaked its window)
        openDialog = d
    }

    /**
     * The remote's focus back on the page when it is outside it: what had it went while the sources were open (its
     * last source removed: the header and its Sources button hidden), and the window gave it to the title bar's ⋯.
     */
    internal fun focusPageIfLost() {
        // (the page's root: this page's "view" is Channels or Guide)
        val root = (this as androidx.fragment.app.Fragment).view ?: return
        if (root.isInTouchMode || !::list.isInitialized) return
        var p: View? = activity?.currentFocus
        while (p != null) { if (p === root) return; p = p.parent as? View }
        val target = if (empty.visibility == View.VISIBLE) empty.getFocusables(View.FOCUS_DOWN).firstOrNull { it.isShown }
            else list.findViewHolderForAdapterPosition(0)?.itemView?.takeIf { it.isShown && it.isFocusable } ?: sourcesButton.takeIf { it.isShown }
        target?.requestFocus()
    }

    private fun refresh(state: TvState = LiveTv.state.value) {
        if (!::list.isInitialized) return
        val ctx = requireContext()
        val sources = state.sources.filter { it.radio == radio }
        val hasSources = sources.isNotEmpty() || state.channels.any { it.channel.radio == radio }
        hasContent = hasSources
        val films = !radio && sources.any { it.enabled && it.vod }
        val series = !radio && sources.any { it.enabled && it.series }
        if ((view == "movies" && !films) || (view == "series" && !series)) view = "channels"
        if (!radio) segments.setOptions(listOfNotNull(getString(R.string.rd_tv_channels) to "channels", getString(R.string.rd_tv_guide) to "guide",
            if (films) getString(R.string.rd_tv_films) to "movies" else null, if (series) getString(R.string.rd_tv_series) to "series" else null))
        segments.value = view
        // (the remote's focus on the empty page's "Add a link": gone with it once a source is in, the window gave it
        // to the title bar's ⋯; it comes back to the page, its first channel)
        val emptyHadFocus = hasSources && empty.visibility == View.VISIBLE && empty.hasFocus()
        header.visibility = if (hasSources) View.VISIBLE else View.GONE
        empty.visibility = if (hasSources) View.GONE else View.VISIBLE
        bodyBox.visibility = if (hasSources) View.VISIBLE else View.GONE
        (empty.layoutParams as LinearLayout.LayoutParams).let { it.weight = if (hasSources) 0f else 1f; empty.layoutParams = it }
        if (emptyHadFocus) {
            sourcesButton.requestFocus()
            this.list.post { this.list.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
        }
        val library = view == "movies" || view == "series"
        chips.visibility = if (hasSources && !library) View.VISIBLE else View.GONE
        // the channels shown: the group, the adult ones only when allowed, the search
        val adult = settings.getBoolean(KEY_IPTV_ADULT, false)
        val all = state.channels.filter { it.channel.radio == radio && (adult || !it.channel.adult) }
        val allKeys = all.associateBy { it.key }
        val favorites = LiveTv.favorites.value.filter { it in allKeys }
        val groups = LinkedHashMap<String, Int>()
        for (c in all) { val g = M3u.displayGroup(c.group); if (g.isNotEmpty()) groups[g] = (groups[g] ?: 0) + 1 }
        if (group.isNotEmpty() && group != "favorites" && group != "recent" && !groups.containsKey(group)) group = ""
        chipAdapter.submit(listOf(TvChipAdapter.Chip("", getString(R.string.rd_tv_all), all.size),
            TvChipAdapter.Chip("favorites", getString(R.string.rd_tv_favorites), favorites.size),
            TvChipAdapter.Chip("recent", getString(if (radio) R.string.rd_tv_recent_page else R.string.rd_tv_recent), -1)) + groups.map { TvChipAdapter.Chip(it.key, it.key, it.value) }, group)
        var list = when (group) {
            "" -> all
            "favorites" -> favorites.mapNotNull { allKeys[it] }
            "recent" -> LiveTv.recent.mapNotNull { allKeys[it] }
            else -> all.filter { M3u.displayGroup(it.group) == group }
        }
        val q = search.trim().lowercase()
        // (the same channels, groups and search: the list as it is; the progress of an update came every half second
        // and rebuilt 4,000 channels each time, the remote's focus thrown back to the top)
        val key = listOf(state.channels, adult, favorites, group, q, view, if (group == "recent") LiveTv.recent else null,
            settings.getBoolean(KEY_IPTV_NEXT, true), settings.getBoolean(KEY_IPTV_PROGRESS, true), settings.getBoolean(KEY_IPTV_DESCRIPTIONS, true))
        if (key != listKey) {
            if (q.isNotEmpty()) list = list.filter { it.name.lowercase().contains(q) || (!radio && it.number.toString() == q) }
            listKey = key
            shown = list
            // (the remote on a channel while the list is made again, a source updating: it stays on the channel's
            // place; its card gone, the window gave the focus to the title bar's menu at the top of the screen)
            val rows = this.list
            val heldAt = if (rows.hasFocus() && !rows.isInTouchMode) rows.focusedChild?.let { rows.getChildAdapterPosition(it) } ?: 0 else -1
            adapter.submit(list)
            // (once the new rows are laid out)
            if (heldAt >= 0 && list.isNotEmpty()) rows.doOnNextLayout {
                rows.post {
                    if (isAdded && shown.isNotEmpty() && !rows.hasFocus() && !rows.isInTouchMode) {
                        val at = heldAt.coerceIn(0, shown.size - 1)
                        (rows.layoutManager?.findViewByPosition(at) ?: rows.getChildAt(0))?.requestFocus()
                    }
                }
            }
            guide.channels = list
            // the page opens where the user is: on the channel playing, else the one watched last (its row or its
            // card's row at the top, the one before it still in sight); a search or a group starts at its top
            if (!broughtToChannel && list.isNotEmpty() && q.isEmpty() && group.isEmpty()) {
                broughtToChannel = true
                val wanted = TvPlayback.current.value.ifEmpty { LiveTv.recent.firstOrNull { k -> list.any { it.key == k } }.orEmpty() }
                val at = if (wanted.isEmpty()) -1 else list.indexOfFirst { it.key == wanted }
                if (at > 0) this.list.post {
                    (this.list.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(at, ctx.tvPx(48f))
                }
            }
        } else list = shown
        // the status of the sources
        val busy = sources.firstOrNull { it.busy }
        // (one turned off says nothing)
        val failed = sources.firstOrNull { it.enabled && it.error.isNotEmpty() && it.channels == 0 }
        status.text = when {
            busy != null -> if (radio) getString(R.string.rd_tv_updating) else when (busy.stage) {
                "guide" -> getString(R.string.rd_tv_updating_guide_of, busy.name, "%.1f".format(busy.received / 1048576.0))
                // a large guide read: the MB of it read, the channels found in it so far
                "reading" -> resources.getQuantityString(R.plurals.rd_tv_reading_guide_of, busy.matched, busy.name, "%.0f".format(busy.received / 1048576.0), busy.matched)
                else -> getString(R.string.rd_tv_updating_channels_of, busy.name)
            }
            failed != null -> getString(R.string.rd_tv_could_not_load, failed.name, org.videolan.vlc.livetv.TvErrors.text(requireContext(), failed.error))
            else -> ""
        }
        status.setTextColor(ctx.tvColor(if (busy != null) R.color.rd_fg_a3 else R.color.rd_warning))
        statusRow.visibility = if (hasSources && status.text.isNotEmpty()) View.VISIBLE else View.GONE
        val stoppable = hasSources && busy != null
        if (stoppable != (stopButton.visibility == View.VISIBLE)) {
            // (the remote on Stop as the update ends: on Sources beside it, never thrown to the top of the window)
            if (!stoppable && stopButton.hasFocus()) sourcesButton.requestFocus()
            stopButton.visibility = if (stoppable) View.VISIBLE else View.GONE
        }
        this.list.visibility = if (hasSources && view == "channels" && list.isNotEmpty()) View.VISIBLE else View.GONE
        guideBox.visibility = if (hasSources && view == "guide") View.VISIBLE else View.GONE
        libraryList.visibility = if (hasSources && library) View.VISIBLE else View.GONE
        emptyList.text = when {
            radio -> getString(if (!state.loaded || sources.any { it.busy }) R.string.rd_tv_loading else R.string.rd_tv_nothing_here)
            q.isNotEmpty() -> getString(R.string.rd_tv_no_match)
            group == "favorites" -> getString(R.string.rd_tv_no_favorite)
            group == "recent" -> getString(R.string.rd_tv_no_recent)
            !state.loaded || sources.any { it.busy } -> getString(R.string.rd_tv_loading_channels)
            else -> getString(R.string.rd_tv_no_channels)
        }
        emptyList.visibility = if (hasSources && view == "channels" && list.isEmpty()) View.VISIBLE else View.GONE
        // (here, not where the tab is tapped: the page opened again, the screen turned, starts on this tab too)
        if (library) loadLibrary()
        sourcesButton.visibility = if (hasSources) View.VISIBLE else View.GONE
        // the guide's tools
        val wanted = LiveTv.guideLanguages()
        languageButton.visibility = if (state.languages.size > 1 || wanted.isNotEmpty()) View.VISIBLE else View.GONE
        languageButton.text = if (wanted.isEmpty()) getString(R.string.rd_tv_language) + ": " + getString(R.string.rd_tv_all)
                              else getString(R.string.rd_tv_language) + ": " + wanted.joinToString(", ") { languageName(it) }
        descriptionsChip.removeAllViews()
        val on = settings.getBoolean(KEY_IPTV_DESCRIPTIONS, true)
        descriptionsChip.addView(ctx.tvChip(getString(R.string.rd_tv_descriptions), on) {
            settings.edit { putBoolean(KEY_IPTV_DESCRIPTIONS, !on) }
            refresh()
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun countryName(code: String) = java.util.Locale("", code).displayCountry.ifEmpty { code }

    /** The device's country, "" when nothing tells it (or none of the list's) */
    private fun homeCountry() = RdDeviceLocale.country().takeIf { it in java.util.Locale.getISOCountries() } ?: ""

    /** The countries whose stations are listed: the ones chosen, the device's own, then the others from A to Z. */
    private fun chooseCountries() {
        val ctx = requireContext()
        val added = LiveTv.state.value.sources.filter { it.radio }.associate { it.catalogId to it.id }
        val home = homeCountry()
        val codes = java.util.Locale.getISOCountries().map { it to countryName(it) }
            .sortedWith(compareByDescending<Pair<String, String>> { RadioBrowser.idOf(it.first) in added }.thenByDescending { it.first == home }
                .thenBy(java.text.Collator.getInstance()) { it.second })
        val chosen = BooleanArray(codes.size) { RadioBrowser.idOf(codes[it].first) in added }
        val d = com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx).setTitle(R.string.rd_tv_country)
            .setMultiChoiceItems(codes.map { it.second }.toTypedArray(), chosen) { _, i, on -> chosen[i] = on }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.rd_tv_save) { _, _ ->
                codes.forEachIndexed { i, (code, _) ->
                    val source = added[RadioBrowser.idOf(code)]
                    if (chosen[i] && source == null) LiveTv.saveSource(RadioBrowser.source(code))
                    else if (!chosen[i] && source != null) LiveTv.removeSource(source)
                }
            }
            .show()
        org.videolan.vlc.gui.helpers.RdFit.card(d, ctx.tvPx(480f))
        org.videolan.vlc.gui.helpers.RdTvFocusRing.attach(d.window)
        d.setOnDismissListener { (this as androidx.fragment.app.Fragment).view?.post { focusPageIfLost() } }
        openDialog = d
    }

    private fun languageName(code: String) = java.util.Locale(code).getDisplayLanguage(java.util.Locale.getDefault()).ifEmpty { code }

    /** Keeps only the programmes in a language when the guides give several (the guides are read again). */
    private fun chooseLanguage(anchor: View) {
        // the shared list (RdDropdown): All, the device's languages first, marked, the others from A to Z
        val langs = LiveTv.state.value.languages.toList()
        val choices = org.videolan.vlc.util.RdLocaleChoices.order(listOf(org.videolan.vlc.util.RdLocaleChoices.Choice("", getString(R.string.rd_tv_all))), langs.map { it to languageName(it) + " (" + it + ")" },
                org.videolan.vlc.util.RdLocaleChoices.detectedLanguages(langs, org.videolan.vlc.util.RdDeviceLocale.languageTags()))
        val current = settings.getString(KEY_IPTV_LANGUAGES, "") ?: ""
        org.videolan.vlc.gui.helpers.RdDropdown.show(anchor, org.videolan.vlc.gui.helpers.RdDropdown.rows(choices, current), org.videolan.vlc.util.RdLocaleChoices.openAt(choices, current)) { i ->
            settings.edit { putString(KEY_IPTV_LANGUAGES, choices[i].value) }
            LiveTv.reloadGuides()
            refresh()
        }
    }

    /* Films and series of the first account that has them */

    private var libraryKind = ""

    /** the films (series) shown have none in them */
    private var libraryEmpty = false

    private fun loadLibrary() {
        val kind = if (view == "series") "series" else "vod"
        val source = LiveTv.state.value.sources.firstOrNull { it.enabled && if (kind == "vod") it.vod else it.series } ?: return
        val wanted = kind + source.id
        if (libraryKind == wanted) {
            showLibraryEmpty()
            return
        }
        libraryKind = wanted
        libraryEmpty = false
        val ctx = requireContext()
        libraryList.adapter = TvLibraryAdapter(ctx, emptyList()) {}
        LiveTv.library(source.id, kind) { items ->
            val adult = settings.getBoolean(KEY_IPTV_ADULT, false)
            val shownItems = items.filter { adult || !it.adult }
            libraryList.post {
                // (the films' answer once the series are asked for: not theirs)
                if (!isAdded || libraryKind != wanted) return@post
                libraryList.adapter = TvLibraryAdapter(ctx, shownItems) { item -> openItem(source.id, kind, item) }
                libraryEmpty = shownItems.isEmpty()
                if (view == "movies" || view == "series") showLibraryEmpty()
            }
        }
    }

    private fun showLibraryEmpty() {
        if (libraryEmpty) emptyList.text = getString(R.string.rd_tv_nothing_here)
        emptyList.visibility = if (libraryEmpty) View.VISIBLE else View.GONE
    }

    private fun openItem(sourceId: String, kind: String, item: Xtream.VodItem) {
        val ctx = requireContext()
        if (kind == "vod") {
            TvPlayback.playUrl(ctx, item.url, item.name)
            return
        }
        LiveTv.seriesInfo(sourceId, item.id) { info ->
            libraryList.post {
                if (!isAdded || info.episodes.isEmpty()) return@post
                val names = info.episodes.map { getString(R.string.rd_tv_season_episode, it.season.toString(), it.number.toString()) + "  " + it.title }.toTypedArray()
                openDialog?.dismiss()
                openDialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx).setTitle(item.name)
                    .setItems(names) { _, i -> TvPlayback.playUrl(ctx, info.episodes[i].url, item.name + " – " + info.episodes[i].title) }
                    .setNegativeButton(R.string.rd_tv_close, null).show()
            }
        }
    }

    /* The toolbar: the search, List / Grid */

    override fun onPrepareOptionsMenu(menu: Menu) {
        super.onPrepareOptionsMenu(menu)
        val channels = view == "channels" && hasContent
        menu.findItem(R.id.ml_menu_display_grid)?.isVisible = channels && !grid
        menu.findItem(R.id.ml_menu_display_list)?.isVisible = channels && grid
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.ml_menu_display_grid, R.id.ml_menu_display_list -> {
                grid = item.itemId == R.id.ml_menu_display_grid
                requireContext().getSharedPreferences("livetv", 0).edit { putBoolean("grid", grid) }
                applyLayout()
                activity?.invalidateOptionsMenu()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    override fun getFilterQuery() = search.ifEmpty { null }
    override fun enableSearchOption() = hasContent
    override fun filter(query: String) { search = query; refresh() }
    override fun restoreList() { search = ""; refresh() }
    override fun setSearchVisibility(visible: Boolean) {}
    override fun allowedToExpand() = true

    companion object {
        private const val RADIO = "radio"
        fun radio() = TvFragment().apply { arguments = androidx.core.os.bundleOf(RADIO to true) }
    }
}

/** The posters of the films or series of an account. */
internal class TvLibraryAdapter(private val context: android.content.Context, private val items: List<Xtream.VodItem>, private val onClick: (Xtream.VodItem) -> Unit) :
    RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.tvPx(6f), context.tvPx(6f), context.tvPx(6f), context.tvPx(10f))
            isClickable = true
            isFocusable = true
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val poster = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = rounded(context.tvColor(R.color.rd_tv_logo_well), context.tvDp(6f)); clipToOutline = true }
        box.addView(poster, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.tvPx(180f)))
        box.addView(context.tvText("", 13f, context.tvColor(R.color.rd_fg_a1), lines = 2), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = context.tvPx(8f) })
        return object : RecyclerView.ViewHolder(box) {}
    }
    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = items[position]
        val box = holder.itemView as LinearLayout
        val poster = box.getChildAt(0) as ImageView
        (box.getChildAt(1) as TextView).text = item.name
        box.contentDescription = item.name
        org.videolan.vlc.livetv.TvLogos.load(context, item.poster, poster, context.tvPx(200f)) {}
        box.setOnClickListener { onClick(item) }
    }
}
