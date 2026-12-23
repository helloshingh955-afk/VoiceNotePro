package com.abhishek.voicenote

data class NoteBlock(
    val id: Long = System.nanoTime(),
    val type: String, // "text", "audio", "image", "divider"
    var text: String = "",
    var filePath: String = "",
    var durationSec: Int = 0,
    var indent: Int = 0
)

data class NoteItem(
    val id: Long = System.currentTimeMillis(),
    var title: String,
    var content: String = "",
    var folder: String = "rough",
    var timeLabel: String = "8:27 pm",
    var accentHex: String = "#E5C07B",
    var audioPath: String? = null,
    var durationSec: Int = 0,
    val blocks: MutableList<NoteBlock> = mutableListOf(),
    var isPinned: Boolean = false,
    var isFavorite: Boolean = false,
    var isArchived: Boolean = false,
    var deletedAt: Long = 0L, // > 0 means in Bin
    var bgHex: String = "#0E1015" // per-note background color
)
