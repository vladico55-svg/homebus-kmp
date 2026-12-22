package homebus

import homebus.core.LatLon
import homebus.core.Shapes
import homebus.core.Timetable
import homebus.core.WalkIndex
import homebus.core.WalkNet
import okio.GzipSource
import okio.buffer
import okio.source
import java.io.File
import java.io.RandomAccessFile

/** Настоящие данные homebus-data: папку указывает переменная HOMEBUS_DATA. Без неё эти проверки пропускаются. */
object TestData {
    private val dir: File? = System.getenv("HOMEBUS_DATA")?.let(::File)?.takeIf { it.isDirectory }
    val ready get() = dir != null
    private fun file(prefix: String) = dir!!.listFiles()!!.filter { it.name.startsWith(prefix) }.minBy { it.name }

    val timetable by lazy { GzipSource(file("merkaz-2").source()).buffer().use(Timetable::read) }
    val shapes by lazy { GzipSource(file("merkaz-shapes").source()).buffer().use(Shapes::read) }

    private val walkFile by lazy { file("walk.bin") }
    val walkIndex by lazy {
        RandomAccessFile(walkFile, "r").use { f ->
            val p = ByteArray(7).also(f::readFully)
            val h = ByteArray(WalkIndex.headerLength(p)).also(f::readFully)
            WalkIndex.read(p + h)
        }
    }
    fun walkNet(a: LatLon, b: LatLon): WalkNet = RandomAccessFile(walkFile, "r").use { f ->
        WalkNet(walkIndex.cellsFor(a, b).mapNotNull { walkIndex.range(it) }.map { r ->
            f.seek(r.first); ByteArray((r.last - r.first + 1).toInt()).also(f::readFully)
        })
    }

    val rehovotHome = LatLon(31.8867, 34.8045)
    val biluCenter = LatLon(31.8664, 34.8186)
    val bneiBrak = LatLon(32.0935, 34.8245)
    val telAvivCenter = LatLon(32.0740, 34.7920)
    val batYam = LatLon(32.0170, 34.7450)
    val airport = LatLon(32.0005, 34.8707)
    val rishon = LatLon(31.9640, 34.8040)
    val holon = LatLon(32.0110, 34.7790)
    val petahTikva = LatLon(32.0870, 34.8870)
    val raanana = LatLon(32.1840, 34.8700)
    val netanya = LatLon(32.3280, 34.8560)
    val nessZiona = LatLon(31.9290, 34.7990)
}

fun clock(s: Int) = "%02d:%02d".format(s / 3600 % 24, s / 60 % 60)
