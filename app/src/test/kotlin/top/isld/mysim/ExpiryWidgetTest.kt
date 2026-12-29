package top.isld.mysim

import java.time.LocalDate
import kotlin.test.*

class ExpiryWidgetTest {
    private val today = LocalDate.of(2026, 12, 31)
    private val soon = Card(start = today.minusDays(60), expiry = today)
    private val later = Card(start = today.minusDays(60), expiry = today.plusDays(2))
    private val ignored = listOf(Card(start = today), Card(start = today.minusDays(60), expiry = today.minusDays(1)), soon.archiveOn(today))

    @Test fun onlyActiveCardsWithUpcomingExpiryQualify() {
        assertNull(ignored.nextExpiry(today))
        assertNull(emptyList<Card>().nextExpiry(today))
        assertEquals(later, (ignored + later).nextExpiry(today))
    }

    @Test fun switchesAtMidnightIncludingAtYearEnd() {
        val cards = ignored + later + soon
        assertEquals(soon, cards.nextExpiry(today))
        assertEquals(later, cards.nextExpiry(today.plusDays(1)))
        assertNull(cards.nextExpiry(today.plusDays(3)))
    }

    @Test fun tiesKeepHomeOrderAndRenewingChangesSelection() {
        val other = Card(start = today.minusDays(60), expiry = today)
        assertEquals(other, listOf(other, soon).nextExpiry(today))
        assertEquals(soon, listOf(soon, other).nextExpiry(today))
        assertEquals(later, listOf(soon.copy(expiry = today.plusMonths(1)), later).nextExpiry(today))
    }
}
