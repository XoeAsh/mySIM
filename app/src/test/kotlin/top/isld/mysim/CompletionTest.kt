package top.isld.mysim

import java.time.LocalDate
import kotlin.test.*

class CompletionTest {
    private val today = LocalDate.of(2026, 1, 31)
    private val slot = Slot(imei = "490154203237518", name = "1", group = "Demo")
    private val second = Slot(name = "2", group = "Demo")
    private val medium = EsimCarrier(eid = "1".repeat(32), name = "Travel", slotKey = slot.key)
    private val book = DeviceBook().put(slot).put(second).put(medium)
    private val card = book.resolve(Card(start = today.minusDays(20), carrier = "Example",
        expiry = today, planExpiry = today.plusDays(4), balance = "12", fee = "3",
        tags = "A,B", accounts = "Google | Work | Main\nBank").selectCarrier(medium))

    @Test fun ledgerDatesNotesAndPlanStayIndependent() {
        val whenPaid = today.minusDays(1)
        val renewal = card.renewed(whenPaid, "2", "paid")
        assertEquals(today.plusMonths(1), renewal.expiry)
        assertEquals(whenPaid, renewal.records.single().date)
        assertEquals(card.planExpiry, renewal.planExpiry)
        val adjusted = renewal.transact(Kind.ADJUST, "21", today, "manual")
        assertEquals("manual", adjusted.records.last().note)
        assertEquals("10 → 21 CNY", adjusted.records.last().adjustment)
        assertEquals(adjusted, Backup.unpack(Backup.pack(Transfer(listOf(adjusted),book),null)).cards.single())
        assertEquals(7L, adjusted.availableCycles)
    }

    @Test fun previewCoversEveryAffectedProfileAndExcludesArchives() {
        val other = card.copy(id = Card(start=today).id, carrier = "Two")
        val next = book.put(medium.copy(slotKey=second.key))
        val impact = book.impact(next, listOf(card, other, other.archiveOn(today)))
        assertEquals(2, impact.size)
        assertTrue(impact.first().contains("Example"))
        assertEquals(second.key,book.relink(card,next).deviceKey)
        assertEquals(card.archiveOn(today), book.relink(card.archiveOn(today),next))
        assertEquals("",book.relink(card,book.removeCarrier(medium.key)).eid)
    }

    @Test fun groupTagAndServiceFiltersApplyAcrossSlots() {
        val filter = HomeFilter(group="Demo",tag="B",service="Google")
        assertTrue(filter.accept(card,book))
        assertTrue(filter.accept(card.copy(type=PHYSICAL).selectSlot(second),book))
        assertFalse(filter.copy(group="Other").accept(card,book))
        assertEquals(listOf("Google","Bank"),card.services.map { it.first })
        assertTrue(card.matches("Work"))
        assertEquals(card.id,listOf(card.copy(id="b"),card.copy(pinned=true)).sortedWith(homeOrder(1)).first().id)
    }

    @Test fun snoozeCatchupAndNextDateAgree() {
        val notice = Alert("plan","date","plan",today.minusDays(1),today.plusDays(2))
        val initial = notice.dispatch(today,true,null)
        assertEquals(today,initial.date)
        assertTrue(notice.dispatch(today,false,null).send)
        assertEquals(today.plusDays(2),notice.dispatch(today,false,initial.mark).date)
        val saved = initial.mark + "|" + today.plusDays(1)
        assertFalse(notice.dispatch(today,false,saved).send)
        assertEquals(today.plusDays(1),notice.dispatch(today,false,saved).date)
        assertTrue(notice.dispatch(today.plusDays(1),false,saved).send)
        assertTrue(notice.copy(identity="moved").dispatch(today,false,saved).send)
    }

    @Test fun readStatusOnlyPreservesDeviceAndSkipsAmbiguousRecords() {
        val existing=card.copy(iccid="8900000000000000001")
        val row=SimDetails(-1,ESIM,"New","HK",existing.iccid,"","",enabled=false)
        val draft=Card(start=today)
        val comparison=Comparison(row,row.matches(listOf(existing),draft),draft)
        assertTrue(statusUpdates(listOf(comparison,comparison)).isEmpty())
        val changes=compareSims(statusUpdates(listOf(comparison)),WalletState(listOf(existing),book),emptySet())
        val after=changes.state.cards.single()
        assertEquals(false,after.profileActive)
        assertEquals(existing,after.copy(profileActive=null,checkedOn=null,modified=0L))
    }

    @Test fun privateFieldMigrationAndDelimiters() {
        val legacy=decodePrivateFields("1234|||")
        assertEquals(6,legacy.size)
        val updated=legacy.take(4)+listOf("A-19","Work | second\nline")
        assertTrue(validPrivateFields(updated))
        assertEquals(updated,decodePrivateFields(JSON.encodeToString(updated)))
        assertFalse(validPrivateFields(listOf("abc","","","","","")))
        assertFalse(validPrivateFields(listOf("","","123","","","")))
    }

    @Test fun directoriesReturnRegionCarrierAndIssuer() {
        assertEquals("HK",mccRegions["454"])
        assertTrue(networkMatches("310 / 260").first().second.contains("T-Mobile"))
        assertEquals("8985212",issuerFor("8985212000000000000F")?.first)
        assertNull(issuerFor("777700"))
        assertTrue(networkMatches("46000").first().second.contains("China Mobile"))
    }

    @Test fun fullAndMergeRespectDifferentLinkPolicies() {
        val changedBook=book.put(medium.copy(slotKey=second.key))
        val newCard=changedBook.resolve(card.copy(name="New"))
        val config=Preferences(milestones=listOf(60,7),widget=WidgetConfig(mode=2,count=5))
        val restored=Backup.unpack(Backup.pack(Transfer(listOf(newCard),changedBook,prefs=config),null))
        val local=WalletState(listOf(card),book)
        assertEquals(card,restored.compare(local,0).state.cards.single())
        val merge=restored.compare(local,1)
        assertEquals(slot.key,merge.state.cards.single().deviceKey)
        assertEquals("New",merge.state.cards.single().name)
        val full=restored.compare(local,2)
        assertEquals(newCard,full.state.cards.single())
        assertEquals(config,full.prefs)
        assertFails { config.copy(widget=WidgetConfig(count=0)).checked() }
    }

    @Test fun scheduleAndExpiryBoundaries() {
        val now=today.atTime(23,20)
        assertEquals(now.plusDays(1),nextBackup(now,1))
        assertEquals(now.plusWeeks(1),nextBackup(now,2))
        assertEquals(now.plusDays(28),nextBackup(now,3))
        assertFails { nextBackup(now,0) }
        val bin=Library(trash=listOf(Removed(card,today)))
        assertEquals(1,bin.fresh(today.plusDays(29)).trash.size)
        assertTrue(bin.fresh(today.plusDays(30)).trash.isEmpty())
        assertEquals(card,book.recoverDeleted(card,today))
    }
}
