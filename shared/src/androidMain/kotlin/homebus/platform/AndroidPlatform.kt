package homebus.platform

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.RecognizerIntent
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okio.Path
import okio.Path.Companion.toOkioPath

/** Android за интерфейсом [Platform]. Окно подключает сюда вопросы о разрешениях и голосовой ввод. */
class AndroidPlatform(private val context: Context) : Platform {
    /** Ставит окно, пока оно открыто. */
    var askPermission: (((Boolean) -> Unit) -> Unit)? = null
    var askSpeech: (((String) -> Unit) -> Unit)? = null

    override val files: Path = context.filesDir.toOkioPath() / "homebus"
    override val http = HttpClient(OkHttp) {
        install(HttpTimeout) { connectTimeoutMillis = 10_000; requestTimeoutMillis = 60_000; socketTimeoutMillis = 20_000 }
    }

    private fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    override val hasLocation get() = granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)
    override fun askLocation(onResult: (Boolean) -> Unit) { askPermission?.invoke(onResult) ?: onResult(hasLocation) }

    @SuppressLint("MissingPermission")
    override fun locations(): Flow<Fix> = callbackFlow {
        val manager = context.getSystemService(LocationManager::class.java)
        var best: Location? = null
        val listener = object : LocationListener {
            override fun onLocationChanged(l: Location) {
                // Грубая точка от вышек не должна сбивать свежую точную
                val b = best
                if (b != null && l.accuracy > b.accuracy * 2 && l.elapsedRealtimeNanos - b.elapsedRealtimeNanos < 15_000_000_000L) return
                best = l; trySend(l.toFix())
            }
            override fun onProviderDisabled(provider: String) {}
            override fun onProviderEnabled(provider: String) {}
            @Deprecated("старые Android")
            override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
        }
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER); add(LocationManager.NETWORK_PROVIDER)
        }.filter { it in manager.allProviders }
        providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 10 * 60_000 }.minByOrNull { it.accuracy }?.let { best = it; trySend(it.toFix()) }
        for (p in providers) runCatching { manager.requestLocationUpdates(p, 3_000L, 3f, listener, Looper.getMainLooper()) }
        awaitClose { manager.removeUpdates(listener) }
    }

    private fun Location.toFix() = Fix(homebus.core.LatLon(latitude, longitude), accuracy, if (hasBearing() && speed > 0.6f) bearing else null)

    private val speech = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    override val canListen by lazy { speech.resolveActivity(context.packageManager) != null }
    override fun listen(onText: (String) -> Unit) { askSpeech?.invoke(onText) }

    override fun buzz(kind: Buzz) {
        val v = context.getSystemService(Vibrator::class.java) ?: return
        val effect = when (kind) {
            Buzz.Tap -> VibrationEffect.createOneShot(18, 70)
            Buzz.Soon -> VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300), -1)
            Buzz.GetOff -> VibrationEffect.createWaveform(longArrayOf(0, 600, 200, 600, 200, 900), -1)
            Buzz.Lost -> VibrationEffect.createWaveform(longArrayOf(0, 120, 100, 120, 100, 120), -1)
        }
        runCatching { v.vibrate(effect) }
    }

    override fun unbrotli(bytes: ByteArray) = org.brotli.dec.BrotliInputStream(bytes.inputStream()).use { it.readBytes() }

    override fun showTrip(notice: TripNotice) = TripService.show(context, notice)
    override fun endTrip() = TripService.stop(context)
}
