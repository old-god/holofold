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
    @Volatile var showRobot = true
    @Volatile var pendingObj: FloatArray? = null
    @Volatile var tracking = true
    @Volatile var fixedH = 220f          // eye height above the table, mm (tracking off)
    @Volatile var fixedD = 300f          // eye distance in front of the hinge, mm (tracking off)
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
    private val flt = arrayOf(OneEuro(), OneEuro(), OneEuro())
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
    private val parts = ArrayList<Part>()
    private var obj: Mesh? = null
    private var objData: FloatArray? = null

    private val vp = FloatArray(16)
    private val base = FloatArray(16)
    private val m = FloatArray(16)
    private val tmp = FloatArray(16)
    private val proj = FloatArray(16)
    private val rot = FloatArray(16)
    private val tr = FloatArray(16)

    private class Part(val mesh: Mesh, val r: Float, val g: Float, val b: Float, val emit: Float, val group: Int)

    fun onFace(s: FaceTracker.Sample?) {
        if (s != null) { face = s; faceAt = SystemClock.uptimeMillis() }
    }

    fun drag(dxPx: Float) { dragDeg += dxPx * 0.35f; lastDrag = SystemClock.uptimeMillis() }

    fun status(): String {
        val src = when { manualHinge -> "ручной"; hingeSensor.isNaN() -> "нет датчика"; else -> "датчик" }
        return "Шарнир ${hinge.roundToInt()}° ($src)\n" +
            "Лицо: ${if (fresh) "есть" else "нет"} · глаз ${eye[0].roundToInt()}, ${eye[1].roundToInt()}, ${eye[2].roundToInt()} мм\n" +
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
        parts.clear(); buildRobot()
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
        var tgt = if (f != null && fresh) {
            val camPos = wallDir * (wallLen - camFromTop)
            val xn = (f.cx - f.w / 2f) / f.fx
            val yn = (f.cy - f.h / 2f) / f.fx
            val depth = (f.fx * ipd / f.ipdPx).coerceIn(150f, 800f)
            val right = V3(if (mirror) 1f else -1f, 0f, 0f)            // camera looks at us, so its right is our left
            var p = camPos + (wallN + right * xn - wallDir * yn) * depth
            when (eyeMode) { 1 -> p = p + V3(-ipd / 2f, 0f, 0f); 2 -> p = p + V3(ipd / 2f, 0f, 0f) }
            p
        } else V3(0f, fixedH, fixedD)
        if (!tracking) tgt = V3(0f, fixedH, fixedD)
        faceSeen = fresh
        val inFront = tgt.dot(wallN)
        if (inFront < 30f) tgt = tgt + wallN * (30f - inFront)
        if (tgt.y < 30f) tgt = V3(tgt.x, 30f, tgt.z)
        if (tracking && fresh) {
            eye[0] = flt[0].f(tgt.x, dt); eye[1] = flt[1].f(tgt.y, dt); eye[2] = flt[2].f(tgt.z, dt)
        } else {
            val k = 0.06f
            eye[0] += (tgt.x - eye[0]) * k; eye[1] += (tgt.y - eye[1]) * k; eye[2] += (tgt.z - eye[2]) * k
            flt[0].reset(eye[0]); flt[1].reset(eye[1]); flt[2].reset(eye[2])
        }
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
        dots.f("uSp", 7.5f / mmPerPxY)
        glBindVertexArray(emptyVao); glDrawArrays(GL_TRIANGLES, 0, 3)

        // 2) scene through each half
        glEnable(GL_DEPTH_TEST); glClear(GL_DEPTH_BUFFER_BIT)
        // stand close to the hinge and fill the wall: most of the object then lands on the wall half,
        // and only the feet fall on the floor, where anamorphic stretching is strongest
        val cz = minOf(floorLen * 0.3f, 24f)
        fit = (wallLen * 0.85f / 62f).coerceIn(0.5f, 1.8f)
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
        for (mode in 0..1) {
            val r = if (mode == 0) 22f * s else 28f * s
            Matrix.setIdentityM(m, 0)
            Matrix.translateM(m, 0, 0f, 0.2f + mode * 0.1f, cz)
            Matrix.scaleM(m, 0, r * 1.2f, 1f, r * 1.2f)
            decal.mat("uM", m); decal.i("uMode", mode); decal.f("uR", r)
            quad.draw()
        }
        glDepthMask(true); glDisable(GL_BLEND)

        lit.use(); lit.mat("uVP", vp); lit.f("uTime", t); lit.v3("uEye", pe); lit.v3("uWallN", wallN)
        val o = obj
        val robot = showRobot || o == null
        val bob = if (robot) (sin(t * 2f) + 1f) * 0.4f else 0f
        Matrix.setIdentityM(base, 0)
        Matrix.translateM(base, 0, 0f, bob, cz)
        Matrix.rotateM(base, 0, yaw, 0f, 1f, 0f)
        Matrix.scaleM(base, 0, s, s, s)

        if (!robot && o != null) {
            lit.mat("uM", base); lit.f3("uColor", 0.45f, 0.82f, 1f); lit.f("uEmit", 0f); o.draw()
            return
        }
        val headYaw = sin(t * 0.9f) * 20f
        val swing = sin(t * 2f) * 12f
        for (p in parts) {
            System.arraycopy(base, 0, m, 0, 16)
            when (p.group) {
                1 -> pivot(0f, 40.5f, 0f) { Matrix.rotateM(m, 0, headYaw, 0f, 1f, 0f) }
                2 -> pivot(-17f, 27.5f, 0f) { Matrix.rotateM(m, 0, swing, 1f, 0f, 0f) }
                3 -> pivot(17f, 27.5f, 0f) { Matrix.rotateM(m, 0, -swing, 1f, 0f, 0f) }
            }
            lit.mat("uM", m); lit.f3("uColor", p.r, p.g, p.b); lit.f("uEmit", p.emit)
            p.mesh.draw()
        }
    }

    private inline fun pivot(x: Float, y: Float, z: Float, f: () -> Unit) {
        Matrix.translateM(m, 0, x, y, z); f(); Matrix.translateM(m, 0, -x, -y, -z)
    }

    private fun part(group: Int, rgb: Int, emit: Float, build: Geo.() -> Unit) {
        val g = Geo().apply(build)
        parts += Part(Mesh(g.toArray()), (rgb shr 16 and 255) / 255f, (rgb shr 8 and 255) / 255f, (rgb and 255) / 255f, emit, group)
    }

    /** Original boxy droid, ~60 mm tall. Groups: 0 body, 1 head, 2/3 arms. */
    private fun buildRobot() {
        val u = 50f
        fun Geo.b(x: Float, y: Float, z: Float, bw: Float, bh: Float, bd: Float) = box(x * u, y * u, z * u, bw * u, bh * u, bd * u)
        part(0, 0x5a6f80, 0f) {
            b(-.15f, 0f, .03f, .2f, .06f, .28f); b(.15f, 0f, .03f, .2f, .06f, .28f)
            b(-.15f, .06f, 0f, .13f, .16f, .16f); b(.15f, .06f, 0f, .13f, .16f, .16f)
            cylinder(0f, .6f * u, 0f, .06f * u, .05f * u)
        }
        part(0, 0x2fb8e6, 0f) { b(0f, .22f, 0f, .56f, .38f, .38f) }
        part(0, 0xff8a2a, .5f) { b(0f, .32f, .19f, .3f, .15f, .025f) }
        part(1, 0x58cff2, 0f) { b(0f, .65f, 0f, .52f, .32f, .42f) }
        part(1, 0x0b1430, 0f) { b(0f, .73f, .21f, .4f, .13f, .025f) }
        part(1, 0x7ff6ff, 1f) { sphere(-.09f * u, .785f * u, .225f * u, .035f * u); sphere(.09f * u, .785f * u, .225f * u, .035f * u) }
        part(1, 0x8aa0b0, 0f) { cylinder(.14f * u, .97f * u, 0f, .015f * u, .14f * u) }
        part(1, 0xff8a2a, .8f) { sphere(.14f * u, 1.15f * u, 0f, .04f * u) }
        part(2, 0x2aa6d4, 0f) { b(-.34f, .28f, 0f, .1f, .28f, .13f); sphere(-.34f * u, .26f * u, 0f, .065f * u) }
        part(3, 0x2aa6d4, 0f) { b(.34f, .28f, 0f, .1f, .28f, .13f); sphere(.34f * u, .26f * u, 0f, .065f * u) }
    }
}

/** One Euro filter (Casiez et al.): strong smoothing when still, low lag when moving. Units: mm. */
class OneEuro(private val minCut: Float = 0.6f, private val beta: Float = 0.02f, private val dCut: Float = 1f) {
    private var x = Float.NaN
    private var dx = 0f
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
