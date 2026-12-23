package com.abhishek.voicenote

data class NoteItem(
    val id: Long = System.currentTimeMillis(),
    var title: String,
    var content: String,
    var folder: String = "rough",
    var timeLabel: String = "8:27 pm",
    var accentHex: String = "#E5C07B",
    var audioPath: String? = null,
    var durationSec: Int = 0
)
