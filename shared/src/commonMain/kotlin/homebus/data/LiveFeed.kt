package homebus.data

import homebus.core.SiriSnapshot
import homebus.core.Vehicle
import kotlin.time.Clock

/**
 * Живые места автобусов и поездов. Министерство транспорта -> проект Open Bus («Сднат ха-Ида»),
 * который каждую минуту выкладывает снимок всей страны. Своё место мы никуда не отправляем.
 */
class LiveFeed(private val download: Download, private val unpack: (ByteArray) -> ByteArray, private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() / 60_000 }) {
    private var minute = 0L
    private var text = ""

    /** Машины на нужных линиях из самого свежего снимка. */
    suspend fun vehicles(lines: Set<Int>): List<Vehicle> {
        val now = clock()
        // Снимок появляется в конце своей минуты; если задержался — берём предыдущий
        for (m in now - 1 downTo now - 4) {
            if (m <= minute) break
            val bytes = quietly { download.bytes("$BASE/${path(m)}.br") } ?: continue
            text = unpack(bytes).decodeToString(); minute = m
            break
        }
        if (text.isEmpty() || now - minute > 8) return emptyList()
        return SiriSnapshot.read(text, lines)
    }

    /** Снимок большой: когда он не нужен, память освобождаем. */
    fun forget() { text = ""; minute = 0 }

    internal companion object {
        const val BASE = "https://openbus-stride-public.s3.eu-west-1.amazonaws.com/stride-siri-requester"
        fun path(minute: Long): String {
            val day = kotlinx.datetime.LocalDate.fromEpochDays((minute / 1440).toInt())
            fun two(n: Int) = n.toString().padStart(2, '0')
            val d = Days.of(day); val m = (minute % 1440).toInt()
            return "${d / 10_000}/${two(d / 100 % 100)}/${two(d % 100)}/${two(m / 60)}/${two(m % 60)}"
        }
    }
}
