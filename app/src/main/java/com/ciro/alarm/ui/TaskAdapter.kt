package com.ciro.alarm.ui

import android.graphics.Paint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ciro.alarm.data.RepeatUnit
import com.ciro.alarm.data.TaskItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TaskAdapter(
    private var items: List<TaskItem>,
    private var palette: TerminalPalette,
    private val onToggleDone: (TaskItem) -> Unit,
    private val onEditClick: (TaskItem) -> Unit
) : RecyclerView.Adapter<TaskAdapter.VH>() {

    class VH(val root: LinearLayout, val checkTv: TextView, val titleTv: TextView, val metaTv: TextView) :
        RecyclerView.ViewHolder(root)

    fun update(newItems: List<TaskItem>, newPalette: TerminalPalette) {
        items = newItems
        palette = newPalette
        notifyDataSetChanged()
    }

    fun getItemAt(pos: Int): TaskItem = items[pos]

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx = parent.context
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 12, 16, 12)
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 8) }
        }
        val checkTv = TextView(ctx).apply {
            setPadding(0, 0, 16, 0)
        }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(ctx)
        val metaTv = TextView(ctx)
        col.addView(titleTv)
        col.addView(metaTv)
        root.addView(checkTv)
        root.addView(col)
        return VH(root, checkTv, titleTv, metaTv)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        TerminalTheme.applySharpBorder(holder.root, palette.surface, palette.border, 2)

        holder.checkTv.text = if (item.isDone) "[x]" else "[ ]"
        TerminalTheme.styleText(holder.checkTv, if (item.isDone) palette.accent else palette.fg, 13f, true)
        holder.checkTv.setOnClickListener { onToggleDone(item) }

        holder.titleTv.text = item.title
        TerminalTheme.styleText(
            holder.titleTv,
            if (item.isDone) palette.fgMuted else palette.fg,
            13f,
            !item.isDone
        )
        holder.titleTv.paintFlags = if (item.isDone) {
            holder.titleTv.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        } else {
            holder.titleTv.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }

        val dateStr = SimpleDateFormat("dd/MM", Locale.getDefault()).format(Date(item.dateMillis))
        val timeStr = if (item.timeHour >= 0) String.format(Locale.getDefault(), " %02d:%02d", item.timeHour, item.timeMinute) else ""
        val durStr = if (item.durationMinutes > 0) " ${item.durationMinutes}m" else ""
        val remStr = when {
            item.constantReminder -> " [CONST]"
            item.reminderEnabled -> " [ALM]"
            else -> ""
        }
        val repStr = if (item.repeatUnit != RepeatUnit.NONE) " [R:${item.repeatInterval}${item.repeatUnit.name.first()}]" else ""
        val subStr = if (item.subtasks.isNotEmpty()) {
            val doneCount = item.subtasks.count { it.isDone }
            " [SUB:$doneCount/${item.subtasks.size}]"
        } else ""
        val noteStr = if (item.notes.isNotBlank()) " [NOTE]" else ""

        holder.metaTv.text = "[${item.categoryCode}] $dateStr$timeStr$durStr$remStr$repStr$subStr$noteStr"
        TerminalTheme.styleText(holder.metaTv, palette.fgMuted, 10f, false)

        holder.root.setOnClickListener { onEditClick(item) }
    }
}
