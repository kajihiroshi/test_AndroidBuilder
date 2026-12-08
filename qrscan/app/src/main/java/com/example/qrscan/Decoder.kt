package com.example.qrscan

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.Result
import com.google.zxing.ResultMetadataType
import com.google.zxing.client.result.ResultParser
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader

/** One decoded code, ready to show. Built from a ZXing [Result]. */
data class ScanResult(
    val format: String,       // QR_CODE, EAN_13, CODE_128, …
    val text: String,         // decoded content
    val type: String,         // parsed type: URI, WIFI, TEL, TEXT, PRODUCT…
    val display: String,      // parsed, human-readable form
    val rawBytes: Int,        // number of raw bytes, if known
    val metadata: List<String>,
) {
    /** 1D linear barcodes vs 2D matrix codes, for the "barcode / QR" label. */
    val is2D: Boolean get() = format in setOf("QR_CODE", "DATA_MATRIX", "AZTEC", "PDF_417", "MAXICODE")
    val kind: String get() = if (is2D) "2D code" else "1D barcode"
}

object Decoder {
    private val hints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.ALSO_INVERTED to true,
        DecodeHintType.POSSIBLE_FORMATS to BarcodeFormat.values().toList(),
    )

    /** Decode one camera frame (Y luminance plane). Returns the first code found, or null. */
    fun decodeFrame(luminance: ByteArray, width: Int, height: Int): Result? {
        val source = PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false)
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        return try {
            MultiFormatReader().decode(bitmap, hints)
        } catch (e: NotFoundException) {
            null
        }
    }

    /** Decode every code in a still image (so a page with a barcode AND a QR yields both). */
    fun decodeAll(bitmap: Bitmap): List<Result> {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val binary = BinaryBitmap(HybridBinarizer(source))
        // Try to find multiple codes; fall back to a single decode.
        return try {
            GenericMultipleBarcodeReader(MultiFormatReader()).decodeMultiple(binary, hints).toList()
        } catch (e: NotFoundException) {
            try {
                listOf(MultiFormatReader().decode(binary, hints))
            } catch (e2: NotFoundException) {
                emptyList()
            }
        }
    }

    fun toScanResult(r: Result): ScanResult {
        val parsed = ResultParser.parseResult(r)
        val meta = buildList {
            r.resultMetadata?.forEach { (k, v) ->
                when (k) {
                    ResultMetadataType.BYTE_SEGMENTS, ResultMetadataType.PDF417_EXTRA_METADATA -> Unit
                    else -> add("${k.name}: $v")
                }
            }
        }
        return ScanResult(
            format = r.barcodeFormat.name,
            text = r.text ?: "",
            type = parsed.type.name,
            display = parsed.displayResult ?: (r.text ?: ""),
            rawBytes = r.rawBytes?.size ?: (r.text?.toByteArray()?.size ?: 0),
            metadata = meta,
        )
    }
}
