package dev.mb26.kurir.companion

/** What the walker needs to know about the order list on screen. */
interface ListScreen<C> {
    /** Cards on screen, top to bottom. Cards cut off at the lower edge only when [allowCut]. */
    fun cards(allowCut: Boolean): List<C>
    /** The end of the orders (the start of the recommendations) is on screen. */
    fun endVisible(): Boolean
    /** One screen down. False when the list did not move. */
    fun scroll(): Boolean
    /** Opens the list again from the top. */
    fun reopen(): Boolean
}

enum class CardResult { NOT_OPENED, BACK_ON_LIST, LIST_LOST }

/**
 * Reads the order list in one pass from top to bottom: every card is handled where it is seen first,
 * then the list moves on. It never scrolls back and stops where the recommendations begin.
 */
class ListWalker<C>(
    private val screen: ListScreen<C>,
    private val sig: (C) -> String,
    private val maxScrolls: Int = 12,
    /** An order that is still on its way (false: delivered or closed). */
    private val isOpen: (C) -> Boolean = { true },
    /** Stop after this many screens in a row that show finished orders only. */
    private val maxFinished: () -> Int = { Int.MAX_VALUE },
) {
    var scrolls = 0
        private set
    var reopened = 0
        private set
    /** False when the list was lost and could not be opened again. */
    var complete = true
        private set

    fun walk(enough: () -> Boolean, onScreen: () -> Unit = {}, handle: (C) -> CardResult) {
        val done = HashSet<String>()
        var allowCut = false
        var finished = 0
        onScreen()
        while (true) {
            val card = screen.cards(allowCut).firstOrNull { sig(it) !in done }
            if (card != null) {
                done.add(sig(card))
                if (handle(card) == CardResult.LIST_LOST) {
                    if (reopened >= 1 || !screen.reopen()) {
                        complete = false
                        return
                    }
                    reopened++
                    allowCut = false
                }
                continue
            }
            val here = screen.cards(allowCut)
            if (here.any(isOpen)) finished = 0 else if (here.isNotEmpty()) finished++
            if (finished >= maxFinished()) return
            if (enough() || allowCut || screen.endVisible() || scrolls >= maxScrolls) return
            if (screen.scroll()) {
                scrolls++
                onScreen()
            } else {
                // The list ends without recommendations: take the last card even if it touches the edge.
                allowCut = true
            }
        }
    }
}
