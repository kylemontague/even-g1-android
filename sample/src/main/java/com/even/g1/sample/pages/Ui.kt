package com.even.g1.sample.pages

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.even.g1.EvenG1Client
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Shared handles every demo page needs. */
class DemoApp(
    val context: Context,
    val client: EvenG1Client,
    val scope: CoroutineScope,
    val log: (String) -> Unit,
) {
    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    /** Runs a suspend demo action, logging failures instead of crashing the demo. */
    fun launchSuspend(label: String, block: suspend () -> Unit) {
        scope.launch {
            runCatching { block() }
                .onFailure { log("$label failed: ${it.message}") }
        }
    }
}

/** One tab of the demo app. */
interface DemoPage {
    val title: String

    /** Builds the page UI. Called once when the activity creates its tabs. */
    fun build(app: DemoApp): View

    /** Called when the tab becomes visible. */
    fun onShown() {}

    /** Called when the tab is hidden or the activity is destroyed. */
    fun onHidden() {}
}

// ---------------------------------------------------------------------------
// Small programmatic-UI helpers (the demo avoids XML layouts to stay compact)
// ---------------------------------------------------------------------------

fun pageScrollView(context: Context): ScrollView = ScrollView(context).apply {
    layoutParams = ViewFlipperParams()
    setPadding(24, 16, 24, 24)
}

fun verticalStack(context: Context): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
}

fun Context.demoLabel(text: String, big: Boolean = false): TextView = TextView(this).apply {
    this.text = text
    textSize = if (big) 16f else 13f
    setPadding(0, 12, 0, 4)
}

fun Context.demoButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
    this.text = label
    setOnClickListener { onClick() }
}

fun Context.demoEdit(hint: String, multiline: Boolean = false): EditText = EditText(this).apply {
    this.hint = hint
    if (multiline) {
        minLines = 3
        gravity = android.view.Gravity.TOP
        inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
    } else {
        inputType = android.text.InputType.TYPE_CLASS_TEXT
    }
}

fun Context.demoCheck(label: String, checked: Boolean = false, onChange: (Boolean) -> Unit = {}): CheckBox =
    CheckBox(this).apply {
        this.text = label
        isChecked = checked
        setOnCheckedChangeListener { _, isCheckedNow -> onChange(isCheckedNow) }
    }

/** Horizontal row that wraps children with equal small margins. */
fun LinearLayout.row(context: Context, vararg children: View): LinearLayout {
    val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    for (child in children) {
        row.addView(
            child,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(4, 4, 4, 4)
            },
        )
    }
    addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    return row
}

fun LinearLayout.addFull(view: View) {
    addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
}

/**
 * Match-parent, wrap-content layout params used for page roots inside the flipper
 * (ViewFlipper is a FrameLayout).
 */
class ViewFlipperParams : android.widget.FrameLayout.LayoutParams(
    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
)
