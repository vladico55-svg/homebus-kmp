package homebus.data

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/** День расписания (20261222) и секунды от его полуночи, всегда по времени Израиля. */
data class Moment(val date: Int, val seconds: Int)

object Days {
    private val zone = TimeZone.of("Asia/Jerusalem")

    fun now(clock: Clock = Clock.System): Moment {
        val t = clock.now().toLocalDateTime(zone)
        return Moment(of(t.date), t.time.toSecondOfDay())
    }

    fun of(d: LocalDate) = d.year * 10_000 + d.month.number * 100 + d.day
    fun date(day: Int) = LocalDate(day / 10_000, day / 100 % 100, day % 100)
    fun toEpoch(day: Int): Int = date(day).toEpochDays().toInt()
    fun plus(day: Int, n: Int) = of(LocalDate.fromEpochDays(toEpoch(day) + n))
}
