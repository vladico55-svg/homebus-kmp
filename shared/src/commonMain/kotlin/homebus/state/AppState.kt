package homebus.state

import homebus.core.Journey
import homebus.core.LatLon
import homebus.core.Live
import homebus.core.TripState
import homebus.core.When
import homebus.data.Place
import homebus.data.Saved

enum class Screen { Welcome, Home, Search, PickOnMap, Route, Trip }

/** Зачем человек выбирает место. */
enum class Purpose { Go, SetHome, SetWork, SetOrigin }

/** Плитка «Домой» или «Работа»: сразу с ответом, когда выходить. */
sealed interface Quick {
    data object NoAddress : Quick
    data object Counting : Quick
    data object Here : Quick
    data object Unknown : Quick
    data class Leave(val at: Int, val date: Int) : Quick
}

data class SearchState(
    val query: String = "",
    /** Растёт, когда текст поменяла программа (стереть, голос), а не пальцы человека. */
    val edited: Int = 0,
    val purpose: Purpose = Purpose.Go,
    val results: List<Place> = emptyList(),
    val online: Loading = Loading.Idle,
    val origin: Place? = null,
    val time: When = When.Now,
    val editingTime: Boolean = false,
)

enum class Loading { Idle, Busy, Done, Failed }

data class RouteState(
    val to: Place,
    val from: Place? = null,
    val time: When = When.Now,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val options: List<Journey> = emptyList(),
    val index: Int = 0,
    /** Какой шаг показан на карте; null — весь путь. */
    val leg: Int? = null,
) { val journey get() = options.getOrNull(index) }

data class TripView(val journey: Journey, val state: TripState, val to: Place, val missed: Boolean = false)

data class AppState(
    val screen: Screen = Screen.Home,
    val date: Int = 0,
    val now: Int = 0,
    val saved: Saved = Saved(),
    val here: LatLon? = null,
    val course: Float? = null,
    val locationAllowed: Boolean = false,
    val home: Quick = Quick.NoAddress,
    val work: Quick = Quick.NoAddress,
    val data: Loading = Loading.Idle,
    val search: SearchState = SearchState(),
    val pick: LatLon? = null,
    /** Где сейчас автобусы и поезда показанных маршрутов. */
    val live: Live = emptyMap(),
    val route: RouteState? = null,
    val trip: TripView? = null,
    /** Меняется, когда карту нужно вернуть на место. */
    val recenter: Int = 0,
)
