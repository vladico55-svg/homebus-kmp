package homebus.state

import androidx.compose.ui.graphics.toArgb
import homebus.core.*
import homebus.platform.TripNotice
import homebus.res.*
import homebus.ui.LightPalette
import homebus.ui.clock
import homebus.ui.minutes
import homebus.ui.minutesLeft
import homebus.ui.stopsWord
import org.jetbrains.compose.resources.getString

/** Слова для уведомления: на экране блокировки должно быть понятно без открытия программы. */
class TripNotices {
    private suspend fun name(r: Leg.Ride) = when (r.mode) {
        Mode.Bus -> getString(Res.string.step_bus, r.number)
        Mode.Train -> getString(Res.string.step_train)
        Mode.Tram -> getString(Res.string.step_tram, r.number)
    }

    suspend fun of(view: TripView, now: Int, urgent: Boolean, live: Live = emptyMap()): TripNotice {
        val j = view.journey; val s = view.state
        val leg = j.legs.getOrNull(s.leg)
        val next = j.legs.drop(s.leg + 1).firstOrNull { it is Leg.Ride } as? Leg.Ride
        val finish = getString(Res.string.there_at) + " " + clock(j.arrive(live))
        val (title, text) = when {
            view.missed -> getString(Res.string.missed_text) to getString(Res.string.replan)
            leg is Leg.Ride && s.stopsLeft == 0 -> getString(Res.string.exit_now) to leg.alight.name
            leg is Leg.Ride && s.stopsLeft == 1 -> getString(Res.string.exit_next, name(leg)) to leg.alight.name
            leg is Leg.Ride -> getString(Res.string.exit_in, name(leg)) + " " + getString(stopsWord(s.stopsLeft), s.stopsLeft) to leg.alight.name
            next != null && s.phase == Phase.Wait && s.secondsLeft < 60 -> getString(Res.string.bus_now, name(next)) to next.board.name
            next != null -> getString(Res.string.bus_in, name(next)) + " " + getString(Res.string.minutes_short, minutesLeft(s.secondsLeft)) to
                (if (s.phase == Phase.Wait) next.board.name else getString(Res.string.walk_to) + ": " + next.board.name)
            else -> getString(Res.string.walk_home) to getString(Res.string.minutes_short, minutes(s.secondsLeft))
        }
        val p = LightPalette
        val segments = j.legs.map { l ->
            minutes(l.seconds).coerceAtLeast(1) to when (l) {
                is Leg.Walk -> p.mapWalk; is Leg.Transfer -> p.sub; is Leg.Ride -> p.mapOf(l.mode)
            }.toArgb()
        }
        return TripNotice(title, text, finish, segments, ((now - j.leave) / 60).coerceIn(0, segments.sumOf { it.first }), urgent)
    }
}
