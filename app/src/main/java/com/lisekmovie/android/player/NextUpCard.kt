package com.lisekmovie.android.player

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.lisekmovie.android.R

/**
 * "Next episode" card over the finished video (web player's next-up box):
 * the title, a countdown and Play / Cancel. Play has the focus, so OK on
 * the remote starts the episode at once.
 */
class NextUpCard(private val context: Context) {
    private fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), context.resources.displayMetrics).toInt()

    private val kicker = text(13f, GOLD, bold = true).apply { setText(R.string.next_episode) }
    private val title = text(18f, Color.WHITE, bold = true).apply { maxLines = 2 }
    private val seconds = text(14f, MUTED)
    private val play = button(R.string.play, primary = true)
    private val cancel = button(R.string.cancel, primary = false)

    val view: View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(0xE6141414.toInt())
            setStroke(dp(1), 0x1AFFFFFF)
        }
        setPadding(dp(20), dp(16), dp(20), dp(16))
        minimumWidth = dp(300)
        visibility = View.GONE
        addView(kicker)
        addView(title)
        addView(seconds)
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, 0)
                addView(play)
                addView(cancel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
            },
        )
    }

    fun layoutParams() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.WRAP_CONTENT,
        FrameLayout.LayoutParams.WRAP_CONTENT,
        Gravity.BOTTOM or Gravity.END,
    ).apply { setMargins(dp(32), dp(32), dp(32), dp(96)) }

    fun show(episodeTitle: String?, onPlay: () -> Unit, onCancel: () -> Unit) {
        title.text = episodeTitle.orEmpty()
        title.visibility = if (episodeTitle.isNullOrBlank()) View.GONE else View.VISIBLE
        play.setOnClickListener { onPlay() }
        cancel.setOnClickListener { onCancel() }
        view.visibility = View.VISIBLE
        play.requestFocus()
    }

    /** Seconds until the next episode starts; null: it waits for Play (autoplay off). */
    fun setSecondsLeft(left: Int?) {
        seconds.visibility = if (left == null) View.GONE else View.VISIBLE
        if (left != null) seconds.text = context.getString(R.string.next_in, left)
    }

    fun hide() {
        view.visibility = View.GONE
    }

    val isShown: Boolean get() = view.visibility == View.VISIBLE

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun button(label: Int, primary: Boolean) = Button(context).apply {
        setText(label)
        isAllCaps = false
        setTextColor(if (primary) Color.BLACK else Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(if (primary) Color.WHITE else 0x33FFFFFF)
        }
        setPadding(dp(20), dp(8), dp(20), dp(8))
        minHeight = 0
        minimumHeight = 0
        isFocusable = true
        // A gold ring shows the D-pad focus, as on the rest of the app.
        setOnFocusChangeListener { v, focused ->
            (v.background as? GradientDrawable)?.setStroke(if (focused) dp(2) else 0, GOLD)
        }
    }

    private companion object {
        val GOLD = Color.parseColor("#E8B04A")
        const val MUTED = 0xFFB3B3B3.toInt()
    }
}
