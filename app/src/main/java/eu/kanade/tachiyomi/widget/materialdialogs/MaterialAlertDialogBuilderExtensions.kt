package eu.kanade.tachiyomi.widget.materialdialogs

import android.view.LayoutInflater
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.getSystemService
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import eu.kanade.presentation.theme.colorscheme.AndroidViewColorScheme
import eu.kanade.tachiyomi.databinding.DialogStubTextinputBinding

// KMK -->
fun MaterialAlertDialogBuilder.binding(): DialogStubTextinputBinding {
    return DialogStubTextinputBinding.inflate(LayoutInflater.from(context))
}

fun AlertDialog.dismissDialog() {
    if (isShowing) {
        dismiss()
    }
}

fun DialogStubTextinputBinding.setTitle(title: String): DialogStubTextinputBinding {
    alertTitle.text = title
    return this
}

fun DialogStubTextinputBinding.setPositiveButton(text: String, onClick: (String) -> Unit): DialogStubTextinputBinding {
    positiveButton.text = text

    positiveButton.setOnClickListener {
        val textEdit = textInputLayout.editText
        onClick(textEdit?.text?.toString() ?: "")
    }
    return this
}

fun DialogStubTextinputBinding.setNegativeButton(text: String, onClick: () -> Unit): DialogStubTextinputBinding {
    negativeButton.text = text

    negativeButton.setOnClickListener {
        onClick()
    }
    return this
}

@Suppress("unused")
fun DialogStubTextinputBinding.setHint(hint: String? = null): DialogStubTextinputBinding {
    textInputLayout.hint = hint
    return this
}

fun DialogStubTextinputBinding.setTextEdit(prefill: String? = null): DialogStubTextinputBinding {
    // KMK <--
    textInputLayout.editText?.apply {
        setText(prefill, TextView.BufferType.EDITABLE)
        post {
            requestFocusFromTouch()
            context.getSystemService<InputMethodManager>()?.showSoftInput(this, 0)
        }
    }
    // KMK -->
    return this
}

fun DialogStubTextinputBinding.setColors(colorScheme: AndroidViewColorScheme): DialogStubTextinputBinding {
    colorScheme.setTextInputLayoutColor(textInputLayout)
    colorScheme.setEditTextColor(textInputEdit)

    alertTitle.setTextColor(colorScheme.onSurface)
    positiveButton.setTextColor(colorScheme.iconColor)
    negativeButton.setTextColor(colorScheme.iconColor)

    return this
}
// KMK <--
