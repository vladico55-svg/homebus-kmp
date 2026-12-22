package homebus.data

import homebus.core.LatLon
import homebus.core.NameSearch
import homebus.core.Timetable
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Подсказки: остановки и города — в телефоне, точные адреса — в интернете. */
class AddressSearch(private val http: HttpClient) {
    private var stops: Pair<Timetable, List<Pair<NameSearch.Entry, List<Int>>>>? = null

    private fun stopNames(tt: Timetable) = stops?.takeIf { it.first === tt }?.second ?: run {
        (0 until tt.stopCount).groupBy { tt.stopName[it] }.map { (n, ids) -> NameSearch.Entry(n) to ids }
    }.also { stops = tt to it }

    fun offline(query: String, tt: Timetable?, near: LatLon?): List<Place> {
        val towns = Towns.all.mapNotNull { t ->
            val q = query.trim().lowercase()
            val hit = q.length >= 2 && (Towns.english[t.name]?.startsWith(q) == true || t.name.lowercase().split(' ', '-', ',').any { it.startsWith(q) } || t.name.lowercase().startsWith(q) || t.detail.startsWith(q))
            if (hit) t to 120 else null
        }
        val found = if (tt == null) emptyList() else stopNames(tt).mapNotNull { (e, ids) ->
            val score = NameSearch.match(query, e)
            if (score == 0) null else {
                val id = if (near == null) ids.first() else ids.minBy { tt.position(it).metersTo(near) }
                // Чем дальше остановка, тем ниже в списке: обычно ищут рядом
                val far = near?.let { (tt.position(id).metersTo(it) / 2500).toInt().coerceAtMost(20) } ?: 0
                Place(tt.stopName[id], tt.stopCode[id].toString(), tt.position(id), PlaceKind.Stop) to score - far
            }
        }
        return (towns + found).sortedByDescending { it.second }.map { it.first }
            .fold(emptyList<Place>()) { acc, p -> if (acc.any { it.pos.metersTo(p.pos) < 60 }) acc else acc + p }.take(12)
    }

    /** Подсказки по мере ввода (Photon). Своё место мы туда не отправляем. Русского не знает — для него есть [address]. */
    suspend fun suggest(query: String): List<Place> {
        val body = http.get("https://photon.komoot.io/api/") {
            parameter("q", query); parameter("limit", 8); parameter("bbox", "34.2,29.4,35.95,33.4")
            header("User-Agent", AGENT)
        }.bodyAsText()
        return parsePhoton(body)
    }

    /** Точный адрес по нажатию «Найти» (Nominatim): понимает русский, иврит и английский. */
    suspend fun address(query: String): List<Place> {
        val body = http.get("https://nominatim.openstreetmap.org/search") {
            parameter("q", query); parameter("format", "jsonv2"); parameter("limit", 8)
            parameter("countrycodes", "il,ps"); parameter("addressdetails", 1); parameter("accept-language", "ru,he")
            header("User-Agent", AGENT)
        }.bodyAsText()
        return parseNominatim(body)
    }

    companion object {
        private const val AGENT = "HomeBus/0.1 (github.com/vladico55-svg/homebus-kmp)"
        private val json = Json { ignoreUnknownKeys = true }
        private fun JsonObject.text(k: String): String? = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

        fun parsePhoton(body: String): List<Place> = json.parseToJsonElement(body).jsonObject["features"]!!.jsonArray.mapNotNull { f: JsonElement ->
            val p = f.jsonObject["properties"]!!.jsonObject
            val xy = f.jsonObject["geometry"]!!.jsonObject["coordinates"]!!.jsonArray
            val street = listOfNotNull(p.text("street"), p.text("housenumber")).joinToString(" ")
            val name = p.text("name") ?: street.ifEmpty { return@mapNotNull null }
            val detail = listOfNotNull(street.takeIf { it.isNotEmpty() && it != name }, p.text("city") ?: p.text("county")).distinct().joinToString(", ")
            Place(name, detail, LatLon(xy[1].jsonPrimitive.content.toDouble(), xy[0].jsonPrimitive.content.toDouble()))
        }.distinctBy { it.name to it.detail }

        fun parseNominatim(body: String): List<Place> = json.parseToJsonElement(body).jsonArray.map { e ->
            val o = e.jsonObject
            val a = o["address"]?.jsonObject
            val street = listOfNotNull(a?.text("road"), a?.text("house_number")).joinToString(" ")
            val name = o.text("name") ?: street.ifEmpty { o.text("display_name")!!.substringBefore(",") }
            val town = a?.let { it.text("city") ?: it.text("town") ?: it.text("village") }
            Place(name, listOfNotNull(street.takeIf { it.isNotEmpty() && it != name }, town).joinToString(", "),
                LatLon(o.text("lat")!!.toDouble(), o.text("lon")!!.toDouble()))
        }.distinctBy { it.name to it.detail }
    }
}

/** Города и важные места: по-русски, без интернета. */
object Towns {
    val english = mapOf("Реховот" to "rehovot", "Тель-Авив" to "tel aviv", "Бней-Брак" to "bnei brak", "Рамат-Ган" to "ramat gan", "Ришон-ле-Цион" to "rishon lezion",
        "Нес-Циона" to "ness ziona", "Бат-Ям" to "bat yam", "Холон" to "holon", "Петах-Тиква" to "petah tikva", "Гиватаим" to "givatayim", "Герцлия" to "herzliya",
        "Раанана" to "raanana", "Кфар-Саба" to "kfar saba", "Ход-ха-Шарон" to "hod hasharon", "Нетания" to "netanya", "Рамле" to "ramla", "Лод" to "lod", "Явне" to "yavne",
        "Ашдод" to "ashdod", "Ашкелон" to "ashkelon", "Модиин" to "modiin", "Гедера" to "gedera", "Иерусалим" to "jerusalem", "Беэр-Шева" to "beer sheva", "Хайфа" to "haifa",
        "Хадера" to "hadera", "Бейт-Шемеш" to "beit shemesh", "Эйлат" to "eilat", "Аэропорт Бен-Гурион, терминал 3" to "ben gurion airport")

    private fun t(ru: String, he: String, lat: Double, lon: Double) = Place(ru, he, LatLon(lat, lon), PlaceKind.Town)
    val all = listOf(
        t("Аэропорт Бен-Гурион, терминал 3", "נתב\"ג טרמינל 3", 32.0005, 34.8707),
        t("Реховот, вокзал", "תחנת רכבת רחובות", 31.9087, 34.8066),
        t("Тель-Авив, центральная автостанция", "תחנה מרכזית תל אביב", 32.0559, 34.7795),
        t("Тель-Авив, вокзал Савидор", "תחנת סבידור מרכז", 32.0837, 34.7981),
        t("Тель-Авив, вокзал ха-Хагана", "תחנת ההגנה", 32.0540, 34.7847),
        t("Билу Центр", "ביל\"ו סנטר", 31.8690, 34.8210),
        t("Больница Каплан", "בית חולים קפלן", 31.8730, 34.8140),
        t("Больница Шиба, Тель-ха-Шомер", "בית חולים שיבא", 32.0460, 34.8440),
        t("Больница Ихилов", "בית חולים איכילוב", 32.0805, 34.7895),
        t("Реховот", "רחובות", 31.8940, 34.8110), t("Тель-Авив", "תל אביב", 32.0740, 34.7820),
        t("Бней-Брак", "בני ברק", 32.0850, 34.8340), t("Рамат-Ган", "רמת גן", 32.0830, 34.8130),
        t("Ришон-ле-Цион", "ראשון לציון", 31.9640, 34.8040), t("Нес-Циона", "נס ציונה", 31.9290, 34.7990),
        t("Бат-Ям", "בת ים", 32.0170, 34.7450), t("Холон", "חולון", 32.0110, 34.7790),
        t("Петах-Тиква", "פתח תקווה", 32.0870, 34.8870), t("Гиватаим", "גבעתיים", 32.0710, 34.8120),
        t("Герцлия", "הרצליה", 32.1640, 34.8440), t("Раанана", "רעננה", 32.1840, 34.8700),
        t("Кфар-Саба", "כפר סבא", 32.1750, 34.9070), t("Ход-ха-Шарон", "הוד השרון", 32.1500, 34.8930),
        t("Нетания", "נתניה", 32.3280, 34.8560), t("Рамле", "רמלה", 31.9290, 34.8650),
        t("Лод", "לוד", 31.9510, 34.8950), t("Явне", "יבנה", 31.8770, 34.7390),
        t("Ашдод", "אשדוד", 31.8010, 34.6430), t("Ашкелон", "אשקלון", 31.6680, 34.5740),
        t("Модиин", "מודיעין", 31.8990, 35.0080), t("Гедера", "גדרה", 31.8140, 34.7780),
        t("Кирьят-Экрон", "קריית עקרון", 31.8620, 34.8210), t("Кирьят-Гат", "קריית גת", 31.6100, 34.7690),
        t("Иерусалим", "ירושלים", 31.7890, 35.2030), t("Беэр-Шева", "באר שבע", 31.2430, 34.7980),
        t("Хайфа", "חיפה", 32.7940, 34.9900), t("Хадера", "חדרה", 32.4340, 34.9190),
        t("Бейт-Шемеш", "בית שמש", 31.7470, 34.9880), t("Рош-ха-Аин", "ראש העין", 32.0950, 34.9570),
        t("Ор-Иегуда", "אור יהודה", 32.0290, 34.8530), t("Кирьят-Оно", "קריית אונו", 32.0590, 34.8580),
        t("Сдерот", "שדרות", 31.5250, 34.5960), t("Нагария", "נהריה", 33.0060, 35.0950),
        t("Акко", "עכו", 32.9270, 35.0830), t("Афула", "עפולה", 32.6080, 35.2890),
        t("Тверия", "טבריה", 32.7920, 35.5310), t("Кармиэль", "כרמיאל", 32.9170, 35.2950), t("Эйлат", "אילת", 29.5570, 34.9510),
    )
}
