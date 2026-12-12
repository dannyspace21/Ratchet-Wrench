// BottomNav.kt — the phone's bottom bar (D143, option C): Garage, Service Board, +, Basket, Settings.
// It is shown only on those four main screens.  Inside a vehicle it is hidden: the vehicle has its own back arrow,
// tabs and Add Service button, so the vehicle gets the whole screen.
// The + adds whatever fits the screen you're on, with no menu: a vehicle (Garage), a job (Service Board), an item (Basket).
// On Settings there is nothing to add, so it is dimmed.
// While a job's timer runs, a slim bar above the bottom bar shows it on every main screen; tapping it opens the Service Board.
package com.ratchetwrench.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.ratchetwrench.app.domain.JobTime

/** The four main screens: the bottom bar shows on these, and only these. */
object TopScreens {
    val ROUTES = setOf("garage", "board", "shopping", "settings")

    /** The Basket's vehicle filter, so its + adds an item for that vehicle ("none" = not for a vehicle). */
    val basketVehicle = mutableStateOf("none")
}

/** True when the screen before this one is inside the app (a vehicle, a form), not one of the four main screens: show a back arrow. */
fun openedFromInside(nav: NavHostController): Boolean {
    val prev = nav.previousBackStackEntry?.destination?.route ?: return false
    return prev !in TopScreens.ROUTES
}

/** Switch to a main screen: one of each, Back from any of them goes to the Garage, and each keeps its place when you come back. */
fun NavHostController.openTop(route: String) {
    if (currentDestination?.route == route) return
    navigate(route) {
        popUpTo("garage") { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun BottomBar(nav: NavHostController, route: String) {
    val repo = LocalRepo.current
    val items by repo.db.shopping().observeAll().collectAsState(initial = emptyList())
    val count = items.count { !it.purchased }
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Row(Modifier.fillMaxWidth().navigationBarsPadding().heightIn(min = 72.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                NavItem("Garage", "home", route == "garage", "Garage") { nav.openTop("garage") }
                NavItem("Service Board", "board", route == "board", "Service Board") { nav.openTop("board") }
                val (plusLabel, plusAction) = when (route) {
                    "garage" -> "Add vehicle" to { nav.navigate("vehicle-edit/new") }
                    "board" -> "Add a job" to { nav.navigate("job-new") }
                    "shopping" -> "Add item" to { nav.navigate("shopping-item/new?vehicle=${TopScreens.basketVehicle.value}") }
                    else -> "Nothing to add here" to null
                }
                PlusButton(plusLabel, plusAction)
                NavItem("Basket", "basket", route == "shopping", "Shopping Basket" + if (count > 0) ", $count to buy" else "", badge = count) { nav.openTop("shopping") }
                NavItem("Settings", "settings", route == "settings", "Settings") { nav.openTop("settings") }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.NavItem(label: String, icon: String, on: Boolean, description: String, badge: Int = 0, onClick: () -> Unit) {
    val color = if (on) MaterialTheme.colorScheme.primary else LocalExtra.current.muted
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description; selected = on }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.width(56.dp).height(30.dp).clip(CircleShape)
                .background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent), contentAlignment = Alignment.Center) {
                UiIcon(icon, Modifier.size(22.dp), color)
            }
            if (badge > 0) Box(Modifier.align(Alignment.TopEnd).offset(x = (-6).dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)
                .padding(horizontal = 5.dp)) {
                Text("$badge", color = MaterialTheme.colorScheme.onPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        // "Service Board" fits a small phone too: the label shrinks a little instead of wrapping.
        BasicText(label, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 11.sp),
            style = TextStyle(color = color, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center))
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.PlusButton(description: String, onClick: (() -> Unit)?) {
    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(18.dp))
                .background(if (onClick != null) MaterialTheme.colorScheme.primary else LocalExtra.current.muted.copy(alpha = 0.35f))
                .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .semantics { contentDescription = description; if (onClick == null) disabled() },
            contentAlignment = Alignment.Center,
        ) { UiIcon("plus", Modifier.size(28.dp), if (onClick != null) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.surface) }
    }
}

/** A running job's timer, above the bottom bar on the main screens: "● Oil change · 0:23:05".  Tap to open the Service Board. */
@Composable
fun RunBar(nav: NavHostController) {
    val repo = LocalRepo.current
    val jobs by repo.db.jobs().observeAll().collectAsState(initial = emptyList())
    val running = jobs.filter { it.status == "in_progress" && it.started_at != null }.sortedBy { it.started_at }
    val job = running.firstOrNull() ?: return
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(job.id) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) } }
    val more = running.size - 1
    Surface(color = MaterialTheme.colorScheme.inverseSurface, shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = "Open the Service Board") { nav.openTop("board") }) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            Text(job.title + if (more > 0) " and $more more" else "", color = MaterialTheme.colorScheme.inverseOnSurface,
                fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
            Text(JobTime.clockText(job.started_at!!, now), color = MaterialTheme.colorScheme.inverseOnSurface, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
        }
    }
}
