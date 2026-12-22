package homebus.android

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import homebus.ui.HomeBusApp

/** Единственное окно. Всё остальное — в общем коде. */
class MainActivity : ComponentActivity() {
    private var onPermission: ((Boolean) -> Unit)? = null
    private var onSpeech: ((String) -> Unit)? = null

    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        onPermission?.invoke((application as HomeBusApplication).platform.hasLocation); onPermission = null
    }
    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { onSpeech?.invoke(it) }; onSpeech = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as HomeBusApplication
        app.platform.askPermission = { done ->
            onPermission = done
            permission.launch(buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }.toTypedArray())
        }
        app.platform.askSpeech = { done ->
            onSpeech = done
            runCatching {
                speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU"))
            }
        }
        setContent { HomeBusApp(app.model) }
    }

    override fun onStart() { super.onStart(); (application as HomeBusApplication).model.setVisible(true) }
    override fun onStop() { (application as HomeBusApplication).model.setVisible(false); super.onStop() }

    override fun onDestroy() {
        if (!isChangingConfigurations) (application as HomeBusApplication).platform.run { askPermission = null; askSpeech = null }
        super.onDestroy()
    }
}
