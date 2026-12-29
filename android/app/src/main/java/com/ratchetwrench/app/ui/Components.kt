// Components.kt — small building blocks shared by the screens.
// Buttons and rows are at least 48dp tall so they're easy to tap.
package com.ratchetwrench.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import com.ratchetwrench.app.ui.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.ratchetwrench.app.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ratchetwrench.app.R
import com.ratchetwrench.app.data.Api
import com.ratchetwrench.app.data.Attachment
import com.ratchetwrench.app.data.SecureStore
import com.ratchetwrench.app.domain.Catalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Currency

/** A maintenance/repair type icon on a coloured rounded square. */
@Composable
fun TypeBadge(typeKey: String, kind: String = "maintenance", size: Dp = 48.dp) {
    val ctx = LocalContext.current
    val x = LocalExtra.current
    val (bg, fg) = when (kind) {
        "repair" -> x.repairSoft to x.repair
        "inspection" -> x.inspectSoft to x.inspect
        "expense" -> x.expenseSoft to x.expense
        "neutral" -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurface
        else -> x.maintSoft to x.maint
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(bg), contentAlignment = Alignment.Center) {
        Icon(painterResource(Catalog.iconRes(ctx, typeKey)), contentDescription = null, tint = fg, modifier = Modifier.size(size * 0.58f))
    }
}

@Composable
fun UiIcon(name: String, modifier: Modifier = Modifier.size(22.dp), tint: Color = MaterialTheme.colorScheme.onSurface,
           description: String? = null) {
    // Direct-reference table (see IconResources.kt); description = what a
    // screen reader says for icon-only buttons.
    val id = UI_ICON_RES[name] ?: return
    Icon(painterResource(id), contentDescription = description, modifier = modifier, tint = tint)
}

@Composable
fun Pill(text: String, bg: Color, fg: Color) {
    Text(text, color = fg, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 3.dp))
}

@Composable
fun StatusPill(status: String) {
    val x = LocalExtra.current
    when (status) {
        "overdue" -> Pill("Overdue", x.repairSoft, x.repair)
        "due_soon" -> Pill("Due soon", x.warnSoft, x.warn)
        "ok" -> Pill("OK", x.okSoft, x.ok)
        else -> Pill(if (status == "disabled") "Off" else "Set last done", MaterialTheme.colorScheme.surfaceVariant, x.muted)
    }
}

@Composable
fun KindPill(kind: String) {
    val x = LocalExtra.current
    val label = com.ratchetwrench.app.domain.Kinds.label(kind)
    when (kind) {
        "repair" -> Pill(label, x.repairSoft, x.repair)
        "inspection" -> Pill(label, x.inspectSoft, x.inspect)
        "expense" -> Pill(label, x.expenseSoft, x.expense)
        else -> Pill(label, x.maintSoft, x.maint)   // maintenance, and any class this app doesn't know
    }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

@Composable
fun PrimaryButton(text: String, icon: String? = null, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, enabled = enabled, modifier = modifier.heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp)) {
        if (icon != null) { UiIcon(icon, Modifier.size(20.dp), MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(8.dp)) }
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SecondaryButton(text: String, icon: String? = null, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick, enabled = enabled, modifier = modifier.heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp)) {
        // A switched-off button must look switched off (it looked live and did nothing: the door sticker, 2.5.9).
        val ink = MaterialTheme.colorScheme.onSurface.let { if (enabled) it else it.copy(alpha = 0.38f) }
        if (icon != null) { UiIcon(icon, Modifier.size(20.dp), ink); Spacer(Modifier.width(8.dp)) }
        Text(text, fontWeight = FontWeight.SemiBold, color = ink)
    }
}

/** A square icon-only outlined button (used where a text button would be squeezed); [description] is what a screen reader says. */
@Composable
fun IconOnlyButton(icon: String, description: String, modifier: Modifier = Modifier, size: Dp = 52.dp, onClick: () -> Unit) {
    OutlinedButton(onClick, modifier = modifier.size(size).semantics { contentDescription = description },
        shape = RoundedCornerShape(14.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
        UiIcon(icon, Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
    }
}

/** Labelled text field with a large touch area. */
@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, numeric: Boolean = false,
          singleLine: Boolean = true, hint: String? = null, password: Boolean = false, prefix: String? = null, thousands: Boolean = false,
          money: String? = null, maxLines: Int = Int.MAX_VALUE) {
    // A money box (money = the currency symbol): the symbol is always shown, the amount is shown as 21,500.00 while the
    // box keeps 21500.00, only digits and one point (two decimals) can be typed, and it is written with cents when left.
    var hadFocus by remember { mutableStateOf(false) }
    val change: (String) -> Unit = if (money != null) { s -> onChange(moneyDigits(s)) } else onChange
    OutlinedTextField(value, change, modifier = modifier.fillMaxWidth().then(if (money == null) Modifier else Modifier.onFocusChanged { f ->
            if (f.isFocused) hadFocus = true
            else if (hadFocus) { hadFocus = false; val done = moneyFinal(value); if (done != value) onChange(done) }
        }), label = { com.ratchetwrench.app.ui.NoCopy { Text(label) } }, singleLine = singleLine,
        // the symbol (for a cost box) appears once something is typed, not before
        prefix = if (money == null && value.isNotEmpty()) prefix?.let { { Text(it) } } else null,
        leadingIcon = money?.let { sym -> { Text(sym, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) } },
        minLines = if (singleLine) 1 else 3, maxLines = if (singleLine) 1 else maxLines,
        supportingText = hint?.let { { Text(it) } },
        // a mileage box shows thousands separators (200,000) and keeps only the digits
        visualTransformation = when {
            password -> androidx.compose.ui.text.input.PasswordVisualTransformation()
            money != null -> MoneyTransformation
            thousands -> ThousandsTransformation
            else -> androidx.compose.ui.text.input.VisualTransformation.None
        },
        keyboardOptions = KeyboardOptions(keyboardType = when { money != null -> KeyboardType.Decimal; numeric -> KeyboardType.Number; password -> KeyboardType.Password; else -> KeyboardType.Text }),
        shape = RoundedCornerShape(14.dp))
}

/**
 * A date you can pick from a calendar OR type: YYYY-MM-DD, with the dashes put in as you type (20241015 -> 2024-10-15).
 * [value] is the date as text ("" when empty); [onChange] gets it with the dashes already in.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, hint: String? = null,
              modelYear: Int? = null, max: String? = null) {
    var picking by remember { mutableStateOf(false) }
    var touched by remember { mutableStateOf(false) }
    // A bad date is named at once (issue #64); a half-typed one only after the box is left.
    val problem = dateProblem(value, earliestDate(modelYear), max)
    val shownProblem = if (problem == "" || (problem == "incomplete" && !touched)) "" else dateProblemText(problem, modelYear)
    // The box keeps its own cursor: after the dashes are put in, the cursor goes after the digit just typed, not back where it was.
    var field by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(value, androidx.compose.ui.text.TextRange(value.length))) }
    androidx.compose.runtime.LaunchedEffect(value) { if (field.text != value) field = androidx.compose.ui.text.input.TextFieldValue(value, androidx.compose.ui.text.TextRange(value.length)) }
    OutlinedTextField(field, { n ->
        val formatted = formatDateDigits(n.text, field.text)
        field = androidx.compose.ui.text.input.TextFieldValue(formatted, androidx.compose.ui.text.TextRange(dateCaret(n.text, n.selection.start, formatted)))
        onChange(formatted)
    }, modifier = modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused && value.isNotEmpty()) touched = true }, label = { com.ratchetwrench.app.ui.NoCopy { Text(label) } }, singleLine = true,
        placeholder = { com.ratchetwrench.app.ui.NoCopy { Text("YYYY-MM-DD") } },
        supportingText = (shownProblem.ifEmpty { hint })?.let { { Text(it) } },
        isError = shownProblem.isNotEmpty(),
        trailingIcon = { androidx.compose.material3.IconButton({ picking = true }) { UiIcon("calendar", description = "Choose ${label.lowercase()} from a calendar") } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
    if (picking) {
        val start = if (validDate(value)) java.time.LocalDate.parse(value) else java.time.LocalDate.now()
        val state = androidx.compose.material3.rememberDatePickerState(initialSelectedDateMillis = start.toEpochDay() * 86_400_000L)
        com.ratchetwrench.app.ui.DatePickerDialog(onDismissRequest = { picking = false },
            confirmButton = { com.ratchetwrench.app.ui.TextButton({
                state.selectedDateMillis?.let { onChange(java.time.LocalDate.ofEpochDay(Math.floorDiv(it, 86_400_000L)).toString()) }
                picking = false }) { Text("OK") } },
            dismissButton = { com.ratchetwrench.app.ui.TextButton({ picking = false }) { Text("Cancel") } }) {
            androidx.compose.material3.DatePicker(state = state)
        }
    }
}

/**
 * A text field with a drop-down of suggestions that narrows as you type.
 * You can always type something that isn't in the list.
 */
@Composable
fun SuggestField(label: String, value: String, onChange: (String) -> Unit, options: List<String>, hint: String? = null) {
    var open by remember { mutableStateOf(false) }
    val shown = remember(value, options) {
        val q = value.trim()
        (if (q.isEmpty()) options else options.filter { it.contains(q, ignoreCase = true) && !it.equals(q, ignoreCase = true) })
    }
    Box {
        OutlinedTextField(value, { onChange(it); open = true },
            modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) open = true },
            label = { com.ratchetwrench.app.ui.NoCopy { Text(label) } }, singleLine = true, supportingText = hint?.let { { Text(it) } },
            trailingIcon = if (options.isNotEmpty()) ({
                androidx.compose.material3.IconButton({ open = !open }) { UiIcon("chevron_down", description = "Show $label choices") }
            }) else null,
            shape = RoundedCornerShape(14.dp))
        // Not focusable: the keyboard stays up and you can keep typing.
        com.ratchetwrench.app.ui.DropdownMenu(expanded = open && shown.isNotEmpty(), onDismissRequest = { open = false },
            properties = androidx.compose.ui.window.PopupProperties(focusable = false),
            modifier = Modifier.heightIn(max = 320.dp)) {
            // Every choice is there, drawn as it scrolls into view.  A lazy list inside a menu needs its size set.
            LazyColumn(Modifier.size(280.dp, (shown.size * 48).coerceAtMost(304).dp)) {
                items(shown) { option ->
                    androidx.compose.material3.DropdownMenuItem(text = { Text(option) }, onClick = { onChange(option); open = false })
                }
            }
        }
    }
}

/** Two-to-four option toggle (Maintenance / Repair, Light / Dark / System …). [fill]: as wide as the screen, in equal parts, so none is cut off. */
@Composable
fun Segmented(options: List<Pair<String, String>>, selected: String, fill: Boolean = false, describe: ((label: String, on: Boolean) -> String)? = null, onSelect: (String) -> Unit) {
    Row(Modifier.then(if (fill) Modifier.fillMaxWidth() else Modifier).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((value, label) in options) {
            val on = value == selected
            Box(Modifier.then(if (fill) Modifier.weight(1f) else Modifier).clip(RoundedCornerShape(11.dp))
                .background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                .then(if (on) Modifier.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(11.dp)) else Modifier)
                .heightIn(min = 44.dp)
                .clickable { onSelect(value) }
                .then(if (describe != null) Modifier.semantics { contentDescription = describe(label, on) } else Modifier)
                .padding(horizontal = if (fill) 4.dp else 16.dp),
                contentAlignment = Alignment.Center) {
                NoCopy { Text(label, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Photos: show a local (not yet uploaded) photo, or fetch the server's
// thumbnail with the login token.  Thumbnails are cached in memory.
// ---------------------------------------------------------------------------
private val thumbCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

@Composable
/** [size] null: the photo fills [modifier] (used by the wide Garage cover). */
fun PhotoThumb(att: Attachment, size: Dp? = 72.dp, modifier: Modifier = Modifier, showPending: Boolean = true) {
    val ctx = LocalContext.current
    var bmp by remember(att.id) { mutableStateOf(thumbCache.get(att.id)) }
    LaunchedEffect(att.id, att.has_file) {
        if (bmp != null) return@LaunchedEffect
        bmp = withContext(Dispatchers.IO) {
            try {
                val bytes = when {
                    att.localPath != null && java.io.File(att.localPath).exists() -> java.io.File(att.localPath).readBytes()
                    att.has_file -> Api(SecureStore(ctx)).bytes("/api/attachments/${att.id}/thumb")
                    else -> null
                } ?: return@withContext null
                val opts = BitmapFactory.Options().apply { inSampleSize = if (bytes.size > 600_000) 4 else 1 }
                com.ratchetwrench.app.camera.Photos.decodeUpright(bytes, opts.inSampleSize)?.also { thumbCache.put(att.id, it) }
            } catch (e: Exception) { null }
        }
    }
    val shape = if (size == null) RoundedCornerShape(0.dp) else RoundedCornerShape(12.dp)
    Box(modifier.then(if (size != null) Modifier.size(size) else Modifier).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), contentDescription = att.caption.ifBlank { "Photo" }, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        else UiIcon(if (att.content_type == "application/pdf") "report" else "image")
        if (showPending && !att.has_file) {
            // Small badge: waiting to upload.
            Box(Modifier.align(Alignment.BottomEnd).padding(4.dp).size(18.dp).clip(RoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center) { UiIcon("upload", Modifier.size(12.dp), MaterialTheme.colorScheme.onPrimary) }
        }
    }
}

// ---------------------------------------------------------------------------
// Formatting
// ---------------------------------------------------------------------------
fun money(cents: Int?, currency: String): String {
    // No cost entered shows as $0.00 (not a dash).
    val f = NumberFormat.getCurrencyInstance()
    runCatching { f.currency = Currency.getInstance(currency) }
    return f.format((cents ?: 0) / 100.0)
}

fun miles(value: Int?, unit: String) = if (value == null) "—" else "%,d %s".format(value, unit)

fun prettyDate(iso: String?): String = try {
    if (iso == null) "—" else LocalDate.parse(iso.take(10)).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
} catch (e: Exception) { iso ?: "—" }

/** "Nov 26, 2026, 2:15 PM" (local time) from an ISO timestamp. */
fun prettyDateTime(iso: String?): String = try {
    if (iso == null) "—" else java.time.Instant.parse(iso).atZone(java.time.ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
} catch (e: Exception) { prettyDate(iso) }

fun parseMoney(text: String): Int? = text.filter { it.isDigit() || it == '.' }.toBigDecimalOrNull()?.movePointRight(2)?.toInt()

/**
 * The vehicle's photo (the one the server marks as its photo, else the
 * newest one taken on this phone), or a car / motorcycle badge if none.
 */
@Composable
fun VehicleAvatar(v: com.ratchetwrench.app.data.Vehicle, photos: List<Attachment>, size: Dp = 56.dp) {
    val photo = photos.firstOrNull { it.id == v.photo_attachment_id } ?: photos.firstOrNull { it.vehicle_id == v.id }
    if (photo != null) PhotoThumb(photo, size, showPending = false)   // a photo waiting for the computer is still the vehicle's photo
    else Box(Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        UiIcon(if (v.kind == "motorcycle") "motorcycle" else "car", Modifier.size(size * 0.55f))
    }
}

/** The Garage card's wide photo (or the car / motorcycle icon when there isn't one). */
@Composable
fun VehicleCover(v: com.ratchetwrench.app.data.Vehicle, photos: List<Attachment>, modifier: Modifier = Modifier) {
    val photo = photos.firstOrNull { it.id == v.photo_attachment_id } ?: photos.firstOrNull { it.vehicle_id == v.id }
    if (photo != null) PhotoThumb(photo, null, modifier, showPending = false)
    else Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        UiIcon(if (v.kind == "motorcycle") "motorcycle" else "car", Modifier.size(40.dp), LocalExtra.current.muted)
    }
}

@Composable
fun AppLogo(size: Dp = 72.dp) {
    // The launcher foreground drawn on the brand-orange tile.
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.22f)).background(Color(0xFFEA580C)), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(size * 1.5f))
    }
}

/** Top bar used by every screen (implementation in screens/GarageScreen.kt). */
@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) =
    com.ratchetwrench.app.ui.screens.TopBarImpl(title, onBack, actions)
