package com.securedoc.scanner.imaging

import android.graphics.Bitmap
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await

/**
 * Reconnaissance du texte avec ML Kit (alphabet latin : français, anglais, espagnol…).
 * Le traitement se fait sur l'appareil ; le modèle est fourni par les services Google Play.
 */
object TextReader {

    class Unavailable : Exception("Modèle de reconnaissance du texte pas encore disponible")

    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun read(bitmap: Bitmap): String {
        val result = try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0)).await()
        } catch (e: MlKitException) {
            if (e.errorCode == MlKitException.UNAVAILABLE) throw Unavailable() else throw e
        }
        return format(result)
    }

    /** Un paragraphe par bloc de texte, lignes conservées. */
    private fun format(text: Text): String =
        text.textBlocks.joinToString("\n\n") { block -> block.lines.joinToString("\n") { it.text } }.trim()
}
