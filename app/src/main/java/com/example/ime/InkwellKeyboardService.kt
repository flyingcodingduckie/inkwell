package com.example.ime

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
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
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.InkwellApplication
import com.example.MainActivity
import com.example.R
import com.example.data.ai.GrammarIssue
import com.example.data.ai.GrammarTextApplier
import com.example.data.ai.QuickSpellHelper
import com.example.data.ai.WritingTone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val TAG = "InkwellKeyboard"

class InkwellKeyboardService : InputMethodService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repeatHandler = Handler(Looper.getMainLooper())
    private var deleteRepeatRunnable: Runnable? = null

    private var hapticsEnabled = true
    private var selectedTone = WritingTone.STANDARD
    private var ignoredWords: Set<String> = emptySet()

    private var isShiftOn = false
    private var isCapsLock = false
    private var isSymbolMode = false
    private var lastShiftTapTime = 0L

    private var pendingIssues: List<GrammarIssue> = emptyList()
    private var lastCheckedText: String = ""
    private var checkJob: Job? = null

    private lateinit var rootContainer: LinearLayout
    private lateinit var keysContainer: LinearLayout
    private lateinit var toolbarScrollContent: LinearLayout
    private lateinit var checkButton: TextView
    private lateinit var toolbarSpinner: ProgressBar
    private lateinit var toneButton: TextView

    private val repository by lazy { (application as InkwellApplication).repository }

    override fun onCreate() {
        super.onCreate()
        serviceScope.launch {
            repository.preferences.collectLatest { prefs ->
                hapticsEnabled = prefs.keyboardHaptics
                if (pendingIssues.isEmpty()) {
                    selectedTone = prefs.defaultTone
                    if (::toneButton.isInitialized) {
                        toneButton.text = toneShortLabel(selectedTone)
                    }
                }
            }
        }
        serviceScope.launch {
            repository.dictionaryWords.collectLatest { words ->
                ignoredWords = words.map { it.lowercase() }.toSet()
            }
        }
    }

    override fun onCreateInputView(): View {
        val trayColor = Color.parseColor("#F2EFE9")

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(trayColor)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(4), dp(6), dp(4), dp(8))
        }

        // Respect navigation bar / gesture pill insets at the bottom.
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val navInsets = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            view.setPadding(dp(4), dp(6), dp(4), maxOf(dp(8), navInsets.bottom + dp(6)))
            insets
        }

        rootContainer.addView(buildGrammarToolbar())

        keysContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
            }
        }
        rootContainer.addView(keysContainer)

        renderKeyRows()
        showIdleToolbarHint()
        return rootContainer
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        pendingIssues = emptyList()
        lastCheckedText = ""
        checkJob?.cancel()
        setCheckingState(false)
        updateInstantTypoHint()
    }

    override fun onDestroy() {
        stopDeleteRepeat()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun buildGrammarToolbar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            )
            setPadding(dp(4), 0, dp(4), 0)
        }

        checkButton = TextView(this).apply {
            text = getString(R.string.kb_check)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = ContextCompat.getDrawable(this@InkwellKeyboardService, R.drawable.bg_kb_key_accent)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            minimumHeight = dp(36)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(36)
            ).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                performTapHaptic(it)
                runAiGrammarCheck()
            }
        }
        bar.addView(checkButton)

        toolbarSpinner = ProgressBar(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                marginEnd = dp(6)
            }
        }
        bar.addView(toolbarSpinner)

        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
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

        toneButton = TextView(this).apply {
            text = toneShortLabel(selectedTone)
            setTextColor(Color.parseColor("#053D2F"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = ContextCompat.getDrawable(this@InkwellKeyboardService, R.drawable.bg_kb_chip)
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(36)
            ).apply {
                marginStart = dp(4)
            }
            contentDescription = "Cycle writing tone"
            setOnClickListener {
                performTapHaptic(it)
                cycleTone()
            }
        }
        bar.addView(toneButton)

        val studioButton = TextView(this).apply {
            text = "✎"
            setTextColor(Color.parseColor("#1A1F24"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            background = ContextCompat.getDrawable(this@InkwellKeyboardService, R.drawable.bg_kb_chip)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                marginStart = dp(4)
            }
            contentDescription = getString(R.string.kb_open_app)
            setOnClickListener {
                performTapHaptic(it)
                openStudioWithCurrentText()
            }
        }
        bar.addView(studioButton)

        return bar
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
        checkButton.text = if (loading) getString(R.string.kb_checking) else getString(R.string.kb_check)
        checkButton.isEnabled = !loading
    }

    private fun runAiGrammarCheck() {
        val text = readCurrentFieldText().trim()
        if (text.length < 3) {
            showToolbarMessage(getString(R.string.kb_type_prompt))
            return
        }

        checkJob?.cancel()
        setCheckingState(true)
        toolbarScrollContent.removeAllViews()

        checkJob = serviceScope.launch {
            try {
                val result = repository.quickCheckForKeyboard(text, selectedTone)
                lastCheckedText = text
                pendingIssues = result.issues
                renderIssueChips()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Keyboard AI check failed", e)
                val msg = e.localizedMessage?.take(38) ?: "Check failed"
                showToolbarMessage("⚠ $msg")
            } finally {
                setCheckingState(false)
            }
        }
    }

    private fun renderIssueChips() {
        toolbarScrollContent.removeAllViews()
        if (pendingIssues.isEmpty()) {
            val clean = buildSuggestionPill("✓ ${getString(R.string.kb_clean)}", highlight = true) {
                updateInstantTypoHint()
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

    private fun showIdleToolbarHint() {
        toolbarScrollContent.removeAllViews()
        toolbarScrollContent.addView(
            buildMutedLabel(getString(R.string.kb_type_prompt))
        )
    }

    private fun showToolbarMessage(message: String) {
        toolbarScrollContent.removeAllViews()
        toolbarScrollContent.addView(buildMutedLabel(message))
    }

    private fun updateInstantTypoHint() {
        if (pendingIssues.isNotEmpty()) return
        val before = currentInputConnection?.getTextBeforeCursor(64, 0)?.toString().orEmpty()
        val suggestion = QuickSpellHelper.findLastWordSuggestion(before, ignoredWords)
        toolbarScrollContent.removeAllViews()
        if (suggestion != null) {
            val chip = buildSuggestionPill("${suggestion.typo} → ${suggestion.correction}", highlight = true) {
                replaceLastWord(suggestion.typo, suggestion.correction)
            }
            toolbarScrollContent.addView(chip)
        } else {
            toolbarScrollContent.addView(buildMutedLabel(getString(R.string.kb_type_prompt)))
        }
    }

    private fun buildMutedLabel(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor("#5A6470"))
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
            setTextColor(if (highlight) Color.parseColor("#053D2F") else Color.parseColor("#1A1F24"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = if (highlight) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            gravity = Gravity.CENTER
            background = ContextCompat.getDrawable(
                this@InkwellKeyboardService,
                if (highlight) R.drawable.bg_kb_suggestion_pill else R.drawable.bg_kb_chip
            )
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                performTapHaptic(it)
                onClick()
            }
        }
    }

    private fun readCurrentFieldText(): String {
        val ic = currentInputConnection ?: return ""
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)?.text
        if (!extracted.isNullOrEmpty()) {
            return extracted.toString()
        }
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
            lastCheckedText = updated
            renderIssueChips()
        }
    }

    private fun applyAllPendingIssues() {
        val current = readCurrentFieldText()
        val updated = GrammarTextApplier.applyAll(current, pendingIssues)
        if (updated != current) {
            replaceEntireFieldText(updated)
            pendingIssues = emptyList()
            lastCheckedText = updated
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
            updateInstantTypoHint()
        }
    }

    private fun renderKeyRows() {
        keysContainer.removeAllViews()
        if (!isSymbolMode) {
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

    private fun buildCharRow(keys: List<String>, sidePadDp: Int): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply {
                bottomMargin = dp(5)
            }
            setPadding(dp(sidePadDp), 0, dp(sidePadDp), 0)
        }
        keys.forEach { key ->
            row.addView(buildKeyButton(key, weight = 1f, isSpecial = false) {
                commitCharacter(key)
            })
        }
        return row
    }

    private fun buildRow3WithShiftAndBackspace(keys: List<String>): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply {
                bottomMargin = dp(5)
            }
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
            if (!isSymbolMode) {
                handleShiftTap()
            } else {
                commitCharacter("~")
            }
        }
        row.addView(shiftBtn)

        keys.forEach { key ->
            row.addView(buildKeyButton(key, weight = 1f, isSpecial = false) {
                commitCharacter(key)
            })
        }

        val backspaceBtn = buildKeyButton(
            label = "⌫",
            weight = 1.45f,
            isSpecial = true
        ) {
            deleteOneChar()
        }.apply {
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
                dp(48)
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
                label = getString(R.string.kb_space),
                weight = 3.8f,
                isSpecial = false
            ) {
                commitCharacter(" ")
            }
        )

        row.addView(
            buildKeyButton(label = ".", weight = 0.9f, isSpecial = true) {
                commitCharacter(".")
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
        val bgRes = when {
            isAccent -> R.drawable.bg_kb_key_accent
            isActive -> R.drawable.bg_kb_suggestion_pill
            isSpecial -> R.drawable.bg_kb_key_special
            else -> R.drawable.bg_kb_key
        }
        val textColor = when {
            isAccent -> Color.WHITE
            isActive -> Color.parseColor("#053D2F")
            else -> Color.parseColor("#1A1F24")
        }

        return TextView(this).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (label.length > 2) 13f else 18f)
            typeface = if (isAccent || isActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            gravity = Gravity.CENTER
            background = ContextCompat.getDrawable(this@InkwellKeyboardService, bgRes)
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
            // Clear stale AI suggestion chips once user edits text.
            pendingIssues = emptyList()
        }
        if (ch == " " || ch == "." || ch == "," || ch == "!" || ch == "?") {
            updateInstantTypoHint()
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
        updateInstantTypoHint()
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
