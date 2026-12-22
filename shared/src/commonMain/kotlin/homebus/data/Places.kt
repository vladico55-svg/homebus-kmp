package homebus.data

import homebus.core.LatLon
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class PlaceKind { Address, Stop, Town, MapPoint }

@Serializable
data class Place(val name: String, val detail: String, val pos: LatLon, val kind: PlaceKind = PlaceKind.Address)

/** Адреса и последние поездки. Хранятся только в телефоне. */
@Serializable
data class Saved(
    val welcomed: Boolean = false,
    val home: Place? = null,
    val work: Place? = null,
    val favorites: List<Place> = emptyList(),
    val recent: List<Place> = emptyList(),
    val lastSeen: LatLon? = null,
) {
    fun withRecent(p: Place): Saved =
        if (listOfNotNull(home, work).plus(favorites).any { it.near(p) }) this
        else copy(recent = (listOf(p) + recent.filterNot { it.near(p) }).take(12))

    fun toggleFavorite(p: Place): Saved =
        if (favorites.any { it.near(p) }) copy(favorites = favorites.filterNot { it.near(p) }, recent = listOf(p) + recent)
        else copy(favorites = favorites + p, recent = recent.filterNot { it.near(p) })
}

fun Place.near(o: Place) = pos.metersTo(o.pos) < 40

class SavedStore(private val files: Files) {
    private val json = Json { ignoreUnknownKeys = true }
    fun load(): Saved = files.readText(NAME)?.let { runCatching { json.decodeFromString<Saved>(it) }.getOrNull() } ?: Saved()
    fun save(s: Saved) = files.write(NAME, json.encodeToString(Saved.serializer(), s).encodeToByteArray())
    private companion object { const val NAME = "saved.json" }
}
