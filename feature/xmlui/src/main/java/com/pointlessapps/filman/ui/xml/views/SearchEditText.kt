package com.pointlessapps.filman.ui.xml.views

import android.content.Context
import android.os.Bundle
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.inputmethod.CompletionInfo
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.widget.EditText

/**
 * The search field for a D-pad: focusing it does not open the keyboard, pressing OK does
 * (`rememberTvTextFieldKeyboard`), and voice results delivered by TV keyboards as completions,
 * corrections or private commands replace the text and submit it (`InterceptVoiceDictation`).
 */
class SearchEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : EditText(context, attrs) {

    /** The user submitted [String]: the IME search action or a voice result. */
    var onSubmit: ((String) -> Unit)? = null

    private val imm get() = context.getSystemService(InputMethodManager::class.java)

    init {
        showSoftInputOnFocus = false
        isSingleLine = true
        setOnEditorActionListener { _, actionId, event ->
            val isEnter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || isEnter) {
                submit(text.toString())
                true
            } else {
                false
            }
        }
    }

    fun hideKeyboard() {
        imm?.hideSoftInputFromWindow(windowToken, 0)
    }

    private fun submit(value: String) {
        if (value.isBlank()) return
        onSubmit?.invoke(value)
        hideKeyboard()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // OK opens the keyboard on key up; the down event must not reach EditText (it would also
        // open it, but on every repeat).
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(base, false) {
            private fun replaceAndSubmit(value: String?): Boolean {
                if (value.isNullOrEmpty()) return false
                post {
                    setText(value)
                    setSelection(value.length)
                    submit(value)
                }
                return true
            }

            override fun commitCompletion(text: CompletionInfo?): Boolean =
                replaceAndSubmit(text?.text?.toString()) || super.commitCompletion(text)

            override fun commitCorrection(correctionInfo: CorrectionInfo?): Boolean =
                replaceAndSubmit(correctionInfo?.newText?.toString()) || super.commitCorrection(correctionInfo)

            override fun performPrivateCommand(action: String?, data: Bundle?): Boolean {
                val voice = data?.getStringArrayList("results_recognition")?.firstOrNull()
                    ?: data?.getString("query")
                    ?: data?.getCharSequence("text")?.toString()
                return replaceAndSubmit(voice) || super.performPrivateCommand(action, data)
            }

            override fun sendKeyEvent(event: KeyEvent?): Boolean {
                if (event?.action == KeyEvent.ACTION_MULTIPLE && event.keyCode == KeyEvent.KEYCODE_UNKNOWN) {
                    if (replaceAndSubmit(event.characters)) return true
                }
                return super.sendKeyEvent(event)
            }
        }
    }
}
