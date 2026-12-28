package com.example.ime

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputMethodManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.InkwellApplication
import com.example.MainActivity
import com.example.R
import com.example.data.ai.GrammarIssue
import com.example.data.ai.GrammarTextApplier
import com.example.data.ai.PredictionLexicon
import com.example.data.ai.WritingLanguage
import com.example.data.ai.WritingTone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val TAG = "InkwellKeyboard"
private const val AUTO_CHECK_DEBOUNCE_MS = 1800L

private data class KeyboardPalette(
    val trayBg: Int,
    val keyBg: Int,
    val keyBorder: Int,
    val keySpecialBg: Int,
    val accentBg: Int,
    val activePillBg: Int,
    val activePillStroke: Int,
    val activePillText: Int,
    val chipBg: Int,
    val chipStroke: Int,
    val textPrimary: Int,
    val textMuted: Int,
    val ripple: Int,
    val previewBg: Int
)

class InkwellKeyboardService : InputMethodService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repeatHandler = Handler(Looper.getMainLooper())
    private var deleteRepeatRunnable: Runnable? = null

    private var hapticsEnabled = true
    private var autoCheckEnabled = true
    private var showNumberRow = false
    private var predictionsEnabled = true
    private var selectedTone = WritingTone.STANDARD
    private var selectedLanguage = WritingLanguage.AUTO
    private var personalWords: List<String> = emptyList()
    private var ignoredWords: Set<String> = emptySet()

    private var isShiftOn = false
    private var isCapsLock = false
    private var isSymbolMode = false
    private var lastShiftTapTime = 0L

    private var pendingIssues: List<GrammarIssue> = emptyList()
    private var lastAutoCheckedSnapshot = ""
    private var checkJob: Job? = null
    private var autoCheckJob: Job? = null
    private var polishJob: Job? = null
    private var activePopup: PopupWindow? = null

    private var lastSeenClipText: String = ""

    private lateinit var palette: KeyboardPalette
    private lateinit var rootContainer: LinearLayout
    private lateinit var polishBanner: LinearLayout
    private lateinit var polishPreviewText: TextView
    private lateinit var keysContainer: LinearLayout
    private lateinit var toolbarScrollContent: LinearLayout
    private lateinit var checkButton: TextView
    private lateinit var polishButton: TextView
    private lateinit var toolbarSpinner: ProgressBar
    private lateinit var toneButton: TextView
    private lateinit var langButton: TextView

    private val repository by lazy { (application as InkwellApplication).repository }

    private val longPressVariants = mapOf(
        "a" to listOf("á", "à", "â", "ä", "ã", "å"),
        "e" to listOf("é", "è", "ê", "ë"),
        "i" to listOf("í", "ì", "î", "ï"),
        "o" to listOf("ó", "ò", "ô", "ö", "õ"),
        "u" to listOf("ú", "ù", "û", "ü"),
        "c" to listOf("ç", "ć"),
        "n" to listOf("ñ"),
        "s" to listOf("ß", "ś"),
        "." to listOf("…", "?", "!", "—", "¿", "¡"),
        "," to listOf(";", ":", "'", "\"")
    )

    override fun onCreate() {
        super.onCreate()
        palette = resolvePalette()
        serviceScope.launch {
            repository.preferences.collectLatest { prefs ->
                val needsKeyRedraw = showNumberRow != prefs.keyboardShowNumberRow
                hapticsEnabled = prefs.keyboardHaptics
                autoCheckEnabled = prefs.autoCheckKeyboard
                showNumberRow = prefs.keyboardShowNumberRow
                predictionsEnabled = prefs.keyboardPredictionsEnabled
                if (pendingIssues.isEmpty()) {
                    selectedTone = prefs.defaultTone
                    selectedLanguage = prefs.defaultLanguage
                    if (::toneButton.isInitialized) toneButton.text = toneShortLabel(selectedTone)
                    if (::langButton.isInitialized) langButton.text = selectedLanguage.shortLabel
                }
                if (needsKeyRedraw && ::keysContainer.isInitialized) {
                    renderKeyRows()
                }
            }
        }
        serviceScope.launch {
            repository.dictionaryWords.collectLatest { words ->
                personalWords = words
                ignoredWords = words.map { it.lowercase() }.toSet()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        palette = resolvePalette()
        if (::rootContainer.isInitialized) {
            rootContainer.setBackgroundColor(palette.trayBg)
            renderKeyRows()
            refreshIdleOrPredictionBar()
        }
    }

    override fun onCreateInputView(): View {
        palette = resolvePalette()

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.trayBg)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(4), dp(6), dp(4), dp(8))
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val navInsets = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            view.setPadding(dp(4), dp(6), dp(4), maxOf(dp(8), navInsets.bottom + dp(6)))
            insets
        }

        rootContainer.addView(buildPolishPreviewBanner())
        rootContainer.addView(buildGrammarToolbar())

        keysContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        rootContainer.addView(keysContainer)

        renderKeyRows()
        refreshIdleOrPredictionBar()
        return rootContainer
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        dismissPopup()
        pendingIssues = emptyList()
        lastAutoCheckedSnapshot = ""
        checkJob?.cancel()
        autoCheckJob?.cancel()
        polishJob?.cancel()
        hidePolishBanner()
        setCheckingState(false)
        refreshIdleOrPredictionBar()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        dismissPopup()
        stopDeleteRepeat()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        dismissPopup()
        stopDeleteRepeat()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun resolvePalette(): KeyboardPalette {
        val isDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return if (isDark) {
            KeyboardPalette(
                trayBg = Color.parseColor("#161C20"),
                keyBg = Color.parseColor("#242D35"),
                keyBorder = Color.parseColor("#313D48"),
                keySpecialBg = Color.parseColor("#1D252B"),
                accentBg = Color.parseColor("#0E7A5F"),
                activePillBg = Color.parseColor("#123F33"),
                activePillStroke = Color.parseColor("#2C7863"),
                activePillText = Color.parseColor("#BEEEDF"),
                chipBg = Color.parseColor("#202830"),
                chipStroke = Color.parseColor("#37434D"),
                textPrimary = Color.parseColor("#ECEAE4"),
                textMuted = Color.parseColor("#9AA5B1"),
                ripple = Color.parseColor("#3356D4A9"),
                previewBg = Color.parseColor("#1D252B")
            )
        } else {
            KeyboardPalette(
                trayBg = Color.parseColor("#F2EFE9"),
                keyBg = Color.parseColor("#FFFFFF"),
                keyBorder = Color.parseColor("#E2DDD3"),
                keySpecialBg = Color.parseColor("#E6E1D6"),
                accentBg = Color.parseColor("#0E7A5F"),
                activePillBg = Color.parseColor("#D6EFE7"),
                activePillStroke = Color.parseColor("#A7D8C9"),
                activePillText = Color.parseColor("#053D2F"),
                chipBg = Color.parseColor("#FAF8F4"),
                chipStroke = Color.parseColor("#D9D3C7"),
                textPrimary = Color.parseColor("#1A1F24"),
                textMuted = Color.parseColor("#5A6470"),
                ripple = Color.parseColor("#220E7A5F"),
                previewBg = Color.parseColor("#FFFFFF")
            )
        }
    }

    private fun makeRoundedBg(fill: Int, radiusDp: Float, strokeColor: Int = Color.TRANSPARENT, strokeDp: Int = 0): RippleDrawable {
        val shape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            setColor(fill)
            if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
        }
        return RippleDrawable(ColorStateList.valueOf(palette.ripple), shape, null)
    }

    private fun buildPolishPreviewBanner(): View {
        polishBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = makeRoundedBg(palette.previewBg, 14f, palette.activePillStroke, 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(4), 0, dp(4), dp(6))
            }
        }

        val header = TextView(this).apply {
            text = "POLISHED PREVIEW"
            setTextColor(palette.activePillText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
        }
        polishBanner.addView(header)

        polishPreviewText = TextView(this).apply {
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, dp(8))
        }
        polishBanner.addView(polishPreviewText)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }

        val retryBtn = buildCompactActionChip("Retry", highlight = false) {
            runPolishPreview()
        }
        val dismissBtn = buildCompactActionChip("Dismiss", highlight = false) {
            hidePolishBanner()
        }
        val replaceBtn = buildCompactActionChip("Replace", highlight = true) {
            val polished = polishPreviewText.text?.toString().orEmpty()
            if (polished.isNotBlank()) {
                replaceEntireFieldText(polished)
                lastAutoCheckedSnapshot = polished
            }
            hidePolishBanner()
            refreshIdleOrPredictionBar()
        }
        actions.addView(retryBtn)
        actions.addView(dismissBtn)
        actions.addView(replaceBtn)
        polishBanner.addView(actions)

        return polishBanner
    }

    private fun buildCompactActionChip(label: String, highlight: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(if (highlight) Color.WHITE else palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = if (highlight) {
                makeRoundedBg(palette.accentBg, 14f)
            } else {
                makeRoundedBg(palette.chipBg, 14f, palette.chipStroke, 1)
            }
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(32)
            ).apply { marginStart = dp(6) }
            setOnClickListener {
                performTapHaptic(it)
                onClick()
            }
        }
    }

    private fun hidePolishBanner() {
        if (::polishBanner.isInitialized) {
            polishBanner.visibility = View.GONE
            polishPreviewText.text = ""
        }
    }

    private fun buildGrammarToolbar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(46)
            )
            setPadding(dp(2), 0, dp(2), 0)
        }

        checkButton = TextView(this).apply {
            text = getString(R.string.kb_check)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = makeRoundedBg(palette.accentBg, 16f)
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply { marginEnd = dp(4) }
            setOnClickListener {
                performTapHaptic(it)
                runAiGrammarCheck(isAuto = false)
            }
        }
        bar.addView(checkButton)

        polishButton = TextView(this).apply {
            text = getString(R.string.kb_polish)
            setTextColor(palette.activePillText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = makeRoundedBg(palette.activePillBg, 16f, palette.activePillStroke, 1)
            setPadding(dp(9), 0, dp(9), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply { marginEnd = dp(4) }
            setOnClickListener {
                performTapHaptic(it)
                runPolishPreview()
            }
        }
        bar.addView(polishButton)

        toolbarSpinner = ProgressBar(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                marginEnd = dp(4)
            }
        }
        bar.addView(toolbarSpinner)

        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
        }
        toolbarScrollContent = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        scroll.addView(toolbarScrollContent)
        bar.addView(scroll)

        langButton = TextView(this).apply {
            text = selectedLanguage.shortLabel
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = makeRoundedBg(palette.chipBg, 16f, palette.chipStroke, 1)
            setPadding(dp(7), 0, dp(7), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply { marginStart = dp(4) }
            contentDescription = "Cycle language"
            setOnClickListener {
                performTapHaptic(it)
                cycleLanguage()
            }
        }
        bar.addView(langButton)

        toneButton = TextView(this).apply {
            text = toneShortLabel(selectedTone)
            setTextColor(palette.activePillText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = makeRoundedBg(palette.chipBg, 16f, palette.chipStroke, 1)
            setPadding(dp(7), 0, dp(7), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply { marginStart = dp(3) }
            contentDescription = "Cycle writing tone"
            setOnClickListener {
                performTapHaptic(it)
                cycleTone()
            }
        }
        bar.addView(toneButton)

        val studioButton = TextView(this).apply {
            text = "✎"
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            background = makeRoundedBg(palette.chipBg, 16f, palette.chipStroke, 1)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginStart = dp(3) }
            contentDescription = getString(R.string.kb_open_app)
            setOnClickListener {
                performTapHaptic(it)
                openStudioWithCurrentText()
            }
        }
        bar.addView(studioButton)

        return bar
    }

    private fun cycleLanguage() {
        val values = listOf(
            WritingLanguage.AUTO,
            WritingLanguage.EN,
            WritingLanguage.ES,
            WritingLanguage.FR,
            WritingLanguage.DE,
            WritingLanguage.IT,
            WritingLanguage.PT
        )
        val next = (values.indexOf(selectedLanguage) + 1) % values.size
        selectedLanguage = values[next]
        langButton.text = selectedLanguage.shortLabel
        showToolbarMessage("Lang: ${selectedLanguage.displayName}")
    }

    private fun cycleTone() {
        val values = listOf(
            WritingTone.STANDARD,
            WritingTone.PROFESSIONAL,
            WritingTone.FRIENDLY,
            WritingTone.CONCISE
        )
        val nextIdx = (values.indexOf(selectedTone) + 1) % values.size
        selectedTone = values[nextIdx]
        toneButton.text = toneShortLabel(selectedTone)
        showToolbarMessage("Tone: ${selectedTone.displayName}")
    }

    private fun toneShortLabel(tone: WritingTone): String = when (tone) {
        WritingTone.STANDARD -> "Std"
        WritingTone.PROFESSIONAL -> "Pro"
        WritingTone.FRIENDLY -> "Fri"
        WritingTone.CONCISE -> "Con"
        WritingTone.FORMAL -> "Frm"
        WritingTone.CONFIDENT -> "Cnf"
    }

    private fun openStudioWithCurrentText() {
        val currentText = readCurrentFieldText()
        val intent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, currentText)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
    }

    private fun setCheckingState(loading: Boolean) {
        if (!::toolbarSpinner.isInitialized || !::checkButton.isInitialized) return
        toolbarSpinner.visibility = if (loading) View.VISIBLE else View.GONE
        checkButton.isEnabled = !loading
        polishButton.isEnabled = !loading
    }

    private fun scheduleAutoCheckIfEnabled() {
        if (!autoCheckEnabled) return
        autoCheckJob?.cancel()
        autoCheckJob = serviceScope.launch {
            delay(AUTO_CHECK_DEBOUNCE_MS)
            val current = readCurrentFieldText().trim()
            if (current.length >= 16 && current != lastAutoCheckedSnapshot && pendingIssues.isEmpty()) {
                runAiGrammarCheck(isAuto = true)
            }
        }
    }

    private fun runAiGrammarCheck(isAuto: Boolean) {
        val text = readCurrentFieldText().trim()
        if (text.length < 3) {
            if (!isAuto) showToolbarMessage(getString(R.string.kb_type_prompt))
            return
        }

        checkJob?.cancel()
        setCheckingState(true)
        if (!isAuto) toolbarScrollContent.removeAllViews()

        checkJob = serviceScope.launch {
            try {
                val result = repository.quickCheck(text, selectedTone, selectedLanguage)
                lastAutoCheckedSnapshot = text
                pendingIssues = result.issues
                renderIssueChips()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Keyboard AI check failed", e)
                if (!isAuto) {
                    val msg = e.localizedMessage?.take(34) ?: "Check failed"
                    showToolbarMessage("⚠ $msg")
                }
            } finally {
                setCheckingState(false)
            }
        }
    }

    private fun runPolishPreview() {
        val text = readCurrentFieldText().trim()
        if (text.length < 3) {
            showToolbarMessage(getString(R.string.kb_type_prompt))
            return
        }
        polishJob?.cancel()
        setCheckingState(true)
        polishBanner.visibility = View.VISIBLE
        polishPreviewText.text = "Polishing…"
        polishJob = serviceScope.launch {
            try {
                val polished = repository.polishForKeyboard(text, selectedTone, selectedLanguage)
                polishPreviewText.text = polished
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Keyboard polish failed", e)
                polishPreviewText.text = "Couldn't polish: ${e.localizedMessage?.take(60) ?: "Try again."}"
            } finally {
                setCheckingState(false)
            }
        }
    }

    private fun renderIssueChips() {
        toolbarScrollContent.removeAllViews()
        if (pendingIssues.isEmpty()) {
            val clean = buildSuggestionPill("✓ ${getString(R.string.kb_clean)}", highlight = true) {
                refreshIdleOrPredictionBar()
            }
            toolbarScrollContent.addView(clean)
            return
        }

        if (pendingIssues.size > 1) {
            val applyAll = buildSuggestionPill(
                "${getString(R.string.kb_apply_all)} all (${pendingIssues.size})",
                highlight = true
            ) {
                applyAllPendingIssues()
            }
            toolbarScrollContent.addView(applyAll)
        }

        pendingIssues.forEach { issue ->
            val label = "${issue.original} → ${issue.replacement}"
            val chip = buildSuggestionPill(label, highlight = pendingIssues.size == 1) {
                applySingleIssue(issue)
            }
            toolbarScrollContent.addView(chip)
        }
    }

    private fun readNewClipboardSnippet(): String? {
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
            val clip = cm.primaryClip ?: return null
            if (clip.itemCount == 0) return null
            val text = clip.getItemAt(0).coerceToText(this)?.toString()?.trim().orEmpty()
            if (text.length in 4..240 && text != lastSeenClipText) text else null
        } catch (_: Exception) {
            null
        }
    }

    private fun refreshIdleOrPredictionBar() {
        if (!::toolbarScrollContent.isInitialized || pendingIssues.isNotEmpty()) return
        toolbarScrollContent.removeAllViews()

        val before = currentInputConnection?.getTextBeforeCursor(80, 0)?.toString().orEmpty()
        if (predictionsEnabled && before.isNotBlank()) {
            val candidates = PredictionLexicon.suggest(before, ignoredWords, personalWords, maxCount = 3)
            if (candidates.isNotEmpty()) {
                candidates.forEachIndexed { idx, candidate ->
                    val highlight = candidate is PredictionLexicon.Candidate.TypoFix || idx == 0
                    val chip = buildSuggestionPill(candidate.label, highlight = highlight) {
                        applyCandidate(candidate)
                    }
                    toolbarScrollContent.addView(chip)
                }
                return
            }
        }

        val clipSnippet = readNewClipboardSnippet()
        if (clipSnippet != null) {
            val preview = clipSnippet.take(18) + if (clipSnippet.length > 18) "…" else ""
            val clipChip = buildSuggestionPill("📋 Check: $preview", highlight = false) {
                lastSeenClipText = clipSnippet
                replaceEntireFieldText(clipSnippet)
                runAiGrammarCheck(isAuto = false)
            }
            toolbarScrollContent.addView(clipChip)
            return
        }

        toolbarScrollContent.addView(buildMutedLabel(getString(R.string.kb_type_prompt)))
    }

    private fun applyCandidate(candidate: PredictionLexicon.Candidate) {
        val ic = currentInputConnection ?: return
        when (candidate) {
            is PredictionLexicon.Candidate.TypoFix -> replaceLastWord(candidate.typo, candidate.correction)
            is PredictionLexicon.Candidate.Completion -> {
                ic.beginBatchEdit()
                try {
                    ic.deleteSurroundingText(candidate.prefix.length, 0)
                    ic.commitText("${candidate.word} ", 1)
                } finally {
                    ic.endBatchEdit()
                }
                refreshIdleOrPredictionBar()
            }
            is PredictionLexicon.Candidate.NextWord -> {
                ic.commitText("${candidate.word} ", 1)
                refreshIdleOrPredictionBar()
            }
        }
        scheduleAutoCheckIfEnabled()
    }

    private fun showToolbarMessage(message: String) {
        toolbarScrollContent.removeAllViews()
        toolbarScrollContent.addView(buildMutedLabel(message))
    }

    private fun buildMutedLabel(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(palette.textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(6), 0, dp(6), 0)
        }
    }

    private fun buildSuggestionPill(
        label: String,
        highlight: Boolean,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(if (highlight) palette.activePillText else palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = if (highlight) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            gravity = Gravity.CENTER
            background = if (highlight) {
                makeRoundedBg(palette.activePillBg, 16f, palette.activePillStroke, 1)
            } else {
                makeRoundedBg(palette.chipBg, 16f, palette.chipStroke, 1)
            }
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(11), 0, dp(11), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply { marginEnd = dp(5) }
            setOnClickListener {
                performTapHaptic(it)
                onClick()
            }
        }
    }

    private fun readCurrentFieldText(): String {
        val ic = currentInputConnection ?: return ""
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)?.text
        if (!extracted.isNullOrEmpty()) return extracted.toString()
        val before = ic.getTextBeforeCursor(2000, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(2000, 0)?.toString().orEmpty()
        return before + after
    }

    private fun replaceEntireFieldText(newText: String) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        try {
            val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
            if (extracted != null) {
                ic.setSelection(0, extracted.text.length)
                ic.commitText(newText, 1)
            } else {
                val beforeLen = ic.getTextBeforeCursor(2000, 0)?.length ?: 0
                val afterLen = ic.getTextAfterCursor(2000, 0)?.length ?: 0
                ic.deleteSurroundingText(beforeLen, afterLen)
                ic.commitText(newText, 1)
            }
        } finally {
            ic.endBatchEdit()
        }
    }

    private fun applySingleIssue(issue: GrammarIssue) {
        val current = readCurrentFieldText()
        val updated = GrammarTextApplier.applyIssue(current, issue)
        if (updated != current) {
            replaceEntireFieldText(updated)
            val remaining = pendingIssues.filterNot { it.id == issue.id }
            pendingIssues = GrammarTextApplier.recalculateIndices(updated, remaining)
            lastAutoCheckedSnapshot = updated
            renderIssueChips()
        }
    }

    private fun applyAllPendingIssues() {
        val current = readCurrentFieldText()
        val updated = GrammarTextApplier.applyAll(current, pendingIssues)
        if (updated != current) {
            replaceEntireFieldText(updated)
            pendingIssues = emptyList()
            lastAutoCheckedSnapshot = updated
            renderIssueChips()
        }
    }

    private fun replaceLastWord(typo: String, correction: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(typo.length + 4, 0)?.toString() ?: return
        val trimmedLen = before.length - before.trimEnd().length
        val tokenStart = before.length - trimmedLen - typo.length
        if (tokenStart >= 0 && before.substring(tokenStart, tokenStart + typo.length) == typo) {
            val trailing = before.substring(tokenStart + typo.length)
            ic.beginBatchEdit()
            try {
                ic.deleteSurroundingText(typo.length + trailing.length, 0)
                ic.commitText(correction + trailing, 1)
            } finally {
                ic.endBatchEdit()
            }
            refreshIdleOrPredictionBar()
        }
    }

    private fun renderKeyRows() {
        keysContainer.removeAllViews()
        if (!isSymbolMode) {
            if (showNumberRow) {
                val nums = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
                keysContainer.addView(buildCharRow(nums, sidePadDp = 0, heightDp = 38))
            }
            val upper = isShiftOn || isCapsLock
            val row1 = listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p")
                .map { if (upper) it.uppercase() else it }
            val row2 = listOf("a", "s", "d", "f", "g", "h", "j", "k", "l")
                .map { if (upper) it.uppercase() else it }
            val row3 = listOf("z", "x", "c", "v", "b", "n", "m")
                .map { if (upper) it.uppercase() else it }

            keysContainer.addView(buildCharRow(row1, sidePadDp = 0))
            keysContainer.addView(buildCharRow(row2, sidePadDp = 16))
            keysContainer.addView(buildRow3WithShiftAndBackspace(row3))
            keysContainer.addView(buildBottomRow())
        } else {
            val row1 = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
            val row2 = listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/")
            val row3 = listOf("*", "\"", "'", ":", ";", "!", "?")

            keysContainer.addView(buildCharRow(row1, sidePadDp = 0))
            keysContainer.addView(buildCharRow(row2, sidePadDp = 0))
            keysContainer.addView(buildRow3WithShiftAndBackspace(row3))
            keysContainer.addView(buildBottomRow())
        }
    }

    private fun buildCharRow(keys: List<String>, sidePadDp: Int, heightDp: Int = 46): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(heightDp)
            ).apply { bottomMargin = dp(5) }
            setPadding(dp(sidePadDp), 0, dp(sidePadDp), 0)
        }
        keys.forEach { key ->
            val variants = longPressVariants[key.lowercase()]?.map { v ->
                if (key.first().isUpperCase()) v.uppercase() else v
            }
            val btn = buildKeyButton(key, weight = 1f, isSpecial = false) {
                commitCharacter(key)
            }
            if (!variants.isNullOrEmpty()) {
                btn.setOnLongClickListener { anchor ->
                    performTapHaptic(anchor)
                    showLongPressPopup(anchor, variants)
                    true
                }
            }
            row.addView(btn)
        }
        return row
    }

    private fun showLongPressPopup(anchor: View, variants: List<String>) {
        dismissPopup()
        val popupContent = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = makeRoundedBg(palette.previewBg, 14f, palette.chipStroke, 1)
            setPadding(dp(6), dp(4), dp(6), dp(4))
            elevation = dp(8).toFloat()
        }
        variants.forEach { ch ->
            val tv = TextView(this).apply {
                text = ch
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                gravity = Gravity.CENTER
                background = makeRoundedBg(palette.keyBg, 8f)
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(40)).apply {
                    marginStart = dp(2)
                    marginEnd = dp(2)
                }
                setOnClickListener {
                    performTapHaptic(it)
                    commitCharacter(ch)
                    dismissPopup()
                }
            }
            popupContent.addView(tv)
        }
        popupContent.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popup = PopupWindow(
            popupContent,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            false
        ).apply {
            isOutsideTouchable = true
            elevation = dp(10).toFloat()
        }
        val xOff = -(popupContent.measuredWidth - anchor.width) / 2
        val yOff = -(anchor.height + popupContent.measuredHeight + dp(6))
        popup.showAsDropDown(anchor, xOff, yOff)
        activePopup = popup
    }

    private fun dismissPopup() {
        activePopup?.dismiss()
        activePopup = null
    }

    private fun buildRow3WithShiftAndBackspace(keys: List<String>): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(46)
            ).apply { bottomMargin = dp(5) }
        }

        val shiftLabel = when {
            isSymbolMode -> "=~"
            isCapsLock -> "⇪"
            isShiftOn -> "⬆"
            else -> "⇧"
        }
        val shiftBtn = buildKeyButton(
            label = shiftLabel,
            weight = 1.45f,
            isSpecial = true,
            isActive = isShiftOn || isCapsLock
        ) {
            if (!isSymbolMode) handleShiftTap() else commitCharacter("~")
        }
        row.addView(shiftBtn)

        keys.forEach { key ->
            val variants = longPressVariants[key.lowercase()]?.map { v ->
                if (key.first().isUpperCase()) v.uppercase() else v
            }
            val btn = buildKeyButton(key, weight = 1f, isSpecial = false) {
                commitCharacter(key)
            }
            if (!variants.isNullOrEmpty()) {
                btn.setOnLongClickListener { anchor ->
                    performTapHaptic(anchor)
                    showLongPressPopup(anchor, variants)
                    true
                }
            }
            row.addView(btn)
        }

        val backspaceBtn = buildKeyButton(
            label = "⌫",
            weight = 1.45f,
            isSpecial = true
        ) { deleteOneChar() }.apply {
            contentDescription = getString(R.string.kb_backspace)
            setOnTouchListener { view, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        performTapHaptic(view)
                        view.isPressed = true
                        deleteOneChar()
                        startDeleteRepeat()
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        view.isPressed = false
                        stopDeleteRepeat()
                        true
                    }
                    else -> false
                }
            }
        }
        row.addView(backspaceBtn)
        return row
    }

    private fun buildBottomRow(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(46)
            )
        }

        row.addView(
            buildKeyButton(
                label = if (isSymbolMode) "ABC" else "?123",
                weight = 1.4f,
                isSpecial = true
            ) {
                isSymbolMode = !isSymbolMode
                renderKeyRows()
            }
        )

        row.addView(
            buildKeyButton(label = ",", weight = 0.9f, isSpecial = true) {
                commitCharacter(",")
            }.apply {
                setOnLongClickListener { anchor ->
                    performTapHaptic(anchor)
                    showLongPressPopup(anchor, longPressVariants[","].orEmpty())
                    true
                }
            }
        )

        row.addView(
            buildKeyButton(label = "🌐", weight = 0.9f, isSpecial = true) {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }.apply { contentDescription = getString(R.string.kb_switch_ime) }
        )

        row.addView(
            buildKeyButton(
                label = if (selectedLanguage == WritingLanguage.AUTO) {
                    getString(R.string.kb_space)
                } else {
                    selectedLanguage.displayName
                },
                weight = 3.8f,
                isSpecial = false
            ) {
                commitCharacter(" ")
            }
        )

        row.addView(
            buildKeyButton(label = ".", weight = 0.9f, isSpecial = true) {
                commitCharacter(".")
            }.apply {
                setOnLongClickListener { anchor ->
                    performTapHaptic(anchor)
                    showLongPressPopup(anchor, longPressVariants["."].orEmpty())
                    true
                }
            }
        )

        row.addView(
            buildKeyButton(
                label = "↵",
                weight = 1.5f,
                isSpecial = false,
                isAccent = true
            ) {
                performEnterKey()
            }.apply { contentDescription = getString(R.string.kb_enter) }
        )

        return row
    }

    private fun buildKeyButton(
        label: String,
        weight: Float,
        isSpecial: Boolean,
        isActive: Boolean = false,
        isAccent: Boolean = false,
        onClick: () -> Unit
    ): TextView {
        val bg = when {
            isAccent -> makeRoundedBg(palette.accentBg, 8f)
            isActive -> makeRoundedBg(palette.activePillBg, 8f, palette.activePillStroke, 1)
            isSpecial -> makeRoundedBg(palette.keySpecialBg, 8f)
            else -> makeRoundedBg(palette.keyBg, 8f, palette.keyBorder, 1)
        }
        val textColor = when {
            isAccent -> Color.WHITE
            isActive -> palette.activePillText
            else -> palette.textPrimary
        }

        return TextView(this).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (label.length > 2) 12.5f else 18f)
            typeface = if (isAccent || isActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            gravity = Gravity.CENTER
            background = bg
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            }
            setOnClickListener {
                performTapHaptic(it)
                onClick()
            }
        }
    }

    private fun handleShiftTap() {
        val now = System.currentTimeMillis()
        if (now - lastShiftTapTime < 320L) {
            isCapsLock = !isCapsLock
            isShiftOn = isCapsLock
        } else {
            if (isCapsLock) {
                isCapsLock = false
                isShiftOn = false
            } else {
                isShiftOn = !isShiftOn
            }
        }
        lastShiftTapTime = now
        renderKeyRows()
    }

    private fun commitCharacter(ch: String) {
        val ic = currentInputConnection ?: return
        ic.commitText(ch, 1)
        if (pendingIssues.isNotEmpty()) {
            pendingIssues = emptyList()
        }
        refreshIdleOrPredictionBar()
        if (ch == " " || ch == "." || ch == "!" || ch == "?") {
            scheduleAutoCheckIfEnabled()
        }
        if (!isCapsLock && isShiftOn && ch.length == 1 && ch[0].isLetter()) {
            isShiftOn = false
            renderKeyRows()
        }
    }

    private fun deleteOneChar() {
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
        if (pendingIssues.isNotEmpty()) {
            pendingIssues = emptyList()
        }
        refreshIdleOrPredictionBar()
    }

    private fun startDeleteRepeat() {
        stopDeleteRepeat()
        val runnable = object : Runnable {
            override fun run() {
                deleteOneChar()
                repeatHandler.postDelayed(this, 65L)
            }
        }
        deleteRepeatRunnable = runnable
        repeatHandler.postDelayed(runnable, 420L)
    }

    private fun stopDeleteRepeat() {
        deleteRepeatRunnable?.let { repeatHandler.removeCallbacks(it) }
        deleteRepeatRunnable = null
    }

    private fun performEnterKey() {
        val ic = currentInputConnection ?: return
        val imeAction = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
            ?: EditorInfo.IME_ACTION_NONE
        when (imeAction) {
            EditorInfo.IME_ACTION_SEND,
            EditorInfo.IME_ACTION_SEARCH,
            EditorInfo.IME_ACTION_GO,
            EditorInfo.IME_ACTION_DONE,
            EditorInfo.IME_ACTION_NEXT -> ic.performEditorAction(imeAction)
            else -> ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        }
    }

    private fun performTapHaptic(view: View) {
        if (hapticsEnabled) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()
}
