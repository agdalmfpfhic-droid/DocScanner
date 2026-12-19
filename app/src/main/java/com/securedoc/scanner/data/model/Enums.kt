package com.securedoc.scanner.data.model

import androidx.annotation.StringRes
import com.securedoc.scanner.R
import com.securedoc.scanner.ui.UiText
import java.text.NumberFormat

/**
 * Profils de scan. Les dimensions (mm) fixent le format de page du PDF ;
 * 0 = dimension variable, déduite du ratio de l'image.
 * [defaultCategory] est le nom interne (français) de la catégorie en base.
 */
enum class ScanProfile(
    @StringRes val labelRes: Int,
    val widthMm: Float,
    val heightMm: Float,
    val defaultFilter: PageFilter,
    val defaultCategory: String,
    val secureKind: SecureKind?,
    /** Nombre maximal de pages par scan (null = illimité). */
    val pageLimit: Int?,
) {
    A4(R.string.profile_a4, 210f, 297f, PageFilter.COLOR, "Administratif", null, null),
    A5(R.string.profile_a5, 148f, 210f, PageFilter.COLOR, "Administratif", null, null),
    RECEIPT(R.string.profile_receipt, 80f, 0f, PageFilter.RECEIPT, "Administratif", null, null),
    PASSPORT(R.string.profile_passport, 125f, 88f, PageFilter.COLOR, "Identité", SecureKind.PASSPORT, 2),
    NATIONAL_ID(R.string.profile_national_id, 85.6f, 53.98f, PageFilter.COLOR, "Identité", SecureKind.NATIONAL_ID, 2),
    DRIVING_LICENSE(R.string.profile_driving_license, 85.6f, 53.98f, PageFilter.COLOR, "Identité", SecureKind.DRIVING_LICENSE, 2),
    BANK_CARD(R.string.profile_bank_card, 85.6f, 53.98f, PageFilter.COLOR, "Banque", SecureKind.BANK_CARD, 2),
    CONTRACT(R.string.profile_contract, 210f, 297f, PageFilter.SHARP_TEXT, "Travail", null, null),
    HANDWRITTEN(R.string.profile_handwritten, 210f, 297f, PageFilter.GRAYSCALE, "Autres", null, null),
    BOOK(R.string.profile_book, 0f, 0f, PageFilter.SHARP_TEXT, "Autres", null, null);

    val formatText: UiText
        get() = when {
            widthMm == 0f -> UiText.of(R.string.format_free)
            heightMm == 0f -> UiText.of(R.string.format_width_mm, mm(widthMm))
            else -> UiText.of(R.string.format_size_mm, mm(widthMm), mm(heightMm))
        }

    val pagesText: UiText
        get() = UiText.of(if (pageLimit != null) R.string.pages_front_back else R.string.pages_unlimited)

    private fun mm(v: Float): String =
        NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(v)
}

enum class PageFilter(@StringRes val labelRes: Int) {
    ORIGINAL(R.string.filter_original),
    COLOR(R.string.filter_color),
    GRAYSCALE(R.string.filter_grayscale),
    BLACK_WHITE(R.string.filter_black_white),
    SHARP_TEXT(R.string.filter_sharp_text),
    RECEIPT(R.string.filter_receipt),
}

enum class SecureKind(@StringRes val labelRes: Int) {
    NATIONAL_ID(R.string.secure_national_id),
    PASSPORT(R.string.profile_passport),
    BANK_CARD(R.string.profile_bank_card),
    DRIVING_LICENSE(R.string.profile_driving_license),
    OTHER(R.string.secure_other),
}

/** Les noms de formats de fichier ne se traduisent pas. */
enum class ExportFormat(val label: String, val mime: String, val extension: String) {
    PDF("PDF", "application/pdf", "pdf"),
    JPEG("JPEG", "image/jpeg", "jpg"),
    PNG("PNG", "image/png", "png"),
}

enum class ThemeMode(@StringRes val labelRes: Int) {
    SYSTEM(R.string.theme_system), LIGHT(R.string.theme_light), DARK(R.string.theme_dark)
}

enum class ImageQuality(@StringRes val labelRes: Int, val jpeg: Int) {
    STANDARD(R.string.quality_standard, 75), HIGH(R.string.quality_high, 85), MAX(R.string.quality_max, 95)
}

/** Langue de l'interface. tag vide = langue du téléphone. */
enum class AppLanguage(val tag: String, @StringRes val labelRes: Int) {
    SYSTEM("", R.string.language_system),
    FRENCH("fr", R.string.language_french),
    ARABIC("ar-MA", R.string.language_arabic),
    ENGLISH("en", R.string.language_english),
}

/** Nom affiché d'une catégorie système (stockée en français dans la base). */
@StringRes
fun categoryLabelRes(name: String?): Int? = when (name) {
    "Administratif" -> R.string.category_admin
    "Banque" -> R.string.category_bank
    "Identité" -> R.string.category_identity
    "Travail" -> R.string.category_work
    "Santé" -> R.string.category_health
    "Autres" -> R.string.category_other
    else -> null
}
