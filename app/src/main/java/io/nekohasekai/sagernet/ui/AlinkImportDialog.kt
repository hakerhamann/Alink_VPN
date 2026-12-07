package io.nekohasekai.sagernet.ui

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.widget.EditText
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R

internal object AlinkImportDialog {
    fun show(activity: MainActivity) {
        val input = EditText(activity).apply {
            setHint(R.string.alink_import_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(32, 24, 32, 24)
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        }
        fun import(text: String) {
            if (text.isNotBlank()) {
                activity.displayFragmentWithId(R.id.nav_configuration)
                SubscribeFlows.importText(activity, text)
            }
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.alink_import)
            .setView(input)
            .setPositiveButton(R.string.alink_import) { _, _ -> import(input.text.toString()) }
            .setNeutralButton(R.string.alink_clipboard) { _, _ ->
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                if (clipboard.primaryClipDescription?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true) {
                    clipboard.primaryClip?.getItemAt(0)?.text?.toString()?.let(::import)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
