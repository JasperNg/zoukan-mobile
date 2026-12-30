package eu.kanade.tachiyomi.widget.materialdialogs

import android.content.Context
import android.content.DialogInterface
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckedTextView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.theme.colorscheme.AndroidViewColorScheme
import eu.kanade.presentation.theme.getThemeColorScheme
import eu.kanade.presentation.theme.isDark
import eu.kanade.tachiyomi.util.system.isNightMode
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// XML overlays cannot express a user-selected seed, a book cover or pre-Android 12 wallpaper colors.
internal class ThemedAlertDialogBuilder(
    context: Context,
    private val colors: AndroidViewColorScheme = context.dialogColors(),
) : MaterialAlertDialogBuilder(context) {

    init {
        // Preserve the Material shape, insets and touch handling.
        background?.mutate()?.setTint(colors.dialogBgColor)
    }

    override fun create(): AlertDialog = super.create().also { dialog ->
        dialog.setOnShowListener {
            dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(colors.onSurface)
            dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(colors.onSurfaceVariant)
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(colors.primary)
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(colors.primary)
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setTextColor(colors.primary)
        }
    }

    override fun setSingleChoiceItems(
        items: Array<out CharSequence>?,
        checkedItem: Int,
        listener: DialogInterface.OnClickListener?,
    ): MaterialAlertDialogBuilder {
        val adapter = object : ArrayAdapter<CharSequence>(
            context,
            android.R.layout.select_dialog_singlechoice,
            items.orEmpty(),
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = super.getView(position, convertView, parent) as CheckedTextView
                row.setTextColor(colors.onSurface)
                row.checkMarkTintList = colors.checkboxTintList
                return row
            }
        }
        return setSingleChoiceItems(adapter, checkedItem, listener)
    }
}

private fun Context.dialogColors(): AndroidViewColorScheme {
    val preferences = Injekt.get<UiPreferences>()
    return AndroidViewColorScheme(
        getThemeColorScheme(
            context = this,
            appTheme = preferences.appTheme.get(),
            isDark = preferences.themeMode.get().isDark(isNightMode()),
            isAmoled = preferences.themeDarkAmoled.get(),
        ),
    )
}
