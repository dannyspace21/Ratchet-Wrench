// Camera.kt — the in-app camera (CameraX), used for:
//   * VinScanScreen — reads the VIN barcode (door jamb / windshield / under
//                     the hood) with Google ML Kit barcode scanning, ON THE
//                     PHONE.  Only a VIN with a correct check digit is accepted.
//   * CaptureScreen — takes one or more photos (entry photos, door stickers).
//                     Photos are saved in the app's private folder.
// The camera permission is requested only when one of these screens opens.
package com.ratchetwrench.app.camera

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.ratchetwrench.app.data.Attachment
import com.ratchetwrench.app.domain.VinFinder
import com.ratchetwrench.app.ui.PhotoThumb
import com.ratchetwrench.app.ui.PrimaryButton
import com.ratchetwrench.app.ui.SecondaryButton
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shows [content] once camera permission is granted; asks for it first. */
@Composable
fun CameraPermissionGate(onCancel: () -> Unit, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    if (granted) content() else Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Camera access is needed to scan. You can also type the VIN or pick photos from your gallery.")
        PrimaryButton("Allow camera") { ask.launch(Manifest.permission.CAMERA) }
        SecondaryButton("Cancel") { onCancel() }
    }
}

/**
 * Live camera preview bound to this screen's lifecycle.
 * [onCamera] receives the running camera (for the flashlight and zoom).
 * Tapping the preview focuses on that spot.
 */
@android.annotation.SuppressLint("ClickableViewAccessibility")
/**
 * A button for the camera screens.  They sit on a dark see-through panel
 * over the live picture, in light AND dark mode, so the app's normal
 * outlined button (theme text colour, no fill) disappears there.  This one
 * is always white text and icon, a white outline and a light fill.
 */
@Composable
internal fun OverlayButton(text: String, icon: String? = null, onClick: () -> Unit) {
    androidx.compose.material3.OutlinedButton(onClick,
        modifier = Modifier.heightIn(min = 52.dp),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, Color.White.copy(alpha = 0.85f)),
        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
            containerColor = Color.White.copy(alpha = 0.14f), contentColor = Color.White)) {
        if (icon != null) { com.ratchetwrench.app.ui.UiIcon(icon, Modifier.size(20.dp), Color.White); Spacer(Modifier.width(8.dp)) }
        Text(text, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}

/** One of the phone's cameras that can be chosen (each back lens the phone exposes, and the front camera for photos). */
class Lens(val label: String, val selector: CameraSelector, val front: Boolean)

/** The cameras this phone exposes, named by their zoom (Ultra-wide 0.6x, Main 1x, Telephoto 3x), widest first. */
@Composable
fun rememberLenses(includeFront: Boolean): List<Lens> {
    val ctx = LocalContext.current
    var lenses by remember { mutableStateOf<List<Lens>>(emptyList()) }
    DisposableEffect(Unit) {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            lenses = runCatching {
                val infos = future.get().availableCameraInfos
                val back = infos.filter { it.lensFacing == CameraSelector.LENS_FACING_BACK }.sortedBy { it.intrinsicZoomRatio }
                val names = CameraLenses.backNames(back.map { it.intrinsicZoomRatio })
                back.mapIndexed { i, info -> Lens(names[i], info.cameraSelector, false) } +
                    if (includeFront) infos.filter { it.lensFacing == CameraSelector.LENS_FACING_FRONT }.take(1)
                        .map { Lens("Front", it.cameraSelector, true) } else emptyList()
            }.getOrDefault(emptyList())
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { }
    }
    return lenses
}

@Composable
private fun CameraPreview(modifier: Modifier, analysis: ImageAnalysis? = null, capture: ImageCapture? = null,
                          selector: CameraSelector = CameraSelector.DEFAULT_BACK_CAMERA, onCamera: (Camera) -> Unit = {}) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    // Re-bound when another lens is chosen.
    DisposableEffect(selector) {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val provider = future.get()
            // The same 16:9 shape as the picture being read, so the scan box on screen is the part that is read.
            val preview = Preview.Builder().setResolutionSelector(ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY).build()).build()
                .also { it.surfaceProvider = view.surfaceProvider }
            provider.unbindAll()
            val uses = listOfNotNull(preview, analysis, capture).toTypedArray()
            // A lens that can't be opened with the others falls back to the phone's main back camera.
            val camera = runCatching { provider.bindToLifecycle(owner, selector, *uses) }.getOrElse {
                provider.unbindAll(); provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, *uses)
            }
            onCamera(camera)
            // Pinch to zoom; tap to focus (and meter light) on the tapped spot.
            val pinch = android.view.ScaleGestureDetector(ctx, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                    val z = camera.cameraInfo.zoomState.value ?: return false
                    camera.cameraControl.setZoomRatio((z.zoomRatio * d.scaleFactor).coerceIn(z.minZoomRatio, z.maxZoomRatio))
                    return true
                }
            })
            view.setOnTouchListener { v, e ->
                pinch.onTouchEvent(e)
                if (e.action == MotionEvent.ACTION_UP && !pinch.isInProgress && e.pointerCount == 1) {
                    val point = view.meteringPointFactory.createPoint(e.x, e.y)
                    camera.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
                    v.performClick()
                }
                true
            }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { runCatching { future.get().unbindAll() } }
    }
    AndroidView({ view }, modifier)
}

/** A choice on the camera screens: white outline; filled when it's the one in use. */
@Composable
internal fun OverlayChip(text: String, selected: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.OutlinedButton(onClick,
        modifier = Modifier.heightIn(min = 40.dp),
        shape = RoundedCornerShape(20.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, Color.White.copy(alpha = if (selected) 1f else 0.6f)),
        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
            containerColor = if (selected) Color.White else Color.White.copy(alpha = 0.10f),
            contentColor = if (selected) Color.Black else Color.White)) {
        Text(text, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * What the phone's camera offers, on the camera screens: the lens (each one the phone exposes), zoom stops
 * (0.5x on phones with an ultra-wide, 1x, 2x...), and — under "More" — exact zoom and brightness (exposure).
 * Photos also get the flash setting (Off, Auto, On).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CameraOptions(camera: Camera?, lenses: List<Lens>, lens: Int, onLens: (Int) -> Unit,
                           flash: String? = null, onFlash: (String) -> Unit = {}) {
    var zoom by remember(camera) { mutableStateOf(camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f) }
    var more by rememberSaveable { mutableStateOf(false) }
    val z = camera?.cameraInfo?.zoomState?.value
    val stops = if (z != null) CameraLenses.zoomStops(z.minZoomRatio, z.maxZoomRatio) else emptyList()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (lenses.size > 1) lenses.forEachIndexed { i, l -> OverlayChip(l.label, i == lens) { onLens(i) } }
            if (lenses.getOrNull(lens)?.front != true) for (s in stops) {
                OverlayChip(CameraLenses.ratioText(s), abs(zoom - s) < 0.05f) { zoom = s; camera?.cameraControl?.setZoomRatio(s) }
            }
            if (flash != null && camera?.cameraInfo?.hasFlashUnit() == true) {
                OverlayChip("Flash: " + flash.replaceFirstChar { it.uppercase() }, flash != "off") { onFlash(CameraLenses.nextFlash(flash)) }
            }
            OverlayChip(if (more) "Less" else "More", more) { more = !more }
        }
        if (more && camera != null && z != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Zoom ${CameraLenses.ratioText(zoom)}", color = Color.White, modifier = Modifier.width(92.dp))
                Slider(value = zoom.coerceIn(z.minZoomRatio, z.maxZoomRatio), valueRange = z.minZoomRatio..z.maxZoomRatio,
                    onValueChange = { v -> zoom = v; camera.cameraControl.setZoomRatio(v) }, modifier = Modifier.weight(1f))
            }
            val ex = camera.cameraInfo.exposureState
            if (ex.isExposureCompensationSupported && ex.exposureCompensationRange.upper > ex.exposureCompensationRange.lower) {
                var ev by remember(camera) { mutableStateOf(ex.exposureCompensationIndex.toFloat()) }
                val r = ex.exposureCompensationRange
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Brightness", color = Color.White, modifier = Modifier.width(92.dp))
                    Slider(value = ev, valueRange = r.lower.toFloat()..r.upper.toFloat(), steps = (r.upper - r.lower - 1).coerceAtLeast(0),
                        onValueChange = { v -> ev = v; camera.cameraControl.setExposureCompensationIndex(v.roundToInt()) }, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Maps the on-screen scan box onto the camera picture.  The preview fills the
 * screen and is cropped in the middle (FILL_CENTER), so a point on screen is
 * (x + cropX) / scale in the picture.  A barcode/line counts as inside when
 * its centre is inside the box (with a small margin).
 */
object ScanRegion {
    /** box = [left, top, right, bottom, viewW, viewH] in screen pixels; null = whole picture. */
    fun inImage(box: FloatArray?, imageW: Int, imageH: Int): android.graphics.RectF? {
        if (box == null || imageW <= 0 || imageH <= 0) return null
        val (l, t, r, b, vw, vh) = box
        if (vw <= 0f || vh <= 0f) return null
        val scale = maxOf(vw / imageW, vh / imageH)
        val offX = (imageW * scale - vw) / 2f
        val offY = (imageH * scale - vh) / 2f
        val padX = (r - l) * 0.06f
        val padY = (b - t) * 0.25f
        return android.graphics.RectF((l - padX + offX) / scale, (t - padY + offY) / scale, (r + padX + offX) / scale, (b + padY + offY) / scale)
    }

    fun contains(region: android.graphics.RectF?, r: android.graphics.Rect?): Boolean =
        region == null || (r != null && region.contains(r.exactCenterX(), r.exactCenterY()))

    private operator fun FloatArray.component6() = this[5]
}

/** Kept for existing callers/tests: see VinFinder.fromBarcode. */
fun vinFromBarcode(raw: String): String? = VinFinder.fromBarcode(raw)

/**
 * VIN scanner.  Each camera frame (analysed at up to 1920x1080 — the default
 * 640x480 is too coarse for the thin bars of a VIN barcode) is checked TWICE,
 * on the phone, offline:
 *   1. as a barcode  — a valid VIN is used straight away;
 *   2. as text       — for a printed VIN.  Text can be misread, so a VIN
 *                      found this way must be read the same in two frames,
 *                      and you confirm it before it's used.
 * Buttons: flashlight, zoom slider; tap the picture to focus.
 */
@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VinScanScreen(onResult: (String) -> Unit, onCancel: () -> Unit) {
    CameraPermissionGate(onCancel) {
        val ctx = LocalContext.current
        var status by remember { mutableStateOf<String?>(null) }
        var proposed by remember { mutableStateOf<String?>(null) } // text result awaiting confirmation
        var camera by remember { mutableStateOf<Camera?>(null) }
        var torch by remember { mutableStateOf(false) }
        // Shared with the analysis thread.
        val done = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
        val paused = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
        val textHits = remember { java.util.concurrent.ConcurrentHashMap<String, Int>() }
        val votes = remember { VinFinder.Votes() }
        val lenses = rememberLenses(includeFront = false)
        var lens by rememberSaveable { mutableStateOf(-1) }
        val executor = remember { Executors.newSingleThreadExecutor() }
        val scanner = remember {
            BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(
                Barcode.FORMAT_CODE_39, Barcode.FORMAT_CODE_128, Barcode.FORMAT_DATA_MATRIX, Barcode.FORMAT_QR_CODE, Barcode.FORMAT_PDF417).build())
        }
        val reader = remember { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
        // Where the orange box is, as fractions of the camera picture on screen
        // (left, top, right, bottom, viewWidth, viewHeight) — only what's inside
        // it is read (issue #4: it used to read the whole picture).
        val box = remember { java.util.concurrent.atomic.AtomicReference<FloatArray?>(null) }
        val barcodeHits = remember { java.util.concurrent.ConcurrentHashMap<String, Int>() }
        val main = remember { ContextCompat.getMainExecutor(ctx) }
        val analysis = remember {
            ImageAnalysis.Builder()
                .setResolutionSelector(ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().also { a ->
                a.setAnalyzer(executor) { proxy ->
                    val media = proxy.image
                    if (media == null || done.get() || paused.get()) { proxy.close(); return@setAnalyzer }
                    val rot = proxy.imageInfo.rotationDegrees
                    val image = InputImage.fromMediaImage(media, rot)
                    // The upright picture's size, and the box mapped onto it.
                    val (iw, ih) = if (rot == 90 || rot == 270) proxy.height to proxy.width else proxy.width to proxy.height
                    val region = ScanRegion.inImage(box.get(), iw, ih)
                    // 1) Barcode — only inside the box, and the same VIN in 2 frames.
                    scanner.process(image).addOnCompleteListener { task ->
                        val codes = if (task.isSuccessful) task.result.orEmpty() else emptyList()
                        for (c in codes) {
                            if (!ScanRegion.contains(region, c.boundingBox)) continue
                            val raw = c.rawValue ?: continue
                            val vin = VinFinder.fromBarcode(raw)
                            if (vin == null) { main.execute { status = "Barcode seen: $raw (not a valid VIN)" }; continue }
                            val n = barcodeHits.merge(vin, 1, Int::plus) ?: 1
                            if (n >= 2 && done.compareAndSet(false, true)) { main.execute { onResult(vin) }; break }
                            main.execute { status = "Reading… hold steady" }
                        }
                        if (done.get()) { proxy.close(); return@addOnCompleteListener }
                        // 2) Printed text — only lines inside the box.
                        reader.process(image).addOnSuccessListener { text ->
                            val inside = text.textBlocks.flatMap { it.lines }.filter { ScanRegion.contains(region, it.boundingBox) }
                            val lines = inside.map { it.text }
                            // a) A VIN read right (or one or two look-alike characters off) in two frames.
                            for (vin in VinFinder.fromText(lines.joinToString("\n"))) {
                                val n = textHits.merge(vin, 1, Int::plus) ?: 1
                                if (n >= 2 && !done.get() && paused.compareAndSet(false, true)) main.execute { proposed = vin }
                            }
                            // b) Frames combined, character by character, for a VIN no single frame reads right.
                            val runs = lines.flatMap { VinFinder.runs(it) }
                            val voted = votes.add(runs)
                            if (voted != null && !done.get() && paused.compareAndSet(false, true)) main.execute { proposed = voted }
                            // Say what is being read, so it's clear the printed VIN is being looked at.
                            val seen = votes.best()
                            val longest = lines.maxByOrNull { l -> l.count { it.isLetterOrDigit() } }
                            main.execute {
                                if (proposed == null) status = when {
                                    seen != null -> "Reading the printed VIN: ${seen.chunked(4).joinToString(" ")} — hold steady"
                                    longest != null && longest.count { it.isLetterOrDigit() } >= 8 ->
                                        "Text seen: “${longest.take(30)}” — fit the whole VIN (17 characters) inside the box"
                                    else -> status
                                }
                            }
                        }.addOnCompleteListener { proxy.close() }
                    }
                }
            }
        }
        DisposableEffect(Unit) { onDispose { scanner.close(); reader.close(); executor.shutdown() } }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            var viewSize by remember { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }
            val mainLens = lenses.indexOfFirst { it.label.startsWith("Main") || it.label == "Back" }.coerceAtLeast(0)
            val chosen = if (lens in lenses.indices) lens else mainLens
            CameraPreview(Modifier.fillMaxSize().onGloballyPositioned { viewSize = it.size.toSize() }, analysis = analysis,
                selector = lenses.getOrNull(chosen)?.selector ?: CameraSelector.DEFAULT_BACK_CAMERA, onCamera = { cam ->
                camera = cam
                // Focus on the box straight away.
                runCatching {
                    val f = androidx.camera.core.SurfaceOrientedMeteringPointFactory(1f, 1f)
                    cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(f.createPoint(0.5f, 0.5f)).build())
                }
            })
            Box(Modifier.align(Alignment.Center).fillMaxWidth().padding(24.dp).height(140.dp)
                .onGloballyPositioned { c ->
                    val r = c.boundsInParent()
                    if (viewSize.width > 0f) box.set(floatArrayOf(r.left, r.top, r.right, r.bottom, viewSize.width, viewSize.height))
                }
                .border(3.dp, Color(0xFFFB7A35), RoundedCornerShape(16.dp)))
            Column(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp).background(Color(0xCC000000), RoundedCornerShape(16.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Point at the VIN barcode or the printed VIN", color = Color.White, fontWeight = FontWeight.Bold)
                Text(status ?: "Fit the barcode (or printed VIN) inside the orange box — only what's in the box is read. Tap the picture to focus. Turning the phone sideways helps with long barcodes.",
                    color = Color.White, style = MaterialTheme.typography.bodySmall)
                CameraOptions(camera, lenses, chosen, onLens = { lens = it; votes.clear(); textHits.clear() })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (camera?.cameraInfo?.hasFlashUnit() == true) {
                        OverlayButton(if (torch) "Light off" else "Flashlight", "sun") {
                            torch = !torch; camera?.cameraControl?.enableTorch(torch)
                        }
                    }
                    OverlayButton("Cancel") { onCancel() }
                }
            }
        }
        // A VIN read from printed text: show it so it can be checked first.
        proposed?.let { vin ->
            AlertDialog(onDismissRequest = { proposed = null; textHits.clear(); votes.clear(); paused.set(false) },
                title = { Text("Is this the VIN?") },
                text = { Text(vin.chunked(4).joinToString(" "), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) },
                confirmButton = { TextButton({ done.set(true); proposed = null; onResult(vin) }) { Text("Use this VIN") } },
                dismissButton = { TextButton({ proposed = null; textHits.clear(); votes.clear(); paused.set(false) }) { Text("Keep scanning") } })
        }
    }
}

/**
 * Scans a "connect your phone" QR code (shown by the desktop app or in the
 * web app's Settings).  Only codes that start with ratchetwrench://pair are
 * accepted; the phone reads it ON THE PHONE (ML Kit, offline).
 */
@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
@Composable
fun PairScanScreen(onResult: (String) -> Unit, onCancel: () -> Unit) {
    CameraPermissionGate(onCancel) {
        val ctx = LocalContext.current
        var seenOther by remember { mutableStateOf(false) }
        val done = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
        val executor = remember { Executors.newSingleThreadExecutor() }
        val scanner = remember { BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()) }
        val analysis = remember {
            ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().also { a ->
                a.setAnalyzer(executor) { proxy ->
                    val media = proxy.image
                    if (media == null || done.get()) { proxy.close(); return@setAnalyzer }
                    scanner.process(InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees))
                        .addOnSuccessListener { codes ->
                            for (c in codes) {
                                val raw = c.rawValue ?: continue
                                if (raw.startsWith("ratchetwrench://pair?") && done.compareAndSet(false, true)) {
                                    ContextCompat.getMainExecutor(ctx).execute { onResult(raw) }
                                } else seenOther = true
                            }
                        }
                        .addOnCompleteListener { proxy.close() }
                }
            }
        }
        DisposableEffect(Unit) { onDispose { scanner.close(); executor.shutdown() } }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            CameraPreview(Modifier.fillMaxSize(), analysis = analysis)
            Column(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp).background(Color(0xCC000000), RoundedCornerShape(16.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Scan the QR code on your computer", color = Color.White, fontWeight = FontWeight.Bold)
                Text(if (seenOther) "That QR code isn't a Ratchet Wrench connect code." else
                    "Desktop app: “Connect a phone (QR code)”.  Web app: Settings → Connect a phone.",
                    color = Color.White, style = MaterialTheme.typography.bodySmall)
                OverlayButton("Cancel") { onCancel() }
            }
        }
    }
}

@Composable
fun CaptureScreen(onDone: (List<String>) -> Unit, onCancel: () -> Unit) {
    CameraPermissionGate(onCancel) {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        // rememberSaveable: the photos taken so far survive the screen being
        // rebuilt (e.g. turning the phone), instead of disappearing.
        val shots = rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) {
            mutableStateListOf<String>()
        }
        var busy by remember { mutableStateOf(false) }
        val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }
        val lenses = rememberLenses(includeFront = true)
        var lens by rememberSaveable { mutableStateOf(-1) }
        var camera by remember { mutableStateOf<Camera?>(null) }
        var flash by rememberSaveable { mutableStateOf("off") }
        LaunchedEffect(flash) {
            capture.flashMode = when (flash) { "on" -> ImageCapture.FLASH_MODE_ON; "auto" -> ImageCapture.FLASH_MODE_AUTO; else -> ImageCapture.FLASH_MODE_OFF }
        }

        // Tell the camera how the phone is physically held (works even with
        // auto-rotate off), so sideways shots are saved sideways and upright
        // shots upright.
        DisposableEffect(Unit) {
            val listener = object : OrientationEventListener(ctx) {
                override fun onOrientationChanged(degrees: Int) {
                    if (degrees == ORIENTATION_UNKNOWN) return
                    capture.targetRotation = when (degrees) {
                        in 45 until 135 -> Surface.ROTATION_270
                        in 135 until 225 -> Surface.ROTATION_180
                        in 225 until 315 -> Surface.ROTATION_90
                        else -> Surface.ROTATION_0
                    }
                }
            }
            if (listener.canDetectOrientation()) listener.enable()
            onDispose { listener.disable() }
        }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val mainLens = lenses.indexOfFirst { it.label.startsWith("Main") || it.label == "Back" }.coerceAtLeast(0)
            val chosen = if (lens in lenses.indices) lens else mainLens
            CameraPreview(Modifier.fillMaxSize(), capture = capture,
                selector = lenses.getOrNull(chosen)?.selector ?: CameraSelector.DEFAULT_BACK_CAMERA, onCamera = { camera = it })
            Column(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp).background(Color(0xCC000000), RoundedCornerShape(16.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (shots.isEmpty()) "Take one or more photos" else "${shots.size} photo(s) taken", color = Color.White, fontWeight = FontWeight.Bold)
                CameraOptions(camera, lenses, chosen, onLens = { lens = it }, flash = flash, onFlash = { flash = it })
                // Small previews of the photos taken so far (newest first).
                if (shots.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    shots.reversed().forEach { PhotoThumb(Attachment(id = it, localPath = it), 64.dp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(if (busy) "Saving…" else "Take photo", "camera", enabled = !busy) {
                        val dir = File(ctx.filesDir, "photos").apply { mkdirs() }
                        val file = File(dir, "${UUID.randomUUID()}.jpg")
                        busy = true
                        capture.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(ctx),
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                    scope.launch {
                                        // Turn the pixels upright (cameras save them sideways + an EXIF note).
                                        withContext(Dispatchers.IO) { Photos.uprightJpeg(file) }
                                        shots.add(file.absolutePath); busy = false
                                    }
                                }
                                override fun onError(exception: ImageCaptureException) { busy = false }
                            })
                    }
                    OverlayButton(if (shots.isEmpty()) "Cancel" else "Done") { if (shots.isEmpty()) onCancel() else onDone(shots.toList()) }
                }
            }
        }
    }
}
