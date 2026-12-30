package top.isld.mysim

import kotlin.test.*
import java.time.LocalDate

class FeaturesTest {
    private val day = LocalDate.now()
    private val slot = Slot("123")
    private val medium = EsimCarrier("456", "Travel", slot.key)
    private val old = DeviceBook().put(Handset("Phone",listOf(slot))).put(medium)
    private val c = old.resolve(Card(start=day, carrier="A", type=ESIM).selectCarrier(medium))
    private val other = Card(start=day, carrier="B", type=PHYSICAL).selectSlot(slot)
    private val local = WalletState(listOf(c,other), old)
    private val manual = local.switchManagement().state

    @Test fun retentionAndFeatureDefaults() {
        assertTrue(DeviceBook().managed)
        val lib = Library(listOf(Removed(c,day)))
        assertTrue(lib.recycle)
        assertEquals(lib,lib.fresh(day.plusDays(29)))
        assertTrue(lib.copy(days=7).fresh(day.plusDays(7)).trash.isEmpty())
        assertTrue(lib.copy(recycle=false).fresh(day).trash.isEmpty())
        assertFails { lib.copy(days=1) }
        assertEquals(0,Preferences(sort=5).checked().sort)
    }

    @Test fun independentCardsAndReadDoNotMutateTheBook() {
        val book = manual.devices
        assertFalse(book.managed)
        assertEquals(old,book.copy(managed=true))
        val a = manual.cards.first()
        assertEquals("Phone",a.manualDevice)
        assertEquals("Travel",a.manualMedium)
        assertEquals("",a.deviceKey)
        assertEquals("",a.esimKey)
        assertNull(book.device(a))
        assertNull(book.carrier(a))
        val edit = a.copy(imei="99",eid="98",manualDevice="New")
        assertEquals(edit,book.resolve(edit))
        assertEquals(edit,book.restore(edit.archiveOn(day)).card)
        val read=book.planRead(edit,SimDetails(0,ESIM,"A","","","77","",imei="78"))
        assertNull(read.patch)
        assertEquals("78",read.card.imei)
        assertEquals("77",read.card.eid)
        assertEquals("123",manual.cards.last().imei)
        assertEquals(local,manual.switchManagement().state)
        val changed = manual.copy(cards=listOf(edit,manual.cards.last()))
        val linked = changed.switchManagement().state
        assertEquals("New 卡1",linked.devices.name(linked.cards.first()))
        assertEquals(2,linked.devices.handsets.size)
        assertEquals(2,linked.devices.carriers.size)
        assertEquals("123",linked.cards.last().imei)
    }

    @Test fun reconcileSharedAndConflictingPairs() {
        val a = manual.cards.first()
        val b = a.copy(id=other.id,imei="678")
        val exact = manual.copy(cards=listOf(a,b.copy(imei=a.imei))).switchManagement()
        assertEquals(1,exact.state.devices.handsets.size)
        assertEquals(1,exact.state.devices.carriers.size)
        val conflict = manual.copy(cards=listOf(b,a)).switchManagement()
        assertEquals(1,conflict.conflicts.size)
        assertEquals(2,conflict.state.devices.handsets.size)
        assertTrue(conflict.state.cards.all { it.imei==slot.imei })
        val archived = b.archiveOn(day)
        assertEquals(archived,manual.copy(cards=listOf(archived)).switchManagement().state.cards.single())
    }

    @Test fun encryptedTransferRestoresSettingsAndUnmanagedState() {
        val bin=Library(listOf(Removed(other,day)),days=7)
        val options=Preferences(sort=4,language=2,widget=WidgetConfig(visibility=2))
        val config=Portable(bin,mapOf(c.id to listOf("1234","","","","sample","test")),
            setOf("app"),secure=true,autoKeep=10,autoPassword="demo-pass",widgets=listOf(WidgetConfig(size=115)))
        val backup=Transfer(manual.cards.take(1),manual.devices,options,true,config)
        assertFails { Backup.pack(backup,null) }
        val encoded=Backup.pack(backup,"transfer-test")
        assertFalse(encoded.contains("demo-pass"))
        val decoded=Backup.unpack(encoded,"transfer-test")
        assertEquals(backup,decoded)
        val state=decoded.compare(WalletState(emptyList(),DeviceBook()),2)
        assertEquals(options,state.prefs)
        assertEquals(bin,state.state.library)
        assertEquals(manual.devices,state.state.devices)
        assertEquals(manual.cards.first(),state.state.cards.single())
        assertTrue(decoded.compare(WalletState(emptyList(),DeviceBook()),0).state.devices.managed)
        val noBin=decoded.copy(portable=config.copy(library=Library(recycle=false))).compare(local,2)
        assertFalse(noBin.state.library.recycle)
        assertTrue(noBin.state.library.trash.isEmpty())
        assertFails { config.copy(locks=setOf("unknown")).check(backup.cards) }
    }

    @Test fun updateVersions() {
        assertTrue(newerRelease("v3.10.0","3.9.9"))
        assertTrue(newerRelease("3.1.0","3.1.0-preview.1"))
        assertFalse(newerRelease("v3.1.0","3.1.0"))
        assertFalse(newerRelease("v2.6.0","3.1.0"))
        assertFails { newerRelease("v3.1.0/path","3.1.0") }
    }
}
