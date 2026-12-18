package com.ciro.alarm.ui

import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ciro.alarm.data.RepeatUnit
import com.ciro.alarm.data.TaskItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

sealed class TaskRow {
    data class Header(val title: String, val count: Int) : TaskRow()
    data class Task(val item: TaskItem) : TaskRow()
}

/**
 * Kartu task gaya mockup terminal + aksi geser:
 * - geser kanan penuh (>55% lebar) = auto selesai
 * - geser kiri penuh = hapus (undo di Snackbar pemanggil)
 * - geser separuh = berhenti terbuka, muncul 2 pilihan tiap sisi
 *   kanan: [SELESAI][TANGGAL]  kiri: [PIN][HAPUS] (+ label tidak-dilakukan via long-press PIN? tidak, PIN saja)
 * - tap kartu = edit, tap [ ] = selesai, tap subtask = toggle subtask
 */
class TaskAdapter(
    private var rows: List<TaskRow>,
    private var palette: TerminalPalette,
    private val categoryName: (String) -> String,
    private val onToggleDone: (TaskItem) -> Unit,
    private val onToggleSubtask: (TaskItem, String) -> Unit,
    private val onEditClick: (TaskItem) -> Unit,
    private val onSwipeComplete: (TaskItem) -> Unit,
    private val onSwipeDelete: (TaskItem) -> Unit,
    private val onPin: (TaskItem) -> Unit,
    private val onWontDo: (TaskItem) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    fun update(newRows: List<TaskRow>, newPalette: TerminalPalette) {
        rows = newRows
        palette = newPalette
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = if (rows[position] is TaskRow.Header) 0 else 1
    override fun getItemCount(): Int = rows.size

    class HeaderVH(val tv: TextView) : RecyclerView.ViewHolder(tv)

    class TaskVH(
        val frame: FrameLayout,
        val card: LinearLayout,
        val leftActions: LinearLayout,
        val rightActions: LinearLayout,
        val checkTv: TextView,
        val catTv: TextView,
        val titleTv: TextView,
        val prioTv: TextView,
        val metaTv: TextView,
        val noteTv: TextView,
        val subsBox: LinearLayout
    ) : RecyclerView.ViewHolder(frame)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val ctx = parent.context
        if (viewType == 0) {
            val tv = TextView(ctx).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(2, 10, 2, 4) }
            }
            return HeaderVH(tv)
        }
        fun actionBtn(label: String): TextView = TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 68), ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val leftActions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.INVISIBLE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START
            )
            addView(actionBtn("[x]\nSELESAI"))
            addView(actionBtn("[ ]\nTANGGAL"))
        }
        val rightActions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.INVISIBLE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END
            )
            addView(actionBtn("[PIN]"))
            addView(actionBtn("[rm]\nHAPUS"))
        }

        val checkTv = TextView(ctx).apply { setPadding(0, dp(ctx, 1), dp(ctx, 7), 0) }
        val catTv = TextView(ctx).apply { setPadding(dp(ctx, 5), dp(ctx, 1), dp(ctx, 5), dp(ctx, 1)) }
        val titleTv = TextView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(ctx, 6), 0, dp(ctx, 3), 0)
        }
        val prioTv = TextView(ctx)
        val titleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(catTv); addView(titleTv); addView(prioTv)
        }
        val metaTv = TextView(ctx).apply { setPadding(dp(ctx, 28), dp(ctx, 2), 0, 0) }
        val noteTv = TextView(ctx).apply { setPadding(dp(ctx, 28), dp(ctx, 1), 0, 0) }
        val subsBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 28), dp(ctx, 2), 0, 0)
        }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(titleRow); addView(metaTv); addView(noteTv); addView(subsBox)
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(ctx, 8), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(checkTv); addView(col)
        }
        val frame = FrameLayout(ctx).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(ctx, 5)) }
            addView(leftActions); addView(rightActions); addView(card)
        }
        return TaskVH(frame, card, leftActions, rightActions, checkTv, catTv, titleTv, prioTv, metaTv, noteTv, subsBox)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is TaskRow.Header -> {
                val tv = (holder as HeaderVH).tv
                tv.text = "> ${row.title}"
                TerminalTheme.styleText(tv, palette.accent, 10.5f, true)
                // jumlah di kanan tidak bisa di satu TextView; pakai tab sederhana
                tv.text = "> ${row.title}  [${row.count}]"
            }
            is TaskRow.Task -> bindTask(holder as TaskVH, row.item)
        }
    }

    private fun bindTask(h: TaskVH, item: TaskItem) {
        val ctx = h.frame.context
        h.card.translationX = 0f
        h.leftActions.visibility = View.INVISIBLE
        h.rightActions.visibility = View.INVISIBLE
        TerminalTheme.applySharpBorder(h.card, palette.surface, palette.border, 2)

        h.checkTv.text = if (item.isDone) "[x]" else "[ ]"
        TerminalTheme.styleText(h.checkTv, if (item.isDone) palette.accent else palette.fgMuted, 12f, true)
        h.checkTv.setOnClickListener { onToggleDone(item) }

        h.catTv.text = item.categoryCode
        TerminalTheme.styleText(h.catTv, palette.accent, 9.5f, true)
        TerminalTheme.applySharpBorder(h.catTv, palette.accentSoft, palette.border, 1)

        h.titleTv.text = (if (item.pinned) "[PIN] " else "") + item.title
        TerminalTheme.styleText(
            h.titleTv,
            when { item.isDone || item.wontDo -> palette.fgMuted; else -> palette.fg },
            12.5f, !item.isDone
        )
        h.titleTv.paintFlags = if (item.isDone || item.wontDo)
            h.titleTv.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        else h.titleTv.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()

        h.prioTv.text = when (item.priority) { 3 -> "!>>"; 2 -> ">>"; 1 -> ">"; else -> "" }
        TerminalTheme.styleText(h.prioTv, if (item.priority >= 3) palette.danger else palette.amber, 10f, true)

        val dateStr = SimpleDateFormat("dd MMM", Locale("id", "ID")).format(Date(item.dateMillis))
        val timeStr = if (item.timeHour >= 0)
            String.format(Locale.getDefault(), " %02d:%02d", item.timeHour, item.timeMinute) else ""
        val base = "${categoryName(item.categoryCode).lowercase()}  $dateStr$timeStr"
        val tags = StringBuilder()
        var reminderStart = -1
        var reminderEnd = -1
        // Ditunda lewat notif/layar alarm: label amber "tunda hingga
        // HH:mm" menggantikan tag pengingat, seperti TickTick.
        val snoozed = !item.isDone && item.snoozeUntilMillis > System.currentTimeMillis()
        if (snoozed || item.constantReminder || item.reminderEnabled) {
            reminderStart = base.length + tags.length
            tags.append(
                when {
                    snoozed -> "  ⏰ tunda hingga " +
                        SimpleDateFormat("HH:mm", Locale.getDefault())
                            .format(Date(item.snoozeUntilMillis))
                    item.constantReminder -> "  [CONST]"
                    item.reminderMinutes > 0 -> "  ⏰ ${item.reminderMinutes}m"
                    else -> "  ⏰ tepat waktu"
                }
            )
            reminderEnd = base.length + tags.length
        }
        if (item.repeatUnit != RepeatUnit.NONE) tags.append("  ↻ ${repeatLabel(item)}")
        if (item.wontDo) tags.append("  [TIDAK DILAKUKAN]")
        h.metaTv.text = android.text.SpannableString("$base$tags").apply {
            // Tag pengingat (30m/5m/tepat waktu) oranye/amber seperti mockup.
            if (reminderStart >= 0) setSpan(
                android.text.style.ForegroundColorSpan(palette.amber),
                reminderStart, reminderEnd,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        TerminalTheme.styleText(h.metaTv, palette.fgMuted, 10f, false)

        if (item.notes.isNotBlank()) {
            h.noteTv.visibility = View.VISIBLE
            h.noteTv.text = "// ${item.notes}"
            TerminalTheme.styleText(h.noteTv, palette.fgMuted, 10f, false)
        } else h.noteTv.visibility = View.GONE

        h.subsBox.removeAllViews()
        item.subtasks.forEach { st ->
            val tv = TextView(ctx).apply {
                text = "└─ ${if (st.isDone) "[x]" else "[ ]"} ${st.title}"
                setPadding(0, dp(ctx, 1), 0, dp(ctx, 1))
                setOnClickListener { onToggleSubtask(item, st.id) }
            }
            // Subtask oranye/amber seperti mockup; yang selesai muted + coret.
            TerminalTheme.styleText(tv, if (st.isDone) palette.fgMuted else palette.amber, 10.5f, false)
            if (st.isDone) tv.paintFlags = tv.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            h.subsBox.addView(tv)
        }
        h.subsBox.visibility = if (item.subtasks.isEmpty()) View.GONE else View.VISIBLE

        // tombol aksi separuh-geser
        fun styleAction(tv: TextView, color: Int, bg: Int) {
            TerminalTheme.styleText(tv, color, 10f, true)
            TerminalTheme.applySharpBorder(tv, bg, palette.border, 1)
        }
        val l0 = h.leftActions.getChildAt(0) as TextView
        val l1 = h.leftActions.getChildAt(1) as TextView
        val r0 = h.rightActions.getChildAt(0) as TextView
        val r1 = h.rightActions.getChildAt(1) as TextView
        styleAction(l0, palette.onAccent, palette.accent)
        styleAction(l1, palette.fg, palette.surfaceAlt)
        styleAction(r0, palette.fg, palette.surfaceAlt)
        styleAction(r1, palette.onAccent, palette.danger)
        l0.setOnClickListener { closeCard(h); onSwipeComplete(item) }
        l1.setOnClickListener { closeCard(h); onEditClick(item) }
        r0.setOnClickListener { closeCard(h); onPin(item) }
        r0.setOnLongClickListener { closeCard(h); onWontDo(item); true }
        r1.setOnClickListener { closeCard(h); onSwipeDelete(item) }

        attachSwipe(h, item)
    }

    private fun repeatLabel(item: TaskItem): String {
        val unit = when (item.repeatUnit) {
            RepeatUnit.DAY -> "hari"; RepeatUnit.WEEK -> "minggu"
            RepeatUnit.MONTH -> "bulan"; RepeatUnit.YEAR -> "tahun"; RepeatUnit.NONE -> ""
        }
        val days = item.repeatDays.sorted().joinToString(",") { dayName(it) }
        return "tiap ${item.repeatInterval} $unit" + if (days.isNotEmpty()) " · $days" else ""
    }

    private fun dayName(calDay: Int): String = when (calDay) {
        java.util.Calendar.MONDAY -> "Sen"; java.util.Calendar.TUESDAY -> "Sel"
        java.util.Calendar.WEDNESDAY -> "Rab"; java.util.Calendar.THURSDAY -> "Kam"
        java.util.Calendar.FRIDAY -> "Jum"; java.util.Calendar.SATURDAY -> "Sab"
        else -> "Min"
    }

    private fun closeCard(h: TaskVH) {
        h.card.animate().translationX(0f).setDuration(160).start()
        h.leftActions.visibility = View.INVISIBLE
        h.rightActions.visibility = View.INVISIBLE
    }

    private fun attachSwipe(h: TaskVH, item: TaskItem) {
        var downX = 0f
        var downY = 0f
        var downTime = 0L
        var startTx = 0f
        var dragging = false
        var verticalScroll = false
        var movedBeyondSlop = false

        fun restoreCardPosition() {
            h.card.animate().cancel()
            h.card.translationX = startTx
            h.leftActions.visibility = if (startTx > 4) View.VISIBLE else View.INVISIBLE
            h.rightActions.visibility = if (startTx < -4) View.VISIBLE else View.INVISIBLE
        }

        h.card.setOnTouchListener { v, e ->
            val touchSlop = ViewConfiguration.get(v.context).scaledTouchSlop.toFloat()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    downTime = e.eventTime
                    startTx = h.card.translationX
                    dragging = false
                    verticalScroll = false
                    movedBeyondSlop = false
                    // Jangan tahan intercept di sini: RecyclerView harus bebas
                    // mengambil alih begitu gerakan terbukti scroll vertikal.
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (verticalScroll) {
                        // Gesture ini sudah milik scroll daftar, bukan klik/swipe kartu.
                        return@setOnTouchListener false
                    }

                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        movedBeyondSlop = true
                    }

                    if (!dragging && abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                        verticalScroll = true
                        restoreCardPosition()
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        return@setOnTouchListener false
                    }

                    if (!dragging && abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                        dragging = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (dragging) {
                        val tx = (startTx + dx).coerceIn(-v.width.toFloat(), v.width.toFloat())
                        h.card.translationX = tx
                        h.leftActions.visibility = if (tx > 4) View.VISIBLE else View.INVISIBLE
                        h.rightActions.visibility = if (tx < -4) View.VISIBLE else View.INVISIBLE
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    val cleanTap = !dragging && !verticalScroll && !movedBeyondSlop &&
                        abs(dx) <= touchSlop && abs(dy) <= touchSlop &&
                        e.eventTime - downTime <= ViewConfiguration.getLongPressTimeout()
                    val tx = h.card.translationX
                    val w = v.width.toFloat().coerceAtLeast(1f)
                    when {
                        cleanTap -> {
                            if (abs(startTx) > 4f) closeCard(h) else onEditClick(item)
                        }
                        !dragging -> restoreCardPosition()
                        tx > w * 0.55f -> {
                            h.card.animate().translationX(w).setDuration(160)
                                .withEndAction { onSwipeComplete(item) }.start()
                        }
                        tx < -w * 0.55f -> {
                            h.card.animate().translationX(-w).setDuration(160)
                                .withEndAction { onSwipeDelete(item) }.start()
                        }
                        tx > dp(v.context, 48) ->
                            h.card.animate().translationX(dp(v.context, 136).toFloat()).setDuration(160).start()
                        tx < -dp(v.context, 48) ->
                            h.card.animate().translationX(-dp(v.context, 136).toFloat()).setDuration(160).start()
                        else -> closeCard(h)
                    }
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    // Parent mengambil alih untuk scroll (atau sistem membatalkan
                    // gesture). Cancel bukan tap: jangan buka edit/aksi apa pun.
                    if (!verticalScroll) restoreCardPosition()
                    dragging = false
                    verticalScroll = false
                    movedBeyondSlop = false
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    // Jari kedua membatalkan kemungkinan tap bersih.
                    movedBeyondSlop = true
                    true
                }
                else -> false
            }
        }
    }

    private fun dp(ctx: android.content.Context, v: Int): Int =
        (v * ctx.resources.displayMetrics.density).toInt()
}
