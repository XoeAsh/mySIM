package top.isld.mysim

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class BackupTest {
    private val day = LocalDate.parse("2026-01-31")
    private val full = Card(
        start = day, carrier = "测试", iccid = "8900000000000000001", host = "test.example", token = "SECRET-1", confirmation = "4321",
        expiry = day.plusDays(90), renew = 90, balance = "3.5", data = "2 GB", usageDate = day,
        fee = "20", renewalMode = RenewalMode.TODAY,
        records = listOf(Record(kind = Kind.TOPUP, date = day, amount = "50", note = "首充")),
    )

    @Test fun roundTrips() {
        assertEquals(listOf(full), Backup.parse(Backup.export(listOf(full), null)))
        val sealed = Backup.export(listOf(full), "correct horse")
        assertFalse("SECRET-1" in sealed || "测试" in sealed)
        assertFailsWith<PasswordRequired> { Backup.parse(sealed) }
        assertFailsWith<IllegalArgumentException> { Backup.parse(sealed, "wrong password") }
        assertEquals(listOf(full), Backup.parse(sealed, "correct horse"))
        val stripped = Backup.export(listOf(full), null, secrets = false)
        assertFalse("SECRET-1" in stripped || "4321" in stripped || "test.example" in stripped)
    }

    private fun old(version: Int, extra: String = "") = """{"format":"mySIM","version":$version,"cards":[{"id":"0b5c1f0e-6a2f-4f0e-9d55-1f2a3b4c5d6e",
        "name":"备用","type":"eSIM","carrier":"AIS","region":"","number":"900000000","iccid":"","eid":"","plan":"99 套餐","note":"说明","currency":"THB",
        "initial":"49","extra":"0","fee":"15","interval":-12,"dial":"+66","iso":"TH","emoji":"","logo":"","start":"2026-01-31","expiry":"2027-01-31","lead":7$extra}]}"""

    @Test fun readsLegacy() {
        val a = Backup.parse(old(1)).single()
        assertEquals(-12, a.renew); assertEquals("15", a.fee); assertEquals("99 套餐", a.plan)
        assertEquals("1.25", Card.money(a.rate(RateUnit.MONTH)))
        val b = Backup.parse(old(2, ""","host":"test.example","token":"T","oid":"","required":true,"confirmation":"9"""")).single()
        assertEquals("LPA:1\$test.example\$T\$\$1", b.activation().code())
    }

    @Test fun mergesOldCyclesWithoutChangingExpiry() {
        fun migrate(fee: String) = Backup.parse("""{"format":"mySIM","version":4,"cards":[{
            "id":"${full.id}","start":"$day","expiry":"2026-09-01","renew":180,"balance":"12",
            "records":[],"changes":[],"tariffs":[{"from":"$day","fee":"$fee","cycle":-1}]
        }]}""").single()
        val free = migrate("0")
        assertEquals(180, free.renew)
        assertEquals(LocalDate.parse("2026-09-01"), free.expiry)
        val paid = migrate("8")
        assertEquals(-1, paid.renew)
        assertEquals("8", paid.fee)
        assertEquals("12", paid.balance)
        assertEquals(listOf(paid), Backup.parse(Backup.export(listOf(paid), null)))
    }

    @Test fun rechargeBackups() {
        val c = full.copy(renewalMode = RenewalMode.EXPIRY)
        val credit = c.renewed(day, "-15.75")
        val debit = credit.renewed(day, "5")
        assertEquals(5, Backup.versionFor(listOf(c)))
        assertEquals(6, Backup.versionFor(listOf(debit)))
        val restored = Backup.parse(Backup.export(listOf(debit), null)).single()
        assertEquals(debit, restored)
        assertEquals(credit, restored.without(restored.records.last()))
        assertEquals(c, credit.without(credit.records.last()))
        assertFailsWith<IllegalArgumentException> { Backup.check(c.copy(fee = "-1")) }
    }

    @Test fun rejectsBroken() {
        for (bad in listOf("", "[]", "{}", old(4), old(1).replace("THB", "thb"), old(1).replace("\"interval\":-12", "\"interval\":0"), old(1).replace("2027-01-31", "2020-01-01"), old(1).dropLast(3)))
            assertFailsWith<IllegalArgumentException>(bad.take(60)) { Backup.parse(bad) }
    }

    @Test fun plansWithoutOverwriting() {
        val other = full.copy(id = "0b5c1f0e-6a2f-4f0e-9d55-1f2a3b4c5d6e", iccid = "8900000000000000002")
        val twin = full.copy(id = "0b5c1f0e-6a2f-4f0e-9d55-1f2a3b4c5d6f")
        assertEquals(ImportPlan(listOf(other), 1, 1), Backup.plan(listOf(full, other, twin), listOf(full)))
    }
}
