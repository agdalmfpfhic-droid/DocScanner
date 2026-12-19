package com.securedoc.scanner.ui

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.securedoc.scanner.R

/**
 * Texte destiné à l'utilisateur, traduit au moment de l'affichage.
 * Les ViewModels et le dépôt produisent des UiText plutôt que des chaînes, pour que
 * les messages suivent la langue choisie dans l'application.
 */
sealed interface UiText {
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : UiText
    data class Plural(@PluralsRes val id: Int, val count: Int, val args: List<Any> = listOf(count)) : UiText
    data class Raw(val text: String) : UiText

    fun resolve(context: Context): String = when (this) {
        is Raw -> text
        is Res -> context.getString(id, *args.map { it.resolveArg(context) }.toTypedArray())
        is Plural -> context.resources.getQuantityString(id, count, *args.map { it.resolveArg(context) }.toTypedArray())
    }

    companion object {
        fun of(@StringRes id: Int, vararg args: Any): UiText = Res(id, args.toList())
        fun plural(@PluralsRes id: Int, count: Int): UiText = Plural(id, count)
    }
}

private fun Any.resolveArg(context: Context): Any = if (this is UiText) resolve(context) else this

@Composable
fun UiText.asString(): String = resolve(LocalContext.current)

/** Erreur prévue, avec un message traduisible. */
open class UserError(val text: UiText) : Exception(text.toString()) {
    constructor(@StringRes id: Int, vararg args: Any) : this(UiText.Res(id, args.toList()))
}

/** Message lisible pour n'importe quelle exception. */
fun Throwable.toUiText(): UiText = when (this) {
    is UserError -> text
    else -> UiText.of(R.string.error_generic, message ?: javaClass.simpleName)
}
