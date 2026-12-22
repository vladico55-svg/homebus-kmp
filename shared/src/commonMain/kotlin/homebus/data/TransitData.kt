package homebus.data

import homebus.core.LatLon
import homebus.core.Shapes
import homebus.core.Timetable
import homebus.core.WalkIndex
import homebus.core.WalkNet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.GzipSource
import okio.buffer
import kotlin.time.Clock

/** Района достаточно для поездок внутри него и для междугородних рейсов, которые его касаются. */
enum class Region(val id: String, private val south: Double, private val west: Double, private val north: Double, private val east: Double) {
    Center("merkaz", 31.70, 34.55, 32.40, 35.10),
    North("tsafon", 32.40, 34.80, 33.35, 35.90),
    South("darom", 29.45, 34.20, 31.70, 35.50);

    fun has(p: LatLon) = p.lat in south..north && p.lon in west..east

    companion object {
        fun of(from: LatLon, to: LatLon?): Region =
            entries.firstOrNull { it.has(from) && (to == null || it.has(to)) } ?: entries.firstOrNull { it.has(from) } ?: Center
    }
}

/** Расписание, линии и пешеходная сеть: скачиваются один раз и дальше работают без интернета. */
class TransitData(private val files: Files, private val download: Download) {
    private val lock = Mutex()
    private var timetable: Pair<String, Timetable>? = null
    private var shapes: Pair<String, Shapes>? = null
    private var walkIndex: WalkIndex? = null
    private var walkNet: Pair<Set<String>, WalkNet>? = null

    private fun name(region: Region, date: Int) = "${region.id}-$date.hb.gz"
    fun has(region: Region, date: Int) = files.has(name(region, date))

    /** Расписание на день. Нет сети и нет файла — берём последний такой же день недели. */
    suspend fun timetable(region: Region, date: Int): Timetable = lock.withLock {
        val name = name(region, date)
        timetable?.let { (n, t) -> if (n == name) return t }
        val file = if (files.has(name)) name else try {
            files.write(name, download.bytes("$BASE/data/$name")); name
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            sameWeekday(region, date) ?: throw e
        }
        val t = GzipSource(files.source(file)).buffer().use(Timetable::read)
        timetable = name to t
        t
    }

    private fun sameWeekday(region: Region, date: Int): String? = files.names()
        .filter { it.startsWith("${region.id}-2") && it.endsWith(".hb.gz") }
        .firstOrNull { (Days.toEpoch(it.substringAfter('-').take(8).toInt()) - Days.toEpoch(date)) % 7 == 0 }

    suspend fun shapes(region: Region): Shapes? {
        val name = "${region.id}-shapes.hb.gz"
        shapes?.let { (n, s) -> if (n == name) return s }
        return quietly {
            val old = files.modified(name)?.let { Clock.System.now().toEpochMilliseconds() - it > 4 * DAY } ?: true
            if (old) quietly { files.write(name, download.bytes("$BASE/data/$name")) }
            GzipSource(files.source(name)).buffer().use(Shapes::read).also { shapes = name to it }
        }
    }

    /** Заранее скачивает неделю вперёд и убирает прошедшие дни. */
    suspend fun prefetch(region: Region, today: Int) {
        for (i in 0..6) {
            val name = name(region, Days.plus(today, i))
            if (!files.has(name)) quietly { files.write(name, download.bytes("$BASE/data/$name")) } ?: break
        }
        val keep = Days.plus(today, -7)
        files.names().filter { it.endsWith(".hb.gz") && "shapes" !in it }
            .filter { (it.substringAfter('-').take(8).toIntOrNull() ?: 0) < keep }.forEach(files::delete)
    }

    suspend fun walkNet(from: LatLon, to: LatLon): WalkNet? = quietly {
        val index = walkIndex ?: run {
            if (!files.has(WALK_HEAD)) {
                val p = download.bytes(WALK_URL, 0L until WalkIndex.PREFIX)
                val len = WalkIndex.headerLength(p)
                files.write(WALK_HEAD, p + download.bytes(WALK_URL, WalkIndex.PREFIX.toLong() until WalkIndex.PREFIX + len))
            }
            WalkIndex.read(files.read(WALK_HEAD)).also { walkIndex = it }
        }
        val cells = index.cellsFor(from, to).filter { index.range(it) != null }
        val key = cells.map { it.name }.toSet()
        walkNet?.let { (k, n) -> if (k.containsAll(key)) return@quietly n }
        val bytes = coroutineScope {
            cells.map { c ->
                async {
                    val n = "walk-${c.name}"
                    if (!files.has(n)) files.write(n, download.bytes(WALK_URL, index.range(c)!!))
                    files.read(n)
                }
            }.awaitAll()
        }
        WalkNet(bytes).also { walkNet = key to it }
    }

    private companion object {
        const val BASE = "https://github.com/vladico55-svg/homebus-data/releases/download"
        const val WALK_URL = "$BASE/map/walk.bin"
        const val WALK_HEAD = "walk-head"
        const val DAY = 86_400_000L
    }
}

/** Нет сети — не беда: вернётся null, и программа обойдётся тем, что есть. */
internal suspend fun <T> quietly(block: suspend () -> T): T? = try { block() }
catch (e: CancellationException) { throw e } catch (_: Exception) { null }
