package com.cyndyr.crossworlds.ui

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.cyndyr.crossworlds.R
import java.util.concurrent.ExecutorService

/**
 * Clean dark browser dialog for entering a personal SteamGridDB API key
 * (encrypted locally with Android Keystore) and fetching Icons or Heroes.
 */
internal class SteamGridDbDialog(
    private val activity: Activity,
    private val fonts: CwFonts,
    private val iconStore: IconStore,
    private val apiKeyStore: ApiKeyStore,
    private val executor: ExecutorService,
    private val targetTag: String,
    private val initialQuery: String,
    private val initialTab: SgdbAssetType,
    private val hasExistingHero: Boolean,
    private val hasExistingGrid: Boolean = false,
    private val allowGrids: Boolean = true,
    private val accentColor: Int? = null,
    private val onIconSelected: (savedPath: String) -> Unit,
    private val onHeroSelected: (savedPath: String) -> Unit,
    private val onGridSelected: (savedPath: String) -> Unit = {},
    private val onClearHero: () -> Unit,
    private val onClearGrid: () -> Unit = {}
) {
    private var dialog: Dialog? = null
    private var currentTab: SgdbAssetType = initialTab
    private var selectedGameId: Int? = null
    private var searchRequestSeq = 0
    private var keyEditorExpanded = false

    private lateinit var keySummaryRow: LinearLayout
    private lateinit var keyEditorPanel: LinearLayout
    private lateinit var keyInput: EditText
    private lateinit var searchInput: EditText
    private lateinit var tabIconsBtn: TextView
    private var tabGridsBtn: TextView? = null
    private lateinit var tabHeroesBtn: TextView
    private lateinit var gamesRow: LinearLayout
    private lateinit var gamesScroll: HorizontalScrollView
    private lateinit var statusLabel: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var resultsContainer: LinearLayout

    fun show() {
        val dlg = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        dialog = dlg

        val surface = ContextCompat.getColor(activity, R.color.cw_surface)
        val surfaceRaised = ContextCompat.getColor(activity, R.color.cw_surface_raised)
        val bg = ContextCompat.getColor(activity, R.color.cw_bg)
        val border = ContextCompat.getColor(activity, R.color.cw_border)
        val pressed = ContextCompat.getColor(activity, R.color.cw_surface_pressed)
        val accent = accentColor ?: ContextCompat.getColor(activity, R.color.cw_accent)
        val ink = ContextCompat.getColor(activity, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(activity, R.color.cw_ink_secondary)
        val inkMuted = ContextCompat.getColor(activity, R.color.cw_ink_muted)

        keyEditorExpanded = !apiKeyStore.hasSteamGridDbKey()

        val outer = FrameLayout(activity).apply {
            setPadding(16.dp(activity), 24.dp(activity), 16.dp(activity), 24.dp(activity))
        }

        val maxCardHeight = (activity.resources.displayMetrics.heightPixels * 0.86f).toInt()
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(activity, surface, border, 1f, radiusDp = 18f)
            setPadding(18.dp(activity), 18.dp(activity), 18.dp(activity), 14.dp(activity))
        }

        card.addView(TextView(activity).apply {
            text = activity.getString(R.string.sgdb_title)
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(ink)
        })
        card.addView(TextView(activity).apply {
            text = activity.getString(R.string.sgdb_subtitle)
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(inkSecondary)
            setPadding(0, 2.dp(activity), 0, 12.dp(activity))
        })

        // Compact "API key saved" summary row
        keySummaryRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SurfaceStyle.rounded(activity, bg, border, 1f, radiusDp = 10f)
            setPadding(12.dp(activity), 0, 4.dp(activity), 0)
        }
        keySummaryRow.addView(
            TextView(activity).apply {
                text = activity.getString(R.string.sgdb_key_saved_label)
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(ContextCompat.getColor(activity, R.color.cw_emerald))
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        keySummaryRow.addView(smallTextAction(activity.getString(R.string.sgdb_key_edit), inkSecondary, pressed) {
            keyEditorExpanded = true
            keyInput.setText("")
            updateKeyUi()
        })
        keySummaryRow.addView(smallTextAction(activity.getString(R.string.sgdb_key_clear), inkMuted, pressed) {
            apiKeyStore.clearSteamGridDbKey()
            keyEditorExpanded = true
            keyInput.setText("")
            resultsContainer.removeAllViews()
            gamesScroll.visibility = View.GONE
            updateKeyUi()
            setStatus(activity.getString(R.string.sgdb_missing_key), loading = false)
            Toast.makeText(activity, activity.getString(R.string.sgdb_key_cleared_toast), Toast.LENGTH_SHORT).show()
        })
        card.addView(
            keySummaryRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp(activity)).apply {
                bottomMargin = 10.dp(activity)
            }
        )

        // Expanded API key entry panel (masked password input, stored locally encrypted)
        keyEditorPanel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SurfaceStyle.rounded(activity, bg, border, 1f, radiusDp = 12f)
            setPadding(12.dp(activity), 10.dp(activity), 12.dp(activity), 10.dp(activity))
        }
        val keyInputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        keyInput = EditText(activity).apply {
            hint = activity.getString(R.string.sgdb_key_hint)
            setHintTextColor(inkMuted)
            setTextColor(ink)
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            minimumHeight = 48.dp(activity)
            setPadding(10.dp(activity), 0, 10.dp(activity), 0)
            background = SurfaceStyle.rounded(activity, surface, border, 1f, radiusDp = 10f)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    saveApiKeyAndSearch()
                    true
                } else {
                    false
                }
            }
        }
        keyInputRow.addView(keyInput, LinearLayout.LayoutParams(0, 48.dp(activity), 1f))
        keyInputRow.addView(
            TextView(activity).apply {
                text = activity.getString(R.string.sgdb_key_save)
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(CrossworldsComponents.contrastTextOn(accent))
                gravity = Gravity.CENTER
                minHeight = 48.dp(activity)
                setPadding(14.dp(activity), 0, 14.dp(activity), 0)
                isClickable = true
                isFocusable = true
                background = SurfaceStyle.ripple(
                    activity,
                    accent,
                    pressed,
                    Color.TRANSPARENT,
                    radiusDp = 10f
                )
                setOnClickListener { saveApiKeyAndSearch() }
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(activity)).apply {
                marginStart = 8.dp(activity)
            }
        )
        keyEditorPanel.addView(keyInputRow)
        keyEditorPanel.addView(TextView(activity).apply {
            text = activity.getString(R.string.sgdb_key_help)
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(inkMuted)
            setPadding(2.dp(activity), 6.dp(activity), 2.dp(activity), 0)
        })
        card.addView(
            keyEditorPanel,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 10.dp(activity)
            }
        )

        // Search bar row
        val searchRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        searchInput = EditText(activity).apply {
            setText(initialQuery)
            hint = activity.getString(R.string.sgdb_search_hint)
            setHintTextColor(inkMuted)
            setTextColor(ink)
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            minimumHeight = 48.dp(activity)
            setPadding(14.dp(activity), 0, 14.dp(activity), 0)
            background = SurfaceStyle.rounded(activity, bg, border, 1f, radiusDp = 12f)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    runSearch(text.toString())
                    true
                } else {
                    false
                }
            }
        }
        searchRow.addView(searchInput, LinearLayout.LayoutParams(0, 48.dp(activity), 1f))
        searchRow.addView(
            TextView(activity).apply {
                text = activity.getString(R.string.sgdb_search_action)
                typeface = fonts.bodyBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(ink)
                gravity = Gravity.CENTER
                minHeight = 48.dp(activity)
                setPadding(16.dp(activity), 0, 16.dp(activity), 0)
                isClickable = true
                isFocusable = true
                background = SurfaceStyle.ripple(activity, surfaceRaised, pressed, border, radiusDp = 12f)
                setOnClickListener { runSearch(searchInput.text.toString()) }
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 48.dp(activity)).apply {
                marginStart = 8.dp(activity)
            }
        )
        card.addView(searchRow)

        // Tabs: Icons | Grids | Heroes
        val tabRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 10.dp(activity), 0, 8.dp(activity))
        }
        tabIconsBtn = buildTabButton(activity.getString(R.string.sgdb_tab_icons)) {
            if (currentTab != SgdbAssetType.ICON) {
                currentTab = SgdbAssetType.ICON
                updateTabs()
                selectedGameId?.let { loadAssets(it) }
            }
        }
        tabRow.addView(tabIconsBtn, LinearLayout.LayoutParams(0, 48.dp(activity), 1f))
        if (allowGrids) {
            val gBtn = buildTabButton(activity.getString(R.string.sgdb_tab_grids)) {
                if (currentTab != SgdbAssetType.GRID) {
                    currentTab = SgdbAssetType.GRID
                    updateTabs()
                    selectedGameId?.let { loadAssets(it) }
                }
            }
            tabGridsBtn = gBtn
            tabRow.addView(
                gBtn,
                LinearLayout.LayoutParams(0, 48.dp(activity), 1f).apply {
                    marginStart = 6.dp(activity)
                }
            )
        }
        tabHeroesBtn = buildTabButton(activity.getString(R.string.sgdb_tab_heroes)) {
            if (currentTab != SgdbAssetType.HERO) {
                currentTab = SgdbAssetType.HERO
                updateTabs()
                selectedGameId?.let { loadAssets(it) }
            }
        }
        tabRow.addView(
            tabHeroesBtn,
            LinearLayout.LayoutParams(0, 48.dp(activity), 1f).apply {
                marginStart = 6.dp(activity)
            }
        )
        card.addView(tabRow)

        gamesRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 2.dp(activity), 0, 8.dp(activity))
        }
        gamesScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(gamesRow)
        }
        card.addView(gamesScroll)

        val statusRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2.dp(activity), 2.dp(activity), 2.dp(activity), 10.dp(activity))
        }
        progressBar = ProgressBar(activity).apply {
            visibility = View.GONE
            indeterminateTintList = ColorStateList.valueOf(accent)
        }
        statusRow.addView(
            progressBar,
            LinearLayout.LayoutParams(18.dp(activity), 18.dp(activity)).apply {
                marginEnd = 8.dp(activity)
            }
        )
        statusLabel = TextView(activity).apply {
            typeface = fonts.bodyRegular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(inkSecondary)
        }
        statusRow.addView(statusLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(statusRow)

        resultsContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        card.addView(
            ScrollView(activity).apply {
                isVerticalScrollBarEnabled = false
                addView(resultsContainer)
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        val bottomRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8.dp(activity), 0, 0)
        }
        if (hasExistingGrid && allowGrids) {
            bottomRow.addView(smallTextAction(
                activity.getString(R.string.sgdb_clear_grid),
                ContextCompat.getColor(activity, R.color.cw_amber),
                pressed
            ) {
                onClearGrid()
                dlg.dismiss()
            })
        }
        if (hasExistingHero) {
            bottomRow.addView(smallTextAction(
                activity.getString(R.string.sgdb_clear_hero),
                ContextCompat.getColor(activity, R.color.cw_amber),
                pressed
            ) {
                onClearHero()
                dlg.dismiss()
            })
        }
        bottomRow.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        bottomRow.addView(TextView(activity).apply {
            text = activity.getString(R.string.sgdb_close)
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(ink)
            gravity = Gravity.CENTER
            minHeight = 48.dp(activity)
            setPadding(18.dp(activity), 0, 18.dp(activity), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(activity, surfaceRaised, pressed, border, radiusDp = 10f)
            setOnClickListener { dlg.dismiss() }
        })
        card.addView(bottomRow)

        outer.addView(
            card,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, maxCardHeight, Gravity.CENTER)
        )

        updateKeyUi()
        updateTabs()
        dlg.setContentView(outer)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()

        if (!apiKeyStore.hasSteamGridDbKey()) {
            setStatus(activity.getString(R.string.sgdb_missing_key), loading = false)
        } else if (initialQuery.isNotBlank()) {
            runSearch(initialQuery)
        }
    }

    private fun saveApiKeyAndSearch() {
        val raw = keyInput.text.toString().trim()
        if (raw.isEmpty()) {
            setStatus(activity.getString(R.string.sgdb_missing_key), loading = false)
            return
        }
        val saved = apiKeyStore.saveSteamGridDbKey(raw)
        if (!saved) {
            setStatus("Could not save API key on this device.", loading = false)
            return
        }
        keyInput.setText("")
        keyEditorExpanded = false
        updateKeyUi()
        Toast.makeText(activity, activity.getString(R.string.sgdb_key_saved_toast), Toast.LENGTH_SHORT).show()
        val query = searchInput.text.toString()
        if (query.isNotBlank()) {
            runSearch(query)
        }
    }

    private fun updateKeyUi() {
        val hasKey = apiKeyStore.hasSteamGridDbKey()
        keySummaryRow.visibility = if (hasKey && !keyEditorExpanded) View.VISIBLE else View.GONE
        keyEditorPanel.visibility = if (!hasKey || keyEditorExpanded) View.VISIBLE else View.GONE
    }

    private fun smallTextAction(label: String, color: Int, ripple: Int, onClick: () -> Unit): TextView =
        TextView(activity).apply {
            text = label
            typeface = fonts.bodyMedium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(color)
            gravity = Gravity.CENTER
            minHeight = 48.dp(activity)
            setPadding(10.dp(activity), 0, 10.dp(activity), 0)
            isClickable = true
            isFocusable = true
            background = SurfaceStyle.ripple(activity, Color.TRANSPARENT, ripple, Color.TRANSPARENT, radiusDp = 8f)
            setOnClickListener { onClick() }
        }

    private fun buildTabButton(label: String, onClick: () -> Unit): TextView =
        TextView(activity).apply {
            text = label
            typeface = fonts.bodyBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun updateTabs() {
        val accent = accentColor ?: ContextCompat.getColor(activity, R.color.cw_accent)
        val accentDim = CrossworldsComponents.accentTint(accent, 46)
        val surfaceRaised = ContextCompat.getColor(activity, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(activity, R.color.cw_border)
        val ink = ContextCompat.getColor(activity, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(activity, R.color.cw_ink_secondary)

        fun styleTab(btn: TextView, selected: Boolean) {
            btn.setTextColor(if (selected) ink else inkSecondary)
            btn.background = SurfaceStyle.rounded(
                activity,
                if (selected) accentDim else surfaceRaised,
                if (selected) accent else border,
                if (selected) 1.3f else 1f,
                radiusDp = 10f
            )
        }
        styleTab(tabIconsBtn, currentTab == SgdbAssetType.ICON)
        tabGridsBtn?.let { styleTab(it, currentTab == SgdbAssetType.GRID) }
        styleTab(tabHeroesBtn, currentTab == SgdbAssetType.HERO)
    }

    private fun runSearch(query: String) {
        val apiKey = apiKeyStore.getSteamGridDbKey()
        if (apiKey.isBlank()) {
            keyEditorExpanded = true
            updateKeyUi()
            setStatus(activity.getString(R.string.sgdb_missing_key), loading = false)
            return
        }
        val reqId = ++searchRequestSeq
        resultsContainer.removeAllViews()
        gamesRow.removeAllViews()
        gamesScroll.visibility = View.GONE
        selectedGameId = null
        setStatus(activity.getString(R.string.sgdb_searching), loading = true)

        executor.execute {
            val result = SteamGridDbClient.searchGames(apiKey, query)
            activity.runOnUiThread {
                if (!isAlive() || reqId != searchRequestSeq) return@runOnUiThread
                when (result) {
                    is SgdbResult.MissingApiKey -> {
                        keyEditorExpanded = true
                        updateKeyUi()
                        setStatus(activity.getString(R.string.sgdb_missing_key), false)
                    }
                    is SgdbResult.HttpError -> handleHttpError(result.code)
                    is SgdbResult.NetworkError -> setStatus(activity.getString(R.string.sgdb_error_network, result.message), false)
                    is SgdbResult.Success -> {
                        if (result.data.isEmpty()) {
                            setStatus(activity.getString(R.string.sgdb_no_games), false)
                        } else {
                            renderGameChips(result.data)
                            val first = result.data.first()
                            selectedGameId = first.id
                            highlightGameChip(first.id)
                            loadAssets(first.id)
                        }
                    }
                }
            }
        }
    }

    private fun renderGameChips(games: List<SgdbGame>) {
        gamesRow.removeAllViews()
        games.take(8).forEachIndexed { idx, game ->
            val chip = TextView(activity).apply {
                tag = game.id
                text = game.name
                typeface = fonts.bodyMedium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                gravity = Gravity.CENTER
                minHeight = 40.dp(activity)
                setPadding(12.dp(activity), 6.dp(activity), 12.dp(activity), 6.dp(activity))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedGameId = game.id
                    highlightGameChip(game.id)
                    loadAssets(game.id)
                }
            }
            gamesRow.addView(
                chip,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = 8.dp(activity)
                }
            )
        }
        gamesScroll.visibility = View.VISIBLE
    }

    private fun highlightGameChip(activeId: Int) {
        val accent = accentColor ?: ContextCompat.getColor(activity, R.color.cw_accent)
        val accentDim = CrossworldsComponents.accentTint(accent, 46)
        val surfaceRaised = ContextCompat.getColor(activity, R.color.cw_surface_raised)
        val border = ContextCompat.getColor(activity, R.color.cw_border)
        val ink = ContextCompat.getColor(activity, R.color.cw_ink)
        val inkSecondary = ContextCompat.getColor(activity, R.color.cw_ink_secondary)

        for (i in 0 until gamesRow.childCount) {
            val v = gamesRow.getChildAt(i) as? TextView ?: continue
            val active = (v.tag as? Int) == activeId
            v.setTextColor(if (active) ink else inkSecondary)
            v.background = SurfaceStyle.rounded(
                activity,
                if (active) accentDim else surfaceRaised,
                if (active) accent else border,
                1f,
                radiusDp = 10f
            )
        }
    }

    private fun loadAssets(gameId: Int) {
        val apiKey = apiKeyStore.getSteamGridDbKey()
        if (apiKey.isBlank()) {
            keyEditorExpanded = true
            updateKeyUi()
            setStatus(activity.getString(R.string.sgdb_missing_key), false)
            return
        }
        val reqId = ++searchRequestSeq
        val tab = currentTab
        resultsContainer.removeAllViews()
        setStatus(activity.getString(R.string.sgdb_loading_assets, tab.label), loading = true)

        executor.execute {
            val result = SteamGridDbClient.getAssets(apiKey, gameId, tab)
            activity.runOnUiThread {
                if (!isAlive() || reqId != searchRequestSeq) return@runOnUiThread
                when (result) {
                    is SgdbResult.MissingApiKey -> {
                        keyEditorExpanded = true
                        updateKeyUi()
                        setStatus(activity.getString(R.string.sgdb_missing_key), false)
                    }
                    is SgdbResult.HttpError -> handleHttpError(result.code)
                    is SgdbResult.NetworkError -> setStatus(activity.getString(R.string.sgdb_error_network, result.message), false)
                    is SgdbResult.Success -> {
                        if (result.data.isEmpty()) {
                            setStatus(activity.getString(R.string.sgdb_no_assets, tab.label), false)
                        } else {
                            setStatus("${result.data.size} ${tab.label} · tap one to apply", false)
                            renderAssetResults(result.data.take(18), tab, reqId)
                        }
                    }
                }
            }
        }
    }

    private fun handleHttpError(code: Int) {
        if (code == 401 || code == 403) {
            keyEditorExpanded = true
            updateKeyUi()
            setStatus(activity.getString(R.string.sgdb_key_invalid, code), loading = false)
        } else {
            setStatus(activity.getString(R.string.sgdb_error_http, code), loading = false)
        }
    }

    private fun renderAssetResults(assets: List<SgdbAsset>, tab: SgdbAssetType, reqId: Int) {
        val bg = ContextCompat.getColor(activity, R.color.cw_bg)
        val border = ContextCompat.getColor(activity, R.color.cw_border)
        val pressed = ContextCompat.getColor(activity, R.color.cw_surface_pressed)
        val inkSecondary = ContextCompat.getColor(activity, R.color.cw_ink_secondary)

        if (tab == SgdbAssetType.ICON) {
            assets.chunked(3).forEachIndexed { rowIdx, chunk ->
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                chunk.forEachIndexed { colIdx, asset ->
                    val tile = FrameLayout(activity).apply {
                        isClickable = true
                        isFocusable = true
                        background = SurfaceStyle.ripple(activity, bg, pressed, border, radiusDp = 12f)
                        clipToOutline = true
                        setOnClickListener { downloadAndApply(asset, tab) }
                    }
                    val img = ImageView(activity).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        val pad = 8.dp(activity)
                        setPadding(pad, pad, pad, pad)
                        contentDescription = "SteamGridDB icon ${asset.width}x${asset.height}"
                    }
                    tile.addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                    loadThumb(asset.thumbUrl, img, 256, reqId)

                    row.addView(
                        tile,
                        LinearLayout.LayoutParams(0, 92.dp(activity), 1f).apply {
                            if (colIdx > 0) marginStart = 8.dp(activity)
                        }
                    )
                }
                repeat(3 - chunk.size) {
                    row.addView(View(activity), LinearLayout.LayoutParams(0, 92.dp(activity), 1f).apply { marginStart = 8.dp(activity) })
                }
                resultsContainer.addView(
                    row,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        if (rowIdx > 0) topMargin = 8.dp(activity)
                    }
                )
            }
        } else if (tab == SgdbAssetType.GRID) {
            assets.chunked(2).forEachIndexed { rowIdx, chunk ->
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                chunk.forEachIndexed { colIdx, asset ->
                    val holder = FrameLayout(activity).apply {
                        isClickable = true
                        isFocusable = true
                        background = SurfaceStyle.ripple(activity, bg, pressed, border, radiusDp = 12f)
                        clipToOutline = true
                        setOnClickListener { downloadAndApply(asset, tab) }
                    }
                    val img = ImageView(activity).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        contentDescription = "SteamGridDB grid ${asset.width}x${asset.height}"
                    }
                    holder.addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                    if (asset.width > 0 && asset.height > 0) {
                        holder.addView(
                            TextView(activity).apply {
                                text = "${asset.width}×${asset.height}"
                                typeface = fonts.bodyMedium
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                                setTextColor(inkSecondary)
                                setPadding(6.dp(activity), 2.dp(activity), 6.dp(activity), 2.dp(activity))
                                background = SurfaceStyle.rounded(activity, 0xCC0E1015.toInt(), Color.TRANSPARENT, 0f, radiusDp = 6f)
                            },
                            FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.WRAP_CONTENT,
                                FrameLayout.LayoutParams.WRAP_CONTENT,
                                Gravity.BOTTOM or Gravity.END
                            ).apply {
                                rightMargin = 6.dp(activity)
                                bottomMargin = 6.dp(activity)
                            }
                        )
                    }
                    loadThumb(asset.thumbUrl, img, 512, reqId)

                    row.addView(
                        holder,
                        LinearLayout.LayoutParams(0, 210.dp(activity), 1f).apply {
                            if (colIdx > 0) marginStart = 8.dp(activity)
                        }
                    )
                }
                if (chunk.size == 1) {
                    row.addView(View(activity), LinearLayout.LayoutParams(0, 210.dp(activity), 1f).apply { marginStart = 8.dp(activity) })
                }
                resultsContainer.addView(
                    row,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        if (rowIdx > 0) topMargin = 8.dp(activity)
                    }
                )
            }
        } else {
            assets.forEachIndexed { idx, asset ->
                val holder = FrameLayout(activity).apply {
                    isClickable = true
                    isFocusable = true
                    background = SurfaceStyle.ripple(activity, bg, pressed, border, radiusDp = 12f)
                    clipToOutline = true
                    setOnClickListener { downloadAndApply(asset, tab) }
                }
                val img = ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = "SteamGridDB hero ${asset.width}x${asset.height}"
                }
                holder.addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

                if (asset.width > 0 && asset.height > 0) {
                    holder.addView(
                        TextView(activity).apply {
                            text = "${asset.width}×${asset.height}"
                            typeface = fonts.bodyMedium
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                            setTextColor(inkSecondary)
                            setPadding(7.dp(activity), 2.dp(activity), 7.dp(activity), 2.dp(activity))
                            background = SurfaceStyle.rounded(activity, 0xCC0E1015.toInt(), Color.TRANSPARENT, 0f, radiusDp = 6f)
                        },
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM or Gravity.END
                        ).apply {
                            rightMargin = 8.dp(activity)
                            bottomMargin = 8.dp(activity)
                        }
                    )
                }
                loadThumb(asset.thumbUrl, img, 640, reqId)

                resultsContainer.addView(
                    holder,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 110.dp(activity)).apply {
                        if (idx > 0) topMargin = 8.dp(activity)
                    }
                )
            }
        }
    }

    private fun loadThumb(url: String, imageView: ImageView, maxPx: Int, reqId: Int) {
        executor.execute {
            val bmp = SteamGridDbClient.downloadBitmap(url, maxPx)
            activity.runOnUiThread {
                if (isAlive() && reqId == searchRequestSeq && bmp != null) {
                    imageView.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun downloadAndApply(asset: SgdbAsset, tab: SgdbAssetType) {
        setStatus(activity.getString(R.string.sgdb_downloading), loading = true)
        executor.execute {
            val maxPx = if (tab == SgdbAssetType.ICON) 512 else 1024
            val fullCandidate = if (tab == SgdbAssetType.ICON) asset.thumbUrl.ifBlank { asset.url } else asset.url
            val bmp = SteamGridDbClient.downloadBitmap(fullCandidate, maxPx)
                ?: SteamGridDbClient.downloadBitmap(asset.thumbUrl, 512)

            val savedPath = bmp?.let {
                when (tab) {
                    SgdbAssetType.HERO -> iconStore.saveHeroBitmap(it, targetTag)
                    SgdbAssetType.GRID -> iconStore.saveGridBitmap(it, targetTag)
                    SgdbAssetType.ICON -> iconStore.saveSquareIconBitmap(it, targetTag)
                }
            }

            activity.runOnUiThread {
                if (!isAlive()) return@runOnUiThread
                if (savedPath == null) {
                    setStatus(activity.getString(R.string.sgdb_error_decode), loading = false)
                    Toast.makeText(activity, activity.getString(R.string.sgdb_error_decode), Toast.LENGTH_SHORT).show()
                } else {
                    when (tab) {
                        SgdbAssetType.HERO -> onHeroSelected(savedPath)
                        SgdbAssetType.GRID -> onGridSelected(savedPath)
                        SgdbAssetType.ICON -> onIconSelected(savedPath)
                    }
                    dialog?.dismiss()
                }
            }
        }
    }

    private fun setStatus(text: String, loading: Boolean) {
        statusLabel.text = text
        progressBar.visibility = if (loading) View.VISIBLE else View.GONE
    }

    private fun isAlive(): Boolean =
        dialog?.isShowing == true && !activity.isFinishing && !activity.isDestroyed
}
