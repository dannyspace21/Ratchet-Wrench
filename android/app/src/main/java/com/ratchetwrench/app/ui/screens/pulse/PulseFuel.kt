// PulseFuel.kt — where a trip's fuel went (D206): a small bar on the last trip, and all of it inside each trip.
package com.ratchetwrench.app.ui.screens.pulse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ratchetwrench.app.domain.obd.DriveTrip
import com.ratchetwrench.app.domain.obd.FuelSplit
import com.ratchetwrench.app.domain.obd.Trips
import com.ratchetwrench.app.ui.Field
import com.ratchetwrench.app.ui.LocalExtra
import com.ratchetwrench.app.ui.LocalRepo
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.parseMoney

private val COLORS = mapOf(FuelSplit.Kind.IDLE to Color(0xFFC2410C), FuelSplit.Kind.WARM to Color(0xFF7C4FD0), FuelSplit.Kind.TOWN to Color(0xFF1F6FD1), FuelSplit.Kind.ROAD to Color(0xFF0B7A66))
private fun shown(f: FuelSplit) = FuelSplit.Kind.entries.filter { f.percents.getValue(it) > 0 }

/** The small bar on the last trip. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FuelBar(t: DriveTrip) {
    val f = remember(t.end, t.litres) { FuelSplit.of(t) } ?: return
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Where the fuel went", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) { shown(f).forEach { Box(Modifier.weight(f.percents.getValue(it).toFloat()).fillMaxHeight().background(COLORS.getValue(it))) } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) { shown(f).forEach { Named(it, " ${f.percents.getValue(it)}%") } }
    }
}

@Composable
private fun Named(k: FuelSplit.Kind, after: String = "") = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
    Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(COLORS.getValue(k))); Text(k.label + after, style = MaterialTheme.typography.bodySmall)
}

/** The whole breakdown: tap a part for what it is, its time and, once the owner gave a fuel price, what it cost. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FuelBreakdown(t: DriveTrip, unit: String) {
    val repo = LocalRepo.current
    val f = remember(t.end, t.litres) { FuelSplit.of(t) } ?: return
    var kind by remember(f) { mutableStateOf(f.most) }; var price by remember { mutableStateOf(repo.store.fuelPrice) }
    val symbol = remember { runCatching { java.util.Currency.getInstance(repo.store.currency).symbol }.getOrDefault("$") }
    // cents for so many litres; the price is for a gallon or a litre, as the vehicle's units go
    fun cost(litres: Double): String? = parseMoney(price)?.takeIf { it > 0 }?.let { money(Math.round((if (unit == "mi") litres / Trips.L_PER_GAL else litres) * it).toInt(), repo.store.currency) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column { Text("Where the fuel went", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(fuel(f.total, unit) + (cost(f.total)?.let { ", about $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = LocalExtra.current.muted) }
        Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) { shown(f).forEach { k -> val n = f.percents.getValue(k)
            Box(Modifier.weight(maxOf(n, 6).toFloat()).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(COLORS.getValue(k)).then(if (k == kind) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(8.dp)) else Modifier)
                .clickable { kind = k }.semantics { contentDescription = "${k.label}, $n percent" }, contentAlignment = Alignment.Center) { if (n >= 13) Text("$n%", color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1) }
        } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) { shown(f).forEach { Named(it) } }
        Column(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)) {
            Text("${kind.label}: ${f.percents.getValue(kind)}%" + (cost(f.litres.getValue(kind))?.let { ", $it" } ?: ""), fontWeight = FontWeight.Bold)
            Text((if (unit != "mi" && kind == FuelSplit.Kind.ROAD) "Steady driving above 80 km/h." else kind.about) + " " + Math.round(f.minutes.getValue(kind)).coerceAtLeast(1).let { "About $it minute${if (it == 1L) "" else "s"}." })
        }
        Field("Fuel price per ${if (unit == "mi") "gallon" else "liter"}", price, { price = it; repo.store.fuelPrice = it }, money = symbol)
    }
}
