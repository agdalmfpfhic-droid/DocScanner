package com.securedoc.scanner.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.securedoc.scanner.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatDate(millis: Long, locale: Locale = Locale.getDefault()): String =
    SimpleDateFormat("d MMM yyyy", locale).format(Date(millis))

/** Date affichée dans la langue de l'interface. */
@Composable
fun uiDate(millis: Long): String = formatDate(millis, LocalConfiguration.current.locales[0])

/** Date et heure courtes, pour les noms de documents par défaut. */
@Composable
fun uiDateTimeForName(millis: Long): String =
    SimpleDateFormat("dd-MM-yyyy HH:mm", LocalConfiguration.current.locales[0]).format(Date(millis))

@Composable
fun pagesLabel(count: Int): String =
    LocalContext.current.resources.getQuantityString(R.plurals.pages_count, count, count)
