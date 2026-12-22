package homebus.core

enum class Mode { Bus, Train, Tram }

data class StopPoint(val code: Int, val name: String, val pos: LatLon, val time: Int)

/** Шаг пути. Время — секунды от полуночи дня [Journey.date]; может быть больше 24 часов. */
sealed interface Leg {
    val start: Int
    val end: Int
    val line: List<LatLon>
    val seconds get() = end - start

    data class Walk(
        override val start: Int, override val end: Int, override val line: List<LatLon>,
        val meters: Int, val toStop: StopPoint?,
    ) : Leg

    data class Ride(
        val mode: Mode, val number: String, val headsign: String, val stops: List<StopPoint>,
        override val line: List<LatLon>,
        val run: RunId = RunId(0, stops.first().time),
        /** Остановки рейса до посадки: по ним видно, где автобус сейчас. */
        val before: List<StopPoint> = emptyList(),
    ) : Leg {
        override val start get() = stops.first().time
        override val end get() = stops.last().time
        val board get() = stops.first()
        val alight get() = stops.last()
        val stopsToRide get() = stops.size - 1
    }

    /** Пересадка: переход (если есть) и ожидание следующего рейса. */
    data class Transfer(
        override val start: Int, override val end: Int, override val line: List<LatLon>,
        val meters: Int, val from: StopPoint, val to: StopPoint,
    ) : Leg { val sameStop get() = from.code == to.code }
}

data class Journey(val date: Int, val legs: List<Leg>, val destination: LatLon) {
    val leave get() = legs.first().start
    val arrive get() = legs.last().end
    val rides get() = legs.filterIsInstance<Leg.Ride>()
    val transfers get() = (rides.size - 1).coerceAtLeast(0)
    val walkSeconds get() = legs.sumOf { if (it is Leg.Walk) it.seconds else 0 }
    val seconds get() = arrive - leave
    val hasTrain get() = rides.any { it.mode == Mode.Train }
    val walkOnly get() = rides.isEmpty()

    /** По этому признаку узнаём тот же вариант после пересчёта. */
    val key get() = rides.joinToString("|") { "${it.number}@${it.start}" }.ifEmpty { "walk" }
}
