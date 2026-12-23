package com.abhishek.voicenote

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {
    private lateinit var contentContainer: FrameLayout
    private lateinit var topTitle: TextView
    private lateinit var fab: ImageButton
    private lateinit var navBar: LinearLayout
    private val navIcons = mutableListOf<ImageView>()

    private val notes = mutableListOf<NoteItem>()
    private var currentTab = 0
    private var activeFolder: String? = null
    private var searchQuery = ""
    private var editingNote: NoteItem? = null
    private var editorBlocksContainer: LinearLayout? = null
    private var editorStatusTv: TextView? = null
    private var editorHighlightQuery = ""
    private var pendingInsertIndex: Int = 0 // Default 0 = newest on top

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var useHindiTts = true
    private var ttsSpeed = 1.0f
    private var ttsPitch = 1.0f

    // New Settings: Recorded Voice Speed & Seek Step
    private var audioSpeed = 1.0f
    private var seekStepSec = 10

    private var mediaRecorder: MediaRecorder? = null
    private var mediaPlayer: MediaPlayer? = null
    private var isRecording = false
    private var recordingFile: File? = null
    private var recordStartMs: Long = 0L
    private var playingBlockId: Long = -1L

    private val accentColors = listOf("#E5C07B", "#7CE0C3", "#E06C75", "#61AFEF", "#D19A66")

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val note = editingNote ?: return@registerForActivityResult
        if (uri != null) {
            saveUriAndOpenCrop(uri, note, pendingInsertIndex)
        }
    }

    private val backupCreateLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) exportBackupZip(uri)
    }

    private val backupRestoreLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) importBackupZip(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#14171F")
        window.navigationBarColor = Color.parseColor("#14171F")
        loadSettings()
        tts = TextToSpeech(this, this)
        loadNotes()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0E1015"))
            layoutParams = ViewGroup.LayoutParams(-1, -1)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#14171F"))
            setPadding(dp(18), dp(14), dp(14), dp(14))
        }
        topTitle = TextView(this).apply {
            text = "VoiceNote Pro"
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F2F4F8"))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        topBar.addView(topTitle)
        root.addView(topBar)

        val frame = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        contentContainer = FrameLayout(this).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) }
        frame.addView(contentContainer)

        fab = ImageButton(this).apply {
            setImageResource(R.drawable.ic_add)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#7CE0C3"))
                cornerRadius = dp(18).toFloat()
            }
            elevation = dp(6).toFloat()
            setOnClickListener { openFullNoteEditor(null) }
        }
        frame.addView(
            fab,
            FrameLayout.LayoutParams(dp(58), dp(58)).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(0, 0, dp(20), dp(20))
            }
        )
        root.addView(frame)

        navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#14171F"))
            setPadding(0, dp(10), 0, dp(10))
        }
        listOf(R.drawable.ic_notes, R.drawable.ic_folder, R.drawable.ic_calendar, R.drawable.ic_search, R.drawable.ic_more)
            .forEachIndexed { idx, resId ->
                val btn = ImageView(this).apply {
                    setImageResource(resId)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
                    setOnClickListener { switchTab(idx) }
                }
                navIcons.add(btn)
                navBar.addView(btn)
            }
        root.addView(navBar)
        setContentView(root)
        switchTab(0)
        handleIncomingShare(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.let { handleIncomingShare(it) }
    }

    private fun handleIncomingShare(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (uri != null) {
                val newNote = NoteItem(
                    title = "Shared Image",
                    folder = "rough",
                    timeLabel = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()),
                    accentHex = accentColors[notes.size % accentColors.size]
                )
                notes.add(0, newNote)
                openFullNoteEditor(newNote)
                saveUriAndOpenCrop(uri, newNote, 0)
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = if (useHindiTts) Locale("hi", "IN") else Locale("en", "IN")
            tts?.setSpeechRate(ttsSpeed)
            tts?.setPitch(ttsPitch)
            ttsReady = true
        }
    }

    private fun switchTab(index: Int) {
        stopRecordingIfActive()
        stopAudioPlayback()
        editingNote = null
        editorBlocksContainer = null
        editorHighlightQuery = ""
        currentTab = index
        navBar.visibility = View.VISIBLE
        if (index != 0) activeFolder = null
        navIcons.forEachIndexed { i, iv ->
            iv.setColorFilter(if (i == index) Color.parseColor("#7CE0C3") else Color.parseColor("#7D8597"))
        }
        fab.visibility = if (index <= 2) View.VISIBLE else View.GONE
        when (index) {
            0 -> renderNotesScreen()
            1 -> renderFoldersScreen()
            2 -> renderCalendarScreen()
            3 -> renderSearchScreen()
            4 -> renderMoreScreen()
        }
    }

    // ---------- 1. NOTES LIST ----------
    private fun renderNotesScreen() {
        topTitle.text = activeFolder?.replaceFirstChar { it.uppercase() } ?: "VoiceNote Pro"
        contentContainer.removeAllViews()
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(90))
        }
        val visible = if (activeFolder != null) notes.filter { it.folder == activeFolder } else notes
        if (visible.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "Tap + to create a note"
                setTextColor(Color.parseColor("#7D8597"))
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(80), dp(24), dp(24))
            })
        } else {
            visible.forEach { list.addView(buildNoteCard(it)) }
        }
        scroll.addView(list)
        contentContainer.addView(scroll)
    }

    private fun buildNoteCard(note: NoteItem, highlight: String = ""): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#191C24"))
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, dp(10)) }
            setOnClickListener { openFullNoteEditor(note, highlight) }
        }
        card.addView(View(this).apply {
            setBackgroundColor(Color.parseColor(note.accentHex))
            layoutParams = LinearLayout.LayoutParams(dp(4), -1)
        })
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(TextView(this).apply {
            text = applyHighlight(note.title.ifBlank { "Untitled Note" }, highlight)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F2F4F8"))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        row.addView(TextView(this).apply {
            text = note.timeLabel
            textSize = 12f
            setTextColor(Color.parseColor("#9AA0B0"))
        })
        body.addView(row)

        val audioBlocks = note.blocks.filter { it.type == "audio" && File(it.filePath).exists() }
        val firstAudio = audioBlocks.firstOrNull()
        val imgCount = note.blocks.count { it.type == "image" }

        val infoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        val isPlayingThis = firstAudio != null && playingBlockId == firstAudio.id
        infoRow.addView(ImageButton(this).apply {
            setImageResource(if (isPlayingThis) R.drawable.ic_stop else R.drawable.ic_play)
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            setOnClickListener {
                if (firstAudio != null) togglePlayBlock(firstAudio)
                else openFullNoteEditor(note, highlight)
            }
        })
        infoRow.addView(TextView(this).apply {
            val parts = mutableListOf<String>()
            if (audioBlocks.isNotEmpty()) parts.add("${audioBlocks.size} audio")
            if (imgCount > 0) parts.add("$imgCount img")
            text = if (parts.isEmpty()) "Tap to open" else parts.joinToString(" • ")
            textSize = 12f
            setTextColor(if (audioBlocks.isNotEmpty()) Color.parseColor("#7CE0C3") else Color.parseColor("#7D8597"))
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        infoRow.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_tts)
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            setOnClickListener { speakText(getFullNoteText(note)) }
        })
        body.addView(infoRow)
        card.addView(body)
        return card
    }

    // ---------- FULL-SCREEN BLOCK EDITOR (NEWEST ON TOP + INSERT ANYWHERE + SEEK) ----------
    private fun openFullNoteEditor(existing: NoteItem?, highlight: String = "") {
        val isNew = existing == null
        val note = existing ?: NoteItem(
            title = "",
            folder = activeFolder ?: "rough",
            timeLabel = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()),
            accentHex = accentColors[notes.size % accentColors.size]
        )
        editorHighlightQuery = highlight
        editingNote = note
        pendingInsertIndex = 0
        fab.visibility = View.GONE
        navBar.visibility = View.GONE
        topTitle.text = if (isNew) "New Note" else "Edit Note"
        contentContainer.removeAllViews()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0E1015"))
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            isFillViewport = true
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(20))
        }

        val titleEt = EditText(this).apply {
            hint = "Title..."
            setText(applyHighlight(note.title, highlight))
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F2F4F8"))
            setHintTextColor(Color.parseColor("#6B7280"))
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(4), dp(2), dp(4), dp(6))
        }
        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(6))
        }
        val folderEt = EditText(this).apply {
            hint = "Folder"
            setText(note.folder)
            textSize = 12f
            setTextColor(Color.parseColor("#E5C07B"))
            setHintTextColor(Color.parseColor("#6B7280"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(8).toFloat() }
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val langBtn = Button(this).apply {
            text = if (useHindiTts) "HI" else "EN"
            textSize = 11f
            setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#E5C07B")); cornerRadius = dp(8).toFloat() }
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(32)).apply { setMargins(dp(8), 0, 0, 0) }
            setOnClickListener {
                useHindiTts = !useHindiTts
                saveSettings()
                text = if (useHindiTts) "HI" else "EN"
                tts?.language = if (useHindiTts) Locale("hi", "IN") else Locale("en", "IN")
            }
        }
        metaRow.addView(folderEt)
        metaRow.addView(langBtn)

        val statusTv = TextView(this).apply {
            val count = note.blocks.count { it.type == "audio" }
            text = "$count record(s)  •  Speed: ${String.format(Locale.US, "%.1fx", audioSpeed)}  •  Seek: ±${seekStepSec}s"
            textSize = 11f
            setTextColor(Color.parseColor("#7CE0C3"))
            setPadding(dp(4), 0, dp(4), dp(6))
        }
        editorStatusTv = statusTv

        val blocksBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        editorBlocksContainer = blocksBox

        inner.addView(titleEt)
        inner.addView(metaRow)
        inner.addView(statusTv)
        inner.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#252A36"))
            layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, 0, 0, dp(6)) }
        })
        inner.addView(blocksBox)
        scroll.addView(inner)
        root.addView(scroll)

        rebuildEditorBlocks(note)

        // Bottom Toolbar: +Text | Record | Image | TTS | Save
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#14171F"))
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        val textBtn = Button(this).apply {
            text = "+Text"
            textSize = 11f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#2E3440")); cornerRadius = dp(8).toFloat() }
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 0.9f).apply { setMargins(0, 0, dp(3), 0) }
        }
        val recBtn = Button(this).apply {
            text = "Record"
            textSize = 11f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#E06C75")); cornerRadius = dp(8).toFloat() }
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1.0f).apply { setMargins(dp(3), 0, dp(3), 0) }
        }
        val imgBtn = Button(this).apply {
            text = "Image"
            textSize = 11f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#3B4254")); cornerRadius = dp(8).toFloat() }
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 0.9f).apply { setMargins(dp(3), 0, dp(3), 0) }
        }
        val ttsBtn = Button(this).apply {
            text = "TTS"
            textSize = 11f
            setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#E5C07B")); cornerRadius = dp(8).toFloat() }
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 0.8f).apply { setMargins(dp(3), 0, dp(3), 0) }
        }
        val saveBtn = Button(this).apply {
            text = "Save"
            textSize = 11f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#61AFEF")); cornerRadius = dp(8).toFloat() }
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 0.9f).apply { setMargins(dp(3), 0, 0, 0) }
        }

        // New Text ALWAYS added at TOP (index 0)
        textBtn.setOnClickListener {
            note.blocks.add(0, NoteBlock(type = "text", text = ""))
            rebuildEditorBlocks(note)
        }
        recBtn.setOnClickListener {
            if (!isRecording) {
                pendingInsertIndex = 0
                if (ensureMicPermission()) startM4aRecording(note, recBtn, statusTv, 0)
            } else {
                finishM4aRecording(note, recBtn, statusTv, pendingInsertIndex)
            }
        }
        imgBtn.setOnClickListener {
            pendingInsertIndex = 0
            pickImageLauncher.launch("image/*")
        }
        ttsBtn.setOnClickListener {
            if (tts?.isSpeaking == true) {
                tts?.stop(); ttsBtn.text = "TTS"
            } else {
                speakText(titleEt.text.toString() + ". " + getFullNoteText(note)); ttsBtn.text = "Stop"
            }
        }
        saveBtn.setOnClickListener {
            stopRecordingIfActive()
            stopAudioPlayback()
            tts?.stop()
            note.title = titleEt.text.toString().trim().ifBlank { "Untitled Note" }
            note.folder = folderEt.text.toString().trim().ifBlank { "rough" }
            note.content = getFullNoteText(note)
            note.timeLabel = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            if (isNew && !notes.contains(note)) notes.add(0, note)
            saveNotes()
            switchTab(0)
        }

        bar.addView(textBtn); bar.addView(recBtn); bar.addView(imgBtn); bar.addView(ttsBtn); bar.addView(saveBtn)
        root.addView(bar)

        if (!isNew) {
            root.addView(TextView(this).apply {
                text = "Delete this note"
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#E06C75"))
                setPadding(0, dp(4), 0, dp(6))
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Delete Note?")
                        .setPositiveButton("Delete") { _, _ ->
                            note.blocks.forEach { if (it.filePath.isNotBlank()) File(it.filePath).delete() }
                            notes.remove(existing)
                            saveNotes()
                            switchTab(0)
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            })
        }
        contentContainer.addView(root)
    }

    private fun rebuildEditorBlocks(note: NoteItem) {
        val box = editorBlocksContainer ?: return
        box.removeAllViews()
        var audioIndex = 0
        note.blocks.forEachIndexed { idx, block ->
            when (block.type) {
                "text" -> {
                    val wrap = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.TOP
                        setPadding(dp(2), dp(2), dp(2), dp(2))
                    }
                    val et = EditText(this).apply {
                        hint = "Likho..."
                        setText(applyHighlight(block.text, editorHighlightQuery))
                        textSize = 15.5f
                        setLineSpacing(dp(3).toFloat(), 1.15f)
                        setTextColor(Color.parseColor("#F2F4F8"))
                        setHintTextColor(Color.parseColor("#5C6370"))
                        setBackgroundColor(Color.TRANSPARENT)
                        setPadding(dp(4), dp(4), dp(4), dp(4))
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                        addTextChangedListener(object : TextWatcher {
                            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                                block.text = s?.toString() ?: ""
                            }
                            override fun afterTextChanged(s: Editable?) {}
                        })
                    }
                    val insertBtn = TextView(this).apply {
                        text = "+"
                        textSize = 14f
                        setTextColor(Color.parseColor("#7CE0C3"))
                        setPadding(dp(6), dp(4), dp(6), dp(4))
                        setOnClickListener { showInsertMenu(note, idx + 1) }
                    }
                    val rm = TextView(this).apply {
                        text = "x"
                        textSize = 12f
                        setTextColor(Color.parseColor("#E06C75"))
                        setPadding(dp(6), dp(6), dp(4), dp(6))
                        setOnClickListener {
                            note.blocks.remove(block)
                            rebuildEditorBlocks(note)
                            saveNotes()
                        }
                    }
                    wrap.addView(et); wrap.addView(insertBtn); wrap.addView(rm)
                    box.addView(wrap)
                }
                "audio" -> {
                    audioIndex++
                    val num = audioIndex
                    val isPlayingThis = playingBlockId == block.id
                    // SLIM STRIP with Red Play Button + Backward/Forward Seek Buttons
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#191C24"))
                            cornerRadius = dp(8).toFloat()
                            setStroke(1, Color.parseColor(if (isPlayingThis) "#E06C75" else "#2A3040"))
                        }
                        setPadding(dp(6), dp(2), dp(6), dp(2))
                        layoutParams = LinearLayout.LayoutParams(-1, dp(34)).apply { setMargins(0, dp(3), 0, dp(3)) }
                    }
                    val playBtn = ImageButton(this).apply {
                        setImageResource(if (isPlayingThis) R.drawable.ic_stop else R.drawable.ic_play)
                        setColorFilter(Color.parseColor("#E06C75")) // RED PLAY ICON
                        setBackgroundColor(Color.TRANSPARENT)
                        layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
                        setOnClickListener { togglePlayBlock(block) }
                    }
                    val label = TextView(this).apply {
                        text = if (isPlayingThis) "Playing #$num" else "Rec #$num • ${formatDuration(block.durationSec)}"
                        textSize = 12f
                        setTextColor(Color.parseColor(if (isPlayingThis) "#E5C07B" else "#7CE0C3"))
                        setPadding(dp(6), 0, dp(4), 0)
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    }
                    val backBtn = TextView(this).apply {
                        text = "-${seekStepSec}s"
                        textSize = 11f
                        setTextColor(Color.parseColor("#61AFEF"))
                        setPadding(dp(6), dp(2), dp(6), dp(2))
                        setOnClickListener { seekActiveAudio(-seekStepSec * 1000) }
                    }
                    val fwdBtn = TextView(this).apply {
                        text = "+${seekStepSec}s"
                        textSize = 11f
                        setTextColor(Color.parseColor("#61AFEF"))
                        setPadding(dp(6), dp(2), dp(6), dp(2))
                        setOnClickListener { seekActiveAudio(seekStepSec * 1000) }
                    }
                    val insertBtn = TextView(this).apply {
                        text = "+"
                        textSize = 13f
                        setTextColor(Color.parseColor("#7CE0C3"))
                        setPadding(dp(6), dp(2), dp(4), dp(2))
                        setOnClickListener { showInsertMenu(note, idx + 1) }
                    }
                    val del = TextView(this).apply {
                        text = "X"
                        textSize = 11f
                        setTextColor(Color.parseColor("#E06C75"))
                        setPadding(dp(6), dp(2), dp(4), dp(2))
                        setOnClickListener {
                            if (playingBlockId == block.id) stopAudioPlayback()
                            File(block.filePath).delete()
                            note.blocks.remove(block)
                            rebuildEditorBlocks(note)
                            saveNotes()
                        }
                    }
                    card.addView(playBtn); card.addView(label); card.addView(backBtn); card.addView(fwdBtn); card.addView(insertBtn); card.addView(del)
                    box.addView(card)
                }
                "image" -> {
                    val imgFile = File(block.filePath)
                    if (imgFile.exists()) {
                        val wrap = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(3), 0, dp(3)) }
                        }
                        // NATURAL FULL-WIDTH IMAGE (NO FIXED SPACE)
                        val iv = ImageView(this).apply {
                            setImageBitmap(BitmapFactory.decodeFile(imgFile.absolutePath))
                            adjustViewBounds = true
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            layoutParams = LinearLayout.LayoutParams(-1, -2)
                            setOnClickListener { showImageZoomDialog(imgFile, block, note) }
                        }
                        val actRow = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.END
                            setPadding(0, dp(2), 0, 0)
                        }
                        val addHere = TextView(this).apply {
                            text = "+ Insert here"
                            textSize = 11f
                            setTextColor(Color.parseColor("#E5C07B"))
                            setPadding(dp(8), dp(2), dp(10), dp(2))
                            setOnClickListener { showInsertMenu(note, idx + 1) }
                        }
                        val cropTv = TextView(this).apply {
                            text = "Zoom/Crop"
                            textSize = 11f
                            setTextColor(Color.parseColor("#7CE0C3"))
                            setPadding(dp(8), dp(2), dp(10), dp(2))
                            setOnClickListener { showImageZoomDialog(imgFile, block, note) }
                        }
                        val rm = TextView(this).apply {
                            text = "Remove"
                            textSize = 11f
                            setTextColor(Color.parseColor("#E06C75"))
                            setPadding(dp(8), dp(2), dp(4), dp(2))
                            setOnClickListener {
                                imgFile.delete()
                                note.blocks.remove(block)
                                rebuildEditorBlocks(note)
                                saveNotes()
                            }
                        }
                        actRow.addView(addHere); actRow.addView(cropTv); actRow.addView(rm)
                        wrap.addView(iv); wrap.addView(actRow)
                        box.addView(wrap)
                    }
                }
            }
        }
        val audioCount = note.blocks.count { it.type == "audio" }
        editorStatusTv?.text = "$audioCount record(s)  •  Speed: ${String.format(Locale.US, "%.1fx", audioSpeed)}  •  Seek: ±${seekStepSec}s"
    }

    // Insert Text / Record / Image at ANY position (even between two images)
    private fun showInsertMenu(note: NoteItem, insertAt: Int) {
        val opts = arrayOf("Add Text Here", "Add Image Here", "Record Audio Here")
        AlertDialog.Builder(this)
            .setTitle("Insert at position")
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> {
                        note.blocks.add(insertAt.coerceIn(0, note.blocks.size), NoteBlock(type = "text", text = ""))
                        rebuildEditorBlocks(note)
                    }
                    1 -> {
                        pendingInsertIndex = insertAt.coerceIn(0, note.blocks.size)
                        pickImageLauncher.launch("image/*")
                    }
                    2 -> {
                        if (ensureMicPermission()) {
                            pendingInsertIndex = insertAt.coerceIn(0, note.blocks.size)
                            val tv = editorStatusTv ?: return@setItems
                            val dummyBtn = Button(this)
                            startM4aRecording(note, dummyBtn, tv, pendingInsertIndex)
                            AlertDialog.Builder(this)
                                .setTitle("Recording Audio...")
                                .setMessage("Bolna shuru karo. Khatam hone par Stop dabao.")
                                .setPositiveButton("Stop & Save") { _, _ ->
                                    finishM4aRecording(note, dummyBtn, tv, pendingInsertIndex)
                                }
                                .setCancelable(false)
                                .show()
                        }
                    }
                }
            }.show()
    }

    // ---------- IMAGE COPY + 2-FINGER PINCH ZOOM & CROP ----------
    private fun saveUriAndOpenCrop(uri: Uri, note: NoteItem, insertAt: Int) {
        try {
            val outFile = File(filesDir, "img_${System.currentTimeMillis()}.jpg")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output -> input.copyTo(output) }
            }
            val block = NoteBlock(type = "image", filePath = outFile.absolutePath)
            note.blocks.add(insertAt.coerceIn(0, note.blocks.size), block)
            rebuildEditorBlocks(note)
            saveNotes()
            showImageZoomDialog(outFile, block, note)
        } catch (e: Exception) {
            Toast.makeText(this, "Image error", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showImageZoomDialog(imgFile: File, block: NoteBlock, note: NoteItem) {
        val original = BitmapFactory.decodeFile(imgFile.absolutePath) ?: return
        var scaleFactor = 1.0f
        var offsetX = 0f
        var offsetY = 0f
        var lastX = 0f
        var lastY = 0f

        val iv = ImageView(this).apply {
            setImageBitmap(original)
            scaleType = ImageView.ScaleType.MATRIX
            layoutParams = LinearLayout.LayoutParams(-1, dp(400))
            setBackgroundColor(Color.BLACK)
        }
        val mat = Matrix()
        fun applyMatrix() {
            mat.reset()
            mat.postScale(scaleFactor, scaleFactor, iv.width / 2f, iv.height / 2f)
            mat.postTranslate(offsetX, offsetY)
            iv.imageMatrix = mat
        }
        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                scaleFactor = (scaleFactor * d.scaleFactor).coerceIn(0.4f, 6.0f)
                applyMatrix()
                return true
            }
        })
        iv.setOnTouchListener { _, ev ->
            scaleDetector.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastX = ev.x; lastY = ev.y }
                MotionEvent.ACTION_MOVE -> if (!scaleDetector.isInProgress) {
                    offsetX += ev.x - lastX
                    offsetY += ev.y - lastY
                    lastX = ev.x; lastY = ev.y
                    applyMatrix()
                }
            }
            true
        }

        val hint = TextView(this).apply {
            text = "2 ungli se pinch zoom karo aur drag karke Crop karo"
            textSize = 12f
            setTextColor(Color.parseColor("#9AA0B0"))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(hint); addView(iv) }

        AlertDialog.Builder(this)
            .setTitle("Zoom & Crop")
            .setView(box)
            .setPositiveButton("Save Crop") { _, _ ->
                if (iv.width > 0 && iv.height > 0) {
                    val outBmp = Bitmap.createBitmap(iv.width, iv.height, Bitmap.Config.ARGB_8888)
                    val c = Canvas(outBmp)
                    c.drawColor(Color.BLACK)
                    iv.draw(c)
                    FileOutputStream(imgFile).use { outBmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    rebuildEditorBlocks(note)
                    saveNotes()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // ---------- RECORD & PLAY (.M4A + SPEED + SEEK) ----------
    private fun startM4aRecording(note: NoteItem, recBtn: Button, statusTv: TextView, insertAt: Int) {
        val outFile = File(filesDir, "rec_${note.id}_${System.currentTimeMillis()}.m4a")
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioSamplingRate(44100)
            mr.setAudioEncodingBitRate(96000)
            mr.setOutputFile(outFile.absolutePath)
            mr.prepare()
            mr.start()
            mediaRecorder = mr
            recordingFile = outFile
            recordStartMs = System.currentTimeMillis()
            pendingInsertIndex = insertAt
            isRecording = true
            recBtn.text = "Stop"
            statusTv.text = "Recording..."
        } catch (e: Exception) {
            mr.release()
            Toast.makeText(this, "Mic error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun finishM4aRecording(note: NoteItem, recBtn: Button, statusTv: TextView, insertAt: Int) {
        val mr = mediaRecorder ?: return
        val file = recordingFile ?: return
        val durSec = ((System.currentTimeMillis() - recordStartMs) / 1000L).toInt().coerceAtLeast(1)
        try { mr.stop() } catch (_: Exception) {}
        mr.release()
        mediaRecorder = null
        isRecording = false
        recBtn.text = "Record"

        if (file.exists() && file.length() > 500) {
            note.blocks.add(insertAt.coerceIn(0, note.blocks.size), NoteBlock(type = "audio", filePath = file.absolutePath, durationSec = durSec))
            saveNotes()
            rebuildEditorBlocks(note)
        } else {
            statusTv.text = "Too short"
        }
    }

    private fun stopRecordingIfActive() {
        if (isRecording) {
            try { mediaRecorder?.stop() } catch (_: Exception) {}
            mediaRecorder?.release(); mediaRecorder = null; isRecording = false
        }
    }

    private fun togglePlayBlock(block: NoteBlock) {
        if (playingBlockId == block.id) { stopAudioPlayback(); return }
        stopAudioPlayback()
        val file = File(block.filePath)
        if (!file.exists()) return
        try {
            val mp = MediaPlayer()
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener { stopAudioPlayback() }
            mp.prepare()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                mp.playbackParams = PlaybackParams().setSpeed(audioSpeed)
            }
            mp.start()
            mediaPlayer = mp
            playingBlockId = block.id
            editingNote?.let { rebuildEditorBlocks(it) } ?: run { if (currentTab == 0) renderNotesScreen() }
        } catch (e: Exception) {
            Toast.makeText(this, "Play error", Toast.LENGTH_SHORT).show()
        }
    }

    private fun seekActiveAudio(deltaMs: Int) {
        val mp = mediaPlayer ?: run {
            Toast.makeText(this, "Pehle record play karo", Toast.LENGTH_SHORT).show()
            return
        }
        val target = (mp.currentPosition + deltaMs).coerceIn(0, mp.duration)
        mp.seekTo(target)
    }

    private fun stopAudioPlayback() {
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        mediaPlayer?.release(); mediaPlayer = null; playingBlockId = -1L
        editingNote?.let { rebuildEditorBlocks(it) } ?: run { if (currentTab == 0) renderNotesScreen() }
    }

    // ---------- BACKUP & RESTORE ----------
    private fun exportBackupZip(uri: Uri) {
        try {
            saveNotes()
            contentResolver.openOutputStream(uri)?.use { os ->
                ZipOutputStream(BufferedOutputStream(os)).use { zos ->
                    val json = getSharedPreferences("voicenote_db", Context.MODE_PRIVATE).getString("notes", "[]") ?: "[]"
                    zos.putNextEntry(ZipEntry("notes.json")); zos.write(json.toByteArray()); zos.closeEntry()
                    filesDir.listFiles()?.forEach { f ->
                        if (f.isFile && (f.name.endsWith(".m4a") || f.name.endsWith(".jpg"))) {
                            zos.putNextEntry(ZipEntry("media/${f.name}"))
                            FileInputStream(f).use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                    }
                }
            }
            Toast.makeText(this, "Backup saved!", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Backup failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun importBackupZip(uri: Uri) {
        try {
            contentResolver.openInputStream(uri)?.use { ins ->
                ZipInputStream(BufferedInputStream(ins)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (entry.name == "notes.json") {
                            getSharedPreferences("voicenote_db", Context.MODE_PRIVATE).edit().putString("notes", zis.readBytes().toString(Charsets.UTF_8)).apply()
                        } else if (entry.name.startsWith("media/")) {
                            FileOutputStream(File(filesDir, File(entry.name).name)).use { zis.copyTo(it) }
                        }
                        zis.closeEntry(); entry = zis.nextEntry
                    }
                }
            }
            notes.clear(); loadNotes(); switchTab(0)
            Toast.makeText(this, "Backup restored!", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Restore failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun getFullNoteText(note: NoteItem): String = note.blocks.filter { it.type == "text" }.joinToString("\n") { it.text }.trim()

    override fun onBackPressed() {
        if (editingNote != null) { stopRecordingIfActive(); stopAudioPlayback(); tts?.stop(); switchTab(currentTab) }
        else super.onBackPressed()
    }

    // ---------- 2. FOLDERS ----------
    private fun renderFoldersScreen() {
        topTitle.text = "Folders"; contentContainer.removeAllViews()
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(90)) }
        notes.groupBy { it.folder }.forEach { (folderName, items) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(12).toFloat() }
                setPadding(dp(16), dp(16), dp(16), dp(16))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, dp(10)) }
                setOnClickListener { activeFolder = folderName; switchTab(0) }
            }
            row.addView(ImageView(this).apply { setImageResource(R.drawable.ic_folder); setColorFilter(Color.parseColor("#7CE0C3")); layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)) })
            row.addView(TextView(this).apply { text = folderName; textSize = 17f; setTextColor(Color.parseColor("#F2F4F8")); setPadding(dp(14), 0, dp(10), 0); layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            row.addView(TextView(this).apply { text = items.size.toString(); textSize = 13f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#E5C07B")); background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_pill_gold); setPadding(dp(14), dp(4), dp(14), dp(4)) })
            list.addView(row)
        }
        scroll.addView(list); contentContainer.addView(scroll)
    }

    // ---------- 3. CALENDAR ----------
    private fun renderCalendarScreen() {
        val cal = Calendar.getInstance(); val monthName = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(cal.time); val today = cal.get(Calendar.DAY_OF_MONTH)
        topTitle.text = "Calendar"; contentContainer.removeAllViews()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(12), dp(10), dp(12)) }
        root.addView(TextView(this).apply { text = monthName; textSize = 18f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#F2F4F8")); gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(14)) })
        val daysRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN").forEachIndexed { i, d ->
            daysRow.addView(TextView(this).apply { text = d; textSize = 12f; gravity = Gravity.CENTER; setTextColor(when (i) { 5 -> Color.parseColor("#61AFEF"); 6 -> Color.parseColor("#E06C75"); else -> Color.parseColor("#9AA0B0") }); layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        }
        root.addView(daysRow)
        for (w in 0 until 5) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(-1, dp(76)) }
            for (d in 0 until 7) {
                val num = w * 7 + d + 1
                row.addView(TextView(this).apply {
                    text = if (num <= 31) num.toString() else ""; textSize = 15f; gravity = Gravity.TOP or Gravity.START; setPadding(dp(8), dp(6), dp(6), dp(6))
                    setTextColor(when (d) { 5 -> Color.parseColor("#61AFEF"); 6 -> Color.parseColor("#E06C75"); else -> Color.parseColor("#F2F4F8") })
                    background = GradientDrawable().apply { setColor(Color.parseColor("#14171F")); if (num == today) setStroke(dp(2), Color.parseColor("#61AFEF")) else setStroke(1, Color.parseColor("#252A36")) }
                    layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(1), dp(1), dp(1), dp(1)) }
                })
            }
            root.addView(row)
        }
        contentContainer.addView(root)
    }

    // ---------- 4. SEARCH ----------
    private fun renderSearchScreen() {
        topTitle.text = "Search"; contentContainer.removeAllViews()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12)) }
        val et = EditText(this).apply {
            hint = "Search notes..."; setText(searchQuery); setTextColor(Color.parseColor("#F2F4F8")); setHintTextColor(Color.parseColor("#7D8597"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(12).toFloat(); setStroke(dp(1), Color.parseColor("#D19A66")) }
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        root.addView(et)
        val resultBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        root.addView(ScrollView(this).apply { addView(resultBox) })
        fun update(q: String) { searchQuery = q; resultBox.removeAllViews(); notes.filter { q.isBlank() || it.title.contains(q, true) || getFullNoteText(it).contains(q, true) }.forEach { resultBox.addView(buildNoteCard(it, q)) } }
        et.addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { update(s?.toString() ?: "") }; override fun afterTextChanged(s: Editable?) {} })
        update(searchQuery); contentContainer.addView(root)
    }

    // ---------- 5. SETTINGS (TTS + RECORDED VOICE SPEED + SEEK STEP + BACKUP) ----------
    private fun renderMoreScreen() {
        topTitle.text = "Settings"; contentContainer.removeAllViews()
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }

        // Recorded Audio Controls Card
        val aCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(14).toFloat() }
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        aCard.addView(TextView(this).apply { text = "Recorded Voice Controls"; textSize = 17f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#E06C75")); setPadding(0, 0, 0, dp(10)) })

        val recSpeedLabel = TextView(this).apply { text = String.format(Locale.US, "Voice Playback Speed: %.2fx", audioSpeed); setTextColor(Color.parseColor("#F2F4F8")); textSize = 14f }
        val recSpeedSeek = SeekBar(this).apply {
            max = 200 // 0.50 to 2.50
            progress = ((audioSpeed - 0.5f) * 100).toInt().coerceIn(0, 200)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { audioSpeed = 0.5f + p / 100f; recSpeedLabel.text = String.format(Locale.US, "Voice Playback Speed: %.2fx", audioSpeed) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}; override fun onStopTrackingTouch(sb: SeekBar?) { saveSettings() }
            })
        }
        aCard.addView(recSpeedLabel); aCard.addView(recSpeedSeek)

        val seekLabel = TextView(this).apply { text = "Forward / Backward Step: ${seekStepSec}s (1s–30s)"; setTextColor(Color.parseColor("#F2F4F8")); textSize = 14f; setPadding(0, dp(12), 0, 0) }
        val seekBar = SeekBar(this).apply {
            max = 29 // 1..30
            progress = (seekStepSec - 1).coerceIn(0, 29)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { seekStepSec = p + 1; seekLabel.text = "Forward / Backward Step: ${seekStepSec}s (1s–30s)" }
                override fun onStartTrackingTouch(sb: SeekBar?) {}; override fun onStopTrackingTouch(sb: SeekBar?) { saveSettings() }
            })
        }
        aCard.addView(seekLabel); aCard.addView(seekBar)
        root.addView(aCard)

        // TTS Controls Card
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(14).toFloat() }
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(14), 0, 0) }
        }
        card.addView(TextView(this).apply { text = "TTS Voice Settings"; textSize = 17f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#7CE0C3")); setPadding(0, 0, 0, dp(10)) })

        val speedLabel = TextView(this).apply { text = String.format(Locale.US, "TTS Speed: %.2fx", ttsSpeed); setTextColor(Color.parseColor("#F2F4F8")); textSize = 14f }
        val speedSeek = SeekBar(this).apply {
            max = 150; progress = ((ttsSpeed - 0.5f) * 100).toInt().coerceIn(0, 150)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { ttsSpeed = 0.5f + p / 100f; speedLabel.text = String.format(Locale.US, "TTS Speed: %.2fx", ttsSpeed); tts?.setSpeechRate(ttsSpeed) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}; override fun onStopTrackingTouch(sb: SeekBar?) { saveSettings() }
            })
        }
        card.addView(speedLabel); card.addView(speedSeek)

        val pitchLabel = TextView(this).apply { text = String.format(Locale.US, "TTS Pitch: %.2fx", ttsPitch); setTextColor(Color.parseColor("#F2F4F8")); textSize = 14f; setPadding(0, dp(12), 0, 0) }
        val pitchSeek = SeekBar(this).apply {
            max = 150; progress = ((ttsPitch - 0.5f) * 100).toInt().coerceIn(0, 150)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { ttsPitch = 0.5f + p / 100f; pitchLabel.text = String.format(Locale.US, "TTS Pitch: %.2fx", ttsPitch); tts?.setPitch(ttsPitch) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}; override fun onStopTrackingTouch(sb: SeekBar?) { saveSettings() }
            })
        }
        card.addView(pitchLabel); card.addView(pitchSeek)

        card.addView(Switch(this).apply {
            text = "Use Hindi Voice (hi-IN)"; setTextColor(Color.parseColor("#F2F4F8")); isChecked = useHindiTts; setPadding(0, dp(12), 0, dp(10))
            setOnCheckedChangeListener { _, checked -> useHindiTts = checked; tts?.language = if (checked) Locale("hi", "IN") else Locale("en", "IN"); saveSettings() }
        })
        root.addView(card)

        // Backup Card
        val bCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(14).toFloat() }
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(14), 0, 0) }
        }
        bCard.addView(TextView(this).apply { text = "Backup & Restore"; textSize = 17f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#E5C07B")); setPadding(0, 0, 0, dp(10)) })
        bCard.addView(Button(this).apply {
            text = "Backup All Notes (ZIP)"; setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#7CE0C3")); cornerRadius = dp(10).toFloat() }
            setOnClickListener { backupCreateLauncher.launch("VoiceNotePro_Backup_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}.zip") }
        })
        bCard.addView(Button(this).apply {
            text = "Restore Backup ZIP"; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#61AFEF")); cornerRadius = dp(10).toFloat() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(8), 0, 0) }
            setOnClickListener { backupRestoreLauncher.launch(arrayOf("application/zip")) }
        })
        root.addView(bCard)

        scroll.addView(root); contentContainer.addView(scroll)
    }

    private fun speakText(text: String) {
        if (!ttsReady || text.isBlank()) return
        val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
        tts?.language = if (hasDevanagari || useHindiTts) Locale("hi", "IN") else Locale("en", "IN")
        tts?.setSpeechRate(ttsSpeed); tts?.setPitch(ttsPitch)
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tts")
    }

    private fun ensureMicPermission(): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
            return false
        }
        return true
    }

    private fun formatDuration(sec: Int): String = String.format(Locale.US, "%d:%02d", sec / 60, sec % 60)

    private fun applyHighlight(text: String, query: String): CharSequence {
        if (query.isBlank() || text.isBlank()) return text
        val span = SpannableString(text)
        val lowerText = text.lowercase()
        val lowerQuery = query.lowercase()
        var idx = lowerText.indexOf(lowerQuery)
        while (idx >= 0) {
            span.setSpan(BackgroundColorSpan(Color.parseColor("#D19A66")), idx, idx + query.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            span.setSpan(ForegroundColorSpan(Color.parseColor("#0E1015")), idx, idx + query.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            idx = lowerText.indexOf(lowerQuery, idx + query.length)
        }
        return span
    }

    private fun saveSettings() {
        getSharedPreferences("voicenote_settings", Context.MODE_PRIVATE).edit()
            .putFloat("ttsSpeed", ttsSpeed).putFloat("ttsPitch", ttsPitch)
            .putBoolean("useHindiTts", useHindiTts)
            .putFloat("audioSpeed", audioSpeed).putInt("seekStepSec", seekStepSec).apply()
    }

    private fun loadSettings() {
        val sp = getSharedPreferences("voicenote_settings", Context.MODE_PRIVATE)
        ttsSpeed = sp.getFloat("ttsSpeed", 1.0f); ttsPitch = sp.getFloat("ttsPitch", 1.0f)
        useHindiTts = sp.getBoolean("useHindiTts", true)
        audioSpeed = sp.getFloat("audioSpeed", 1.0f); seekStepSec = sp.getInt("seekStepSec", 10)
    }

    private fun saveNotes() {
        val arr = JSONArray()
        notes.forEach { n ->
            val bArr = JSONArray()
            n.blocks.forEach { b ->
                bArr.put(JSONObject().apply { put("id", b.id); put("type", b.type); put("text", b.text); put("filePath", b.filePath); put("durationSec", b.durationSec) })
            }
            arr.put(JSONObject().apply {
                put("id", n.id); put("title", n.title); put("content", n.content); put("folder", n.folder)
                put("timeLabel", n.timeLabel); put("accentHex", n.accentHex); put("blocks", bArr)
            })
        }
        getSharedPreferences("voicenote_db", Context.MODE_PRIVATE).edit().putString("notes", arr.toString()).apply()
    }

    private fun loadNotes() {
        val raw = getSharedPreferences("voicenote_db", Context.MODE_PRIVATE).getString("notes", null) ?: run {
            notes.add(NoteItem(1, "Hamko kal kama hai", "Kal subah kaam complete karna hai.", "rough", "8:27 pm", "#E5C07B"))
            return
        }
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val blocks = mutableListOf<NoteBlock>()
            val bArr = o.optJSONArray("blocks")
            if (bArr != null) {
                for (j in 0 until bArr.length()) {
                    val b = bArr.getJSONObject(j)
                    blocks.add(NoteBlock(b.getLong("id"), b.getString("type"), b.optString("text", ""), b.optString("filePath", ""), b.optInt("durationSec", 0)))
                }
            }
            notes.add(NoteItem(o.getLong("id"), o.getString("title"), o.optString("content", ""), o.optString("folder", "rough"), o.optString("timeLabel", ""), o.optString("accentHex", "#E5C07B"), null, 0, blocks))
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    override fun onDestroy() { stopRecordingIfActive(); stopAudioPlayback(); tts?.shutdown(); super.onDestroy() }
}
