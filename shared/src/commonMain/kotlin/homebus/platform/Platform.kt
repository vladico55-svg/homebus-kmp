package homebus.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import homebus.core.LatLon
import homebus.ui.MapScene
import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.Flow
import okio.Path

/** Где человек сейчас. [course] — куда идёт, если это известно. */
data class Fix(val pos: LatLon, val accuracy: Float, val course: Float?)

/** Что показать в уведомлении во время поездки. */
data class TripNotice(
    val title: String, val text: String, val finish: String,
    /** Длины шагов в минутах и их цвета; [progress] — сколько минут пройдено. */
    val segments: List<Pair<Int, Int>>, val progress: Int,
    val urgent: Boolean,
)

enum class Buzz { Tap, Soon, GetOff, Lost }

/**
 * Всё, что в Android и iPhone устроено по-разному.
 * Остальная программа знает о телефоне только через этот интерфейс.
 */
interface Platform {
    val files: Path
    val http: HttpClient
    val hasLocation: Boolean
    fun askLocation(onResult: (Boolean) -> Unit)
    fun locations(): Flow<Fix>
    val canListen: Boolean
    fun listen(onText: (String) -> Unit)
    fun buzz(kind: Buzz)
    /** Распаковка brotli: в Android и iPhone она своя. */
    fun unbrotli(bytes: ByteArray): ByteArray
    fun showTrip(notice: TripNotice)
    fun endTrip()
}

@Composable
expect fun HomeMap(scene: MapScene, modifier: Modifier)

@Composable
expect fun BackButton(enabled: Boolean, onBack: () -> Unit)

/** Светлые часы и значки телефона — когда под ними тёмное. */
@Composable
expect fun LightStatusIcons(light: Boolean)
