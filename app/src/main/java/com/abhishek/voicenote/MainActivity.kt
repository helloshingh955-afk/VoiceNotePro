package com.abhishek.voicenote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.*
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
import kotlin.concurrent.thread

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

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var useHindiTts = true

    private var isRecording = false
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var playingNoteId: Long = -1L

    private val accentColors = listOf("#E5C07B", "#7CE0C3", "#E06C75", "#61AFEF", "#D19A66")
    private val sampleRate = 16000

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#14171F")
        window.navigationBarColor = Color.parseColor("#14171F")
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

        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        contentContainer = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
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
        listOf(
            R.drawable.ic_notes,
            R.drawable.ic_folder,
            R.drawable.ic_calendar,
            R.drawable.ic_search,
            R.drawable.ic_more
        ).forEachIndexed { idx, resId ->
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
            tts?.language = Locale("hi", "IN")
            ttsReady = true
        }
    }

    private fun switchTab(index: Int) {
        editingNote = null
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
                text = "Tap + to write a full note or record audio"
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
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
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

        val audioRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val hasAudio = note.audioPath != null && File(note.audioPath!!).exists()
        val isPlayingThis = playingNoteId == note.id
        audioRow.addView(ImageButton(this).apply {
            setImageResource(if (isPlayingThis) R.drawable.ic_stop else R.drawable.ic_play)
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener {
                if (hasAudio) togglePlayAudio(note)
                else openFullNoteEditor(note)
            }
        })
        val wave = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, dp(24), 1f).apply { setMargins(dp(8), 0, dp(8), 0) }
        }
        listOf(8, 16, 12, 22, 14, 20, 10, 18, 24, 14, 10, 19, 15, 9, 21, 13, 17, 11).forEachIndexed { idx, h ->
            wave.addView(View(this).apply {
                setBackgroundColor(
                    Color.parseColor(
                        if (isPlayingThis && idx % 2 == 0) "#E5C07B"
                        else if (hasAudio) "#7CE0C3"
                        else "#3B4254"
                    )
                )
                layoutParams = LinearLayout.LayoutParams(dp(3), dp(h)).apply { setMargins(dp(2), 0, dp(2), 0) }
            })
        }
        audioRow.addView(wave)

        if (hasAudio) {
            audioRow.addView(TextView(this).apply {
                text = formatDuration(note.durationSec)
                textSize = 12f
                setTextColor(Color.parseColor("#7CE0C3"))
                setPadding(0, 0, dp(8), 0)
            })
        }

        audioRow.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_tts)
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            setOnClickListener { speakText(note.title + ". " + note.content) }
        })
        body.addView(audioRow)
        card.addView(body)
        return card
    }

    // ---------- FULL-SCREEN NOTE EDITOR (UNLIMITED WORDS + MIC + TTS) ----------
    private fun openFullNoteEditor(existing: NoteItem?) {
        val isNew = existing == null
        val note = existing ?: NoteItem(
            title = "",
            content = "",
            folder = activeFolder ?: "rough",
            timeLabel = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()),
            accentHex = accentColors[notes.size % accentColors.size]
        )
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

        // Scrollable Note Writing Area (supports lakhs of words)
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            isFillViewport = true
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }

        val titleEt = EditText(this).apply {
            hint = "Title..."
            setText(note.title)
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F2F4F8"))
            setHintTextColor(Color.parseColor("#6B7280"))
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(0, dp(4), 0, dp(10))
        }

        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val folderEt = EditText(this).apply {
            hint = "Folder (e.g. rough)"
            setText(note.folder)
            textSize = 13f
            setTextColor(Color.parseColor("#E5C07B"))
            setHintTextColor(Color.parseColor("#6B7280"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#191C24"))
                cornerRadius = dp(8).toFloat()
            }
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val langBtn = Button(this).apply {
            text = if (useHindiTts) "TTS: HI" else "TTS: EN"
            textSize = 12f
            setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E5C07B"))
                cornerRadius = dp(8).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(-2, dp(36)).apply { setMargins(dp(10), 0, 0, 0) }
            setOnClickListener {
                useHindiTts = !useHindiTts
                text = if (useHindiTts) "TTS: HI" else "TTS: EN"
                tts?.language = if (useHindiTts) Locale("hi", "IN") else Locale("en", "IN")
            }
        }
        metaRow.addView(folderEt)
        metaRow.addView(langBtn)

        val audioStatusTv = TextView(this).apply {
            val hasAudio = note.audioPath != null && File(note.audioPath!!).exists()
            text = if (hasAudio) "Voice note saved (${formatDuration(note.durationSec)}) • C++ De-noise"
                   else "No voice recorded yet"
            textSize = 12f
            setTextColor(Color.parseColor("#7CE0C3"))
            setPadding(0, dp(2), 0, dp(8))
        }

        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor("#252A36"))
            layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, dp(2), 0, dp(10)) }
        }

        val contentEt = EditText(this).apply {
            hint = "Yahan kitna bhi lamba note likho (hazaaron / lakhon shabd)..."
            setText(note.content)
            textSize = 16.5f
            setLineSpacing(dp(4).toFloat(), 1.15f)
            setTextColor(Color.parseColor("#F2F4F8"))
            setHintTextColor(Color.parseColor("#6B7280"))
            gravity = Gravity.TOP or Gravity.START
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(-1, -1)
        }

        inner.addView(titleEt)
        inner.addView(metaRow)
        inner.addView(audioStatusTv)
        inner.addView(divider)
        inner.addView(contentEt)
        scroll.addView(inner)
        root.addView(scroll)

        // Bottom Editor Action Bar (Record / Play / TTS / Save / Delete)
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#14171F"))
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        val recBtn = Button(this).apply {
            text = "Record"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E06C75"))
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(0, 0, dp(4), 0) }
        }
        val playBtn = Button(this).apply {
            text = "Play"
            textSize = 12f
            setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#7CE0C3"))
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 0.9f).apply { setMargins(dp(4), 0, dp(4), 0) }
        }
        val ttsBtn = Button(this).apply {
            text = "TTS"
            textSize = 12f
            setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E5C07B"))
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 0.8f).apply { setMargins(dp(4), 0, dp(4), 0) }
        }
        val saveBtn = Button(this).apply {
            text = "Save"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#61AFEF"))
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 0.9f).apply { setMargins(dp(4), 0, 0, 0) }
        }

        recBtn.setOnClickListener {
            if (!isRecording) {
                if (ensureMicPermission()) startRecordingWithDenoise(note, audioStatusTv, recBtn)
            } else {
                isRecording = false
                recBtn.text = "Record"
            }
        }
        playBtn.setOnClickListener {
            if (note.audioPath != null && File(note.audioPath!!).exists()) {
                togglePlayAudio(note)
            } else {
                Toast.makeText(this, "Pehle Record button se aawaaz record karo", Toast.LENGTH_SHORT).show()
            }
        }
        ttsBtn.setOnClickListener {
            val fullText = titleEt.text.toString() + ". " + contentEt.text.toString()
            if (tts?.isSpeaking == true) {
                tts?.stop()
                ttsBtn.text = "TTS"
            } else {
                speakText(fullText)
                ttsBtn.text = "Stop"
            }
        }
        saveBtn.setOnClickListener {
            isRecording = false
            tts?.stop()
            note.title = titleEt.text.toString().trim().ifBlank { "Untitled Note" }
            note.folder = folderEt.text.toString().trim().ifBlank { "rough" }
            note.content = contentEt.text.toString()
            note.timeLabel = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            if (isNew) notes.add(0, note)
            saveNotes()
            switchTab(0)
        }

        bar.addView(recBtn)
        bar.addView(playBtn)
        bar.addView(ttsBtn)
        bar.addView(saveBtn)
        root.addView(bar)

        // Delete button if editing existing note
        if (!isNew) {
            val delBtn = TextView(this).apply {
                text = "Delete this note"
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#E06C75"))
                setPadding(0, dp(6), 0, dp(8))
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Delete Note?")
                        .setMessage("Ye note aur iska audio hamesha ke liye delete ho jayega.")
                        .setPositiveButton("Delete") { _, _ ->
                            note.audioPath?.let { File(it).delete() }
                            notes.remove(existing)
                            saveNotes()
                            switchTab(0)
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            root.addView(delBtn)
        }

        contentContainer.addView(root)
    }

    override fun onBackPressed() {
        if (editingNote != null) {
            isRecording = false
            tts?.stop()
            switchTab(currentTab)
        } else {
            super.onBackPressed()
        }
    }

    // ---------- 2. FOLDERS ----------
    private fun renderFoldersScreen() {
        topTitle.text = "Folders"
        contentContainer.removeAllViews()
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(90))
        }
        notes.groupBy { it.folder }.forEach { (folderName, items) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#191C24"))
                    cornerRadius = dp(12).toFloat()
                }
                setPadding(dp(16), dp(16), dp(16), dp(16))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, dp(10)) }
                setOnClickListener { activeFolder = folderName; switchTab(0) }
            }
            row.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_folder)
                setColorFilter(Color.parseColor("#7CE0C3"))
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            })
            row.addView(TextView(this).apply {
                text = folderName
                textSize = 17f
                setTextColor(Color.parseColor("#F2F4F8"))
                setPadding(dp(14), 0, dp(10), 0)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            row.addView(TextView(this).apply {
                text = items.size.toString()
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#E5C07B"))
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_pill_gold)
                setPadding(dp(14), dp(4), dp(14), dp(4))
            })
            list.addView(row)
        }
        scroll.addView(list)
        contentContainer.addView(scroll)
    }

    // ---------- 3. CALENDAR ----------
    private fun renderCalendarScreen() {
        val cal = Calendar.getInstance()
        val monthName = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(cal.time)
        val today = cal.get(Calendar.DAY_OF_MONTH)
        topTitle.text = "Calendar"
        contentContainer.removeAllViews()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(12), dp(10), dp(12))
        }
        root.addView(TextView(this).apply {
            text = monthName
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F2F4F8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(14))
        })
        val daysRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN").forEachIndexed { i, d ->
            daysRow.addView(TextView(this).apply {
                text = d
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(when (i) { 5 -> Color.parseColor("#61AFEF"); 6 -> Color.parseColor("#E06C75"); else -> Color.parseColor("#9AA0B0") })
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
        }
        root.addView(daysRow)
        for (w in 0 until 5) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-1, dp(76))
            }
            for (d in 0 until 7) {
                val num = w * 7 + d + 1
                row.addView(TextView(this).apply {
                    text = if (num <= 31) num.toString() else ""
                    textSize = 15f
                    gravity = Gravity.TOP or Gravity.START
                    setPadding(dp(8), dp(6), dp(6), dp(6))
                    setTextColor(when (d) { 5 -> Color.parseColor("#61AFEF"); 6 -> Color.parseColor("#E06C75"); else -> Color.parseColor("#F2F4F8") })
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#14171F"))
                        if (num == today) setStroke(dp(2), Color.parseColor("#61AFEF"))
                        else setStroke(1, Color.parseColor("#252A36"))
                    }
                    layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(1), dp(1), dp(1), dp(1)) }
                })
            }
            root.addView(row)
        }
        contentContainer.addView(root)
    }

    // ---------- 4. SEARCH ----------
    private fun renderSearchScreen() {
        topTitle.text = "Search"
        contentContainer.removeAllViews()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val et = EditText(this).apply {
            hint = "Search notes..."
            setText(searchQuery)
            setTextColor(Color.parseColor("#F2F4F8"))
            setHintTextColor(Color.parseColor("#7D8597"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#191C24"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#D19A66"))
            }
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        root.addView(et)
        val resultBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        root.addView(ScrollView(this).apply { addView(resultBox) })
        fun update(q: String) {
            searchQuery = q
            resultBox.removeAllViews()
            notes.filter { q.isBlank() || it.title.contains(q, true) || it.content.contains(q, true) }
                .forEach { resultBox.addView(buildNoteCard(it, q)) }
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { update(s?.toString() ?: "") }
            override fun afterTextChanged(s: Editable?) {}
        })
        update(searchQuery)
        contentContainer.addView(root)
    }

    // ---------- 5. MORE ----------
    private fun renderMoreScreen() {
        topTitle.text = "More"
        contentContainer.removeAllViews()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        root.addView(TextView(this).apply {
            text = "Offline Local Mode • C++17 De-noise Active\n${notes.size} notes saved on device.\n\nTTS Voice: ${if (useHindiTts) "Hindi (hi-IN)" else "Indian English (en-IN)"}"
            setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#7CE0C3"))
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(16), dp(14), dp(16), dp(14))
        })
        contentContainer.addView(root)
    }

    // ---------- AUDIO RECORD (C++17 DE-NOISE) & PLAY ----------
    private fun startRecordingWithDenoise(note: NoteItem, statusTv: TextView, recBtn: Button) {
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        audioRecord = AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf)
        val outFile = File(filesDir, "note_${note.id}.pcm")
        isRecording = true
        recBtn.text = "Stop"
        statusTv.text = "Recording... C++ De-noise ON"
        thread {
            val fos = FileOutputStream(outFile)
            val buf = ShortArray(minBuf / 2)
            audioRecord?.startRecording()
            var total = 0
            while (isRecording) {
                val r = audioRecord?.read(buf, 0, buf.size) ?: 0
                if (r > 0) {
                    AudioEngine.denoisePcm16(buf, sampleRate, -32f)
                    val bytes = ByteArray(r * 2)
                    for (i in 0 until r) {
                        val s = buf[i].toInt()
                        bytes[i * 2] = (s and 0xFF).toByte()
                        bytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                    }
                    fos.write(bytes)
                    total += r
                }
            }
            audioRecord?.stop()
            audioRecord?.release()
            audioRecord = null
            fos.close()
            note.audioPath = outFile.absolutePath
            note.durationSec = total / sampleRate
            runOnUiThread {
                statusTv.text = "Saved De-noised Audio (${formatDuration(note.durationSec)})"
            }
        }
    }

    private fun togglePlayAudio(note: NoteItem) {
        if (playingNoteId == note.id) {
            playingNoteId = -1L
            audioTrack?.stop()
            audioTrack?.release()
            audioTrack = null
            if (editingNote == null && currentTab == 0) renderNotesScreen()
            return
        }
        val file = File(note.audioPath ?: return)
        if (!file.exists()) return
        playingNoteId = note.id
        if (editingNote == null && currentTab == 0) renderNotesScreen()
        thread {
            val bytes = file.readBytes()
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bytes.size.coerceAtLeast(4096))
                .build()
            audioTrack = track
            track.play()
            track.write(bytes, 0, bytes.size)
            track.stop()
            track.release()
            playingNoteId = -1L
            runOnUiThread {
                if (editingNote == null && currentTab == 0) renderNotesScreen()
            }
        }
    }

    private fun speakText(text: String) {
        if (!ttsReady || text.isBlank()) return
        // Auto-detect Devanagari Hindi vs English
        val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
        tts?.language = if (hasDevanagari || useHindiTts) Locale("hi", "IN") else Locale("en", "IN")
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tts")
    }

    private fun ensureMicPermission(): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
            return false
        }
        return true
    }

    private fun formatDuration(sec: Int): String {
        val m = sec / 60
        val s = sec % 60
        return String.format(Locale.US, "%d:%02d", m, s)
    }

    private fun applyHighlight(text: String, query: String): CharSequence {
        if (query.isBlank()) return text
        val span = SpannableString(text)
        val idx = text.lowercase().indexOf(query.lowercase())
        if (idx >= 0) {
            span.setSpan(BackgroundColorSpan(Color.parseColor("#D19A66")), idx, idx + query.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            span.setSpan(ForegroundColorSpan(Color.parseColor("#0E1015")), idx, idx + query.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return span
    }

    private fun saveNotes() {
        val arr = JSONArray()
        notes.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("title", it.title)
                put("content", it.content)
                put("folder", it.folder)
                put("timeLabel", it.timeLabel)
                put("accentHex", it.accentHex)
                put("audioPath", it.audioPath ?: "")
                put("durationSec", it.durationSec)
            })
        }
        getSharedPreferences("voicenote_db", Context.MODE_PRIVATE).edit().putString("notes", arr.toString()).apply()
    }

    private fun loadNotes() {
        val raw = getSharedPreferences("voicenote_db", Context.MODE_PRIVATE).getString("notes", null) ?: run {
            notes.add(NoteItem(1, "Hamko kal kama hai", "Kal subah kaam complete karna hai.", "rough", "8:27 pm", "#E5C07B"))
            notes.add(NoteItem(2, "Math pdf maker 2", "Pinnacle 6000 shortcuts set.", "pdf making", "22 Dec", "#7CE0C3"))
            notes.add(NoteItem(3, "Parmar Sir GS Revision", "Polity & History quick revision notes.", "parmar sir reading", "19 Dec", "#E06C75"))
            return
        }
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            notes.add(
                NoteItem(
                    o.getLong("id"),
                    o.getString("title"),
                    o.getString("content"),
                    o.optString("folder", "rough"),
                    o.optString("timeLabel", ""),
                    o.optString("accentHex", "#E5C07B"),
                    o.optString("audioPath", "").ifBlank { null },
                    o.optInt("durationSec", 0)
                )
            )
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    override fun onDestroy() { tts?.shutdown(); super.onDestroy() }
}
