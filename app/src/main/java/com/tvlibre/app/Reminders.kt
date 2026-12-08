package com.tvlibre.app

/** Rappel d'une émission à venir : au début, TV Libre propose de la regarder. */
data class Reminder(val url: String, val channel: String, val tvgId: String, val title: String, val start: Long) {
    val key: String get() = "$url|$start"
}

object Reminders {
    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')

    fun encode(list: List<Reminder>): String = list.joinToString("\n") {
        listOf(clean(it.url), clean(it.channel), clean(it.tvgId), clean(it.title), it.start.toString()).joinToString("\t")
    }

    fun decode(text: String): List<Reminder> = text.lineSequence().mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 5) null else f[4].toLongOrNull()?.let { Reminder(f[0], f[1], f[2], f[3], it) }
    }.toList()

    /** Rappels dus (début dans moins d'une minute), et ceux qui restent (les trop vieux sont oubliés). */
    fun split(list: List<Reminder>, now: Long): Pair<List<Reminder>, List<Reminder>> {
        val due = list.filter { it.start - 60_000 <= now && it.start > now - 30 * 60_000 }
        val keep = list.filter { it.start - 60_000 > now }
        return due to keep
    }
}
