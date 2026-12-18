package de.tomkainz.sonoslive

/** A title somebody at the party wants to hear. */
data class Wish(
    val id: Long,
    /** The address of the phone it came from; "" for the host. */
    val guest: String,
    /** Counts up: who came first goes first. */
    val order: Long,
    /** The addresses of those who want it, too; the one who wished for it is among them. */
    val votes: Set<String>,
    /** The host has put it at the front. */
    val first: Boolean = false
)

/** The wishes of a party in the order they will be played. Nothing in here touches the network or the player. */
class WishList {

    enum class Answer { ADDED, VOTED, ALREADY, TOO_MANY, FULL }

    private val wishes = ArrayList<Wish>()
    private var count = 0L

    /** The most wanted first; among equals the one that came first. */
    @get:Synchronized
    val list: List<Wish>
        get() = wishes.sortedWith(compareByDescending<Wish> { it.first }.thenByDescending { it.votes.size }.thenBy { it.order })

    /**
     * [guest] wants to hear [id]. A title that is wished for already gets a vote instead.
     * [limit] is how many wishes of one guest may wait at a time; 0 for any number.
     */
    @Synchronized
    fun add(id: Long, guest: String, limit: Int): Answer {
        val at = wishes.indexOfFirst { it.id == id }
        if (at >= 0) {
            if (guest in wishes[at].votes) return Answer.ALREADY
            wishes[at] = wishes[at].let { it.copy(votes = it.votes + guest) }
            return Answer.VOTED
        }
        if (wishes.size >= MOST) return Answer.FULL
        if (guest.isNotEmpty() && limit > 0 && wishes.count { it.guest == guest } >= limit) return Answer.TOO_MANY
        wishes += Wish(id, guest, count++, setOf(guest))
        return Answer.ADDED
    }

    /** Takes a vote back or gives one. The wish itself stays even without any. */
    @Synchronized
    fun vote(id: Long, guest: String) {
        val at = wishes.indexOfFirst { it.id == id }
        if (at < 0) return
        wishes[at] = wishes[at].let { it.copy(votes = if (guest in it.votes) it.votes - guest else it.votes + guest) }
    }

    @Synchronized
    fun remove(id: Long) {
        wishes.removeAll { it.id == id }
    }

    /** The host wants it next. Only one can be. */
    @Synchronized
    fun front(id: Long) {
        for (i in wishes.indices) wishes[i] = wishes[i].copy(first = wishes[i].id == id)
    }

    /** Takes the next one off the list. */
    @Synchronized
    fun next(): Wish? = list.firstOrNull()?.also { remove(it.id) }

    @Synchronized
    fun clear() = wishes.clear()

    companion object {
        const val MOST = 200
    }
}
