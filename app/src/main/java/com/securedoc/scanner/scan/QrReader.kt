package com.securedoc.scanner.scan

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.securedoc.scanner.imaging.BitmapIO
import com.securedoc.scanner.ui.LocalAppContainer
import com.securedoc.scanner.ui.findActivity
import com.securedoc.scanner.R
import com.securedoc.scanner.ui.UiText
import com.securedoc.scanner.ui.UserError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

/** Résultat lisible d'un code lu (QR code, Data Matrix, code-barres…). */
data class QrResult(
    val raw: String,
    val kind: QrKind,
    val url: String? = null,
    val wifiSsid: String? = null,
    val wifiPassword: String? = null,
    val format: UiText,
    val time: Long = System.currentTimeMillis(),
)

enum class QrKind(@androidx.annotation.StringRes val labelRes: Int) {
    URL(R.string.qr_kind_url), WIFI(R.string.qr_kind_wifi), TEXT(R.string.qr_kind_text),
    PHONE(R.string.qr_kind_phone), EMAIL(R.string.qr_kind_email), CONTACT(R.string.qr_kind_contact),
    SMS(R.string.qr_kind_sms), GEO(R.string.qr_kind_geo), PRODUCT(R.string.qr_kind_product), OTHER(R.string.qr_kind_other),
}

fun Barcode.toQrResult(): QrResult? {
    val value = rawValue ?: displayValue ?: return null
    val kind = when (valueType) {
        Barcode.TYPE_URL -> QrKind.URL
        Barcode.TYPE_WIFI -> QrKind.WIFI
        Barcode.TYPE_TEXT -> QrKind.TEXT
        Barcode.TYPE_PHONE -> QrKind.PHONE
        Barcode.TYPE_EMAIL -> QrKind.EMAIL
        Barcode.TYPE_CONTACT_INFO -> QrKind.CONTACT
        Barcode.TYPE_SMS -> QrKind.SMS
        Barcode.TYPE_GEO -> QrKind.GEO
        Barcode.TYPE_PRODUCT, Barcode.TYPE_ISBN -> QrKind.PRODUCT
        else -> QrKind.OTHER
    }
    val formatName = when (format) {
        Barcode.FORMAT_QR_CODE -> UiText.of(R.string.qr_format_qr)
        Barcode.FORMAT_DATA_MATRIX -> UiText.Raw("Data Matrix")
        Barcode.FORMAT_PDF417 -> UiText.Raw("PDF417")
        Barcode.FORMAT_AZTEC -> UiText.Raw("Aztec")
        Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8 -> UiText.Raw("EAN")
        Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E -> UiText.Raw("UPC")
        else -> UiText.of(R.string.qr_format_barcode)
    }
    return QrResult(
        raw = value,
        kind = kind,
        url = url?.url?.takeIf { it.isNotBlank() },
        wifiSsid = wifi?.ssid,
        wifiPassword = wifi?.password,
        format = formatName,
    )
}

/**
 * Lecture à la caméra avec le scanner de codes des services Google Play :
 * aucune permission CAMERA, image traitée sur l'appareil, zoom automatique.
 */
@Composable
fun rememberQrCameraScanner(
    onResult: (QrResult) -> Unit,
    onError: (UiText) -> Unit,
): () -> Unit {
    val activity = LocalContext.current.findActivity()
    val lock = LocalAppContainer.current.lockController
    val currentOnResult by rememberUpdatedState(onResult)
    val currentOnError by rememberUpdatedState(onError)

    return remember(activity) {
        {
            val options = GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
                .enableAutoZoom()
                .build()
            lock.expectExternal()
            GmsBarcodeScanning.getClient(activity, options)
                .startScan()
                .addOnSuccessListener { barcode ->
                    barcode.toQrResult()?.let(currentOnResult) ?: currentOnError(UiText.of(R.string.qr_empty))
                }
                .addOnFailureListener { e -> currentOnError(friendlyError(e)) }
        }
    }
}

/**
 * Lit les codes présents sur une photo de la galerie.
 * Plusieurs essais (image d'origine, puis réduite) : un QR code petit ou flou
 * sur une grande photo est souvent mieux détecté à une autre taille.
 */
object QrImageReader {

    private val scanner by lazy {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS).build()
        )
    }

    suspend fun read(context: Context, uri: Uri): List<QrResult> {
        val raw = withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } ?: throw UserError(R.string.error_image_open)

        val rotation = runCatching { ExifInterface(ByteArrayInputStream(raw)).rotationDegrees }.getOrDefault(0)
        for (side in intArrayOf(2048, 1280, 3200, 800)) {
            val bitmap: Bitmap = withContext(Dispatchers.Default) {
                runCatching { BitmapIO.decodeSampled(raw, side) }.getOrNull()
            } ?: throw UserError(R.string.error_image_unreadable)
            val found = try {
                scanner.process(InputImage.fromBitmap(bitmap, rotation)).await()
            } catch (e: Exception) {
                throw UserError(friendlyError(e))
            }
            val results = found.mapNotNull { it.toQrResult() }.distinctBy { it.raw }
            if (results.isNotEmpty()) return results
        }
        return emptyList()
    }
}

private fun friendlyError(e: Exception): UiText =
    if (e is MlKitException && e.errorCode == MlKitException.UNAVAILABLE) {
        UiText.of(R.string.qr_module_preparing)
    } else {
        UiText.of(R.string.qr_read_failed, e.message ?: "")
    }
