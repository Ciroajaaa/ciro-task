package com.ciro.alarm

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Canvas
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ciro.alarm.data.TaskItem
import com.ciro.alarm.data.TaskRepository
import com.ciro.alarm.data.TerminalThemeMode
import com.ciro.alarm.ui.TaskAdapter
import com.ciro.alarm.ui.TaskFormActivity
import com.ciro.alarm.ui.TerminalPalette
import com.ciro.alarm.ui.TerminalTheme
import com.google.android.material.snackbar.Snackbar
import java.util.Calendar

class MainActivity : AppCompatActivity() {
    private lateinit var repo: TaskRepository
    private lateinit var palette: TerminalPalette
    private lateinit var adapter: TaskAdapter

    private lateinit var rootLayout: LinearLayout
    private lateinit var headerTv: TextView
    private lateinit var themeBtn: Button
    private lateinit var searchEt: EditText
    private lateinit var scopeRow: LinearLayout
    private lateinit var chipRow: LinearLayout
    private lateinit var recycler: RecyclerView
    private lateinit var newTaskBtn: Button

    private var currentScope = "TODAY" // TODAY, NEXT_7D, ALL, SELESAI
    private var currentCat = "ALL"
    private var searchQuery = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepository(this)
        intent?.getStringExtra("theme")?.let { t ->
            runCatching { TerminalThemeMode.valueOf(t) }.getOrNull()?.let { repo.setThemeMode(it) }
        }
        palette = TerminalTheme.palette(repo.getThemeMode())

        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
        }
        setContentView(rootLayout)

        // Header + Theme Switcher
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 10)
        }
        headerTv = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        themeBtn = Button(this).apply {
            text = "[THEME]"
            setPadding(14, 4, 14, 4)
            setOnClickListener {
                val modes = TerminalThemeMode.values()
                val next = modes[(repo.getThemeMode().ordinal + 1) % modes.size]
                repo.setThemeMode(next)
                applyThemeAndRefresh()
            }
        }
        topBar.addView(headerTv)
        topBar.addView(themeBtn)
        rootLayout.addView(topBar)

        // Search
        searchEt = EditText(this).apply {
            hint = "$ grep task..."
            setPadding(14, 8, 14, 8)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    refreshList()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        rootLayout.addView(searchEt)

        // Scope Tabs
        scopeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 10, 0, 6)
        }
        rootLayout.addView(HorizontalScrollView(this).apply { addView(scopeRow) })

        // Category Chips
        chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 4, 0, 10)
        }
        rootLayout.addView(HorizontalScrollView(this).apply { addView(chipRow) })

        // RecyclerView
        adapter = TaskAdapter(
            items = emptyList(),
            palette = palette,
            onToggleDone = { task ->
                val updated = task.copy(
                    isDone = !task.isDone,
                    completedAtMillis = if (!task.isDone) System.currentTimeMillis() else 0L
                )
                repo.upsertTask(updated)
                refreshList()
            },
            onEditClick = { task ->
                startActivity(Intent(this, TaskFormActivity::class.java).apply {
                    putExtra("task_id", task.id)
                })
            }
        )
        recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        attachSwipeHelper()
        rootLayout.addView(recycler)

        // New Task Button
        newTaskBtn = Button(this).apply {
            text = "$ + NEW_TASK"
            setOnClickListener { startActivity(Intent(this@MainActivity, TaskFormActivity::class.java)) }
        }
        rootLayout.addView(newTaskBtn)

        applyThemeAndRefresh()

        if (intent?.getBooleanExtra("open_form", false) == true) {
            startActivity(Intent(this, TaskFormActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        applyThemeAndRefresh()

        if (intent?.getBooleanExtra("open_form", false) == true) {
            startActivity(Intent(this, TaskFormActivity::class.java))
        }
    }

    private fun applyThemeAndRefresh() {
        val mode = repo.getThemeMode()
        palette = TerminalTheme.palette(mode)
        rootLayout.setBackgroundColor(palette.bg)

        headerTv.text = "$ ciro-task [${mode.name}]"
        TerminalTheme.styleText(headerTv, palette.accent, 13f, true)

        TerminalTheme.styleText(themeBtn, palette.fg, 10f, true)
        TerminalTheme.applySharpBorder(themeBtn, palette.surface, palette.border)

        TerminalTheme.styleText(searchEt, palette.fg, 12f)
        searchEt.setHintTextColor(palette.fgMuted)
        TerminalTheme.applySharpBorder(searchEt, palette.surface, palette.border)

        TerminalTheme.styleText(newTaskBtn, palette.bg, 12f, true)
        TerminalTheme.applySharpBorder(newTaskBtn, palette.accent, palette.border)

        renderScopeTabs()
        renderCategoryChips()
        refreshList()
    }

    private fun renderScopeTabs() {
        scopeRow.removeAllViews()
        listOf("TODAY", "NEXT_7D", "ALL", "SELESAI").forEach { sc ->
            val b = Button(this).apply {
                text = sc
                setPadding(14, 4, 14, 4)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 6, 0) }
                setOnClickListener { currentScope = sc; renderScopeTabs(); refreshList() }
            }
            val active = sc == currentScope
            TerminalTheme.styleText(b, if (active) palette.bg else palette.fg, 10f, active)
            TerminalTheme.applySharpBorder(b, if (active) palette.accent else palette.surface, palette.border)
            scopeRow.addView(b)
        }
    }

    private fun renderCategoryChips() {
        chipRow.removeAllViews()
        val codes = listOf("ALL") + repo.getCategories().map { it.code }
        codes.forEach { code ->
            val b = Button(this).apply {
                text = "[$code]"
                setPadding(12, 4, 12, 4)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 6, 0) }
                setOnClickListener { currentCat = code; renderCategoryChips(); refreshList() }
            }
            val active = code == currentCat
            TerminalTheme.styleText(b, if (active) palette.bg else palette.fgMuted, 10f, active)
            TerminalTheme.applySharpBorder(b, if (active) palette.accent else palette.surface, palette.border)
            chipRow.addView(b)
        }
    }

    private fun refreshList() {
        val all = repo.getTasks()
        val calStart = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val todayEnd = calStart + 86_400_000L
        val next7End = calStart + 7 * 86_400_000L

        val filtered = all.filter { t ->
            val scopeOk = when (currentScope) {
                "TODAY" -> !t.isDone && t.dateMillis < todayEnd
                "NEXT_7D" -> !t.isDone && t.dateMillis < next7End
                "SELESAI" -> t.isDone
                else -> true
            }
            val catOk = currentCat == "ALL" || t.categoryCode == currentCat
            val searchOk = searchQuery.isEmpty() ||
                t.title.contains(searchQuery, ignoreCase = true) ||
                t.notes.contains(searchQuery, ignoreCase = true)
            scopeOk && catOk && searchOk
        }
        adapter.update(filtered, palette)
    }

    private fun attachSwipeHelper() {
        val cb = object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val pos = vh.adapterPosition
                if (pos == RecyclerView.NO_POSITION) return
                val task = adapter.getItemAt(pos)
                if (direction == ItemTouchHelper.RIGHT) {
                    repo.upsertTask(task.copy(isDone = true, completedAtMillis = System.currentTimeMillis()))
                    refreshList()
                    Snackbar.make(rootLayout, "[DONE] ${task.title}", Snackbar.LENGTH_SHORT).show()
                } else {
                    repo.deleteTask(task.id)
                    refreshList()
                    Snackbar.make(rootLayout, "[DELETED] ${task.title}", Snackbar.LENGTH_LONG)
                        .setAction("UNDO") {
                            repo.upsertTask(task)
                            refreshList()
                        }.show()
                }
            }

            override fun onChildDraw(
                c: Canvas, rv: RecyclerView, vh: RecyclerView.ViewHolder,
                dX: Float, dY: Float, actionState: Int, isCurrentlyActive: Boolean
            ) {
                super.onChildDraw(c, rv, vh, dX, dY, actionState, isCurrentlyActive)
            }
        }
        ItemTouchHelper(cb).attachToRecyclerView(recycler)
    }
}
