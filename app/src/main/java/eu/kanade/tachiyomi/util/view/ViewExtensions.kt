@file:Suppress("NOTHING_TO_INLINE")

package eu.kanade.tachiyomi.util.view

import android.content.res.Resources
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.MenuRes
import androidx.appcompat.R
import androidx.appcompat.widget.ListPopupWindow
import androidx.appcompat.widget.PopupMenu
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.children
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.presentation.theme.colorscheme.AndroidViewColorScheme

inline fun ComponentActivity.setComposeContent(
    parent: CompositionContext? = null,
    crossinline content: @Composable () -> Unit,
) {
    setContent(parent) {
        TachiyomiTheme {
            CompositionLocalProvider(
                LocalTextStyle provides MaterialTheme.typography.bodySmall,
                LocalContentColor provides MaterialTheme.colorScheme.onBackground,
            ) {
                content()
            }
        }
    }
}

fun ComposeView.setComposeContent(
    content: @Composable () -> Unit,
) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {
        TachiyomiTheme {
            CompositionLocalProvider(
                LocalTextStyle provides MaterialTheme.typography.bodySmall,
                LocalContentColor provides MaterialTheme.colorScheme.onBackground,
            ) {
                content()
            }
        }
    }
}

/** A text-only menu with the same runtime palette as the surrounding Compose screen. */
fun View.popupMenu(
    @MenuRes menuRes: Int,
    colors: AndroidViewColorScheme,
    initMenu: Menu.() -> Unit,
    onMenuItemClick: MenuItem.() -> Unit,
) {
    // AppCompat PopupMenu only accepts an XML style. Keep its inflater and MenuItem callbacks,
    // and use a ListPopupWindow so custom seeds can also tint the menu and its rows.
    val menu = PopupMenu(context, this).apply { inflate(menuRes) }.menu.apply(initMenu)
    val items = menu.children.filter { it.isVisible }.toList()
    val rows = object : ArrayAdapter<CharSequence>(
        context,
        android.R.layout.simple_list_item_1,
        items.map { it.title ?: "" },
    ) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = super.getView(position, convertView, parent) as TextView
            row.setTextColor(colors.onSurface)
            return row
        }
    }

    val parent = FrameLayout(context)
    val menuWidth = items.indices.maxOfOrNull { index ->
        rows.getView(index, null, parent).apply { measure(0, 0) }.measuredWidth
    } ?: return
    ListPopupWindow(context, null, R.attr.actionOverflowMenuStyle).apply {
        anchorView = this@popupMenu
        isModal = true
        setDropDownGravity(Gravity.END)
        val surface = background?.mutate()?.apply { setTint(colors.dropdownBgColor) }
        setBackgroundDrawable(surface ?: ColorDrawable(colors.dropdownBgColor))
        setContentWidth(menuWidth.coerceAtMost(resources.displayMetrics.widthPixels))
        setAdapter(rows)
        setOnItemClickListener { _, _, position, _ ->
            dismiss()
            items[position].onMenuItemClick()
        }
        show()
    }
}

fun View?.isVisibleOnScreen(): Boolean {
    if (this == null) {
        return false
    }
    if (!this.isShown) {
        return false
    }
    val actualPosition = Rect()
    this.getGlobalVisibleRect(actualPosition)
    val screen =
        Rect(0, 0, Resources.getSystem().displayMetrics.widthPixels, Resources.getSystem().displayMetrics.heightPixels)
    return actualPosition.intersect(screen)
}
