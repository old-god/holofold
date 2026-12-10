package im.agop.holofold

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.launch
import kotlin.concurrent.thread

class MainActivity : ComponentActivity(), SensorEventListener {

    private val renderer = HoloRenderer()
    private lateinit var glView: GLSurfaceView
    private lateinit var panel: View
    private lateinit var status: TextView
    private lateinit var faceDot: View
    private var tracker: FaceTracker? = null
    private lateinit var sensors: SensorManager
    private var hinge: Sensor? = null
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("holo", MODE_PRIVATE) }
    private var lastObj: Uri? = null
    private var zUp = false
    private var hasObj = false
    private var modelBtn: Button? = null
    private lateinit var nameTag: TextView

    private fun modelName() = Models.NAMES.getOrNull(renderer.modelIndex) ?: "своя .obj"

    private fun nextModel(dir: Int) {
        val n = Models.NAMES.size + if (hasObj) 1 else 0
        renderer.modelIndex = ((renderer.modelIndex + dir) % n + n) % n
        modelBtn?.text = "Модель: " + modelName()
        nameTag.text = modelName(); nameTag.alpha = 1f
        nameTag.animate().alpha(0f).setStartDelay(1200).setDuration(600).start()
    }

    private val camPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startTracker() else toast("Без камеры глаз фиксирован — эффект только из одной точки")
    }
    private val openObj = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { lastObj = uri; loadObj(uri) }
    }

    private val statusLoop = object : Runnable {
        override fun run() {
            status.text = renderer.status()
            faceDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (!renderer.tracking) 0x80808080.toInt() else if (renderer.faceSeen) 0xFF3DDC84.toInt() else 0xFFFF5252.toInt())
            }
            ui.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val dm = resources.displayMetrics
        renderer.mmPerPxX = 25.4f / dm.xdpi
        renderer.mmPerPxY = 25.4f / dm.ydpi
        renderer.mirror = prefs.getBoolean("mirror", false)
        renderer.ipd = prefs.getFloat("ipd", 63f)
        renderer.depthScale = prefs.getFloat("depth", 1f)
        renderer.camFromTop = prefs.getFloat("cam", 5f)

        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 24, 0)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        val root = FrameLayout(this)
        root.addView(glView, FrameLayout.LayoutParams(-1, -1))
        panel = buildPanel()
        root.addView(panel, FrameLayout.LayoutParams(-2, (dm.heightPixels * 0.45f).toInt(), Gravity.TOP or Gravity.START).apply {
            setMargins(24, 90, 24, 0)
        })
        nameTag = TextView(this).apply {
            setTextColor(0xFFCFE9FF.toInt()); textSize = 16f; alpha = 0f; setShadowLayer(8f, 0f, 0f, 0xFF000000.toInt())
        }
        root.addView(nameTag, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = 60 })
        faceDot = View(this)
        root.addView(faceDot, FrameLayout.LayoutParams(24, 24, Gravity.TOP or Gravity.END).apply { setMargins(0, 60, 48, 0) })
        setContentView(root)
        WindowCompat.getInsetsController(window, root).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        setupGestures()

        sensors = getSystemService(SensorManager::class.java)
        hinge = sensors.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE)

        // exact hinge position on screen from Jetpack WindowManager
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WindowInfoTracker.getOrCreate(this@MainActivity).windowLayoutInfo(this@MainActivity).collect { info ->
                    val f = info.displayFeatures.filterIsInstance<FoldingFeature>()
                        .firstOrNull { it.orientation == FoldingFeature.Orientation.HORIZONTAL }
                    val loc = IntArray(2); glView.getLocationInWindow(loc)
                    renderer.foldPx = f?.let { it.bounds.exactCenterY() - loc[1] } ?: -1f
                }
            }
        }

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startTracker()
        else camPerm.launch(Manifest.permission.CAMERA)
    }

    private fun startTracker() {
        if (tracker != null) return
        tracker = FaceTracker(this) { renderer.onFace(it) }.also { it.start() }
    }

    private fun setupGestures() {
        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                renderer.drag(-dx); return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (kotlin.math.abs(vy) > kotlin.math.abs(vx) * 1.5f && kotlin.math.abs(vy) > 1200f) { nextModel(if (vy < 0) 1 else -1); return true }
                return false
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                return true
            }
        })
        val sd = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                renderer.userScale = (renderer.userScale * d.scaleFactor).coerceIn(0.4f, 2.2f); return true
            }
        })
        glView.setOnTouchListener { _, e -> sd.onTouchEvent(e); if (!sd.isInProgress) gd.onTouchEvent(e); true }
    }

    private fun buildPanel(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 24)
            background = GradientDrawable().apply {
                setColor(0xE0081020.toInt()); cornerRadius = 36f; setStroke(2, 0x664FD8FF)
            }
        }
        status = TextView(this).apply { setTextColor(0xFFCFE9FF.toInt()); textSize = 11f; typeface = Typeface.MONOSPACE }
        box.addView(status)

        fun btn(label: () -> String, act: () -> Unit) = Button(this).apply {
            text = label(); isAllCaps = false; textSize = 13f
            setOnClickListener { act(); text = label() }
            box.addView(this)
        }
        fun seek(label: (Int) -> String, min: Int, max: Int, value: Int, change: (Int) -> Unit) {
            val tv = TextView(this).apply { setTextColor(0xFFCFE9FF.toInt()); textSize = 12f; text = label(value) }
            box.addView(tv)
            box.addView(SeekBar(this).apply {
                this.min = min; this.max = max; progress = value
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { tv.text = label(p); change(p) }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            })
        }

        btn({ "Трекинг лица: " + if (renderer.tracking) "вкл" else "выкл (фикс. точка)" }) { renderer.tracking = !renderer.tracking }
        seek({ "Фикс. глаз — высота: $it мм" }, 80, 500, renderer.fixedH.toInt()) { renderer.fixedH = it.toFloat() }
        seek({ "Фикс. глаз — расстояние: $it мм" }, 120, 600, renderer.fixedD.toInt()) { renderer.fixedD = it.toFloat() }
        btn({ "Зеркало X: " + if (renderer.mirror) "вкл" else "выкл" }) {
            renderer.mirror = !renderer.mirror; prefs.edit().putBoolean("mirror", renderer.mirror).apply()
        }
        btn({ "Глаз: " + arrayOf("между глаз", "левый", "правый")[renderer.eyeMode] }) { renderer.eyeMode = (renderer.eyeMode + 1) % 3 }
        btn({ "Вращение: " + if (renderer.autoSpin) "авто" else "стоп" }) { renderer.autoSpin = !renderer.autoSpin }
        btn({ "Открыть .obj" }) { openObj.launch(arrayOf("*/*")) }
        modelBtn = btn({ "Модель: " + modelName() }) { nextModel(1) }
        btn({ "Модель Z-up: " + if (zUp) "да" else "нет" }) { zUp = !zUp; lastObj?.let { loadObj(it) } }
        btn({ "Угол: " + if (renderer.manualHinge) "ручной" else "датчик" }) { renderer.manualHinge = !renderer.manualHinge }
        seek({ "Ручной угол: $it°" }, 80, 180, renderer.manualDeg.toInt()) { renderer.manualDeg = it.toFloat() }
        seek({ "Коррекция расстояния: $it%" }, 60, 160, (renderer.depthScale * 100).toInt()) {
            renderer.depthScale = it / 100f; prefs.edit().putFloat("depth", renderer.depthScale).apply()
        }
        seek({ "Межзрачковое: $it мм" }, 50, 75, renderer.ipd.toInt()) {
            renderer.ipd = it.toFloat(); prefs.edit().putFloat("ipd", renderer.ipd).apply()
        }
        seek({ "Камера от верха экрана: $it мм" }, 0, 20, renderer.camFromTop.toInt()) {
            renderer.camFromTop = it.toFloat(); prefs.edit().putFloat("cam", renderer.camFromTop).apply()
        }

        return ScrollView(this).apply { addView(box); visibility = View.GONE }
    }

    private fun loadObj(uri: Uri) {
        thread {
            try {
                val data = contentResolver.openInputStream(uri)!!.use { ObjLoader.load(it, zUp) }
                renderer.pendingObj = data
                renderer.modelIndex = Models.NAMES.size; hasObj = true
                runOnUiThread { toast("Модель загружена: ${data.size / 18} треугольников") }
            } catch (e: Exception) {
                runOnUiThread { toast("Не удалось прочитать OBJ: ${e.message}") }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    override fun onResume() {
        super.onResume()
        glView.onResume()
        hinge?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        ui.post(statusLoop)
    }

    override fun onPause() {
        super.onPause()
        glView.onPause()
        sensors.unregisterListener(this)
        ui.removeCallbacks(statusLoop)
    }

    override fun onDestroy() {
        super.onDestroy()
        tracker?.stop()
    }

    override fun onSensorChanged(e: SensorEvent) { renderer.hingeSensor = e.values[0] }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}
