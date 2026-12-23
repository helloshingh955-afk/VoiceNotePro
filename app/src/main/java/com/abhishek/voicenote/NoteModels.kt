package com.abhishek.voicenote

data class NoteBlock(
    val id: Long = System.nanoTime(),
    val type: String, // "text", "audio", "image"
    var text: String = "",
    var filePath: String = "",
    var durationSec: Int = 0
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
    val blocks: MutableList<NoteBlock> = mutableListOf()
)
