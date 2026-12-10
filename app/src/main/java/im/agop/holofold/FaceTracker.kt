package im.agop.holofold

import android.hardware.camera2.CameraCharacteristics
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.tan

/** Front camera + ML Kit. Reports the point between the eyes in upright image pixels. */
class FaceTracker(private val activity: ComponentActivity, private val onSample: (Sample?) -> Unit) {

    /** cx, cy, ipdPx in upright image pixels; w, h image size; fx focal length in pixels. */
    class Sample(val cx: Float, val cy: Float, val ipdPx: Float, val w: Int, val h: Int, val fx: Float)

    private val exec = Executors.newSingleThreadExecutor()
    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setMinFaceSize(0.08f)
            .build()
    )
    @Volatile private var focalMm = 0f
    @Volatile private var sensorWmm = 0f
    private var provider: ProcessCameraProvider? = null

    @OptIn(ExperimentalCamera2Interop::class)
    fun start() {
        val fut = ProcessCameraProvider.getInstance(activity)
        fut.addListener({
            val p = fut.get(); provider = p
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(exec) { analyze(it) }
            p.unbindAll()
            val cam = p.bindToLifecycle(activity, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            runCatching {
                val ci = Camera2CameraInfo.from(cam.cameraInfo)
                focalMm = ci.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f
                sensorWmm = ci.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width ?: 0f
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    fun stop() {
        provider?.unbindAll()
        detector.close()
        exec.shutdown()
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyze(proxy: ImageProxy) {
        val img = proxy.image ?: run { proxy.close(); return }
        val rotDeg = proxy.imageInfo.rotationDegrees
        val upright = rotDeg % 180 == 0
        val uw = if (upright) proxy.width else proxy.height
        val uh = if (upright) proxy.height else proxy.width
        // focal length in pixels: from lens data if present, else assume ~78° horizontal FOV
        val fx = if (focalMm > 0f && sensorWmm > 0f) focalMm / sensorWmm * max(proxy.width, proxy.height)
                 else (max(uw, uh) / 2f) / tan(Math.toRadians(39.0)).toFloat()

        detector.process(InputImage.fromMediaImage(img, rotDeg))
            .addOnSuccessListener(exec) { faces ->
                val f = faces.maxByOrNull { it.boundingBox.width() }
                if (f == null) { onSample(null); return@addOnSuccessListener }
                // turning the head shrinks the eye distance in the image; undo that
                val yawFix = 1f / cos(Math.toRadians(abs(f.headEulerAngleY).coerceAtMost(50f).toDouble())).toFloat()
                val l = f.getLandmark(FaceLandmark.LEFT_EYE)?.position
                val r = f.getLandmark(FaceLandmark.RIGHT_EYE)?.position
                if (l != null && r != null) {
                    onSample(Sample((l.x + r.x) / 2f, (l.y + r.y) / 2f, hypot(l.x - r.x, l.y - r.y) * yawFix, uw, uh, fx))
                } else {
                    val b = f.boundingBox
                    onSample(Sample(b.exactCenterX(), b.top + b.height() * 0.38f, b.width() * 0.42f * yawFix, uw, uh, fx))
                }
            }
            .addOnFailureListener(exec) { onSample(null) }
            .addOnCompleteListener(exec) { proxy.close() }
    }
}
