package com.mizania.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A salary that came bigger than usual: the 13th or 14th salary paid with it, a bonus, back pay.
 * The extra is what came on top of the expected salary. The user splits it once a month between
 * yearly expenses, savings, an extra debt payment and this month's spending; everything but the
 * last is held aside, so it never swells "what you can spend today".
 */
object Bonus {
    private fun key(cycleFrom: Long) = "bonus:$cycleFrom"

    /** The extra in this budget month, or 0 when the salary was the usual one (or not known). */
    fun extra(db: Db, ci: CycleInfo): Double {
        val expected = db.salary()
        if (expected <= 0 || ci.salary <= 0) return 0.0
        val extra = ci.salary - expected
        return if (extra >= max(expected * 0.3, 100.0)) extra else 0.0
    }

    data class Split(val yearly: Double, val savings: Double, val debt: Double, val keep: Double) {
        val held: Double get() = yearly + savings + debt
        val total: Double get() = held + keep
    }

    fun split(db: Db, cycleFrom: Long): Split? {
        val v = db.setting(key(cycleFrom), "").takeIf { it.isNotBlank() } ?: return null
        val p = v.split('|').map { it.toDoubleOrNull() ?: 0.0 }
        return Split(p.getOrElse(0) { 0.0 }, p.getOrElse(1) { 0.0 }, p.getOrElse(2) { 0.0 }, p.getOrElse(3) { 0.0 })
    }

    /** Saves the split. The yearly part is put into the yearly expenses straight away, soonest due first. */
    fun save(db: Db, cycleFrom: Long, s: Split) {
        val old = split(db, cycleFrom)
        db.setSetting(key(cycleFrom), "${s.yearly}|${s.savings}|${s.debt}|${s.keep}")
        val add = s.yearly - (old?.yearly ?: 0.0)
        if (abs(add) > 0.005) Annual.prefund(db, add)
    }

    /** What the yearly expenses still lack before they are fully set aside. */
    fun yearlyGap(db: Db): Double = try {
        Annual.items(db).sumOf { val st = Annual.state(db, it); max(0.0, it.amount - st.paid - st.held) }
    } catch (e: Exception) { 0.0 }

    /** A first suggestion: fill the yearly expenses, then half of what's left to savings, the rest to the month. */
    fun suggest(db: Db, extra: Double): Split {
        val yearly = min(extra, yearlyGap(db))
        val rest = extra - yearly
        val savings = (rest / 2).let { Math.round(it).toDouble() }
        return Split(yearly, savings, 0.0, rest - savings)
    }

    /**
     * Still held this month for savings and an extra debt payment. Each part is used up as the money
     * actually goes: savings by what savings lines take beyond their budget, the debt part by what
     * fixed lines take beyond theirs. (The yearly part lives in the yearly expenses themselves.)
     */
    fun held(db: Db, ci: CycleInfo, spent: Map<Long?, Double>, cats: List<Category>): Double {
        val s = split(db, ci.range.from) ?: return 0.0
        val savingsBeyond = cats.filter { it.type == Db.RESERVE && !Annual.isAnnual(db, it.id) }
            .sumOf { max(0.0, (spent[it.id] ?: 0.0) - it.budget) }
        val fixedBeyond = cats.filter { it.type == Db.FIXED }.sumOf { max(0.0, (spent[it.id] ?: 0.0) - it.budget) }
        return max(0.0, s.savings - savingsBeyond) + max(0.0, s.debt - fixedBeyond)
    }
}

private fun n2(v: Double) = String.format(Locale.US, "%,.2f", v)

/** On Today, in a month whose salary came bigger: where should the extra go? */
@Composable
fun BonusCard(db: Db, tick: Int, ci: CycleInfo, refresh: () -> Unit) {
    val p = Ui.p
    val extra = remember(tick) { Bonus.extra(db, ci) }
    if (extra <= 0) return
    var v by remember { mutableIntStateOf(0) }
    val saved = remember(tick, v) { Bonus.split(db, ci.range.from) }
    var editing by remember { mutableStateOf(false) }
    val ctx = LocalContext.current

    StickerCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fill = p.pastel(p.mint)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            VecTile(AppIcons.Payments, p.mint, 40.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(tr("نزل راتبك ومعه زيادة", "Your salary came with extra"), style = MaterialTheme.typography.labelLarge,
                    color = p.deep(p.mint))
                Amount(extra, 24.sp, weight = FontWeight.ExtraBold)
            }
        }
        if (saved != null && !editing) {
            Text(tr("وزّعتها هيك:", "You split it like this:"), style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (saved.yearly > 0.005) KV(tr("للمصاريف السنوية", "Yearly expenses"), fmt(saved.yearly))
            if (saved.savings > 0.005) KV(tr("محجوز للادخار", "Held for savings"), fmt(saved.savings))
            if (saved.debt > 0.005) KV(tr("دفعة زيادة على دين", "Extra debt payment"), fmt(saved.debt))
            KV(tr("لصرف هالشهر", "For this month"), fmt(saved.keep))
            TextButton(onClick = { editing = true }) { Text(tr("تعديل", "Change")) }
            return@StickerCard
        }
        Text(
            tr("غالباً الراتب الـ13 أو الـ14. وزّعها قبل ما تذوب بالصرف اليومي: اللي بتحجزه ما بيدخل بـ«تقدر تصرف اليوم».",
                "Likely a 13th or 14th salary. Split it before it melts into daily spending: what you hold aside stays out of \u201cyou can spend today\u201d."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
        )
        val start = saved ?: remember(tick) { Bonus.suggest(db, extra) }
        fun t(d: Double) = if (d > 0.005) String.format(Locale.US, "%.2f", d) else ""
        var yearly by remember(start) { mutableStateOf(t(start.yearly)) }
        var savings by remember(start) { mutableStateOf(t(start.savings)) }
        var debt by remember(start) { mutableStateOf(t(start.debt)) }
        val gap = remember(tick) { Bonus.yearlyGap(db) }
        val y = yearly.toDoubleOrNull() ?: 0.0
        val s = savings.toDoubleOrNull() ?: 0.0
        val d = debt.toDoubleOrNull() ?: 0.0
        val keep = extra - y - s - d
        @Composable fun field(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
            value = value, onValueChange = { onChange(it.filter { ch -> ch.isDigit() || ch == '.' }) },
            label = { Text(label) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        field(tr("للمصاريف السنوية" + (if (gap > 0.005) " (ناقصها ${n2(gap)})" else ""),
            "Yearly expenses" + (if (gap > 0.005) " (${n2(gap)} short)" else "")), yearly) { yearly = it }
        field(tr("محجوز للادخار", "Held for savings"), savings) { savings = it }
        field(tr("دفعة زيادة على دين أو قسط", "Extra debt or instalment payment"), debt) { debt = it }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("بيضل لصرف هالشهر", "Left for this month"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(n2(keep), fontFamily = Ui.numbers, fontWeight = FontWeight.Bold,
                color = if (keep < -0.005) p.pomegranate else MaterialTheme.colorScheme.onSurface)
        }
        if (keep < -0.005) Text(tr("وزّعت أكثر من الزيادة بـ${n2(-keep)}.", "That's ${n2(-keep)} more than the extra."),
            style = MaterialTheme.typography.bodySmall, color = p.pomegranate)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    Bonus.save(db, ci.range.from, Bonus.Split(y, s, d, keep))
                    editing = false; v++; AllowanceWidget.refreshAll(ctx); refresh()
                },
                enabled = keep >= -0.005,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = p.pine, contentColor = p.onPine),
            ) { Text(tr("احفظ التوزيع", "Save the split")) }
            TextButton(onClick = {
                Bonus.save(db, ci.range.from, Bonus.Split(0.0, 0.0, 0.0, extra))
                editing = false; v++; refresh()
            }) { Text(tr("خليها كلها لهالشهر", "Keep it all for this month")) }
        }
    }
}
