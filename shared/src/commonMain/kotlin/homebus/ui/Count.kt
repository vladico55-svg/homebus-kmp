package homebus.ui

import homebus.res.*
import org.jetbrains.compose.resources.StringResource

/** Русские формы числа. Когда появятся иврит и английский, правила добавятся сюда же. */
private fun form(n: Int, one: StringResource, few: StringResource, many: StringResource) = when {
    n % 100 in 11..14 -> many
    n % 10 == 1 -> one
    n % 10 in 2..4 -> few
    else -> many
}

fun stopsWord(n: Int) = form(n, Res.string.stops_one, Res.string.stops_few, Res.string.stops_many)
fun minutesWord(n: Int) = form(n, Res.string.minutes_one, Res.string.minutes_few, Res.string.minutes_many)
