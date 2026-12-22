package homebus.data

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import okio.FileSystem
import okio.Path
import okio.SYSTEM

/** Файлы в телефоне. Запись сначала во временный файл: оборвалась загрузка — старые данные целы. */
class Files(private val root: Path, private val fs: FileSystem = FileSystem.SYSTEM) {
    init { fs.createDirectories(root) }

    fun has(name: String) = fs.exists(root / name)
    fun source(name: String) = fs.source(root / name)
    fun read(name: String): ByteArray = fs.read(root / name) { readByteArray() }
    fun readText(name: String): String? = if (has(name)) fs.read(root / name) { readUtf8() } else null
    fun names(): List<String> = fs.list(root).map { it.name }
    fun delete(name: String) = fs.delete(root / name, mustExist = false)
    fun modified(name: String): Long? = fs.metadataOrNull(root / name)?.lastModifiedAtMillis

    fun write(name: String, bytes: ByteArray) {
        val tmp = root / "$name.part"
        fs.write(tmp) { write(bytes) }
        fs.atomicMove(tmp, root / name)
    }
}

class Download(private val http: HttpClient) {
    suspend fun bytes(url: String, range: LongRange? = null): ByteArray {
        val r = http.get(url) { if (range != null) header(HttpHeaders.Range, "bytes=${range.first}-${range.last}") }
        check(r.status.isSuccess()) { "Сервер ответил ${r.status.value}" }
        val body = r.bodyAsBytes()
        // Сервер мог не понять Range и прислать файл целиком
        if (range != null && r.status.value == 200) return body.copyOfRange(range.first.toInt(), range.last.toInt() + 1)
        return body
    }
}
