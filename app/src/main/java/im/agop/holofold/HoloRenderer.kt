package im.agop.holofold

import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * World space, millimetres. Origin = hinge line at the centre of the screen.
 *   x → right, y → up from the floor half, z → toward the viewer.
 * Floor half lies in y=0 (z from 0 to floorLen). Wall half leans back by the hinge angle.
 * Each half is a window; we render it with a generalised off-axis projection (Kooima)
 * from the tracked eye position, so the picture lines up with the real corner.
 */
class HoloRenderer : GLSurfaceView.Renderer {
    // ---- written from UI / sensor / camera threads ----
    @Volatile var mmPerPxX = 0.06f
    @Volatile var mmPerPxY = 0.06f
    @Volatile var foldPx = -1f
    @Volatile var hingeSensor = Float.NaN
    @Volatile var manualHinge = false
    @Volatile var manualDeg = 115f
    @Volatile var mirror = false
    @Volatile var ipd = 63f
    @Volatile var camFromTop = 5f
    @Volatile var eyeMode = 0            // 0 between eyes, 1 left eye, 2 right eye
    @Volatile var autoSpin = true
    @Volatile var userScale = 1f
    @Volatile var modelIndex = 0          // Models.NAMES index; == NAMES.size → loaded .obj
    @Volatile var pendingObj: FloatArray? = null
    @Volatile var tracking = true
    @Volatile var depthScale = 1f        // user correction of the estimated eye distance
    @Volatile var fixedH = 240f          // eye height above the table, mm (tracking off)
    @Volatile var fixedD = 360f          // eye distance in front of the hinge, mm (tracking off)
    @Volatile var faceSeen = false
    @Volatile private var dragDeg = 0f
    @Volatile private var lastDrag = 0L
    @Volatile private var face: FaceTracker.Sample? = null
    @Volatile private var faceAt = 0L

    // ---- render thread ----
    private var w = 1
    private var h = 1
    private val eye = floatArrayOf(0f, 250f, 320f)
    private var hinge = 115f
    private var yaw = 25f
    private var fresh = false
    private var lastFold = 0f
    private var lastWall = 0f
    private var lastFloor = 0f
    private val t0 = SystemClock.uptimeMillis()
    private var lastFrame = t0

    private lateinit var lit: Program
    private lateinit var decal: Program
    private lateinit var dots: Program
    private var emptyVao = 0
    private lateinit var quad: Mesh
    private var models: List<Model> = emptyList()
    private var obj: Mesh? = null
    private var objData: FloatArray? = null

    private val vp = FloatArray(16)
    private val base = FloatArray(16)
    private val m = FloatArray(16)
    private val tmp = FloatArray(16)
    private val proj = FloatArray(16)
    private val rot = FloatArray(16)
    private val tr = FloatArray(16)


    // head in camera space, mm: x right in the frame, y down the frame, z along the optical axis.
    // Filtered once per camera frame. Distance comes from a few pixels of eye spacing and is far
    // noisier than the sideways position, so it is smoothed much harder (as duo-holo does).
    private val fx = OneEuro(1.0f, 0.03f)
    private val fy = OneEuro(1.0f, 0.03f)
    private val fz = OneEuro(0.3f, 0.005f)
    @Volatile private var head: FloatArray? = null
    private var sampleAt = 0L

    fun onFace(s: FaceTracker.Sample?) {
        if (s == null) return
        val now = SystemClock.uptimeMillis()
        val depth = s.fx * ipd / s.ipdPx * depthScale
        if (depth < 120f || depth > 1600f) return
        val dt = if (sampleAt == 0L || now - sampleAt > 700) 0f else (now - sampleAt) / 1000f
        if (dt == 0f) { fx.reset(Float.NaN); fy.reset(Float.NaN); fz.reset(Float.NaN) }
        sampleAt = now
        val x = fx.f((s.cx - s.w / 2f) / s.fx * depth, dt)
        val y = fy.f((s.cy - s.h / 2f) / s.fx * depth, dt)
        val z = fz.f(depth, dt)
        val lead = 0.05f                                   // look-ahead to offset camera + filter lag
        head = floatArrayOf(x + (fx.dx * lead).coerceIn(-30f, 30f), y + (fy.dx * lead).coerceIn(-30f, 30f), z)
        face = s; faceAt = now
    }

    fun drag(dxPx: Float) { dragDeg += dxPx * 0.35f; lastDrag = SystemClock.uptimeMillis() }

    fun status(): String {
        val src = when { manualHinge -> "ручной"; hingeSensor.isNaN() -> "нет датчика"; else -> "датчик" }
        return "Шарнир ${hinge.roundToInt()}° ($src)\n" +
            "Лицо: ${if (fresh) "есть" else "нет"} · до камеры ${head?.let { (it[2] / 10f).roundToInt() } ?: 0} см · глаз ${eye[0].roundToInt()}, ${eye[1].roundToInt()}, ${eye[2].roundToInt()} мм\n" +
            "Сгиб ${lastFold.roundToInt()} px · стена ${lastWall.roundToInt()} мм · пол ${lastFloor.roundToInt()} мм"
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        lit = Program(Shaders.VS, Shaders.FS_LIT)
        decal = Program(Shaders.VS, Shaders.FS_DECAL)
        dots = Program(Shaders.VS_FULL, Shaders.FS_DOTS)
        val a = IntArray(1); glGenVertexArrays(1, a, 0); emptyVao = a[0]
        quad = Mesh(Geo().apply {
            quad(V3(-1f, 0f, -1f), V3(1f, 0f, -1f), V3(1f, 0f, 1f), V3(-1f, 0f, 1f), V3(0f, 1f, 0f))
        }.toArray())
        models = Models.build()
        obj = objData?.let { Mesh(it) }
        glDisable(GL_CULL_FACE)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { w = width; h = height }

    override fun onDrawFrame(gl: GL10?) {
        val now = SystemClock.uptimeMillis()
        val t = (now - t0) / 1000f
        val dt = ((now - lastFrame) / 1000f).coerceIn(0f, 0.05f); lastFrame = now

        pendingObj?.let { data ->
            pendingObj = null
            obj?.delete(); obj = Mesh(data); objData = data
        }

        // hinge
        val target = when { manualHinge -> manualDeg; hingeSensor.isNaN() -> 90f; else -> hingeSensor }
        hinge += (target - hinge) * 0.2f
        val th = Math.toRadians(hinge.toDouble())
        val wallDir = V3(0f, sin(th).toFloat(), cos(th).toFloat())     // up along the wall half
        val wallN = V3(0f, -cos(th).toFloat(), sin(th).toFloat())      // wall normal, toward viewer

        // physical layout
        val fold = if (foldPx > 1f && foldPx < h - 1f) foldPx else h / 2f
        val wallLen = fold * mmPerPxY
        val floorLen = (h - fold) * mmPerPxY
        val halfW = w * mmPerPxX / 2f
        lastFold = fold; lastWall = wallLen; lastFloor = floorLen

        // eye from the front camera (sits near the top of the wall half)
        val f = face
        fresh = f != null && now - faceAt < 700
        val hd = head
        var tgt = if (f != null && fresh && hd != null) {
            val camPos = wallDir * (wallLen - camFromTop)
            val right = V3(if (mirror) 1f else -1f, 0f, 0f)            // camera looks at us, so its right is our left
            var p = camPos + right * hd[0] - wallDir * hd[1] + wallN * hd[2]
            when (eyeMode) { 1 -> p = p + V3(-ipd / 2f, 0f, 0f); 2 -> p = p + V3(ipd / 2f, 0f, 0f) }
            p
        } else V3(0f, fixedH, fixedD)
        if (!tracking) tgt = V3(0f, fixedH, fixedD)
        faceSeen = fresh
        val inFront = tgt.dot(wallN)
        if (inFront < 30f) tgt = tgt + wallN * (30f - inFront)
        if (tgt.y < 30f) tgt = V3(tgt.x, 30f, tgt.z)
        // camera frames arrive slower than we draw: glide between them
        val k = if (tracking && fresh) 0.35f else 0.06f
        eye[0] += (tgt.x - eye[0]) * k; eye[1] += (tgt.y - eye[1]) * k; eye[2] += (tgt.z - eye[2]) * k
        val pe = V3(eye[0], eye[1], eye[2])

        // spin
        if (autoSpin && now - lastDrag > 2500) yaw += dt * 25f
        yaw += dragDeg; dragDeg = 0f

        // 1) dot grid on the glass
        glViewport(0, 0, w, h)
        glDisable(GL_DEPTH_TEST); glDisable(GL_BLEND)
        dots.use()
        dots.f2("uRes", w.toFloat(), h.toFloat())
        dots.f("uFold", h - fold)
        dots.f("uSp", 4.8f / mmPerPxY)
        glBindVertexArray(emptyVao); glDrawArrays(GL_TRIANGLES, 0, 3)

        // 2) scene through each half
        glEnable(GL_DEPTH_TEST); glClear(GL_DEPTH_BUFFER_BIT)
        // stand close to the hinge and fill the wall: most of the object then lands on the wall half,
        // and only the feet fall on the floor, where anamorphic stretching is strongest
        val cz = floorLen * 0.22f
        fit = (wallLen * 0.68f / 62f).coerceIn(0.5f, 1.8f)
        val foldI = fold.roundToInt()

        offAxis(V3(-halfW, 0f, 0f), V3(halfW, 0f, 0f), V3(-halfW, 0f, 0f) + wallDir * wallLen, pe)
        glViewport(0, h - foldI, w, foldI)
        drawScene(t, cz, wallN, pe)

        offAxis(V3(-halfW, 0f, floorLen), V3(halfW, 0f, floorLen), V3(-halfW, 0f, 0f), pe)
        glViewport(0, 0, w, h - foldI)
        drawScene(t, cz, wallN, pe)
    }

    /** Kooima, "Generalized Perspective Projection": pa lower-left, pb lower-right, pc upper-left of the screen. */
    private fun offAxis(pa: V3, pb: V3, pc: V3, pe: V3) {
        val vr = (pb - pa).norm(); val vu = (pc - pa).norm(); val vn = vr.cross(vu).norm()
        val va = pa - pe; val vb = pb - pe; val vc = pc - pe
        val d = max(1f, -va.dot(vn))
        val n = 5f; val far = 5000f
        val l = vr.dot(va) * n / d; val r = vr.dot(vb) * n / d
        val b = vu.dot(va) * n / d; val tp = vu.dot(vc) * n / d
        Matrix.frustumM(proj, 0, l, r, b, tp, n, far)
        Matrix.setIdentityM(rot, 0)
        rot[0] = vr.x; rot[4] = vr.y; rot[8] = vr.z
        rot[1] = vu.x; rot[5] = vu.y; rot[9] = vu.z
        rot[2] = vn.x; rot[6] = vn.y; rot[10] = vn.z
        Matrix.setIdentityM(tr, 0); Matrix.translateM(tr, 0, -pe.x, -pe.y, -pe.z)
        Matrix.multiplyMM(tmp, 0, rot, 0, tr, 0)
        Matrix.multiplyMM(vp, 0, proj, 0, tmp, 0)
    }

    private var fit = 1f

    private fun drawScene(t: Float, cz: Float, wallN: V3, pe: V3) {
        val s = userScale * fit

        // floor decals: contact shadow + emitter ring
        glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA); glDepthMask(false)
        decal.use(); decal.mat("uVP", vp); decal.f("uTime", t); decal.v3("uWallN", wallN); decal.f2("uC", 0f, cz)
        for (mode in 0..2) {
            val r = if (mode == 0) 22f * s else if (mode == 1) 27f * s else 33f * s
            Matrix.setIdentityM(m, 0)
            Matrix.translateM(m, 0, 0f, 0.2f + mode * 0.1f, cz)
            Matrix.scaleM(m, 0, r * 1.2f, 1f, r * 1.2f)
            decal.mat("uM", m); decal.i("uMode", minOf(mode, 1)); decal.f("uR", r)
            quad.draw()
        }
        glDepthMask(true); glDisable(GL_BLEND)

        lit.use(); lit.mat("uVP", vp); lit.f("uTime", t); lit.v3("uEye", pe); lit.v3("uWallN", wallN)
        val o = obj
        val idx = modelIndex
        val useObj = idx >= models.size && o != null
        val mdl = if (useObj) null else models[idx.coerceIn(0, models.size - 1)]
        Matrix.setIdentityM(base, 0)
        Matrix.translateM(base, 0, 0f, (mdl?.lift?.invoke(t) ?: 0f) * s, cz)
        Matrix.rotateM(base, 0, yaw, 0f, 1f, 0f)
        Matrix.scaleM(base, 0, s, s, s)

        if (mdl == null) {
            lit.mat("uM", base); lit.f3("uColor", 0.45f, 0.82f, 1f); lit.f("uEmit", 0f); o?.draw()
            return
        }
        for (p in mdl.parts) {
            System.arraycopy(base, 0, m, 0, 16)
            val glow = mdl.anim(p.group, t, m)
            lit.mat("uM", m); lit.f3("uColor", p.r, p.g, p.b); lit.f("uEmit", (p.emit + glow).coerceAtMost(1f))
            p.mesh.draw()
        }
    }

}

/** One Euro filter (Casiez et al.): strong smoothing when still, low lag when moving. Units: mm. */
class OneEuro(private val minCut: Float = 0.6f, private val beta: Float = 0.02f, private val dCut: Float = 1f) {
    private var x = Float.NaN
    var dx = 0f; private set
    private fun a(cut: Float, dt: Float): Float { val r = 2f * Math.PI.toFloat() * cut * dt; return r / (r + 1f) }
    fun reset(v: Float) { x = v; dx = 0f }
    fun f(v: Float, dt0: Float): Float {
        val dt = if (dt0 > 0f) dt0 else 1f / 60f
        if (x.isNaN()) { x = v; return v }
        dx += (((v - x) / dt) - dx) * a(dCut, dt)
        x += (v - x) * a(minCut + beta * kotlin.math.abs(dx), dt)
        return x
    }
}
