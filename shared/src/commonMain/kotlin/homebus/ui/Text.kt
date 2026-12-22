package homebus.ui

import androidx.compose.runtime.Composable
import homebus.core.When
import homebus.res.*
import homebus.state.AppModel.Companion.DAY
import org.jetbrains.compose.resources.stringResource

/** 18:42; после полуночи снова с нуля. */
fun clock(seconds: Int): String {
    val m = (seconds + 30) / 60
    return "${(m / 60 % 24).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
}

fun minutes(seconds: Int) = ((seconds + 30) / 60).coerceAtLeast(0)
/** Сколько осталось: вниз, чтобы не обещать лишнюю минуту. */
fun minutesLeft(seconds: Int) = (seconds / 60).coerceAtLeast(0)

@Composable
fun duration(seconds: Int): String {
    val m = minutes(seconds)
    return if (m < 60) stringResource(Res.string.minutes_short, m) else stringResource(Res.string.hours_minutes, m / 60, m % 60)
}

@Composable
fun distance(meters: Int): String =
    if (meters < 950) stringResource(Res.string.meters, (meters / 10 * 10).coerceAtLeast(10))
    else stringResource(Res.string.km, "${meters / 1000},${meters % 1000 / 100}")

@Composable
fun When.label(): String = when (this) {
    When.Now -> stringResource(Res.string.now)
    is When.LeaveAt -> day(seconds, stringResource(Res.string.leave_at_chip, clock(seconds)))
    is When.ArriveBy -> day(seconds, stringResource(Res.string.arrive_by_chip, clock(seconds)))
}

@Composable
private fun day(seconds: Int, text: String) =
    if (seconds >= DAY) stringResource(Res.string.tomorrow_prefix, text.replaceFirstChar { it.lowercase() }) else text

private val months = listOf("января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря")
private val weekdays = listOf("Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота", "Воскресенье")

fun dateLine(day: Int): String {
    val d = homebus.data.Days.date(day)
    return "${weekdays[d.dayOfWeek.ordinal]}, ${d.day} ${months[d.month.ordinal]}"
}
