package homebus.android

import android.app.Application
import homebus.platform.AndroidPlatform
import homebus.state.AppModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Модель живёт дольше окна: поворот экрана или погашенный экран не прерывают поездку. */
class HomeBusApplication : Application() {
    val platform by lazy { AndroidPlatform(this) }
    val model by lazy { AppModel(platform, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)).also { it.start() } }
}
