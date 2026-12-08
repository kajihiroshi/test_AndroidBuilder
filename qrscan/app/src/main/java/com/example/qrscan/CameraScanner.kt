package com.example.qrscan

import android.graphics.ImageFormat
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.Result
import java.util.concurrent.Executors

/**
 * A CameraX preview that decodes barcodes/QR codes from the live frames with ZXing. Each decoded
 * code is reported through [onResult] on the main thread.
 */
@Composable
fun CameraScanner(onResult: (Result) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdown() }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener({
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                val mainExecutor = ContextCompat.getMainExecutor(ctx)
                analysis.setAnalyzer(analysisExecutor) { proxy ->
                    analyze(proxy) { result -> mainExecutor.execute { onResult(result) } }
                }
                runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis,
                    )
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        },
    )
}

private fun analyze(proxy: ImageProxy, onResult: (Result) -> Unit) {
    try {
        val image = proxy.image ?: return
        if (image.format != ImageFormat.YUV_420_888) return
        val luminance = extractLuminance(proxy)
        Decoder.decodeFrame(luminance, proxy.width, proxy.height)?.let(onResult)
    } finally {
        proxy.close()
    }
}

/** Copy the Y (luminance) plane into a tightly packed width*height array, honouring row stride. */
private fun extractLuminance(proxy: ImageProxy): ByteArray {
    val w = proxy.width
    val h = proxy.height
    val plane = proxy.planes[0]
    val buffer = plane.buffer
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val out = ByteArray(w * h)

    if (rowStride == w && pixelStride == 1) {
        buffer.get(out, 0, minOf(out.size, buffer.remaining()))
        return out
    }
    val row = ByteArray(rowStride)
    var outPos = 0
    for (r in 0 until h) {
        buffer.position(r * rowStride)
        val toRead = minOf(rowStride, buffer.remaining())
        buffer.get(row, 0, toRead)
        if (pixelStride == 1) {
            System.arraycopy(row, 0, out, outPos, minOf(w, toRead))
        } else {
            var col = 0
            var i = 0
            while (col < w && i < toRead) {
                out[outPos + col] = row[i]
                i += pixelStride
                col++
            }
        }
        outPos += w
    }
    return out
}
