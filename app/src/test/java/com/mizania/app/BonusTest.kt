package com.mizania.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

/** A salary that came bigger (with a 13th/14th salary): the extra is seen, split, and the held part kept aside. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BonusTest {
    private lateinit var app: Application
    private lateinit var db: Db
    private var acc = 0L
    private var bal = 100.0
    private var n = 0

    private fun at(daysAgo: Int, hour: Int = 9): Long = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, -daysAgo); set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0)
    }.timeInMillis.coerceAtMost(System.currentTimeMillis() - 60_000)

    private fun salary(amount: Double, daysAgo: Int) {
        bal += amount; n++
        db.insertTxn(at(daysAgo), amount, true, "", "راتب", null, "", bal, "TESTBANK", "", "b$n", false, acc, "1111*2222")
    }

    private fun spend(amount: Double, cat: Long?, daysAgo: Int = 0) {
        bal -= amount; n++
        db.insertTxn(at(daysAgo, 12), amount, false, "SHOP", "شراء", cat, "", bal, "TESTBANK", "", "b$n", false, acc, "1111*2222")
    }

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        Db::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        db = Db.get(app)
        db.setSetting("lang", "ar"); Lang.apply("ar"); db.setSetting("onboarded", "1")
        acc = db.saveAccount(Account(0, "Main", "Test bank"))
        db.categories().forEach { db.deleteCategory(it.id) }
        db.setSetting("salary", "1270")
    }

    @Test fun aUsualSalaryHasNoExtra() {
        salary(1270.0, 2)
        assertEquals(0.0, Bonus.extra(db, Budget.cycle(db)), 0.001)
    }

    @Test fun salaryWithThe14thShowsTheExtra() {
        salary(2540.0, 2)
        assertEquals(1270.0, Bonus.extra(db, Budget.cycle(db)), 0.001)
        assertNull(Bonus.split(db, Budget.cycle(db).range.from))
    }

    @Test fun theHeldPartStaysOutOfWhatCanBeSpent() {
        salary(2540.0, 2)
        val before = Budget.allowance(db).spendable!!
        val ci = Budget.cycle(db)
        Bonus.save(db, ci.range.from, Bonus.Split(0.0, 600.0, 200.0, 470.0))
        val after = Budget.allowance(db).spendable!!
        assertEquals("savings 600 + debt 200 held", before - 800.0, after, 0.01)
    }

    @Test fun movingTheSavingsAwayUsesUpItsHold() {
        val jar = db.saveCategory(Category(0, "ادخار", 0.0, Db.RESERVE, "💰"))
        salary(2540.0, 2)
        val ci = Budget.cycle(db)
        Bonus.save(db, ci.range.from, Bonus.Split(0.0, 600.0, 0.0, 670.0))
        val held = Budget.allowance(db).committed
        spend(600.0, jar)  // the 600 goes to the savings account
        val now = Budget.allowance(db).committed
        assertEquals("not held twice once it has gone", held - 600.0, now, 0.01)
    }

    @Test fun theYearlyPartFillsTheYearlyExpensesAhead() {
        val c = Calendar.getInstance().apply { add(Calendar.MONTH, 6) }
        Annual.add(db, "زيت زيتون", "🍽", 60.0, c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
        salary(2540.0, 2)
        val ci = Budget.cycle(db)
        val gap = Bonus.yearlyGap(db)
        assertTrue("something still to put aside: $gap", gap > 50)
        Bonus.save(db, ci.range.from, Bonus.Split(gap, 0.0, 0.0, 1270.0 - gap))
        assertEquals("fully set aside now", 60.0, Annual.held(db), 0.01)
        assertEquals(0.0, Bonus.yearlyGap(db), 0.01)
    }

    @Test fun suggestionFillsYearlyFirstThenHalvesTheRest() {
        val s = Bonus.suggest(db, 1000.0)
        assertEquals(0.0, s.yearly, 0.001)
        assertEquals(500.0, s.savings, 0.001)
        assertEquals(500.0, s.keep, 0.001)
        assertEquals(1000.0, s.total, 0.001)
    }

    @Test fun theWeeklyFitUsesThisMonthsRealSalaryLessWhatWasHeld() {
        db.saveCategory(Category(0, "إيجار", 1300.0, Db.FIXED, "🏠"))
        Weekly.setCap(db, 28.0)
        salary(2540.0, 2)
        Bonus.save(db, Budget.cycle(db).range.from, Bonus.Split(0.0, 1000.0, 0.0, 270.0))
        val f = Weekly.fit(db)!!
        assertEquals(1540.0, f.salary, 0.01)
        assertEquals(1270.0, f.extra, 0.01)
    }
}
