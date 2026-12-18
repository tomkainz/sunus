package de.tomkainz.sonoslive

import kotlin.math.roundToInt

/** A part of the start page. The user chooses which ones it shows and in what order. */
enum class HomeBlock { NOW, APPS, SOURCES, OUTPUTS, SCENES, SOUND, ANNOUNCE, SLEEP, MUSIC, PAGES }

/** What the start page is made of. Nothing in here touches the screen. */
object HomeLayout {

    /** The page as it comes. */
    val DEFAULT = listOf(HomeBlock.NOW, HomeBlock.APPS, HomeBlock.SOURCES, HomeBlock.OUTPUTS, HomeBlock.SCENES, HomeBlock.SOUND)

    /**
     * The saved page. Null: never changed, so the page as it comes. A name this version
     * does not know is left out; one that is there twice counts once. Empty stays empty:
     * whoever took everything off wants it so.
     */
    fun parse(text: String?): List<HomeBlock> {
        if (text == null) return DEFAULT
        return text.split(',').mapNotNull { name -> HomeBlock.entries.firstOrNull { it.name == name.trim() } }.distinct()
    }

    fun write(shown: List<HomeBlock>) = shown.joinToString(",") { it.name }

    /** What could be added, in the order the parts are known. */
    fun hidden(shown: List<HomeBlock>) = HomeBlock.entries.filterNot { it in shown }

    /** The part at [from] taken out and put in at [to]. Places outside the list change nothing. */
    fun move(shown: List<HomeBlock>, from: Int, to: Int): List<HomeBlock> {
        if (from !in shown.indices || to !in shown.indices || from == to) return shown
        val list = shown.toMutableList()
        list.add(to, list.removeAt(from))
        return list
    }

    /** Where a row lands that was at [from] and has been dragged [offset] far, with rows [step] apart. */
    fun target(from: Int, offset: Float, step: Float, count: Int): Int {
        if (count <= 0 || step <= 0f) return from
        return (from + (offset / step).roundToInt()).coerceIn(0, count - 1)
    }

    /**
     * How many rows a row at [index] steps aside while the one from [from] hovers over
     * [target]: -1 up, 1 down, 0 stays.
     */
    fun shift(index: Int, from: Int, target: Int): Int = when {
        index == from -> 0
        index in (from + 1)..target -> -1
        index in target until from -> 1
        else -> 0
    }
}
