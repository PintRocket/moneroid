package com.moneroid.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.util.Size
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.NotFoundException
import com.google.zxing.ReaderException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.moneroid.app.R
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-app QR scanning (CameraX + ZXing, the app never leaves the
 * foreground). Image analysis only: the viewfinder is the analysed frame's luminance,
 * drawn in grey, so no preview library is needed. Calls [onResult] once.
 */
@Composable
fun QrScanner(onResult: (String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var denied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        denied = !ok
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            granted -> {
                Text(stringResource(R.string.scan_hint))
                CameraFrames(onResult)
            }
            denied -> Text(stringResource(R.string.scan_denied), color = pal().error.c())
        }
        MButton(stringResource(R.string.cancel), onClick = onCancel, primary = false, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun CameraFrames(onResult: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalActivity.current as? LifecycleOwner ?: return
    var frame by remember { mutableStateOf<Bitmap?>(null) }
    val done = remember { AtomicBoolean(false) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    LaunchedEffect(Unit) { provider = ProcessCameraProvider.awaitInstance(context) }
    DisposableEffect(provider) {
        val p = provider ?: return@DisposableEffect onDispose { }
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(executor) { image ->
            image.use {
                val y = lumaOf(it)
                val bitmap = QrFrames.viewfinder(y, it.width, it.height, it.imageInfo.rotationDegrees, VIEWFINDER_PX)
                    .let { px -> Bitmap.createBitmap(px, VIEWFINDER_PX, VIEWFINDER_PX, Bitmap.Config.ARGB_8888) }
                val text = QrFrames.decode(y, it.width, it.height)
                context.mainExecutor.execute {
                    frame = bitmap
                    if (text != null && done.compareAndSet(false, true)) onResult(text)
                }
            }
        }
        p.unbindAll()
        p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
        onDispose {
            analysis.clearAnalyzer()
            p.unbindAll()
            executor.shutdown()
        }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(1f).background(androidx.compose.ui.graphics.Color.Black, ButtonShape)) {
        frame?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth()) }
    }
}

private const val VIEWFINDER_PX = 360

/** The Y plane, tightly packed (rowStride removed). */
private fun lumaOf(image: ImageProxy): ByteArray {
    val plane = image.planes[0]
    val buf = plane.buffer
    val w = image.width
    val h = image.height
    val out = ByteArray(w * h)
    val stride = plane.rowStride
    for (row in 0 until h) {
        buf.position(row * stride)
        buf.get(out, row * w, w)
    }
    return out
}

/** Frame handling, kept free of Android types so it can be unit tested. */
internal object QrFrames {
    private val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)

    /** The QR code's text in a w×h luminance frame, or null. */
    fun decode(y: ByteArray, w: Int, h: Int): String? = try {
        val source = PlanarYUVLuminanceSource(y, w, h, 0, 0, w, h, false)
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), hints).text
    } catch (_: NotFoundException) {
        null
    } catch (_: ReaderException) {
        null
    }

    /**
     * A size×size grey ARGB viewfinder: the frame's centred square, scaled, then rotated
     * by [rotation] (ImageInfo.rotationDegrees, clockwise) so it shows upright.
     */
    fun viewfinder(y: ByteArray, w: Int, h: Int, rotation: Int, size: Int): IntArray {
        val side = minOf(w, h)
        val x0 = (w - side) / 2
        val y0 = (h - side) / 2
        val out = IntArray(size * size)
        for (oy in 0 until size) for (ox in 0 until size) {
            // Output pixel (ox, oy) of the rotated image → source pixel (sx, sy) before rotation.
            val (sx, sy) = when (((rotation % 360) + 360) % 360) {
                90 -> oy to size - 1 - ox
                180 -> size - 1 - ox to size - 1 - oy
                270 -> size - 1 - oy to ox
                else -> ox to oy
            }
            val v = y[(y0 + sy * side / size) * w + x0 + sx * side / size].toInt() and 0xFF
            out[oy * size + ox] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return out
    }
}
