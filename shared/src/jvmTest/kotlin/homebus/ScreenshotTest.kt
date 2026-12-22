package homebus

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import homebus.core.*
import homebus.data.Place
import homebus.data.PlaceKind
import homebus.data.Saved
import homebus.state.*
import homebus.ui.HomeBusScreen
import homebus.ui.HomeBusTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** Снимки всех экранов: маленький, обычный и большой телефон, тёмная тема, крупный шрифт. */
class ScreenshotTest {
    private data class Phone(val name: String, val w: Int, val h: Int, val dark: Boolean = false, val font: Float = 1f)
    private val phones = listOf(
        Phone("normal", 390, 844), Phone("dark", 390, 844, dark = true),
        Phone("small", 360, 640), Phone("large", 448, 998), Phone("bigfont", 390, 844, font = 1.6f),
    )
    private val out = File("build/screens").apply { mkdirs() }

    private val home = Place("Дом", "הרב דוד ישראל/פנחס בן דוד", LatLon(31.8867, 34.8045), PlaceKind.MapPoint)
    private val work = Place("Работа", "בר כוכבא 23, בני ברק", LatLon(32.0935, 34.8245))
    private val saved = Saved(true, home, work,
        favorites = listOf(Place("Поликлиника", "אופנהיימר, רחובות", LatLon(31.90, 34.80))),
        recent = listOf(Place("Аэропорт Бен-Гурион, терминал 3", "נתב\"ג טרמינל 3", LatLon(32.0, 34.87)), Place("Билу Центр", "ביל\"ו סנטר", LatLon(31.869, 34.821))))
    private val now = 17 * 3600 + 34 * 60

    private fun states(): Map<String, AppState> {
        val base = AppState(Screen.Home, 20261222, now, saved, work.pos, locationAllowed = true, data = Loading.Done,
            home = Quick.Leave(now + 400, 20261222), work = Quick.Here)
        val planner = if (TestData.ready) Planner(TestData.timetable) else null
        val options = planner?.plan(work.pos, home.pos, When.Now, now)?.map { j ->
            j.copy(legs = j.legs.map { if (it is Leg.Ride) planner.withShape(it, TestData.shapes) else it })
        } ?: listOf(sample())
        val at = Planner.best(options); val j = options[at]
        val route = base.copy(screen = Screen.Route, route = RouteState(home, loading = false, options = options, index = at))
        val rideAt = j.legs.indexOfFirst { it is Leg.Ride }; val ride = j.legs[rideAt] as Leg.Ride
        val q = SearchState("Бар Кохба", results = listOf(Place("בר כוכבא/הרצל", "32044", work.pos, PlaceKind.Stop), Place("ז'בוטינסקי/בר כוכבא", "21402", home.pos, PlaceKind.Stop)))
        fun trip(s: TripState, here: LatLon, missed: Boolean = false) = base.copy(screen = Screen.Trip, here = here, trip = TripView(j, s, home, missed))
        // Живые автобусы: первый едет к посадке и опаздывает, второй ещё на начальной
        fun coming(r: Leg.Ride, back: Int, delay: Int, departed: Boolean = true) = r.run to LiveRide((r.before + r.stops).let { it[(r.before.size - back).coerceAtLeast(0)] }.pos, 0f, delay, now - 30, back, departed)
        val live = mapOf(coming(j.rides.first(), 3, 260), coming(j.rides.last(), 99, 0, false))
        return linkedMapOf(
            "6-live-route" to route.copy(live = live),
            "6-live-step" to route.copy(route = route.route!!.copy(leg = rideAt), live = live),
            "6-live-wait" to trip(TripState(0, Phase.Wait, secondsLeft = 320), ride.board.pos).copy(live = live),
            "6-live-risk" to trip(TripState(rideAt, Phase.Ride, 3, 600), ride.stops[(ride.stops.size - 4).coerceAtLeast(0)].pos).copy(live = mapOf(coming(ride, 0, 1500))),
            "1-welcome" to base.copy(screen = Screen.Welcome, saved = Saved(), locationAllowed = false),
            "1-welcome-home" to base.copy(screen = Screen.Welcome, saved = Saved()),
            "2-home" to base,
            "2-home-empty" to base.copy(saved = Saved(true), home = Quick.NoAddress, work = Quick.NoAddress, locationAllowed = false),
            "3-search" to base.copy(screen = Screen.Search),
            "3-search-typing" to base.copy(screen = Screen.Search, search = q),
            "3-search-time" to base.copy(screen = Screen.Search, search = SearchState(editingTime = true, time = When.ArriveBy(9 * 3600 + 86400))),
            "4-route" to route,
            "4-route-step" to route.copy(route = route.route!!.copy(leg = rideAt)),
            "4-route-loading" to route.copy(route = RouteState(home)),
            "5-trip-walk" to trip(TripState(0, Phase.Walk, secondsLeft = 380, metersLeft = 240), work.pos),
            "5-trip-wait" to trip(TripState(0, Phase.Wait, secondsLeft = 200), ride.board.pos, missed = true),
            "5-trip-ride" to trip(TripState(rideAt, Phase.Ride, 3, 600), ride.stops[(ride.stops.size - 4).coerceAtLeast(0)].pos),
            "5-trip-end" to trip(TripState(j.legs.size, Phase.Arrived), home.pos),
        )
    }

    private fun sample(): Journey {
        val stops = List(8) { StopPoint(32000 + it, "ז'בוטינסקי/בר כוכבא", LatLon(32.09 - it * .02, 34.82), now + 700 + it * 200) }
        return Journey(20261222, listOf(Leg.Walk(now + 400, now + 640, listOf(work.pos, stops[0].pos), 240, stops[0]),
            Leg.Ride(Mode.Bus, "66", "", stops, stops.map { it.pos }), Leg.Walk(stops.last().time, stops.last().time + 420, listOf(stops.last().pos, home.pos), 480, null)), home.pos)
    }

    @Test fun allScreens() {
        for ((name, s) in states()) for (p in phones) {
            val scene = ImageComposeScene(p.w * 2, p.h * 2, Density(2f, p.font)) {
                CompositionLocalProvider(LocalDensity provides Density(2f, p.font)) { HomeBusTheme(p.dark) { HomeBusScreen(s, null) } }
            }
            // Ресурсы (шрифт, значки) подгружаются не сразу
            repeat(6) { scene.render(it * 16_000_000L); Thread.sleep(if (it == 0) 60 else 8) }
            val img = scene.render(200_000_000L)
            File(out, "$name-${p.name}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
        println("Снимков: ${out.listFiles()!!.size}")
    }
}
