package com.abhishek.voicenote

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.Html
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.LruCache
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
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
    private val selectedNoteIds = mutableSetOf<Long>()
    private val customFolders = mutableSetOf<String>()

    private var currentTab = 0
    private var activeFolder: String? = null
    private var searchQuery = ""
    private var editingNote: NoteItem? = null
    private var editorBlocksContainer: LinearLayout? = null
    private var editorStatusTv: TextView? = null
    private var editorHighlightQuery = ""
    private var pendingInsertIndex: Int = -1
    private var activeColorStrip: LinearLayout? = null
    private var expandedInsertBlockId: Long = -1L
    private var focusBlockId: Long = -1L
    private var focusAtEnd: Boolean = true

    private var activeEditText: EditText? = null
    private var activeTextBlock: NoteBlock? = null
    private var recToolBtn: TextView? = null

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var useHindiTts = true
    private var ttsSpeed = 1.0f
    private var ttsPitch = 1.0f
    private var audioSpeed = 1.0f
    private var seekStepSec = 10

    // Weekly Sunday Auto-Backup
    private var autoBackupUriStr: String? = null
    private var lastAutoBackupWeek: String = ""
    private var autoBackupEnabled: Boolean = true

    private val allColorOptions = listOf(
        "Red" to "#E06C75",
        "Teal" to "#7CE0C3",
        "Gold" to "#E5C07B",
        "Blue" to "#61AFEF",
        "Green" to "#98C379",
        "Orange" to "#D19A66",
        "White" to "#F2F4F8"
    )
    private var quickColors = mutableListOf("#E06C75", "#7CE0C3", "#E5C07B")

    private var mediaRecorder: MediaRecorder? = null
    private var mediaPlayer: MediaPlayer? = null
    private var isRecording = false
    private var recordingFile: File? = null
    private var recordStartMs: Long = 0L
    private var playingBlockId: Long = -1L

    private val accentColors = listOf("#E5C07B", "#7CE0C3", "#E06C75", "#61AFEF", "#D19A66")

    private val maxCacheKb = ((Runtime.getRuntime().maxMemory() / 1024L) / 6L).toInt().coerceAtLeast(8192)
    private val bitmapCache = object : LruCache<String, Bitmap>(maxCacheKb) {
        override fun sizeOf(key: String, bitmap: Bitmap): Int = bitmap.byteCount / 1024
    }

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val note = editingNote ?: return@registerForActivityResult
        if (uri != null) {
            val pos = if (pendingInsertIndex in 0..note.blocks.size) pendingInsertIndex else note.blocks.size
            saveUriAndOpenCrop(uri, note, pos)
            pendingInsertIndex = -1
        }
    }

    private val backupCreateLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) exportBackupZip(uri, silent = false)
    }

    private val backupRestoreLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) importBackupZip(uri)
    }

    private val autoBackupPickLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {}
            autoBackupUriStr = uri.toString()
            saveSettings()
            exportBackupZip(uri, silent = false)
            markAutoBackupDone()
            if (currentTab == 4) renderMoreScreen()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#14171F")
        window.navigationBarColor = Color.parseColor("#14171F")
        loadSettings()
        tts = TextToSpeech(this, this)
        loadNotes()
        purgeExpiredBinNotes()
        checkAndRunSundayAutoBackup()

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
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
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
            background = GradientDrawable().apply { setColor(Color.parseColor("#7CE0C3")); cornerRadius = dp(18).toFloat() }
            elevation = dp(6).toFloat()
            setOnClickListener { openFullNoteEditor(null) }
        }
        frame.addView(fab, FrameLayout.LayoutParams(dp(58), dp(58)).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(0, 0, dp(20), dp(20))
        })
        root.addView(frame)

        navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#14171F"))
            setPadding(0, dp(10), 0, dp(10))
        }
        listOf(R.drawable.ic_notes, R.drawable.ic_folder, R.drawable.ic_calendar, R.drawable.ic_search, R.drawable.ic_more).forEachIndexed { idx, resId ->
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
        handleShortcutIntent(intent)
        handleIncomingShare(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.let {
            handleShortcutIntent(it)
            handleIncomingShare(it)
        }
    }

    private fun handleShortcutIntent(intent: Intent) {
        val noteId = intent.getLongExtra("open_note_id", -1L)
        if (noteId != -1L) {
            notes.firstOrNull { it.id == noteId }?.let { openFullNoteEditor(it) }
        }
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
                saveUriAndOpenCrop(uri, newNote, newNote.blocks.size)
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

    private fun purgeExpiredBinNotes() {
        val thirtyDaysMs = 30L * 24L * 60L * 60L * 1000L
        val now = System.currentTimeMillis()
        val expired = notes.filter { it.deletedAt > 0L && (now - it.deletedAt) >= thirtyDaysMs }
        if (expired.isNotEmpty()) {
            expired.forEach { n -> n.blocks.forEach { if (it.filePath.isNotBlank()) File(it.filePath).delete() } }
            notes.removeAll(expired)
            saveNotes()
        }
    }

    private fun isLightColor(hex: String): Boolean {
        return try {
            val c = Color.parseColor(hex)
            val lum = 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
            lum > 160
        } catch (_: Exception) {
            false
        }
    }

    private fun showBackgroundPickerDialog(note: NoteItem) {
        val options = listOf(
            "Default Dark" to "#0E1015",
            "Warm Cream" to "#FFF6E0",
            "Soft Yellow" to "#FDE6A8",
            "Clean White" to "#FFFFFF",
            "Soft Pink" to "#FDECEF",
            "Soft Mint" to "#E6F5EF",
            "Deep Teal" to "#0B5D51",
            "Royal Blue" to "#154087"
        )
        val names = options.map { it.first }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Change Background").setItems(names) { _, i ->
            note.bgHex = options[i].second
            saveNotes()
            if (editingNote?.id == note.id) openFullNoteEditor(note, editorHighlightQuery)
            else renderNotesScreen()
        }.show()
    }

    private fun switchTab(index: Int) {
        stopRecordingIfActive()
        stopAudioPlayback()
        editingNote = null
        editorBlocksContainer = null
        editorHighlightQuery = ""
        activeEditText = null
        activeTextBlock = null
        activeColorStrip = null
        expandedInsertBlockId = -1L
        focusBlockId = -1L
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

    private fun renderNotesScreen() {
        val folderTitle = when (activeFolder) {
            "__favorites__" -> "Favorites"
            "__archive__" -> "Archive"
            "__bin__" -> "Bin (30 days)"
            null -> "VoiceNote Pro"
            else -> activeFolder!!.replaceFirstChar { it.uppercase() }
        }
        topTitle.text = if (selectedNoteIds.isNotEmpty()) "${selectedNoteIds.size} selected" else folderTitle
        contentContainer.removeAllViews()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }

        if (selectedNoteIds.isNotEmpty()) {
            val selBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor("#1D222D"))
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }
            fun selBtn(label: String, colorHex: String, onClick: () -> Unit): TextView {
                return TextView(this).apply {
                    text = label
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor(colorHex))
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    setOnClickListener { onClick() }
                }
            }
            selBar.addView(selBtn("Share", "#61AFEF") {
                val chosen = notes.filter { it.id in selectedNoteIds }
                val combined = chosen.joinToString("\n\n┅┅┅┅┅┅┅┅┅┅\n\n") {
                    "${it.title}\n${getFullNotePlainText(it)}"
                }
                shareText(combined)
            })
            selBar.addView(selBtn(if (activeFolder == "__bin__") "Delete Forever" else "Move to Bin", "#E06C75") {
                val isBin = activeFolder == "__bin__"
                AlertDialog.Builder(this).setTitle(if (isBin) "Delete Forever?" else "Move ${selectedNoteIds.size} note(s) to Bin?")
                    .setPositiveButton("Yes") { _, _ ->
                        val toDel = notes.filter { it.id in selectedNoteIds }
                        if (isBin) {
                            toDel.forEach { n -> n.blocks.forEach { if (it.filePath.isNotBlank()) File(it.filePath).delete() } }
                            notes.removeAll(toDel)
                        } else {
                            val now = System.currentTimeMillis()
                            toDel.forEach { it.deletedAt = now; it.isPinned = false }
                        }
                        selectedNoteIds.clear()
                        saveNotes()
                        renderNotesScreen()
                    }.setNegativeButton("Cancel", null).show()
            })
            selBar.addView(selBtn("Cancel", "#9AA0B0") {
                selectedNoteIds.clear()
                renderNotesScreen()
            })
            root.addView(selBar)
        }

        val scroll = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(90))
        }

        val filtered = when (activeFolder) {
            "__favorites__" -> notes.filter { it.deletedAt == 0L && it.isFavorite && !it.isArchived }
            "__archive__" -> notes.filter { it.deletedAt == 0L && it.isArchived }
            "__bin__" -> notes.filter { it.deletedAt > 0L }
            null -> notes.filter { it.deletedAt == 0L && !it.isArchived }
            else -> notes.filter { it.deletedAt == 0L && it.folder == activeFolder && !it.isArchived }
        }
        val visible = filtered.sortedByDescending { it.isPinned }

        if (visible.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "No notes here"
                setTextColor(Color.parseColor("#7D8597"))
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(80), dp(24), dp(24))
            })
        } else {
            visible.forEach { list.addView(buildNoteCard(it)) }
        }
        scroll.addView(list)
        root.addView(scroll)
        contentContainer.addView(root)
    }

    private fun showNoteOptionsMenu(anchor: View, note: NoteItem) {
        val popup = PopupMenu(this, anchor)
        if (note.deletedAt > 0L) {
            popup.menu.add(0, 10, 0, "Recover Note")
            popup.menu.add(0, 11, 1, "Delete Forever")
        } else {
            popup.menu.add(0, 1, 0, if (note.isPinned) "Unpin" else "Pin to top")
            popup.menu.add(0, 2, 1, if (note.isFavorite) "Remove from Favorites" else "Add to Favorites")
            popup.menu.add(0, 3, 2, if (note.isArchived) "Unarchive" else "Add to Archive")
            popup.menu.add(0, 4, 3, "Move to Folder")
            popup.menu.add(0, 8, 4, "Change Background")
            popup.menu.add(0, 5, 5, "Share")
            popup.menu.add(0, 6, 6, "Add to Home Screen")
            popup.menu.add(0, 7, 7, "Move to Bin")
        }
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> { note.isPinned = !note.isPinned; saveNotes(); renderNotesScreen() }
                2 -> { note.isFavorite = !note.isFavorite; saveNotes(); renderNotesScreen() }
                3 -> { note.isArchived = !note.isArchived; saveNotes(); renderNotesScreen() }
                4 -> showMoveToFolderDialog(note)
                8 -> showBackgroundPickerDialog(note)
                5 -> shareText("${note.title}\n\n${getFullNotePlainText(note)}")
                6 -> addNoteShortcutToHome(note)
                7 -> {
                    note.deletedAt = System.currentTimeMillis()
                    note.isPinned = false
                    saveNotes()
                    renderNotesScreen()
                    Toast.makeText(this, "Moved to Bin (auto-delete in 30 days)", Toast.LENGTH_SHORT).show()
                }
                10 -> {
                    note.deletedAt = 0L
                    saveNotes()
                    renderNotesScreen()
                    Toast.makeText(this, "Note recovered", Toast.LENGTH_SHORT).show()
                }
                11 -> AlertDialog.Builder(this).setTitle("Delete Forever?").setPositiveButton("Delete") { _, _ ->
                    note.blocks.forEach { if (it.filePath.isNotBlank()) File(it.filePath).delete() }
                    notes.remove(note)
                    saveNotes()
                    renderNotesScreen()
                }.setNegativeButton("Cancel", null).show()
            }
            true
        }
        popup.show()
    }

    private fun shareText(text: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_TEXT, text.trim())
            type = "text/plain"
        }
        startActivity(Intent.createChooser(sendIntent, "Share note"))
    }

    private fun addNoteShortcutToHome(note: NoteItem) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val sm = getSystemService(ShortcutManager::class.java)
            if (sm != null && sm.isRequestPinShortcutSupported) {
                val launchIntent = Intent(this, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra("open_note_id", note.id)
                }
                val shortcut = ShortcutInfo.Builder(this, "note_${note.id}")
                    .setShortLabel(note.title.ifBlank { "Note" }.take(20))
                    .setLongLabel(note.title.ifBlank { "VoiceNote" })
                    .setIcon(Icon.createWithResource(this, R.drawable.ic_notes))
                    .setIntent(launchIntent)
                    .build()
                sm.requestPinShortcut(shortcut, null)
                Toast.makeText(this, "Home screen shortcut requested", Toast.LENGTH_SHORT).show()
                return
            }
        }
        Toast.makeText(this, "Shortcut not supported on this launcher", Toast.LENGTH_SHORT).show()
    }

    private fun showMoveToFolderDialog(note: NoteItem) {
        val existingFolders = (notes.map { it.folder } + customFolders).filter { it.isNotBlank() }.distinct().sorted().toMutableList()
        existingFolders.add("+ Create New Folder")
        AlertDialog.Builder(this).setTitle("Move to Folder").setItems(existingFolders.toTypedArray()) { _, which ->
            val picked = existingFolders[which]
            if (picked == "+ Create New Folder") {
                val et = EditText(this).apply { hint = "Folder name" }
                AlertDialog.Builder(this).setTitle("New Folder").setView(et).setPositiveButton("Create") { _, _ ->
                    val name = et.text.toString().trim()
                    if (name.isNotEmpty()) {
                        customFolders.add(name)
                        note.folder = name
                        saveNotes()
                        renderNotesScreen()
                    }
                }.setNegativeButton("Cancel", null).show()
            } else {
                note.folder = picked
                saveNotes()
                renderNotesScreen()
            }
        }.show()
    }

    private fun buildNoteCard(note: NoteItem, highlight: String = ""): View {
        val isSelected = note.id in selectedNoteIds
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor(if (isSelected) "#263248" else "#191C24"))
                cornerRadius = dp(12).toFloat()
                if (isSelected) setStroke(dp(2), Color.parseColor("#7CE0C3"))
            }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, dp(10)) }
            setOnClickListener {
                if (selectedNoteIds.isNotEmpty()) {
                    if (note.id in selectedNoteIds) selectedNoteIds.remove(note.id) else selectedNoteIds.add(note.id)
                    renderNotesScreen()
                } else {
                    openFullNoteEditor(note, highlight)
                }
            }
            setOnLongClickListener {
                if (note.id in selectedNoteIds) selectedNoteIds.remove(note.id) else selectedNoteIds.add(note.id)
                renderNotesScreen()
                true
            }
        }
        card.addView(View(this).apply {
            setBackgroundColor(Color.parseColor(note.accentHex))
            layoutParams = LinearLayout.LayoutParams(dp(4), -1)
        })
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val prefix = (if (note.isPinned) "📌 " else "") + (if (note.isFavorite) "⭐ " else "")
        row.addView(TextView(this).apply {
            text = applyHighlight(prefix + note.title.ifBlank { "Untitled Note" }, highlight)
            textSize = 17f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(Color.parseColor("#F2F4F8"))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        row.addView(TextView(this).apply {
            text = note.timeLabel
            textSize = 11f
            setTextColor(Color.parseColor("#9AA0B0"))
            setPadding(dp(4), 0, dp(4), 0)
        })
        row.addView(TextView(this).apply {
            text = "⋮"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#C5CBD8"))
            setPadding(dp(8), 0, dp(4), 0)
            setOnClickListener { showNoteOptionsMenu(this, note) }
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
            setOnClickListener { if (firstAudio != null) togglePlayBlock(firstAudio) else openFullNoteEditor(note, highlight) }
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
            setOnClickListener { speakText(getFullNotePlainText(note)) }
        })
        body.addView(infoRow)
        card.addView(body)
        return card
    }

    private fun loadScaledBitmap(file: File, maxWidthPx: Int): Bitmap? {
        val key = "${file.absolutePath}_${file.lastModified()}"
        bitmapCache.get(key)?.let { return it }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > maxWidthPx) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
            if (bmp != null) bitmapCache.put(key, bmp)
            bmp
        } catch (e: OutOfMemoryError) {
            bitmapCache.evictAll()
            null
        }
    }

    private fun openFullNoteEditor(existing: NoteItem?, highlight: String = "") {
        val isNew = existing == null
        val note = existing ?: NoteItem(
            title = "",
            folder = activeFolder?.takeIf { !it.startsWith("__") } ?: "rough",
            timeLabel = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()),
            accentHex = accentColors[notes.size % accentColors.size]
        )
        editorHighlightQuery = highlight
        editingNote = note
        pendingInsertIndex = -1
        expandedInsertBlockId = -1L
        fab.visibility = View.GONE
        navBar.visibility = View.GONE
        topTitle.text = if (isNew) "New Note" else "Edit Note"
        contentContainer.removeAllViews()

        val noteBgHex = note.bgHex.ifBlank { "#0E1015" }
        val isLightBg = isLightColor(noteBgHex)
        val fgPrimary = if (isLightBg) "#1C1E26" else "#F2F4F8"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(noteBgHex))
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            isFillViewport = true
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(16))
        }

        val titleEt = EditText(this).apply {
            hint = "Title..."
            setText(applyHighlight(note.title, highlight))
            textSize = 20f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(Color.parseColor(fgPrimary))
            setHintTextColor(Color.parseColor("#6B7280"))
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(4), dp(2), dp(4), dp(4))
        }
        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(4))
        }
        val folderEt = EditText(this).apply {
            hint = "Folder"
            setText(note.folder)
            textSize = 12f
            setTextColor(Color.parseColor("#E5C07B"))
            setHintTextColor(Color.parseColor("#6B7280"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(8).toFloat() }
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val langBtn = Button(this).apply {
            text = if (useHindiTts) "HI" else "EN"
            textSize = 11f
            setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#E5C07B")); cornerRadius = dp(8).toFloat() }
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(30)).apply { setMargins(dp(8), 0, 0, 0) }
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
            textSize = 11f
            setTextColor(Color.parseColor(if (isLightBg) "#0B5D51" else "#7CE0C3"))
            setPadding(dp(4), 0, dp(4), dp(4))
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
            setBackgroundColor(Color.parseColor(if (isLightBg) "#D1C7B0" else "#252A36"))
            layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, 0, 0, dp(4)) }
        })
        inner.addView(blocksBox)
        scroll.addView(inner)
        root.addView(scroll)

        if (note.blocks.isEmpty()) note.blocks.add(NoteBlock(type = "text", text = ""))
        rebuildEditorBlocks(note)

        val colorStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#191C24"))
            setPadding(dp(8), dp(5), dp(8), dp(5))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(-1, dp(38))
        }
        activeColorStrip = colorStrip
        populateQuickColorStrip(colorStrip)
        root.addView(colorStrip)

        val toolScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#14171F"))
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(5), dp(6), dp(5))
        }

        fun makeTool(symbol: String, bgHex: String, fgHex: String = "#FFFFFF", onClick: (TextView) -> Unit): TextView {
            return TextView(this).apply {
                text = symbol
                textSize = 15f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(fgHex))
                background = GradientDrawable().apply { setColor(Color.parseColor(bgHex)); cornerRadius = dp(8).toFloat() }
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(36)).apply { setMargins(dp(3), 0, dp(3), 0) }
                setOnClickListener { onClick(this) }
            }
        }

        bar.addView(makeTool("T", "#2E3440") {
            val tb = NoteBlock(type = "text", text = "")
            note.blocks.add(tb)
            focusBlockId = tb.id
            focusAtEnd = true
            rebuildEditorBlocks(note)
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        })
        val rBtn = makeTool("🎤", "#E06C75") { btn ->
            if (!isRecording) {
                pendingInsertIndex = note.blocks.size
                if (ensureMicPermission()) startM4aRecording(note, btn, statusTv, note.blocks.size)
            } else {
                finishM4aRecording(note, btn, statusTv, if (pendingInsertIndex >= 0) pendingInsertIndex else note.blocks.size)
            }
        }
        recToolBtn = rBtn
        bar.addView(rBtn)
        bar.addView(makeTool("🖼", "#3B4254") {
            pendingInsertIndex = note.blocks.size
            pickImageLauncher.launch("image/*")
        })
        bar.addView(makeTool("┅", "#2E3440") { insertDividerAsText(note) })
        bar.addView(makeTool("⇥", "#252A36", "#7CE0C3") { applyIndentToCurrentLine(+1) })
        bar.addView(makeTool("⇤", "#252A36", "#7CE0C3") { applyIndentToCurrentLine(-1) })
        bar.addView(makeTool("A", "#252A36", "#E5C07B") {
            populateQuickColorStrip(colorStrip)
            colorStrip.visibility = if (colorStrip.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        })
        bar.addView(makeTool("H", "#E5C07B", "#0E1015") { applyHeadlineHighlightToSelection() })
        bar.addView(makeTool("🔊", "#252A36", "#E5C07B") { btn ->
            if (tts?.isSpeaking == true) { tts?.stop(); btn.text = "🔊" }
            else { speakText(titleEt.text.toString() + ". " + getFullNotePlainText(note)); btn.text = "⏹" }
        })
        bar.addView(makeTool("💾", "#61AFEF", "#FFFFFF") {
            stopRecordingIfActive()
            stopAudioPlayback()
            tts?.stop()
            note.title = titleEt.text.toString().trim().ifBlank { "Untitled Note" }
            note.folder = folderEt.text.toString().trim().ifBlank { "rough" }
            note.blocks.removeAll { it.type == "text" && cleanTextForTts(Html.fromHtml(it.text, Html.FROM_HTML_MODE_COMPACT)).isEmpty() && !it.text.contains("┅") }
            note.content = getFullNotePlainText(note)
            note.timeLabel = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            if (isNew && !notes.contains(note)) notes.add(0, note)
            saveNotes()
            switchTab(0)
        })

        toolScroll.addView(bar)
        root.addView(toolScroll)

        if (!isNew) {
            root.addView(TextView(this).apply {
                text = "Move to Bin"
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#E06C75"))
                setPadding(0, dp(3), 0, dp(5))
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity).setTitle("Move to Bin?").setPositiveButton("Move to Bin") { _, _ ->
                        note.deletedAt = System.currentTimeMillis()
                        note.isPinned = false
                        saveNotes()
                        switchTab(0)
                    }.setNegativeButton("Cancel", null).show()
                }
            })
        }
        contentContainer.addView(root)
    }

    private fun insertDividerAsText(note: NoteItem) {
        val dividerText = "┅┅┅┅┅┅┅┅┅┅┅┅┅┅┅┅┅┅\n"
        val et = activeEditText
        val blk = activeTextBlock
        if (et != null && blk != null && note.blocks.contains(blk)) {
            val pos = et.selectionStart.coerceIn(0, et.text.length)
            val prefix = if (pos > 0 && et.text[pos - 1] != '\n') "\n" else ""
            et.text.insert(pos, prefix + dividerText)
            blk.text = Html.toHtml(et.text, Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE)
            et.requestFocus()
            et.setSelection((pos + prefix.length + dividerText.length).coerceAtMost(et.text.length))
            saveNotes()
        } else {
            val tb = NoteBlock(type = "text", text = dividerText)
            note.blocks.add(tb)
            focusBlockId = tb.id
            focusAtEnd = true
            rebuildEditorBlocks(note)
            saveNotes()
        }
    }

    private fun populateQuickColorStrip(strip: LinearLayout) {
        strip.removeAllViews()
        quickColors.forEach { hex ->
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(hex))
                    setStroke(dp(1), Color.parseColor("#F2F4F8"))
                }
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { setMargins(dp(12), 0, dp(12), 0) }
                setOnClickListener {
                    applyColorToSelection(hex)
                    strip.visibility = View.GONE
                }
            }
            strip.addView(dot)
        }
        strip.addView(TextView(this).apply {
            text = "✕"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#9AA0B0"))
            setPadding(dp(14), dp(2), dp(14), dp(2))
            setOnClickListener { strip.visibility = View.GONE }
        })
    }

    private fun applyColorToSelection(hex: String) {
        val et = activeEditText ?: run { Toast.makeText(this, "Pehle text select karo", Toast.LENGTH_SHORT).show(); return }
        val start = et.selectionStart.coerceAtLeast(0)
        val end = et.selectionEnd.coerceAtLeast(0)
        if (start == end) { Toast.makeText(this, "Pehle text select karo", Toast.LENGTH_SHORT).show(); return }
        val sp = et.text
        sp.setSpan(ForegroundColorSpan(Color.parseColor(hex)), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        activeTextBlock?.text = Html.toHtml(sp, Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE)
        saveNotes()
    }

    private fun applyIndentToCurrentLine(delta: Int) {
        val et = activeEditText ?: return
        val sp = et.text
        val cur = et.selectionStart.coerceIn(0, sp.length)
        val lineStart = sp.lastIndexOf('\n', (cur - 1).coerceAtLeast(0)).let { if (it == -1) 0 else it + 1 }
        val lineEnd = sp.indexOf('\n', cur).let { if (it == -1) sp.length else it }
        val existing = sp.getSpans(lineStart, lineEnd, LeadingMarginSpan.Standard::class.java)
        val currentPx = existing.firstOrNull()?.getLeadingMargin(true) ?: 0
        val stepPx = dp(20)
        val nextPx = (currentPx + delta * stepPx).coerceIn(0, stepPx * 6)
        existing.forEach { sp.removeSpan(it) }
        if (nextPx > 0 && lineEnd > lineStart) {
            sp.setSpan(LeadingMarginSpan.Standard(nextPx), lineStart, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        activeTextBlock?.text = Html.toHtml(sp, Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE)
        saveNotes()
    }

    private fun applyHeadlineHighlightToSelection() {
        val et = activeEditText ?: run { Toast.makeText(this, "Pehle text select karo", Toast.LENGTH_SHORT).show(); return }
        val start = et.selectionStart.coerceAtLeast(0)
        val end = et.selectionEnd.coerceAtLeast(0)
        if (start == end) { Toast.makeText(this, "Pehle text select karo", Toast.LENGTH_SHORT).show(); return }
        val sp = et.text
        val oldBg = sp.getSpans(start, end, BackgroundColorSpan::class.java)
        val oldUl = sp.getSpans(start, end, UnderlineSpan::class.java)
        if (oldBg.isNotEmpty() || oldUl.isNotEmpty()) {
            oldBg.forEach { sp.removeSpan(it) }
            oldUl.forEach { sp.removeSpan(it) }
            sp.getSpans(start, end, StyleSpan::class.java).forEach { sp.removeSpan(it) }
            sp.getSpans(start, end, ForegroundColorSpan::class.java).forEach { sp.removeSpan(it) }
        } else {
            sp.setSpan(BackgroundColorSpan(Color.parseColor("#E5C07B")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(ForegroundColorSpan(Color.parseColor("#0E1015")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        activeTextBlock?.text = Html.toHtml(sp, Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE)
        saveNotes()
    }

    private fun cleanTextForTts(raw: CharSequence): String {
        return raw.toString()
            .replace("\u00A0", " ")
            .replace("\u200B", "")
            .replace("\uFEFF", "")
            .replace(Regex("[┅─]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun speakSingleLineFromEditText(et: EditText) {
        val text = et.text ?: return
        if (text.isBlank()) return
        val layout = et.layout
        val rawLine = if (layout != null) {
            val cur = et.selectionStart.coerceIn(0, text.length)
            val line = layout.getLineForOffset(cur)
            val start = layout.getLineStart(line)
            val end = layout.getLineEnd(line)
            text.subSequence(start, end)
        } else {
            text
        }
        val cleanLine = cleanTextForTts(rawLine)
        if (cleanLine.isNotEmpty()) speakText(cleanLine)
    }

    private fun buildInlineInsertStrip(note: NoteItem, insertAt: Int): View {
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1D222D"))
                cornerRadius = dp(8).toFloat()
            }
            setPadding(dp(6), dp(3), dp(6), dp(3))
            layoutParams = LinearLayout.LayoutParams(-1, dp(32)).apply { setMargins(dp(4), dp(2), dp(4), dp(4)) }
        }
        fun item(label: String, colorHex: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(colorHex))
                layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
                setOnClickListener {
                    expandedInsertBlockId = -1L
                    onClick()
                }
            }
        }
        val pos = insertAt.coerceIn(0, note.blocks.size)
        strip.addView(item("T", "#F2F4F8") {
            val tb = NoteBlock(type = "text", text = "")
            note.blocks.add(pos, tb)
            focusBlockId = tb.id
            focusAtEnd = true
            rebuildEditorBlocks(note)
        })
        strip.addView(item("🎤", "#E06C75") {
            if (ensureMicPermission()) {
                pendingInsertIndex = pos
                val tv = editorStatusTv ?: return@item
                val btn = recToolBtn ?: TextView(this)
                startM4aRecording(note, btn, tv, pos)
            }
        })
        strip.addView(item("🖼", "#61AFEF") {
            pendingInsertIndex = pos
            pickImageLauncher.launch("image/*")
        })
        strip.addView(item("┅", "#E5C07B") {
            val tb = NoteBlock(type = "text", text = "┅┅┅┅┅┅┅┅┅┅┅┅┅┅┅┅┅┅\n")
            note.blocks.add(pos, tb)
            focusBlockId = tb.id
            focusAtEnd = true
            rebuildEditorBlocks(note)
            saveNotes()
        })
        strip.addView(item("✕", "#7D8597") { rebuildEditorBlocks(note) })
        return strip
    }

    private fun toggleInlineInsert(note: NoteItem, blockId: Long) {
        expandedInsertBlockId = if (expandedInsertBlockId == blockId) -1L else blockId
        rebuildEditorBlocks(note)
    }

    private fun showKeyboard(view: View) {
        view.post {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun rebuildEditorBlocks(note: NoteItem) {
        val box = editorBlocksContainer ?: return
        box.removeAllViews()
        var audioIndex = 0
        val targetWidth = resources.displayMetrics.widthPixels - dp(16)
        val edFg = if (isLightColor(note.bgHex.ifBlank { "#0E1015" })) "#1C1E26" else "#F2F4F8"

        note.blocks.forEachIndexed { idx, block ->
            when (block.type) {
                "text" -> {
                    val wrap = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.TOP
                        setPadding(dp(2), dp(1), dp(2), dp(1))
                    }
                    val et = EditText(this).apply {
                        hint = ""
                        val rich: Spanned = if (block.text.contains("<")) Html.fromHtml(block.text, Html.FROM_HTML_MODE_COMPACT)
                        else SpannableString(applyHighlight(block.text, editorHighlightQuery))
                        setText(rich)
                        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                        textSize = 16f
                        setLineSpacing(dp(3).toFloat(), 1.22f)
                        setTextColor(Color.parseColor(edFg))
                        setHintTextColor(Color.parseColor("#5C6370"))
                        setBackgroundColor(Color.TRANSPARENT)
                        setPadding(dp(2), dp(2), dp(2), dp(2))
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                        setOnFocusChangeListener { _, hasFocus -> if (hasFocus) { activeEditText = this; activeTextBlock = block } }
                        addTextChangedListener(object : TextWatcher {
                            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                            override fun afterTextChanged(s: Editable?) {
                                if (s != null) block.text = Html.toHtml(s, Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE)
                            }
                        })
                    }
                    val ttsLineBtn = TextView(this).apply {
                        text = "🔊"
                        textSize = 12f
                        setTextColor(Color.parseColor("#E5C07B"))
                        setPadding(dp(2), dp(4), dp(2), dp(2))
                        setOnClickListener { speakSingleLineFromEditText(et) }
                    }
                    val insertBtn = TextView(this).apply {
                        text = "+"
                        textSize = 14f
                        setTextColor(Color.parseColor("#7CE0C3"))
                        setPadding(dp(4), dp(2), dp(3), dp(2))
                        setOnClickListener { toggleInlineInsert(note, block.id) }
                    }
                    val rm = TextView(this).apply {
                        text = "x"
                        textSize = 12f
                        setTextColor(Color.parseColor("#E06C75"))
                        setPadding(dp(3), dp(4), dp(2), dp(2))
                        setOnClickListener { note.blocks.remove(block); rebuildEditorBlocks(note); saveNotes() }
                    }
                    wrap.addView(et)
                    wrap.addView(ttsLineBtn)
                    wrap.addView(insertBtn)
                    wrap.addView(rm)
                    box.addView(wrap)

                    if (focusBlockId == block.id) {
                        focusBlockId = -1L
                        et.post {
                            et.requestFocus()
                            et.setSelection(if (focusAtEnd) et.text.length else 0)
                            activeEditText = et
                            activeTextBlock = block
                            showKeyboard(et)
                        }
                    }
                }
                "divider" -> {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(2), dp(1), dp(2), dp(1))
                    }
                    row.addView(TextView(this).apply {
                        text = "┅┅┅┅┅┅┅┅┅┅┅┅┅┅┅┅┅┅"
                        maxLines = 1
                        textSize = 13f
                        setTextColor(Color.parseColor("#5C6370"))
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    })
                    box.addView(row)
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
                            cornerRadius = dp(8).toFloat()
                            setStroke(1, Color.parseColor(if (isPlayingThis) "#E06C75" else "#2A3040"))
                        }
                        setPadding(dp(6), dp(2), dp(6), dp(2))
                        layoutParams = LinearLayout.LayoutParams(-1, dp(34)).apply { setMargins(0, dp(2), 0, dp(2)) }
                    }
                    val playBtn = ImageButton(this).apply {
                        setImageResource(if (isPlayingThis) R.drawable.ic_stop else R.drawable.ic_play)
                        setColorFilter(Color.parseColor("#E06C75"))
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
                        setPadding(dp(5), dp(2), dp(5), dp(2))
                        setOnClickListener { seekActiveAudio(-seekStepSec * 1000) }
                    }
                    val fwdBtn = TextView(this).apply {
                        text = "+${seekStepSec}s"
                        textSize = 11f
                        setTextColor(Color.parseColor("#61AFEF"))
                        setPadding(dp(5), dp(2), dp(5), dp(2))
                        setOnClickListener { seekActiveAudio(seekStepSec * 1000) }
                    }
                    val insertBtn = TextView(this).apply {
                        text = "+"
                        textSize = 13f
                        setTextColor(Color.parseColor("#7CE0C3"))
                        setPadding(dp(5), dp(2), dp(3), dp(2))
                        setOnClickListener { toggleInlineInsert(note, block.id) }
                    }
                    val del = TextView(this).apply {
                        text = "X"
                        textSize = 11f
                        setTextColor(Color.parseColor("#E06C75"))
                        setPadding(dp(5), dp(2), dp(3), dp(2))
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
                    card.addView(backBtn)
                    card.addView(fwdBtn)
                    card.addView(insertBtn)
                    card.addView(del)
                    box.addView(card)
                }
                "image" -> {
                    val imgFile = File(block.filePath)
                    if (imgFile.exists()) {
                        val frame = FrameLayout(this).apply {
                            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(2), 0, dp(2)) }
                        }
                        val iv = ImageView(this).apply {
                            setImageBitmap(loadScaledBitmap(imgFile, targetWidth))
                            adjustViewBounds = true
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            layoutParams = FrameLayout.LayoutParams(-1, -2)
                            setOnClickListener { showImageZoomDialog(imgFile, block, note) }
                        }
                        val actPill = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = GradientDrawable().apply {
                                setColor(Color.parseColor("#AA14171F"))
                                cornerRadius = dp(8).toFloat()
                            }
                            setPadding(dp(4), dp(2), dp(4), dp(2))
                        }
                        val addHere = TextView(this).apply {
                            text = "+"
                            textSize = 13f
                            setTextColor(Color.parseColor("#E5C07B"))
                            setPadding(dp(6), dp(2), dp(6), dp(2))
                            setOnClickListener { toggleInlineInsert(note, block.id) }
                        }
                        val cropTv = TextView(this).apply {
                            text = "✂"
                            textSize = 12f
                            setTextColor(Color.parseColor("#7CE0C3"))
                            setPadding(dp(6), dp(2), dp(6), dp(2))
                            setOnClickListener { showImageZoomDialog(imgFile, block, note) }
                        }
                        val rm = TextView(this).apply {
                            text = "✕"
                            textSize = 12f
                            setTextColor(Color.parseColor("#E06C75"))
                            setPadding(dp(6), dp(2), dp(6), dp(2))
                            setOnClickListener {
                                imgFile.delete()
                                note.blocks.remove(block)
                                rebuildEditorBlocks(note)
                                saveNotes()
                            }
                        }
                        actPill.addView(addHere)
                        actPill.addView(cropTv)
                        actPill.addView(rm)
                        frame.addView(iv)
                        frame.addView(actPill, FrameLayout.LayoutParams(-2, -2).apply {
                            gravity = Gravity.BOTTOM or Gravity.END
                            setMargins(0, 0, dp(6), dp(6))
                        })
                        box.addView(frame)
                    }
                }
            }
            if (expandedInsertBlockId == block.id) {
                box.addView(buildInlineInsertStrip(note, idx + 1))
            }
        }
        val audioCount = note.blocks.count { it.type == "audio" }
        editorStatusTv?.text = "$audioCount record(s) • Speed: ${String.format(Locale.US, "%.1fx", audioSpeed)} • Seek: ±${seekStepSec}s"
    }

    private fun saveUriAndOpenCrop(uri: Uri, note: NoteItem, insertAt: Int) {
        try {
            val outFile = File(filesDir, "img_${System.currentTimeMillis()}.jpg")
            contentResolver.openInputStream(uri)?.use { i -> FileOutputStream(outFile).use { o -> i.copyTo(o) } }
            val block = NoteBlock(type = "image", filePath = outFile.absolutePath)
            val pos = insertAt.coerceIn(0, note.blocks.size)
            note.blocks.add(pos, block)
            rebuildEditorBlocks(note)
            saveNotes()
            showImageZoomDialog(outFile, block, note)
        } catch (e: Exception) {
            Toast.makeText(this, "Image error", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showImageZoomDialog(imgFile: File, block: NoteBlock, note: NoteItem) {
        val original = loadScaledBitmap(imgFile, 1440) ?: return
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
                    lastX = ev.x
                    lastY = ev.y
                    applyMatrix()
                }
            }
            true
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "2 ungli se pinch zoom & drag"
                textSize = 12f
                setTextColor(Color.parseColor("#9AA0B0"))
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(8), dp(6))
            })
            addView(iv)
        }
        AlertDialog.Builder(this).setTitle("Zoom & Crop").setView(box).setPositiveButton("Save Crop") { _, _ ->
            if (iv.width > 0 && iv.height > 0) {
                val outBmp = Bitmap.createBitmap(iv.width, iv.height, Bitmap.Config.ARGB_8888)
                val c = Canvas(outBmp)
                c.drawColor(Color.BLACK)
                iv.draw(c)
                FileOutputStream(imgFile).use { outBmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                bitmapCache.evictAll()
                rebuildEditorBlocks(note)
                saveNotes()
            }
        }.setNegativeButton("Close", null).show()
    }

    private fun startM4aRecording(note: NoteItem, recBtn: TextView, statusTv: TextView, insertAt: Int) {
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
            recBtn.text = "⏹"
            statusTv.text = "Recording... stop karne ke liye ⏹ dabao"
        } catch (e: Exception) {
            mr.release()
            Toast.makeText(this, "Mic error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun finishM4aRecording(note: NoteItem, recBtn: TextView, statusTv: TextView, insertAt: Int) {
        val mr = mediaRecorder ?: return
        val file = recordingFile ?: return
        val durSec = ((System.currentTimeMillis() - recordStartMs) / 1000L).toInt().coerceAtLeast(1)
        try { mr.stop() } catch (_: Exception) {}
        mr.release()
        mediaRecorder = null
        isRecording = false
        recBtn.text = "🎤"
        if (file.exists() && file.length() > 500) {
            val pos = insertAt.coerceIn(0, note.blocks.size)
            note.blocks.add(pos, NoteBlock(type = "audio", filePath = file.absolutePath, durationSec = durSec))
            pendingInsertIndex = -1
            saveNotes()
            rebuildEditorBlocks(note)
        } else {
            statusTv.text = "Too short"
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) mp.playbackParams = PlaybackParams().setSpeed(audioSpeed)
            mp.start()
            mediaPlayer = mp
            playingBlockId = block.id
            editingNote?.let { rebuildEditorBlocks(it) } ?: run { if (currentTab == 0) renderNotesScreen() }
        } catch (e: Exception) {
            Toast.makeText(this, "Play error", Toast.LENGTH_SHORT).show()
        }
    }

    private fun seekActiveAudio(deltaMs: Int) {
        val mp = mediaPlayer ?: run { Toast.makeText(this, "Pehle record play karo", Toast.LENGTH_SHORT).show(); return }
        mp.seekTo((mp.currentPosition + deltaMs).coerceIn(0, mp.duration))
    }

    private fun stopAudioPlayback() {
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        mediaPlayer?.release()
        mediaPlayer = null
        playingBlockId = -1L
        editingNote?.let { rebuildEditorBlocks(it) } ?: run { if (currentTab == 0) renderNotesScreen() }
    }

    private fun exportBackupZip(uri: Uri, silent: Boolean = false) {
        try {
            saveNotes()
            val os = contentResolver.openOutputStream(uri, "wt") ?: contentResolver.openOutputStream(uri)
            os?.use { out ->
                ZipOutputStream(BufferedOutputStream(out)).use { zos ->
                    val json = getSharedPreferences("voicenote_db", Context.MODE_PRIVATE).getString("notes", "[]") ?: "[]"
                    zos.putNextEntry(ZipEntry("notes.json"))
                    zos.write(json.toByteArray())
                    zos.closeEntry()
                    filesDir.listFiles()?.forEach { f ->
                        if (f.isFile && (f.name.endsWith(".m4a") || f.name.endsWith(".jpg"))) {
                            zos.putNextEntry(ZipEntry("media/${f.name}"))
                            FileInputStream(f).use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                    }
                }
            }
            if (!silent) Toast.makeText(this, "Backup saved!", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            if (!silent) Toast.makeText(this, "Backup failed", Toast.LENGTH_SHORT).show()
        }
    }

    private fun currentWeekKey(): String {
        val cal = Calendar.getInstance()
        return "${cal.get(Calendar.YEAR)}-W${cal.get(Calendar.WEEK_OF_YEAR)}"
    }

    private fun markAutoBackupDone() {
        lastAutoBackupWeek = currentWeekKey()
        saveSettings()
    }

    private fun checkAndRunSundayAutoBackup() {
        if (!autoBackupEnabled) return
        val uriStr = autoBackupUriStr ?: return
        val cal = Calendar.getInstance()
        val isSunday = cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY
        val weekKey = currentWeekKey()
        if (isSunday && lastAutoBackupWeek != weekKey) {
            try {
                exportBackupZip(Uri.parse(uriStr), silent = true)
                markAutoBackupDone()
            } catch (_: Exception) {}
        }
    }

    private fun importBackupZip(uri: Uri) {
        try {
            contentResolver.openInputStream(uri)?.use { ins ->
                ZipInputStream(BufferedInputStream(ins)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (entry.name == "notes.json") {
                            getSharedPreferences("voicenote_db", Context.MODE_PRIVATE).edit()
                                .putString("notes", zis.readBytes().toString(Charsets.UTF_8)).apply()
                        } else if (entry.name.startsWith("media/")) {
                            FileOutputStream(File(filesDir, File(entry.name).name)).use { zis.copyTo(it) }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            bitmapCache.evictAll()
            notes.clear()
            loadNotes()
            switchTab(0)
            Toast.makeText(this, "Backup restored!", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Restore failed", Toast.LENGTH_SHORT).show()
        }
    }

    private fun getFullNotePlainText(note: NoteItem): String = note.blocks
        .filter { it.type == "text" }
        .joinToString(". ") { cleanTextForTts(Html.fromHtml(it.text, Html.FROM_HTML_MODE_COMPACT)) }
        .trim()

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

    private fun renderFoldersScreen() {
        topTitle.text = "Folders"
        contentContainer.removeAllViews()
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(90))
        }

        fun addFolderRow(label: String, key: String, count: Int, tintHex: String) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(12).toFloat() }
                setPadding(dp(16), dp(14), dp(16), dp(14))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, dp(10)) }
                setOnClickListener { activeFolder = key; switchTab(0) }
            }
            row.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_folder)
                setColorFilter(Color.parseColor(tintHex))
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            })
            row.addView(TextView(this).apply {
                text = label
                textSize = 17f
                setTextColor(Color.parseColor("#F2F4F8"))
                setPadding(dp(14), 0, dp(10), 0)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            row.addView(TextView(this).apply {
                text = count.toString()
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#E5C07B"))
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_pill_gold)
                setPadding(dp(14), dp(4), dp(14), dp(4))
            })
            list.addView(row)
        }

        addFolderRow("Favorites", "__favorites__", notes.count { it.deletedAt == 0L && it.isFavorite && !it.isArchived }, "#E5C07B")
        addFolderRow("Archive", "__archive__", notes.count { it.deletedAt == 0L && it.isArchived }, "#9AA0B0")
        addFolderRow("Bin (30 days)", "__bin__", notes.count { it.deletedAt > 0L }, "#E06C75")

        list.addView(Button(this).apply {
            text = "+ Create New Folder"
            setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#7CE0C3")); cornerRadius = dp(10).toFloat() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(2), 0, dp(12)) }
            setOnClickListener {
                val et = EditText(this@MainActivity).apply { hint = "Folder name" }
                AlertDialog.Builder(this@MainActivity).setTitle("New Folder").setView(et).setPositiveButton("Create") { _, _ ->
                    val name = et.text.toString().trim()
                    if (name.isNotEmpty()) { customFolders.add(name); renderFoldersScreen() }
                }.setNegativeButton("Cancel", null).show()
            }
        })

        val allNames = (notes.filter { it.deletedAt == 0L && !it.isArchived }.map { it.folder } + customFolders)
            .filter { it.isNotBlank() }.distinct().sorted()
        allNames.forEach { folderName ->
            val cnt = notes.count { it.deletedAt == 0L && it.folder == folderName && !it.isArchived }
            addFolderRow(folderName, folderName, cnt, "#7CE0C3")
        }
        scroll.addView(list)
        contentContainer.addView(scroll)
    }

    private fun renderCalendarScreen() {
        val cal = Calendar.getInstance()
        val monthName = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(cal.time)
        val today = cal.get(Calendar.DAY_OF_MONTH)
        topTitle.text = "Calendar"
        contentContainer.removeAllViews()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(12), dp(10), dp(12)) }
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
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(-1, dp(76)) }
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
                        if (num == today) setStroke(dp(2), Color.parseColor("#61AFEF")) else setStroke(1, Color.parseColor("#252A36"))
                    }
                    layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(1), dp(1), dp(1), dp(1)) }
                })
            }
            root.addView(row)
        }
        contentContainer.addView(root)
    }

    private fun renderSearchScreen() {
        topTitle.text = "Search"
        contentContainer.removeAllViews()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12)) }
        val et = EditText(this).apply {
            hint = "Search notes..."
            setText(searchQuery)
            setTextColor(Color.parseColor("#F2F4F8"))
            setHintTextColor(Color.parseColor("#7D8597"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(12).toFloat(); setStroke(dp(1), Color.parseColor("#D19A66")) }
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        root.addView(et)
        val resultBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        root.addView(ScrollView(this).apply { addView(resultBox) })
        fun update(q: String) {
            searchQuery = q
            resultBox.removeAllViews()
            notes.filter { it.deletedAt == 0L && (q.isBlank() || it.title.contains(q, true) || getFullNotePlainText(it).contains(q, true)) }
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

    private fun renderMoreScreen() {
        topTitle.text = "Settings"
        contentContainer.removeAllViews()
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }

        val cCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(14).toFloat() }
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, dp(14)) }
        }
        cCard.addView(TextView(this).apply {
            text = "Quick Text Colors (3)"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E5C07B"))
            setPadding(0, 0, 0, dp(10))
        })
        val dotsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for (slot in 0 until 3) {
            val slotBox = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
                background = GradientDrawable().apply { setColor(Color.parseColor("#252A36")); cornerRadius = dp(10).toFloat() }
            }
            val dot = View(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(quickColors[slot])); setStroke(dp(1), Color.WHITE) }
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { setMargins(0, 0, dp(6), 0) }
            }
            val label = TextView(this).apply { text = "C${slot + 1}"; textSize = 13f; setTextColor(Color.parseColor("#F2F4F8")) }
            slotBox.addView(dot)
            slotBox.addView(label)
            slotBox.setOnClickListener {
                val names = allColorOptions.map { it.first }.toTypedArray()
                AlertDialog.Builder(this).setTitle("Color #${slot + 1}").setItems(names) { _, which ->
                    quickColors[slot] = allColorOptions[which].second
                    saveSettings()
                    dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(quickColors[slot])); setStroke(dp(1), Color.WHITE) }
                }.show()
            }
            dotsRow.addView(slotBox)
        }
        cCard.addView(dotsRow)
        root.addView(cCard)

        val aCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(14).toFloat() }
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        aCard.addView(TextView(this).apply {
            text = "Recorded Voice Controls"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E06C75"))
            setPadding(0, 0, 0, dp(10))
        })
        val recSpeedLabel = TextView(this).apply { text = String.format(Locale.US, "Voice Playback Speed: %.2fx", audioSpeed); setTextColor(Color.parseColor("#F2F4F8")); textSize = 14f }
        aCard.addView(recSpeedLabel)
        aCard.addView(SeekBar(this).apply {
            max = 200
            progress = ((audioSpeed - 0.5f) * 100).toInt().coerceIn(0, 200)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { audioSpeed = 0.5f + p / 100f; recSpeedLabel.text = String.format(Locale.US, "Voice Playback Speed: %.2fx", audioSpeed) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { saveSettings() }
            })
        })
        val seekLabel = TextView(this).apply { text = "Forward / Backward Step: ${seekStepSec}s (1s–30s)"; setTextColor(Color.parseColor("#F2F4F8")); textSize = 14f; setPadding(0, dp(12), 0, 0) }
        aCard.addView(seekLabel)
        aCard.addView(SeekBar(this).apply {
            max = 29
            progress = (seekStepSec - 1).coerceIn(0, 29)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { seekStepSec = p + 1; seekLabel.text = "Forward / Backward Step: ${seekStepSec}s (1s–30s)" }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { saveSettings() }
            })
        })
        root.addView(aCard)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(14).toFloat() }
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(14), 0, 0) }
        }
        card.addView(TextView(this).apply { text = "TTS Voice Settings"; textSize = 17f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#7CE0C3")); setPadding(0, 0, 0, dp(10)) })
        val speedLabel = TextView(this).apply { text = String.format(Locale.US, "TTS Speed: %.2fx", ttsSpeed); setTextColor(Color.parseColor("#F2F4F8")); textSize = 14f }
        card.addView(speedLabel)
        card.addView(SeekBar(this).apply {
            max = 150
            progress = ((ttsSpeed - 0.5f) * 100).toInt().coerceIn(0, 150)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { ttsSpeed = 0.5f + p / 100f; speedLabel.text = String.format(Locale.US, "TTS Speed: %.2fx", ttsSpeed); tts?.setSpeechRate(ttsSpeed) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { saveSettings() }
            })
        })
        val pitchLabel = TextView(this).apply { text = String.format(Locale.US, "TTS Pitch: %.2fx", ttsPitch); setTextColor(Color.parseColor("#F2F4F8")); textSize = 14f; setPadding(0, dp(12), 0, 0) }
        card.addView(pitchLabel)
        card.addView(SeekBar(this).apply {
            max = 150
            progress = ((ttsPitch - 0.5f) * 100).toInt().coerceIn(0, 150)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { ttsPitch = 0.5f + p / 100f; pitchLabel.text = String.format(Locale.US, "TTS Pitch: %.2fx", ttsPitch); tts?.setPitch(ttsPitch) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { saveSettings() }
            })
        })
        card.addView(Switch(this).apply {
            text = "Use Hindi Voice (hi-IN)"
            setTextColor(Color.parseColor("#F2F4F8"))
            isChecked = useHindiTts
            setPadding(0, dp(12), 0, dp(10))
            setOnCheckedChangeListener { _, c -> useHindiTts = c; tts?.language = if (c) Locale("hi", "IN") else Locale("en", "IN"); saveSettings() }
        })
        root.addView(card)

        val bCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.parseColor("#191C24")); cornerRadius = dp(14).toFloat() }
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(14), 0, 0) }
        }
        bCard.addView(TextView(this).apply { text = "Backup & Restore"; textSize = 17f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#E5C07B")); setPadding(0, 0, 0, dp(10)) })
        bCard.addView(Button(this).apply {
            text = "Backup All Notes (ZIP)"
            setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#7CE0C3")); cornerRadius = dp(10).toFloat() }
            setOnClickListener { backupCreateLauncher.launch("VoiceNotePro_Backup_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}.zip") }
        })
        bCard.addView(Button(this).apply {
            text = "Restore Backup ZIP"
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#61AFEF")); cornerRadius = dp(10).toFloat() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(8), 0, 0) }
            setOnClickListener { backupRestoreLauncher.launch(arrayOf("application/zip")) }
        })
        bCard.addView(Switch(this).apply {
            text = "Auto Backup Every Sunday (Overwrite)"
            setTextColor(Color.parseColor("#F2F4F8"))
            isChecked = autoBackupEnabled
            setPadding(0, dp(12), 0, dp(6))
            setOnCheckedChangeListener { _, c -> autoBackupEnabled = c; saveSettings() }
        })
        bCard.addView(Button(this).apply {
            text = if (autoBackupUriStr == null) "Set Sunday Auto-Backup File" else "Change Auto-Backup File (Active)"
            setTextColor(Color.parseColor("#0E1015"))
            background = GradientDrawable().apply { setColor(Color.parseColor("#E5C07B")); cornerRadius = dp(10).toFloat() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(4), 0, 0) }
            setOnClickListener { autoBackupPickLauncher.launch("VoiceNotePro_AutoBackup.zip") }
        })
        root.addView(bCard)
        scroll.addView(root)
        contentContainer.addView(scroll)
    }

    private fun speakText(text: String) {
        val clean = cleanTextForTts(text)
        if (!ttsReady || clean.isBlank()) return
        tts?.language = if (clean.any { it in '\u0900'..'\u097F' } || useHindiTts) Locale("hi", "IN") else Locale("en", "IN")
        tts?.setSpeechRate(ttsSpeed)
        tts?.setPitch(ttsPitch)
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "tts")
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
        val lt = text.lowercase()
        val lq = query.lowercase()
        var idx = lt.indexOf(lq)
        while (idx >= 0) {
            span.setSpan(BackgroundColorSpan(Color.parseColor("#D19A66")), idx, idx + query.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            span.setSpan(ForegroundColorSpan(Color.parseColor("#0E1015")), idx, idx + query.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            idx = lt.indexOf(lq, idx + query.length)
        }
        return span
    }

    private fun saveSettings() {
        getSharedPreferences("voicenote_settings", Context.MODE_PRIVATE).edit()
            .putFloat("ttsSpeed", ttsSpeed)
            .putFloat("ttsPitch", ttsPitch)
            .putBoolean("useHindiTts", useHindiTts)
            .putFloat("audioSpeed", audioSpeed)
            .putInt("seekStepSec", seekStepSec)
            .putString("qColor0", quickColors[0])
            .putString("qColor1", quickColors[1])
            .putString("qColor2", quickColors[2])
            .putString("autoBackupUri", autoBackupUriStr)
            .putString("lastAutoBackupWeek", lastAutoBackupWeek)
            .putBoolean("autoBackupEnabled", autoBackupEnabled)
            .apply()
    }

    private fun loadSettings() {
        val sp = getSharedPreferences("voicenote_settings", Context.MODE_PRIVATE)
        ttsSpeed = sp.getFloat("ttsSpeed", 1.0f)
        ttsPitch = sp.getFloat("ttsPitch", 1.0f)
        useHindiTts = sp.getBoolean("useHindiTts", true)
        audioSpeed = sp.getFloat("audioSpeed", 1.0f)
        seekStepSec = sp.getInt("seekStepSec", 10)
        quickColors[0] = sp.getString("qColor0", "#E06C75") ?: "#E06C75"
        quickColors[1] = sp.getString("qColor1", "#7CE0C3") ?: "#7CE0C3"
        quickColors[2] = sp.getString("qColor2", "#E5C07B") ?: "#E5C07B"
        autoBackupUriStr = sp.getString("autoBackupUri", null)
        lastAutoBackupWeek = sp.getString("lastAutoBackupWeek", "") ?: ""
        autoBackupEnabled = sp.getBoolean("autoBackupEnabled", true)
    }

    private fun saveNotes() {
        val arr = JSONArray()
        notes.forEach { n ->
            val bArr = JSONArray()
            n.blocks.forEach { b ->
                bArr.put(JSONObject().apply {
                    put("id", b.id)
                    put("type", b.type)
                    put("text", b.text)
                    put("filePath", b.filePath)
                    put("durationSec", b.durationSec)
                    put("indent", b.indent)
                })
            }
            arr.put(JSONObject().apply {
                put("id", n.id)
                put("title", n.title)
                put("content", n.content)
                put("folder", n.folder)
                put("timeLabel", n.timeLabel)
                put("accentHex", n.accentHex)
                put("isPinned", n.isPinned)
                put("isFavorite", n.isFavorite)
                put("isArchived", n.isArchived)
                put("deletedAt", n.deletedAt)
                put("bgHex", n.bgHex)
                put("blocks", bArr)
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
                    blocks.add(NoteBlock(b.getLong("id"), b.getString("type"), b.optString("text", ""), b.optString("filePath", ""), b.optInt("durationSec", 0), b.optInt("indent", 0)))
                }
            }
            notes.add(NoteItem(
                o.getLong("id"),
                o.getString("title"),
                o.optString("content", ""),
                o.optString("folder", "rough"),
                o.optString("timeLabel", ""),
                o.optString("accentHex", "#E5C07B"),
                null,
                0,
                blocks,
                o.optBoolean("isPinned", false),
                o.optBoolean("isFavorite", false),
                o.optBoolean("isArchived", false),
                o.optLong("deletedAt", 0L),
                o.optString("bgHex", "#0E1015")
            ))
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    override fun onDestroy() { stopRecordingIfActive(); stopAudioPlayback(); tts?.shutdown(); super.onDestroy() }
}
