package homebus.platform

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import homebus.core.LatLon
import homebus.ui.Frame
import homebus.ui.MapScene
import homebus.ui.MarkKind
import homebus.ui.fit
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private fun LatLon.geo() = org.maplibre.android.geometry.LatLng(lat, lon)
private fun LatLon.point() = Point.fromLngLat(lon, lat)

/** Карта MapLibre. Весь остальной код знает только [MapScene], поэтому библиотеку можно сменить, поправив один файл. */
@Composable
actual fun HomeMap(scene: MapScene, modifier: Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val current by rememberUpdatedState(scene)
    val view = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null); onStart(); onResume() }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    DisposableEffect(view) {
        view.getMapAsync { m ->
            m.uiSettings.apply { isCompassEnabled = false; isLogoEnabled = false; isAttributionEnabled = false; isTiltGesturesEnabled = false }
            m.setMinZoomPreference(7.0)
            (current.frame as? Frame.Center)?.let { m.cameraPosition = CameraPosition.Builder().target(it.pos.geo()).zoom(it.zoom).build() }
            m.addOnCameraIdleListener { m.cameraPosition.target?.let { current.onMoved(LatLon(it.latitude, it.longitude)) } }
            map = m
        }
        onDispose { view.onPause(); view.onStop(); view.onDestroy() }
    }
    AndroidView({ view }, modifier)

    LaunchedEffect(map, scene.dark) {
        map?.setStyle(Style.Builder().fromUri("asset://map/${if (scene.dark) "dark" else "light"}.json")) { s ->
            s.addSource(GeoJsonSource(LINES)); s.addSource(GeoJsonSource(MARKS)); s.addSource(GeoJsonSource(HERE)); s.addSource(GeoJsonSource(BUSES))
            val width = arrayOf(lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND), lineOpacity(get("opacity")))
            s.addLayer(LineLayer("route-halo", LINES).withProperties(*width, lineColor(get("halo")), lineWidth(11f)))
            s.addLayer(LineLayer("route", LINES).withProperties(*width, lineColor(get("color")), lineWidth(7f)))
            s.addImage("home", homeMark(density.density)); s.addImage("arrow", arrowMark(density.density))
            s.addLayer(CircleLayer("stops", MARKS).withProperties(circleRadius(get("size")), circleColor("#FFFFFF"), circleStrokeColor("#14213A"), circleStrokeWidth(3f)))
            s.addLayer(SymbolLayer("homes", MARKS).withProperties(iconImage(get("icon")), iconAllowOverlap(true), iconIgnorePlacement(true)))
            s.addLayer(CircleLayer("here-area", HERE).withProperties(circleRadius(24f), circleColor("#1779C9"), circleOpacity(.2f)))
            s.addLayer(SymbolLayer("here", HERE).withProperties(iconImage(get("icon")), iconRotate(get("course")),
                iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP), iconAllowOverlap(true), iconIgnorePlacement(true)))
            s.addLayer(SymbolLayer("buses", BUSES).withProperties(iconImage(get("icon")), iconAllowOverlap(true), iconIgnorePlacement(true)))
            s.addImage("dot", dotMark(density.density))
            style = s
        }
    }
    LaunchedEffect(style, scene.lines) {
        style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>(LINES)?.setGeoJson(FeatureCollection.fromFeatures(scene.lines.filter { it.points.size > 1 }.sortedBy { !it.faded }.map { l ->
            Feature.fromGeometry(LineString.fromLngLats(l.points.map { it.point() })).apply {
                addStringProperty("color", hex(l.color.toArgb())); addStringProperty("halo", hex(l.halo.toArgb())); addNumberProperty("opacity", if (l.faded) .35 else 1.0)
            }
        }))
    }
    LaunchedEffect(style, scene.marks) {
        style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>(MARKS)?.setGeoJson(FeatureCollection.fromFeatures(scene.marks.map { m ->
            Feature.fromGeometry(m.pos.point()).apply { addNumberProperty("size", if (m.kind == MarkKind.Home) 0 else 5); addStringProperty("icon", if (m.kind == MarkKind.Home) "home" else "") }
        }))
    }
    LaunchedEffect(style, scene.here, scene.course) {
        style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>(HERE)?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(scene.here?.let { p ->
            Feature.fromGeometry(p.point()).apply { addStringProperty("icon", if (scene.course != null) "arrow" else "dot"); addNumberProperty("course", scene.course ?: 0f) }
        })))
    }
    LaunchedEffect(style, scene.buses) {
        val s = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>(BUSES)?.setGeoJson(FeatureCollection.fromFeatures(scene.buses.map { b ->
            val id = "bus-${b.label}-${b.mode}"
            if (s.getImage(id) == null) s.addImage(id, busMark(density.density, b.label, b.colors.bg.toArgb(), b.colors.on.toArgb()))
            Feature.fromGeometry(b.pos.point()).apply { addStringProperty("icon", id) }
        }))
    }
    LaunchedEffect(map, scene.frame.id) {
        val m = map ?: return@LaunchedEffect
        // Ждём, пока карта получит размер: без него не посчитать масштаб
        while (view.width == 0) delay(16)
        val (l, t, r, b) = with(density) { listOf(scene.left, scene.top, scene.right, scene.bottom).map { it.toPx().toDouble() } }
        val camera = CameraPosition.Builder().tilt(0.0).padding(l, t, r, b)
        when (val f = scene.frame) {
            is Frame.Center -> camera.target(f.pos.geo()).zoom(f.zoom).bearing(f.bearing)
            is Frame.Fit -> fit(f.points, f.bearing, (view.width - l - r) / density.density, (view.height - t - b) / density.density)
                .let { camera.target(it.center.geo()).zoom(it.zoom).bearing(f.bearing) }
        }
        m.animateCamera(CameraUpdateFactory.newCameraPosition(camera.build()), 600)
    }
}

private const val LINES = "homebus-lines"
private const val MARKS = "homebus-marks"
private const val HERE = "homebus-here"
private const val BUSES = "homebus-buses"

private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)
private fun paint(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c }

private fun draw(dp: Int, d: Float, block: Canvas.(Float) -> Unit): Bitmap =
    Bitmap.createBitmap((dp * d).toInt(), (dp * d).toInt(), Bitmap.Config.ARGB_8888).also { Canvas(it).apply { scale(d, d); block(dp / 2f) } }

/** Жёлтый домик в конце пути — тот же, что на плитке «Домой». */
private fun homeMark(d: Float) = draw(46, d) { c ->
    drawCircle(c, c, 22f, paint(-1)); drawCircle(c, c, 19f, paint(0xFFFFCB3D.toInt()))
    val p = android.graphics.Path().apply { moveTo(c, 12f); lineTo(33f, 20.5f); lineTo(33f, 33f); lineTo(26f, 33f); lineTo(26f, 26f); lineTo(20f, 26f); lineTo(20f, 33f); lineTo(13f, 33f); lineTo(13f, 20.5f); close() }
    drawPath(p, paint(0xFF2A1F00.toInt()))
}
/** Живой автобус: плашка с номером в цвет шага, точка внизу — его место. */
private fun busMark(d: Float, label: String, bg: Int, on: Int): Bitmap {
    val text = paint(on).apply { textSize = 16f; typeface = android.graphics.Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    val w = text.measureText(label) + 24f; val h = 32f
    return Bitmap.createBitmap(((w + 4) * d).toInt(), ((h + 4) * d).toInt(), Bitmap.Config.ARGB_8888).also {
        Canvas(it).apply {
            scale(d, d)
            drawRoundRect(0f, 0f, w + 4, h + 4, 18f, 18f, paint(0xFF14213A.toInt()))
            drawRoundRect(2f, 2f, w + 2, h + 2, 16f, 16f, paint(bg))
            drawText(label, (w + 4) / 2, 23.5f, text)
        }
    }
}
private fun dotMark(d: Float) = draw(28, d) { c -> drawCircle(c, c, 13f, paint(-1)); drawCircle(c, c, 9f, paint(0xFF1779C9.toInt())) }
private fun arrowMark(d: Float) = draw(40, d) { c ->
    val tip = PointF(c, 4f)
    fun shape(k: Float) = android.graphics.Path().apply { moveTo(tip.x, tip.y + k); lineTo(33f - k, 33f - k * .6f); lineTo(c, 27f - k * .3f); lineTo(7f + k, 33f - k * .6f); close() }
    drawPath(shape(0f), paint(-1).apply { style = Paint.Style.FILL_AND_STROKE; strokeWidth = 4f; strokeJoin = Paint.Join.ROUND })
    drawPath(shape(1.5f), paint(0xFF1779C9.toInt()))
}

@Composable
actual fun BackButton(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

@Composable
actual fun LightStatusIcons(light: Boolean) {
    val view = LocalView.current
    LaunchedEffect(light) {
        val window = (view.context as? android.app.Activity)?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !light
    }
}
