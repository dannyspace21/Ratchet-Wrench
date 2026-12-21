// ShoppingUi.kt — Smart Shopping on the phone: the "Find Products" actions
// buttons and the small dialog that lists what to buy with one button per
// retailer.  A button opens the retailer's own app or website (Android picks
// which); nothing is embedded, sent or saved, and records don't change.
package com.ratchetwrench.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.ratchetwrench.app.R
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.domain.Retailer
import com.ratchetwrench.app.domain.ShopContext
import com.ratchetwrench.app.domain.ShopItem
import com.ratchetwrench.app.domain.ShopTarget
import com.ratchetwrench.app.domain.ShopVehicle
import com.ratchetwrench.app.domain.Shopping

/** What Smart Shopping knows about a vehicle (its specs and saved parts), kept up to date. */
@Composable
fun rememberShopContext(v: Vehicle): ShopContext {
    val repo = LocalRepo.current
    val specs by repo.db.specs().observeFor(v.id).collectAsState(initial = emptyList())
    val parts by repo.db.parts().observeFor(v.id).collectAsState(initial = emptyList())
    return ShopContext(v.year, v.make, v.model,
        specs.associate { it.key to it.value },
        parts.map { Triple(it.type_key, it.part_number, it.updated_at) })
}

/** Is Smart Shopping on (Settings) and is at least one retailer available? */
@Composable
fun shoppingOn(): Boolean {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    return repo.store.shoppingEnabled &&
        Shopping.activeRetailers(Catalog.get(ctx), repo.store.shoppingDisabled, repo.store.shoppingPreferred).isNotEmpty()
}

/** Compact Find Products action used where a full text button would not fit. */
@Composable
fun ShopIconButton(description: String, onClick: () -> Unit) {
    IconButton(onClick) { UiIcon("cart", Modifier.size(22.dp), MaterialTheme.colorScheme.primary, description = description) }
}

/** The dialog: each item with its search text and one button per retailer that fits the vehicle's [kind] (null = no vehicle). */
@Composable
fun ShoppingDialog(title: String, items: List<ShopItem>, kind: String?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val repo = LocalRepo.current
    val catalog = Catalog.get(ctx)
    val retailers = Shopping.retailersFor(catalog, kind, repo.store.shoppingDisabled, repo.store.shoppingPreferred)
    val allowed = repo.store.shoppingAffiliate
    var page by rememberSaveable { mutableIntStateOf(0) }
    val paid = retailers.filter { Shopping.affiliateOn(it, "android", allowed) }
    AlertDialog(onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items.firstOrNull()?.vehicle?.let { v ->
                    Text(listOfNotNull(v.year?.toString(), v.make, v.model).filter { it.isNotBlank() }.joinToString(" "), color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                }
                // Several things to buy: one shown at a time, picked at the top.
                if (items.size > 1) ItemTabs(items.map { it.label }, page) { page = it }
                PageTransition(page, { it }) { p ->
                    val item = items.getOrNull(p) ?: return@PageTransition
                    val target = ShopTarget(item.partNumber, item.vehicle)
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (items.size == 1) Text(item.label, fontWeight = FontWeight.Bold)
                        SelectionContainer { Text("Searches for “${item.query}”", style = MaterialTheme.typography.bodySmall) }
                        item.hint?.let { key ->
                            Text("Tip: add “${Catalog.specLabel(ctx, key)}” in Specs for an exact search.",
                                color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                        }
                        Shopping.storeGroups(retailers).forEach { (group, stores) ->
                            Text(groupNames.getValue(group), color = LocalExtra.current.muted, fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                            stores.chunked(2).forEach { pair ->
                                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    pair.forEach { r ->
                                        StoreButton(r, r in paid, Modifier.weight(1f).fillMaxHeight()) {
                                            repo.store.shoppingPreferred = r.key // listed first next time
                                            runCatching { com.ratchetwrench.app.ui.screens.openLink(ctx, Shopping.retailerUrl(r, item.query, "android", allowed, target)) }
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                        if (retailers.isEmpty()) Text("No store for this vehicle is turned on. Turn one on in Settings → Smart Shopping.", color = LocalExtra.current.muted)
                    }
                }
                Text("Opens the retailer's app or website. Check that the product fits your vehicle before buying. Nothing in your records changes. Retailer logos belong to their owners and appear only to identify each store.",
                    color = LocalExtra.current.muted, style = MaterialTheme.typography.bodySmall)
                // Required disclosure whenever an affiliate link is shown.
                if (paid.isNotEmpty()) Text(paid.joinToString(" ") { it.affiliate.disclosure } +
                    " Searches are the same with or without it — commissions never decide what's suggested. Turn affiliate links off in Settings → Smart Shopping.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close") } })
}

private val groupNames = mapOf("car" to "Car parts stores", "motorcycle" to "Motorcycle stores", "general" to "General stores")

/** What to shop for, side by side (two to a row when there are more than three). */
@Composable
private fun ItemTabs(labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
    val perRow = if (labels.size <= 3) labels.size else 2
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp).selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.withIndex().chunked(perRow).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { (i, label) ->
                    val on = i == selected
                    Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).clip(RoundedCornerShape(9.dp))
                        .background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                        .selectable(on, role = Role.Tab) { onPick(i) }.padding(horizontal = 6.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                        Text(label, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                            color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** One store: its logo and name. */
@Composable
private fun StoreButton(r: Retailer, paid: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Row(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(9.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(9.dp))
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 7.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        RetailerLogo(r.key, r.icon, compact = true)
        Text(if (paid) "${r.name} · affiliate" else r.name, style = MaterialTheme.typography.labelLarge)
    }
}

/** Logo drawables shipped for the Find Products buttons, by retailer key. */
private val retailerLogos = mapOf(
    "amazon" to R.drawable.retailer_amazon, "walmart" to R.drawable.retailer_walmart,
    "advance_auto" to R.drawable.retailer_advance_auto, "rockauto" to R.drawable.retailer_rockauto,
    "ebay" to R.drawable.retailer_ebay, "autozone" to R.drawable.retailer_autozone, "oreilly" to R.drawable.retailer_oreilly,
    "napa" to R.drawable.retailer_napa, "revzilla" to R.drawable.retailer_revzilla, "partzilla" to R.drawable.retailer_partzilla,
    "cyclegear" to R.drawable.retailer_cyclegear)
private val wideLogos = setOf("rockauto", "oreilly", "revzilla", "cyclegear")

/** The retailer's logo on a small white chip (the name beside it is what TalkBack reads), or the cart icon when none is shipped. */
@Composable
fun RetailerLogo(key: String, icon: String, compact: Boolean = false) {
    val res = retailerLogos[key] ?: return UiIcon(icon.ifBlank { "cart" }, Modifier.size(18.dp))
    val wide = key in wideLogos
    val w = if (!wide) 26.dp else if (compact) 38.dp else 52.dp
    Box(Modifier.size(width = w, height = 26.dp).clip(RoundedCornerShape(13.dp))
        .background(Color.White).border(1.dp, Color(0x33808080), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
        Image(painterResource(res), contentDescription = null, contentScale = ContentScale.Fit,
            modifier = if (wide) Modifier.width(w - 6.dp) else Modifier.size(18.dp))
    }
}
