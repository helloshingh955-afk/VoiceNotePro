package com.abhishek.voicenote

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.media.MediaRecorder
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
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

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

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var useHindiTts = true
    private var ttsSpeed = 1.0f
    private var ttsPitch = 1.0f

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
            try {
                val outFile = File(filesDir, "img_${System.currentTimeMillis()}.jpg")
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(outFile).use { output -> input.copyTo(output) }
                }
                note.blocks.add(NoteBlock(type = "image", filePath = outFile.absolutePath))
                note.blocks.add(NoteBlock(type = "text", text = ""))
                rebuildEditorBlocks(note)
                saveNotes()
            } catch (e: Exception) {
                Toast.makeText(this, "Image add failed", Toast.LENGTH_SHORT).show()
            }
        }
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
                text = "Tap + to create a note with Text, Voice Records & Images"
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
            setOnClickListener { openFullNoteEditor(note) }
        }
        card.addView(View(this).apply {
            setBackgroundColor(Color.parseColor(note.accentHex))
            layoutParams = LinearLayout.LayoutParams(dp(4), -1)
        })
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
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
            setPadding(0, dp(8), 0, 0)
        }
        val isPlayingThis = firstAudio != null && playingBlockId == firstAudio.id
        infoRow.addView(ImageButton(this).apply {
            setImageResource(if (isPlayingThis) R.drawable.ic_stop else R.drawable.ic_play)
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener {
                if (firstAudio != null) togglePlayBlock(firstAudio)
                else openFullNoteEditor(note)
            }
        })
        infoRow.addView(TextView(this).apply {
            val parts = mutableListOf<String>()
            if (audioBlocks.isNotEmpty()) parts.add("${audioBlocks.size} audio")
            if (imgCount > 0) parts.add("$imgCount img")
            text = if (parts.isEmpty()) "Tap to write or record" else parts.joinToString(" • ")
            textSize = 13f
            setTextColor(if (audioBlocks.isNotEmpty()) Color.parseColor("#7CE0C3") else Color.parseColor("#7D8597"))
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        infoRow.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_tts)
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            setOnClickListener { speakText(getFullNoteText(note)) }
        })
        body.addView(infoRow)
        card.addView(body)
        return card
    }

    // ---------- FULL-SCREEN BLOCK EDITOR (100+ RECORDS + TEXT + IMAGES) ----------
    private fun openFullNoteEditor(existing: NoteItem?) {
        val isNew = existing == null
        val note = existing ?: NoteItem(
            title = "",
            folder = activeFolder ?: "rough",
            timeLabel = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()),
            accentHex = accentColors[notes.size % accentColors.size]
        )
        // Migrate old single-text note into blocks if needed
        if (note.blocks.isEmpty()) {
            note.blocks.add(NoteBlock(type = "text", text = note.content))
        }
        editingNote = note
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
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }

        val titleEt = EditText(this).apply {
            hint = "Title..."
            setText(note.title)
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F2F4F8"))
            setHintTextColor(Color.parseColor("#6B7280"))
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(0, dp(4), 0, dp(8))
        }
        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val folderEt = EditText(this).apply {
            hint = "Folder (e.g. rough)"
            setText(note.folder)
            textSize = 13f
            setTextColor(Color.parseColor("#E5C07B"))
            setHintTextColor(Color.parseColor("#6B7280"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(8).toFloat() }
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val langBtn = Button(this).apply {
            text = if (useHindiTts) "TTS: HI" else "TTS: EN"
            textSize = 12f
            setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#E5C07B")); cornerRadius = dp(8).toFloat() }
            layoutParams = LinearLayout.LayoutParams(-2, dp(36)).apply { setMargins(dp(10), 0, 0, 0) }
            setOnClickListener {
                useHindiTts = !useHindiTts
                saveSettings()
                text = if (useHindiTts) "TTS: HI" else "TTS: EN"
                tts?.language = if (useHindiTts) Locale("hi", "IN") else Locale("en", "IN")
            }
        }
        metaRow.addView(folderEt)
        metaRow.addView(langBtn)

        val statusTv = TextView(this).apply {
            val count = note.blocks.count { it.type == "audio" }
            text = "$count voice record(s) in this note"
            textSize = 12f
            setTextColor(Color.parseColor("#7CE0C3"))
            setPadding(0, 0, 0, dp(8))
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
            layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, 0, 0, dp(10)) }
        })
        inner.addView(blocksBox)
        scroll.addView(inner)
        root.addView(scroll)

        rebuildEditorBlocks(note)

        // Bottom Toolbar: Record | Image | TTS | Save
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#14171F"))
            setPadding(dp(8), dp(10), dp(8), dp(10))
        }
        val recBtn = Button(this).apply {
            text = "Record"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#E06C75")); cornerRadius = dp(10).toFloat() }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1.1f).apply { setMargins(0, 0, dp(4), 0) }
        }
        val imgBtn = Button(this).apply {
            text = "Image"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#3B4254")); cornerRadius = dp(10).toFloat() }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 0.9f).apply { setMargins(dp(4), 0, dp(4), 0) }
        }
        val ttsBtn = Button(this).apply {
            text = "TTS"
            textSize = 12f
            setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#E5C07B")); cornerRadius = dp(10).toFloat() }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 0.8f).apply { setMargins(dp(4), 0, dp(4), 0) }
        }
        val saveBtn = Button(this).apply {
            text = "Save"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#61AFEF")); cornerRadius = dp(10).toFloat() }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 0.9f).apply { setMargins(dp(4), 0, 0, 0) }
        }

        recBtn.setOnClickListener {
            if (!isRecording) {
                if (ensureMicPermission()) startM4aRecording(note, recBtn, statusTv)
            } else {
                finishM4aRecording(note, recBtn, statusTv)
            }
        }
        imgBtn.setOnClickListener {
            pickImageLauncher.launch("image/*")
        }
        ttsBtn.setOnClickListener {
            if (tts?.isSpeaking == true) {
                tts?.stop()
                ttsBtn.text = "TTS"
            } else {
                speakText(titleEt.text.toString() + ". " + getFullNoteText(note))
                ttsBtn.text = "Stop"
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
            if (isNew) notes.add(0, note)
            saveNotes()
            switchTab(0)
        }

        bar.addView(recBtn)
        bar.addView(imgBtn)
        bar.addView(ttsBtn)
        bar.addView(saveBtn)
        root.addView(bar)

        if (!isNew) {
            root.addView(TextView(this).apply {
                text = "Delete this note"
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#E06C75"))
                setPadding(0, dp(6), 0, dp(8))
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Delete Note?")
                        .setMessage("Ye note aur iske saare records/images delete ho jayenge.")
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
                    val et = EditText(this).apply {
                        hint = if (idx == 0) "Yahan note likho..." else "Aage likho..."
                        setText(block.text)
                        textSize = 16.5f
                        setLineSpacing(dp(4).toFloat(), 1.15f)
                        setTextColor(Color.parseColor("#F2F4F8"))
                        setHintTextColor(Color.parseColor("#5C6370"))
                        setBackgroundColor(Color.TRANSPARENT)
                        setPadding(0, dp(6), 0, dp(6))
                        addTextChangedListener(object : TextWatcher {
                            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                                block.text = s?.toString() ?: ""
                            }
                            override fun afterTextChanged(s: Editable?) {}
                        })
                    }
                    box.addView(et)
                }
                "audio" -> {
                    audioIndex++
                    val num = audioIndex
                    val isPlayingThis = playingBlockId == block.id
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#191C24"))
                            cornerRadius = dp(12).toFloat()
                            setStroke(dp(1), Color.parseColor(if (isPlayingThis) "#E5C07B" else "#2A3040"))
                        }
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(6), 0, dp(6)) }
                    }
                    val playBtn = ImageButton(this).apply {
                        setImageResource(if (isPlayingThis) R.drawable.ic_stop else R.drawable.ic_play)
                        setBackgroundColor(Color.TRANSPARENT)
                        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                        setOnClickListener { togglePlayBlock(block) }
                    }
                    val label = TextView(this).apply {
                        text = if (isPlayingThis) "Playing Record #$num..." else "Record #$num  •  ${formatDuration(block.durationSec)}"
                        textSize = 14f
                        setTextColor(Color.parseColor(if (isPlayingThis) "#E5C07B" else "#7CE0C3"))
                        setPadding(dp(8), 0, dp(8), 0)
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    }
                    val del = TextView(this).apply {
                        text = "X"
                        textSize = 14f
                        setTextColor(Color.parseColor("#E06C75"))
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        setOnClickListener {
                            if (playingBlockId == block.id) stopAudioPlayback()
                            File(block.filePath).delete()
                            note.blocks.remove(block)
                            rebuildEditorBlocks(note)
                            saveNotes()
                        }
                    }
                    card.addView(playBtn)
                    card.addView(label)
                    card.addView(del)
                    box.addView(card)
                }
                "image" -> {
                    val imgFile = File(block.filePath)
                    if (imgFile.exists()) {
                        val wrap = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(6), 0, dp(6)) }
                        }
                        val iv = ImageView(this).apply {
                            setImageBitmap(BitmapFactory.decodeFile(imgFile.absolutePath))
                            adjustViewBounds = true
                            maxHeight = dp(260)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(10).toFloat() }
                        }
                        val rm = TextView(this).apply {
                            text = "Remove image"
                            textSize = 11f
                            setTextColor(Color.parseColor("#E06C75"))
                            gravity = Gravity.END
                            setPadding(0, dp(4), dp(4), 0)
                            setOnClickListener {
                                imgFile.delete()
                                note.blocks.remove(block)
                                rebuildEditorBlocks(note)
                                saveNotes()
                            }
                        }
                        wrap.addView(iv)
                        wrap.addView(rm)
                        box.addView(wrap)
                    }
                }
            }
        }
        val audioCount = note.blocks.count { it.type == "audio" }
        editorStatusTv?.text = "$audioCount voice record(s) in this note"
    }

    // ---------- REAL .M4A RECORDING (WORKS ON ALL PHONES, CLEAR VOICE) ----------
    private fun startM4aRecording(note: NoteItem, recBtn: Button, statusTv: TextView) {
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
            isRecording = true
            recBtn.text = "Stop"
            statusTv.text = "Recording... bolna shuru karo"
        } catch (e: Exception) {
            mr.release()
            Toast.makeText(this, "Mic start error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun finishM4aRecording(note: NoteItem, recBtn: Button, statusTv: TextView) {
        val mr = mediaRecorder ?: return
        val file = recordingFile ?: return
        val durSec = ((System.currentTimeMillis() - recordStartMs) / 1000L).toInt().coerceAtLeast(1)
        try { mr.stop() } catch (_: Exception) {}
        mr.release()
        mediaRecorder = null
        isRecording = false
        recBtn.text = "Record"

        if (file.exists() && file.length() > 500) {
            note.blocks.add(NoteBlock(type = "audio", filePath = file.absolutePath, durationSec = durSec))
            note.blocks.add(NoteBlock(type = "text", text = ""))
            saveNotes()
            rebuildEditorBlocks(note)
            statusTv.text = "Added record (${formatDuration(durSec)}) • Tap Play!"
        } else {
            statusTv.text = "Recording too short"
        }
    }

    private fun stopRecordingIfActive() {
        if (isRecording) {
            try { mediaRecorder?.stop() } catch (_: Exception) {}
            mediaRecorder?.release()
            mediaRecorder = null
            isRecording = false
        }
    }

    // ---------- REAL MEDIAPLAYER PLAYBACK (100% RELIABLE PLAY BUTTON) ----------
    private fun togglePlayBlock(block: NoteBlock) {
        if (playingBlockId == block.id) {
            stopAudioPlayback()
            return
        }
        stopAudioPlayback()
        val file = File(block.filePath)
        if (!file.exists()) {
            Toast.makeText(this, "Audio file missing", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val mp = MediaPlayer()
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener {
                stopAudioPlayback()
            }
            mp.setOnErrorListener { _, _, _ ->
                stopAudioPlayback()
                Toast.makeText(this, "Playback error", Toast.LENGTH_SHORT).show()
                true
            }
            mp.prepare()
            mp.start()
            mediaPlayer = mp
            playingBlockId = block.id
            editingNote?.let { rebuildEditorBlocks(it) } ?: run { if (currentTab == 0) renderNotesScreen() }
        } catch (e: Exception) {
            Toast.makeText(this, "Play error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopAudioPlayback() {
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        mediaPlayer?.release()
        mediaPlayer = null
        playingBlockId = -1L
        editingNote?.let { rebuildEditorBlocks(it) } ?: run { if (currentTab == 0) renderNotesScreen() }
    }

    private fun getFullNoteText(note: NoteItem): String {
        return note.blocks.filter { it.type == "text" }.joinToString("\n") { it.text }.trim()
    }

    override fun onBackPressed() {
        if (editingNote != null) {
            stopRecordingIfActive()
            stopAudioPlayback()
            tts?.stop()
            switchTab(currentTab)
        } else {
            super.onBackPressed()
        }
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

    // ---------- 5. SETTINGS (TTS SPEED, PITCH, VOICE) ----------
    private fun renderMoreScreen() {
        topTitle.text = "Settings"; contentContainer.removeAllViews()
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(14).toFloat() }
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        card.addView(TextView(this).apply { text = "TTS Voice Settings"; textSize = 18f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#7CE0C3")); setPadding(0, 0, 0, dp(12)) })

        val speedLabel = TextView(this).apply { text = String.format(Locale.US, "TTS Speed: %.2fx", ttsSpeed); setTextColor(Color.parseColor("#F2F4F8")); textSize = 15f }
        val speedSeek = SeekBar(this).apply {
            max = 150; progress = ((ttsSpeed - 0.5f) * 100).toInt().coerceIn(0, 150)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { ttsSpeed = 0.5f + p / 100f; speedLabel.text = String.format(Locale.US, "TTS Speed: %.2fx", ttsSpeed); tts?.setSpeechRate(ttsSpeed) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}; override fun onStopTrackingTouch(sb: SeekBar?) { saveSettings() }
            })
        }
        card.addView(speedLabel); card.addView(speedSeek)

        val pitchLabel = TextView(this).apply { text = String.format(Locale.US, "TTS Pitch: %.2fx", ttsPitch); setTextColor(Color.parseColor("#F2F4F8")); textSize = 15f; setPadding(0, dp(14), 0, 0) }
        val pitchSeek = SeekBar(this).apply {
            max = 150; progress = ((ttsPitch - 0.5f) * 100).toInt().coerceIn(0, 150)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { ttsPitch = 0.5f + p / 100f; pitchLabel.text = String.format(Locale.US, "TTS Pitch: %.2fx", ttsPitch); tts?.setPitch(ttsPitch) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}; override fun onStopTrackingTouch(sb: SeekBar?) { saveSettings() }
            })
        }
        card.addView(pitchLabel); card.addView(pitchSeek)

        card.addView(Switch(this).apply {
            text = "Use Hindi Voice (hi-IN)"; setTextColor(Color.parseColor("#F2F4F8")); isChecked = useHindiTts; setPadding(0, dp(16), 0, dp(14))
            setOnCheckedChangeListener { _, checked -> useHindiTts = checked; tts?.language = if (checked) Locale("hi", "IN") else Locale("en", "IN"); saveSettings() }
        })

        card.addView(Button(this).apply {
            text = "Test TTS Voice"; setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#E5C07B")); cornerRadius = dp(10).toFloat() }
            setOnClickListener { speakText(if (useHindiTts) "नमस्ते, यह आपकी आवाज़ की गति और पिच का टेस्ट है।" else "Hello, this is a test of your voice speed and pitch.") }
        })

        root.addView(card); scroll.addView(root); contentContainer.addView(scroll)
    }

    private fun speakText(text: String) {
        if (!ttsReady || text.isBlank()) return
        val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
        tts?.language = if (hasDevanagari || useHindiTts) Locale("hi", "IN") else Locale("en", "IN")
        tts?.setSpeechRate(ttsSpeed)
        tts?.setPitch(ttsPitch)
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
        if (query.isBlank()) return text
        val span = SpannableString(text); val idx = text.lowercase().indexOf(query.lowercase())
        if (idx >= 0) { span.setSpan(BackgroundColorSpan(Color.parseColor("#D19A66")), idx, idx + query.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); span.setSpan(ForegroundColorSpan(Color.parseColor("#0E1015")), idx, idx + query.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        return span
    }

    private fun saveSettings() {
        getSharedPreferences("voicenote_settings", Context.MODE_PRIVATE).edit()
            .putFloat("ttsSpeed", ttsSpeed).putFloat("ttsPitch", ttsPitch).putBoolean("useHindiTts", useHindiTts).apply()
    }

    private fun loadSettings() {
        val sp = getSharedPreferences("voicenote_settings", Context.MODE_PRIVATE)
        ttsSpeed = sp.getFloat("ttsSpeed", 1.0f); ttsPitch = sp.getFloat("ttsPitch", 1.0f); useHindiTts = sp.getBoolean("useHindiTts", true)
    }

    private fun saveNotes() {
        val arr = JSONArray()
        notes.forEach { n ->
            val bArr = JSONArray()
            n.blocks.forEach { b ->
                bArr.put(JSONObject().apply {
                    put("id", b.id); put("type", b.type); put("text", b.text); put("filePath", b.filePath); put("durationSec", b.durationSec)
                })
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
            notes.add(NoteItem(2, "Parmar Sir GS Revision", "Polity & History quick revision notes.", "parmar sir reading", "19 Dec", "#E06C75"))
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
