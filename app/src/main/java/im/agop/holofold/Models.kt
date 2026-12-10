package im.agop.holofold

import android.opengl.Matrix
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

class Part(val mesh: Mesh, val r: Float, val g: Float, val b: Float, val emit: Float, val group: Int)

/** anim(group, t, m) may transform m (model matrix, mm) and returns extra glow for that group. */
class Model(val name: String, val parts: List<Part>, val lift: (Float) -> Float, val anim: (Int, Float, FloatArray) -> Float)

private fun rotAt(m: FloatArray, x: Float, y: Float, z: Float, deg: Float, ax: Float, ay: Float, az: Float) {
    Matrix.translateM(m, 0, x, y, z); Matrix.rotateM(m, 0, deg, ax, ay, az); Matrix.translateM(m, 0, -x, -y, -z)
}

// ---------- extra primitives ----------

private fun rot(v: V3, rx: Float, ry: Float, rz: Float): V3 {
    var p = v
    if (rx != 0f) { val a = Math.toRadians(rx.toDouble()); val c = cos(a).toFloat(); val s = sin(a).toFloat(); p = V3(p.x, p.y * c - p.z * s, p.y * s + p.z * c) }
    if (ry != 0f) { val a = Math.toRadians(ry.toDouble()); val c = cos(a).toFloat(); val s = sin(a).toFloat(); p = V3(p.x * c + p.z * s, p.y, -p.x * s + p.z * c) }
    if (rz != 0f) { val a = Math.toRadians(rz.toDouble()); val c = cos(a).toFloat(); val s = sin(a).toFloat(); p = V3(p.x * c - p.y * s, p.x * s + p.y * c, p.z) }
    return p
}

/** Build at the origin, then rotate (X, then Y, then Z) and move to (ox, oy, oz). */
fun Geo.at(ox: Float, oy: Float, oz: Float, rx: Float = 0f, ry: Float = 0f, rz: Float = 0f,
           sx: Float = 1f, sy: Float = 1f, sz: Float = 1f, block: Geo.() -> Unit) {
    val sub = Geo().apply(block).toArray()
    var i = 0
    while (i < sub.size) {
        val p = rot(V3(sub[i] * sx, sub[i + 1] * sy, sub[i + 2] * sz), rx, ry, rz)
        val n = rot(V3(sub[i + 3] / sx, sub[i + 4] / sy, sub[i + 5] / sz).norm(), rx, ry, rz)
        vtx(V3(p.x + ox, p.y + oy, p.z + oz), n)
        i += 6
    }
}

/** Surface of revolution around the Y axis. Profile = (radius, y) pairs. */
fun Geo.lathe(profile: List<Pair<Float, Float>>, seg: Int = 24, flat: Boolean = false) {
    for (k in 0 until profile.size - 1) {
        val (r0, y0) = profile[k]; val (r1, y1) = profile[k + 1]
        val dr = r1 - r0; val dy = y1 - y0
        val nl = max(1e-6f, kotlin.math.sqrt(dr * dr + dy * dy))
        val nr = dy / nl; val ny = -dr / nl
        for (j in 0 until seg) {
            val a0 = 2 * PI * j / seg; val a1 = 2 * PI * (j + 1) / seg
            val c0 = cos(a0).toFloat(); val s0 = sin(a0).toFloat(); val c1 = cos(a1).toFloat(); val s1 = sin(a1).toFloat()
            val p00 = V3(r0 * c0, y0, r0 * s0); val p01 = V3(r0 * c1, y0, r0 * s1)
            val p10 = V3(r1 * c0, y1, r1 * s0); val p11 = V3(r1 * c1, y1, r1 * s1)
            if (flat) {
                val n = (p01 - p00).cross(p10 - p00).let { if (it.len() < 1e-6f) (p11 - p00).cross(p10 - p01) else it }.norm()
                tri(p00, p01, p11, n); tri(p00, p11, p10, n)
            } else {
                val n0 = V3(nr * c0, ny, nr * s0); val n1 = V3(nr * c1, ny, nr * s1)
                vtx(p00, n0); vtx(p01, n1); vtx(p11, n1); vtx(p00, n0); vtx(p11, n1); vtx(p10, n0)
            }
        }
    }
}

fun Geo.cone(r: Float, h: Float, seg: Int = 24) = lathe(listOf(0f to 0f, r to 0f, 0f to h), seg)

fun Geo.ellipsoid(cx: Float, cy: Float, cz: Float, rx: Float, ry: Float, rz: Float, seg: Int = 16) {
    fun u(i: Int, j: Int): V3 {
        val th = PI * i / seg; val ph = 2 * PI * j / (seg * 2)
        return V3((sin(th) * cos(ph)).toFloat(), cos(th).toFloat(), (sin(th) * sin(ph)).toFloat())
    }
    fun p(q: V3) = V3(cx + q.x * rx, cy + q.y * ry, cz + q.z * rz)
    fun n(q: V3) = V3(q.x / rx, q.y / ry, q.z / rz).norm()
    for (i in 0 until seg) for (j in 0 until seg * 2) {
        val a = u(i, j); val b = u(i + 1, j); val c = u(i + 1, j + 1); val d = u(i, j + 1)
        vtx(p(a), n(a)); vtx(p(b), n(b)); vtx(p(c), n(c)); vtx(p(a), n(a)); vtx(p(c), n(c)); vtx(p(d), n(d))
    }
}

/** Gable roof: ridge along X. */
fun Geo.roof(cx: Float, y0: Float, cz: Float, w: Float, d: Float, h: Float) {
    val x0 = cx - w / 2; val x1 = cx + w / 2; val z0 = cz - d / 2; val z1 = cz + d / 2; val yt = y0 + h
    val nf = V3(0f, d / 2, h).norm(); val nb = V3(0f, d / 2, -h).norm()
    quad(V3(x0, y0, z1), V3(x1, y0, z1), V3(x1, yt, cz), V3(x0, yt, cz), nf)
    quad(V3(x1, y0, z0), V3(x0, y0, z0), V3(x0, yt, cz), V3(x1, yt, cz), nb)
    tri(V3(x1, y0, z1), V3(x1, y0, z0), V3(x1, yt, cz), V3(1f, 0f, 0f))
    tri(V3(x0, y0, z0), V3(x0, y0, z1), V3(x0, yt, cz), V3(-1f, 0f, 0f))
    quad(V3(x0, y0, z0), V3(x1, y0, z0), V3(x1, y0, z1), V3(x0, y0, z1), V3(0f, -1f, 0f))
}

// ---------- catalogue ----------

object Models {
    val NAMES = listOf("Парень", "Девушка", "Бегунья", "Диджей", "Робот", "Ракета", "Ёлка", "Гриб", "Пингвин", "Кристалл", "Домик", "Планета")

    fun build(): List<Model> = listOf(
        human("Парень", Look(skin = 0xf2c9a5, hair = 0x3a2a1e, top = 0x2f7fd6, bottom = 0x2c3550, shoes = 0xf2f2f2, hairStyle = 0)) { t, p ->
            p.squat(0.4f + 0.4f * sin(t * 1.6f))
            p.rSz = 150f; p.rEz = -25f + 22f * sin(t * 7f)
            p.lSz = -8f; p.lEx = -10f
            p.headTilt = 5f * sin(t * 1.6f); p.headYaw = 10f * sin(t * 0.7f)
        },
        human("Девушка", Look(skin = 0xf6d3b8, hair = 0x8a3b2a, top = 0xff5d8f, bottom = 0xff5d8f, shoes = 0xffffff, hairStyle = 1, skirt = true, blush = true)) { t, p ->
            val w = t * 4.2f
            p.squat(1.3f * (0.5f + 0.5f * sin(w * 2f)))
            p.sway = 7f * sin(w); p.twist = 16f * sin(w)
            p.lSz = -(75f + 55f * sin(w)); p.rSz = 75f - 55f * sin(w)
            p.lEz = -35f; p.rEz = 35f
            p.headTilt = -8f * sin(w); p.headYaw = 12f * sin(w * 0.5f)
        },
        human("Бегунья", Look(skin = 0xb9825a, hair = 0x16110e, top = 0x34d399, bottom = 0x1f2937, shoes = 0xff8a2a, hairStyle = 2, shorts = true)) { t, p ->
            val w = t * 8f
            p.lHip = -38f * sin(w); p.rHip = 38f * sin(w)
            p.lKnee = 20f + 45f * max(0f, cos(w)); p.rKnee = 20f + 45f * max(0f, -cos(w))
            p.lSx = 40f * sin(w); p.rSx = -40f * sin(w)
            p.lEx = -80f; p.rEx = -80f
            p.lift = 1.2f * kotlin.math.abs(sin(w)); p.lean = 8f
            p.twist = 8f * sin(w); p.headTilt = 0f
        },
        human("Диджей", Look(skin = 0x8d5a3b, hair = 0x101014, top = 0x7f5cff, bottom = 0x15161c, shoes = 0xfff06a, hairStyle = 3, glasses = true)) { t, p ->
            val w = t * 4.6f
            p.squat(1.0f * (0.5f + 0.5f * sin(w * 2f)))
            p.rSz = 165f; p.rEz = 10f * sin(w * 2f); p.rSx = -10f
            p.lSx = -55f; p.lEx = -50f + 15f * sin(w * 2f); p.lSz = -10f
            p.headTilt = 6f * sin(w); p.headNod = 10f * (0.5f + 0.5f * sin(w * 2f))
            p.sway = 3f * sin(w)
        },
        robot(), rocket(), tree(), mushroom(), penguin(), crystal(), house(), planet())

    // ---------- people ----------

    class Look(
        val skin: Int, val hair: Int, val top: Int, val bottom: Int, val shoes: Int,
        /** 0 short, 1 long, 2 ponytail, 3 flat-top */
        val hairStyle: Int, val skirt: Boolean = false, val shorts: Boolean = false,
        val blush: Boolean = false, val glasses: Boolean = false
    )

    /** Joint angles in degrees. Rest pose: standing, arms down, facing +z. */
    class Pose {
        var drop = 0f; var lift = 0f; var lean = 0f; var sway = 0f; var twist = 0f
        var headYaw = 0f; var headTilt = 0f; var headNod = 0f
        var lSx = 0f; var lSz = 0f; var lEx = 0f; var lEz = 0f
        var rSx = 0f; var rSz = 0f; var rEx = 0f; var rEz = 0f
        var lHip = 0f; var lKnee = 0f; var rHip = 0f; var rKnee = 0f
        /** Bend both knees so the pelvis drops by d mm while the feet stay planted. */
        fun squat(d: Float) {
            val a = Math.toDegrees(kotlin.math.acos((1f - d / 22f).coerceIn(-1f, 1f)).toDouble()).toFloat()
            drop = d; lHip -= a; rHip -= a; lKnee += 2 * a; rKnee += 2 * a
        }
    }

    private const val HIP_Y = 24f; private const val KNEE_Y = 13f; private const val LEG_X = 4.3f
    private const val SH_X = 8.6f; private const val SH_Y = 39f; private const val EL_Y = 30.5f; private const val NECK_Y = 44f

    private fun Geo.limb(x: Float, yTop: Float, len: Float, r: Float) {
        cylinder(x, yTop - len, 0f, r, len, 14); sphere(x, yTop, 0f, r, 10); sphere(x, yTop - len, 0f, r, 10)
    }

    // groups: 0 torso, 1 head, 2/3 left arm upper/lower, 4/5 right arm, 6/7 left leg upper/lower, 8/9 right leg
    private fun human(name: String, k: Look, pose: (Float, Pose) -> Unit) = model(name, { 0f }, { g, t, m ->
        val p = Pose(); pose(t, p)
        Matrix.translateM(m, 0, 0f, p.lift - p.drop, 0f)
        rotAt(m, 0f, HIP_Y, 0f, p.lean, 1f, 0f, 0f)
        if (g <= 5) { rotAt(m, 0f, HIP_Y, 0f, p.twist, 0f, 1f, 0f); rotAt(m, 0f, HIP_Y, 0f, p.sway, 0f, 0f, 1f) }
        fun arm(sx: Float, ax: Float, az: Float, ex: Float, ez: Float, lower: Boolean) {
            rotAt(m, sx, SH_Y, 0f, ax, 1f, 0f, 0f); rotAt(m, sx, SH_Y, 0f, az, 0f, 0f, 1f)
            if (lower) { rotAt(m, sx, EL_Y, 0f, ex, 1f, 0f, 0f); rotAt(m, sx, EL_Y, 0f, ez, 0f, 0f, 1f) }
        }
        fun leg(x: Float, hip: Float, knee: Float, lower: Boolean) {
            rotAt(m, x, HIP_Y, 0f, hip, 1f, 0f, 0f)
            if (lower) rotAt(m, x, KNEE_Y, 0f, knee, 1f, 0f, 0f)
        }
        when (g) {
            1 -> { rotAt(m, 0f, NECK_Y, 0f, p.headYaw, 0f, 1f, 0f); rotAt(m, 0f, NECK_Y, 0f, p.headTilt, 0f, 0f, 1f); rotAt(m, 0f, NECK_Y, 0f, p.headNod, 1f, 0f, 0f) }
            2, 3 -> arm(-SH_X, p.lSx, p.lSz, p.lEx, p.lEz, g == 3)
            4, 5 -> arm(SH_X, p.rSx, p.rSz, p.rEx, p.rEz, g == 5)
            6, 7 -> leg(-LEG_X, p.lHip, p.lKnee, g == 7)
            8, 9 -> leg(LEG_X, p.rHip, p.rKnee, g == 9)
        }
        0f
    }) {
        val legSkin = k.skirt || k.shorts
        // torso
        part(0, k.top) {
            at(0f, 0f, 0f, sz = 0.72f) { lathe(listOf(0f to 23f, 6.6f to 23f, 7f to 27f, 6.2f to 32f, 7.8f to 38f, 6.4f to 41.2f, 2.6f to 42.6f, 0f to 42.6f), 24) }
        }
        part(0, k.bottom) {
            if (k.skirt) at(0f, 0f, 0f, sz = 0.85f) { lathe(listOf(6.4f to 28.5f, 11.5f to 18.5f, 10.8f to 18f, 0f to 20f), 28) }
            else at(0f, 0f, 0f, sz = 0.74f) { lathe(listOf(0f to 21f, 6.2f to 21.5f, 7.2f to 24f, 7f to 27.5f, 0f to 27.5f), 24) }
        }
        part(0, k.skin) { cylinder(0f, 41.5f, 0f, 2.3f, 4f, 12) }
        // head
        part(1, k.skin) {
            sphere(0f, 51.5f, 0f, 8.6f, 22)
            ellipsoid(-8.4f, 51f, 0f, 1.2f, 2f, 1.5f, 8); ellipsoid(8.4f, 51f, 0f, 1.2f, 2f, 1.5f, 8)
            ellipsoid(0f, 50f, 8.4f, 0.9f, 0.8f, 0.9f, 8)
        }
        part(1, 0x1a1a22) { ellipsoid(-3.1f, 52f, 7.75f, 1.05f, 1.6f, 0.7f, 10); ellipsoid(3.1f, 52f, 7.75f, 1.05f, 1.6f, 0.7f, 10) }
        part(1, 0xffffff, .6f) { sphere(-2.75f, 52.6f, 8.35f, 0.4f, 6); sphere(3.45f, 52.6f, 8.35f, 0.4f, 6) }
        part(1, 0xb5484f) { ellipsoid(0f, 47.4f, 7.55f, 1.9f, 0.55f, 0.6f, 8) }
        if (k.blush) part(1, 0xff9aa8) { ellipsoid(-5.2f, 49.4f, 6.3f, 1.5f, 0.9f, 0.5f, 8); ellipsoid(5.2f, 49.4f, 6.3f, 1.5f, 0.9f, 0.5f, 8) }
        if (k.glasses) part(1, 0x101014) {
            box(-3.2f, 50.6f, 8.3f, 4.6f, 2.8f, 0.8f); box(3.2f, 50.6f, 8.3f, 4.6f, 2.8f, 0.8f); box(0f, 51.8f, 8.3f, 2f, 0.6f, 0.6f)
            box(-7.2f, 51.7f, 4f, 0.6f, 0.6f, 8.6f); box(7.2f, 51.7f, 4f, 0.6f, 0.6f, 8.6f)
        }
        part(1, k.hair) {
            // dome over the top and back of the head; the face stays open
            at(0f, 51.5f, 0f) { lathe((0..8).map { i -> val a = PI / 2 * i / 8; (cos(a) * 9.1).toFloat() to (sin(a) * 9.1 + 1.2).toFloat() }, 26) }
            ellipsoid(0f, 50f, -2.6f, 8.9f, 7.6f, 7.2f, 16)
            when (k.hairStyle) {
                0 -> at(0f, 58f, 5.2f, rx = 18f) { ellipsoid(0f, 0f, 0f, 7.6f, 2.4f, 4.2f, 12) }
                1 -> {
                    at(0f, 57.6f, 5.4f, rx = 20f) { ellipsoid(0f, 0f, 0f, 8f, 2.6f, 4f, 12) }
                    ellipsoid(0f, 40f, -5.2f, 7.6f, 12.5f, 3.4f, 14)
                    ellipsoid(-8f, 46f, -0.5f, 2.2f, 8.5f, 4f, 10); ellipsoid(8f, 46f, -0.5f, 2.2f, 8.5f, 4f, 10)
                }
                2 -> {
                    at(0f, 58f, 5f, rx = 16f) { ellipsoid(0f, 0f, 0f, 7.6f, 2.2f, 4f, 12) }
                    sphere(0f, 58f, -8.5f, 2.6f, 10)
                    at(0f, 57f, -9.5f, rx = 35f) { ellipsoid(0f, -7f, 0f, 2.6f, 8f, 2.4f, 10) }
                }
                else -> at(0f, 58.6f, 0f) { lathe(listOf(8.6f to 0f, 8.9f to 3f, 8f to 5.5f, 0f to 5.5f), 22) }
            }
        }
        // arms
        for ((gU, sx) in listOf(2 to -SH_X, 4 to SH_X)) {
            part(gU, k.top) { limb(sx, SH_Y, SH_Y - EL_Y, 2.5f) }
            part(gU + 1, k.skin) { limb(sx, EL_Y, 8f, 2.1f); sphere(sx, EL_Y - 9.4f, 0f, 2.5f, 10) }
        }
        // legs
        for ((gU, lx) in listOf(6 to -LEG_X, 8 to LEG_X)) {
            part(gU, if (k.skirt) k.skin else k.bottom) { limb(lx, HIP_Y, HIP_Y - KNEE_Y, if (k.skirt) 2.9f else 3.3f) }
            part(gU + 1, if (legSkin) k.skin else k.bottom) { limb(lx, KNEE_Y, 9.5f, if (legSkin) 2.6f else 3f) }
            part(gU + 1, k.shoes) { ellipsoid(lx, 2f, 1.6f, 3.2f, 2f, 5f, 10) }
        }
    }

    private class B {
        val parts = ArrayList<Part>()
        fun part(group: Int, rgb: Int, emit: Float = 0f, build: Geo.() -> Unit) {
            val g = Geo().apply(build)
            parts += Part(Mesh(g.toArray()), (rgb shr 16 and 255) / 255f, (rgb shr 8 and 255) / 255f, (rgb and 255) / 255f, emit, group)
        }
    }

    private fun model(name: String, lift: (Float) -> Float, anim: (Int, Float, FloatArray) -> Float, build: B.() -> Unit) =
        Model(name, B().apply(build).parts, lift, anim)

    private fun robot() = model("Робот", { t -> (sin(t * 2f) + 1f) * 0.4f }, { g, t, m ->
        when (g) {
            1 -> rotAt(m, 0f, 40.5f, 0f, sin(t * 0.9f) * 20f, 0f, 1f, 0f)
            2 -> rotAt(m, -17f, 27.5f, 0f, sin(t * 2f) * 12f, 1f, 0f, 0f)
            3 -> rotAt(m, 17f, 27.5f, 0f, -sin(t * 2f) * 12f, 1f, 0f, 0f)
        }
        0f
    }) {
        val u = 50f
        fun Geo.b(x: Float, y: Float, z: Float, bw: Float, bh: Float, bd: Float) = box(x * u, y * u, z * u, bw * u, bh * u, bd * u)
        part(0, 0x5a6f80) {
            b(-.15f, 0f, .03f, .2f, .06f, .28f); b(.15f, 0f, .03f, .2f, .06f, .28f)
            b(-.15f, .06f, 0f, .13f, .16f, .16f); b(.15f, .06f, 0f, .13f, .16f, .16f)
            cylinder(0f, .6f * u, 0f, .06f * u, .05f * u)
        }
        part(0, 0x2fb8e6) { b(0f, .22f, 0f, .56f, .38f, .38f) }
        part(0, 0xff8a2a, .5f) { b(0f, .32f, .19f, .3f, .15f, .025f) }
        part(1, 0x58cff2) { b(0f, .65f, 0f, .52f, .32f, .42f) }
        part(1, 0x0b1430) { b(0f, .73f, .21f, .4f, .13f, .025f) }
        part(1, 0x7ff6ff, 1f) { sphere(-.09f * u, .785f * u, .225f * u, .035f * u); sphere(.09f * u, .785f * u, .225f * u, .035f * u) }
        part(1, 0x8aa0b0) { cylinder(.14f * u, .97f * u, 0f, .015f * u, .14f * u) }
        part(1, 0xff8a2a, .8f) { sphere(.14f * u, 1.15f * u, 0f, .04f * u) }
        part(2, 0x2aa6d4) { b(-.34f, .28f, 0f, .1f, .28f, .13f); sphere(-.34f * u, .26f * u, 0f, .065f * u) }
        part(3, 0x2aa6d4) { b(.34f, .28f, 0f, .1f, .28f, .13f); sphere(.34f * u, .26f * u, 0f, .065f * u) }
    }

    private fun rocket() = model("Ракета", { t -> 3f + sin(t * 1.7f) * 1.5f }, { g, t, m ->
        if (g == 1) {
            val f = 1f + 0.25f * sin(t * 23f) * sin(t * 7f)
            Matrix.translateM(m, 0, 0f, 14f, 0f); Matrix.scaleM(m, 0, 1f, f, 1f); Matrix.translateM(m, 0, 0f, -14f, 0f)
            0.3f * f
        } else 0f
    }) {
        part(0, 0xe8edf2) { at(0f, 14f, 0f) { lathe(listOf(0f to 0f, 7f to 0f, 9f to 6f, 10f to 22f, 9f to 34f, 0f to 34f), 28) } }
        part(0, 0xff4a3d) { at(0f, 48f, 0f) { lathe(listOf(0f to 0f, 9f to 0f, 7.5f to 6f, 3.5f to 12f, 0f to 15f), 28) } }
        part(0, 0x2a6fd6, .2f) { at(0f, 38f, 9.2f, rx = 90f) { cylinder(0f, 0f, 0f, 3.5f, 1.2f) } }
        part(0, 0xe8edf2) { at(0f, 38f, 9.6f, rx = 90f) { cylinder(0f, 0f, 0f, 4.5f, 0.6f) } }
        part(0, 0xff4a3d) {
            for (k in 0 until 3) at(0f, 14f, 0f, ry = k * 120f) { box(0f, 0f, 11f, 1.6f, 12f, 9f); box(0f, -3f, 14.5f, 1.6f, 3f, 3f) }
        }
        part(0, 0x5a6f80) { at(0f, 10f, 0f) { lathe(listOf(4f to 0f, 6.5f to 4f, 0f to 4f), 20) } }
        part(1, 0xff9a2a, 1f) { at(0f, 0f, 0f) { lathe(listOf(0f to 0f, 3.5f to 5f, 5.5f to 10f, 0f to 10f), 20) } }
        part(1, 0xfff2a0, 1f) { at(0f, 4f, 0f) { lathe(listOf(0f to 0f, 2.5f to 4f, 3.5f to 6f, 0f to 6f), 16) } }
    }

    private fun tree() = model("Ёлка", { 0f }, { g, t, m ->
        if (g == 0) 0f else if (g == 9) {
            rotAt(m, 0f, 62f, 0f, t * 60f, 0f, 1f, 0f); 0.2f
        } else 0.5f * (0.5f + 0.5f * sin(t * 3f + g * 1.7f))
    }) {
        part(0, 0x6b4426) { cylinder(0f, 0f, 0f, 3.5f, 10f) }
        part(0, 0x1f8a4c) {
            at(0f, 8f, 0f) { cone(22f, 22f, 28) }
            at(0f, 22f, 0f) { cone(17f, 20f, 28) }
            at(0f, 34f, 0f) { cone(12f, 22f, 28) }
        }
        val cols = intArrayOf(0xff3d4d, 0xffc93d, 0x3db8ff, 0xd04dff)
        val spots = listOf(
            Triple(16f, 11f, 20f), Triple(12f, 14f, 140f), Triple(17f, 10f, 250f),
            Triple(11f, 26f, 80f), Triple(10f, 27f, 200f), Triple(12f, 24f, 320f),
            Triple(7f, 39f, 30f), Triple(6f, 40f, 160f), Triple(7f, 38f, 280f), Triple(3f, 50f, 100f)
        )
        spots.forEachIndexed { i, (r, y, a) ->
            val rad = Math.toRadians(a.toDouble())
            part(1 + i % 4, cols[i % 4], .3f) { sphere((cos(rad) * r).toFloat(), y, (sin(rad) * r).toFloat(), 2.2f, 10) }
        }
        part(9, 0xffe066, .9f) {
            at(0f, 56f, 0f) { lathe(listOf(0f to 0f, 4f to 6f, 0f to 12f), 5, flat = true) }
        }
    }

    private fun mushroom() = model("Гриб", { 0f }, { g, t, m ->
        if (g == 1) rotAt(m, 0f, 0f, 0f, sin(t * 1.3f) * 4f, 0f, 0f, 1f)
        0f
    }) {
        part(1, 0xf1e4c8) { lathe(listOf(0f to 0f, 11f to 0f, 9f to 6f, 7f to 20f, 7.5f to 30f, 0f to 30f), 28) }
        part(1, 0xf7efe0) { at(0f, 22f, 0f) { lathe(listOf(7.6f to 0f, 11f to -3f, 10f to -4f, 7.4f to -1f), 28) } }
        part(1, 0xd6262f) {
            at(0f, 27f, 0f) {
                lathe(listOf(24f to 0f) + (0..12).map { k -> val a = PI / 2 * k / 12; (cos(a) * 27).toFloat() to (sin(a) * 22).toFloat() }, 36)
            }
        }
        part(1, 0xf2a37a) { at(0f, 27f, 0f) { lathe(listOf(24f to 0f, 27f to 0f, 26f to -1f, 8f to -1.5f), 36) } }
        part(1, 0xffffff) {
            val pts = listOf(0f to 85f, 0f to 55f, 60f to 55f, 120f to 55f, 180f to 55f, 240f to 55f, 300f to 55f, 30f to 25f, 100f to 25f, 170f to 25f, 230f to 25f, 300f to 25f)
            for ((az, el) in pts) {
                val a = Math.toRadians(az.toDouble()); val e = Math.toRadians(el.toDouble())
                val x = (cos(e) * cos(a) * 27).toFloat(); val z = (cos(e) * sin(a) * 27).toFloat(); val y = 27f + (sin(e) * 22).toFloat()
                ellipsoid(x, y, z, 4f, 2.5f, 4f, 10)
            }
        }
    }

    private fun penguin() = model("Пингвин", { 0f }, { g, t, m ->
        rotAt(m, 0f, 0f, 0f, sin(t * 3f) * 5f, 0f, 0f, 1f)
        when (g) {
            2 -> rotAt(m, -12f, 34f, 0f, -20f - 15f * (0.5f + 0.5f * sin(t * 6f)), 0f, 0f, 1f)
            3 -> rotAt(m, 12f, 34f, 0f, 20f + 15f * (0.5f + 0.5f * sin(t * 6f)), 0f, 0f, 1f)
            4 -> rotAt(m, 0f, 46f, 0f, sin(t * 1.1f) * 18f, 0f, 1f, 0f)
        }
        0f
    }) {
        part(0, 0x1c2230) { ellipsoid(0f, 22f, 0f, 14f, 20f, 12f, 20) }
        part(0, 0xf4f6f8) { ellipsoid(0f, 20f, 4f, 11f, 16f, 9f, 20) }
        part(0, 0xff9a1f) { ellipsoid(-6f, 1.5f, 5f, 5f, 1.8f, 7f, 10); ellipsoid(6f, 1.5f, 5f, 5f, 1.8f, 7f, 10) }
        part(2, 0x1c2230) { ellipsoid(-13f, 24f, 0f, 3f, 12f, 6f, 12) }
        part(3, 0x1c2230) { ellipsoid(13f, 24f, 0f, 3f, 12f, 6f, 12) }
        part(4, 0x1c2230) { sphere(0f, 49f, 0f, 10.5f, 18) }
        part(4, 0xf4f6f8) { ellipsoid(-4f, 50f, 7.5f, 3.5f, 4f, 2.5f, 10); ellipsoid(4f, 50f, 7.5f, 3.5f, 4f, 2.5f, 10) }
        part(4, 0x0b0d12) { sphere(-3.6f, 50.5f, 9.6f, 1.5f, 8); sphere(3.6f, 50.5f, 9.6f, 1.5f, 8) }
        part(4, 0xff9a1f) { at(0f, 46.5f, 9f, rx = 90f) { cone(3f, 7f, 14) } }
        part(4, 0xd6262f) {
            at(0f, 56f, 0f) { lathe(listOf(10.8f to 0f, 9f to 6f, 0f to 9f), 24) }
            sphere(0f, 66f, 0f, 3f, 10)
        }
        part(4, 0xffffff) { at(0f, 56f, 0f) { lathe(listOf(11f to -1f, 11.4f to 1f, 11f to 2f, 10f to 1f), 24) } }
    }

    private fun crystal() = model("Кристалл", { t -> sin(t * 1.4f) * 2.5f }, { g, t, m ->
        when (g) {
            1 -> { rotAt(m, 0f, 0f, 0f, t * 40f, 0f, 1f, 0f); 0.25f + 0.15f * sin(t * 2f) }
            2, 3, 4 -> {
                rotAt(m, 0f, 0f, 0f, t * (70f + g * 15f) + g * 120f, 0f, 1f, 0f)
                Matrix.translateM(m, 0, 0f, sin(t * 2f + g) * 4f, 0f); 0.4f
            }
            else -> 0f
        }
    }) {
        part(0, 0x3a4256) { lathe(listOf(0f to 0f, 14f to 0f, 14f to 3f, 9f to 6f, 0f to 6f), 6, flat = true) }
        part(0, 0x7f5cff, .6f) { at(0f, 6.2f, 0f) { lathe(listOf(9f to 0f, 9f to .6f, 0f to .6f), 6, flat = true) } }
        part(1, 0x6fe3ff, .1f) { lathe(listOf(0f to 14f, 9f to 26f, 7f to 46f, 0f to 62f), 6, flat = true) }
        part(1, 0xb08cff, .1f) {
            at(8f, 12f, 3f, rz = -28f) { lathe(listOf(0f to 0f, 4f to 6f, 3f to 14f, 0f to 22f), 6, flat = true) }
            at(-7f, 12f, -4f, rz = 32f) { lathe(listOf(0f to 0f, 3.5f to 5f, 2.5f to 12f, 0f to 18f), 6, flat = true) }
        }
        for (g in 2..4) part(g, if (g == 3) 0xb08cff else 0x6fe3ff, .2f) {
            at(22f, 24f + g * 6f, 0f, rx = 20f * g) { lathe(listOf(0f to -3f, 2.2f to 0f, 0f to 3f), 4, flat = true) }
        }
    }

    private fun house() = model("Домик", { 0f }, { g, t, m ->
        if (g in 1..4) {
            val ph = ((t * 0.35f + g * 0.25f) % 1f)
            Matrix.translateM(m, 0, 13f + ph * 4f, 52f + ph * 22f, -4f)
            val s = 0.5f + ph * 1.2f
            Matrix.scaleM(m, 0, s, s, s)
            Matrix.translateM(m, 0, -13f, -52f, 4f)
            0.1f
        } else if (g == 5) 0.6f + 0.25f * sin(t * 2.5f) else 0f
    }) {
        part(0, 0xf2f6fa) { lathe(listOf(0f to 0f, 30f to 0f, 30f to 1.2f, 0f to 1.2f), 36) }
        part(0, 0xd99a5b) { box(0f, 1f, 0f, 40f, 26f, 28f) }
        part(0, 0x8f3a2a) { roof(0f, 27f, 0f, 46f, 34f, 18f) }
        part(0, 0xffffff) {
            at(0f, 27.6f, 0f) {
                quad(V3(-23f, 0f, 17f), V3(23f, 0f, 17f), V3(23f, 6f, 11f), V3(-23f, 6f, 11f), V3(0f, .7f, .7f))
                quad(V3(23f, 0f, -17f), V3(-23f, 0f, -17f), V3(-23f, 6f, -11f), V3(23f, 6f, -11f), V3(0f, .7f, -.7f))
                quad(V3(-23f, 15f, 2.5f), V3(23f, 15f, 2.5f), V3(23f, 18.6f, 0f), V3(-23f, 18.6f, 0f), V3(0f, .7f, .7f))
                quad(V3(23f, 15f, -2.5f), V3(-23f, 15f, -2.5f), V3(-23f, 18.6f, 0f), V3(23f, 18.6f, 0f), V3(0f, .7f, -.7f))
            }
        }
        part(0, 0x6b6f78) { box(13f, 34f, -4f, 6f, 18f, 6f) }
        part(0, 0x5a3420) { box(0f, 1f, 14.2f, 9f, 15f, 1f) }
        part(5, 0xffc94d, .6f) { box(-12f, 12f, 14.2f, 8f, 8f, .8f); box(12f, 12f, 14.2f, 8f, 8f, .8f); box(20.2f, 12f, 0f, .8f, 8f, 10f) }
        part(0, 0x5a3420) { box(-12f, 15.6f, 14.8f, 8f, .8f, .4f); box(12f, 15.6f, 14.8f, 8f, .8f, .4f) }
        for (g in 1..4) part(g, 0xc8d2dc) { sphere(13f, 52f, -4f, 3f, 10) }
    }

    private fun planet() = model("Планета", { 34f }, { g, t, m ->
        if (g != 0) Matrix.translateM(m, 0, 0f, sin(t * 1.2f) * 2f, 0f)
        when (g) {
            1 -> rotAt(m, 0f, 0f, 0f, t * 30f, 0f, 1f, 0f)
            2 -> rotAt(m, 0f, 0f, 0f, -t * 12f, 0f, 1f, 0f)
            3 -> rotAt(m, 0f, 0f, 0f, t * 55f, 0f, 1f, 0f)
        }
        if (g == 3) 0.5f else 0f
    }) {
        part(1, 0xe0a35a) { sphere(0f, 0f, 0f, 15f, 24) }
        part(1, 0xb86a3a) {
            ellipsoid(0f, 4f, 0f, 15.15f, 2.2f, 15.15f, 20); ellipsoid(0f, -5f, 0f, 15.15f, 1.6f, 15.15f, 20)
        }
        part(2, 0xd9c7a8) { at(0f, 0f, 0f, rz = 18f, rx = 10f) { lathe(listOf(19f to -.5f, 30f to -.5f, 30f to .5f, 19f to .5f, 19f to -.5f), 48) } }
        part(3, 0xcfe6ff) { sphere(34f, 6f, 0f, 3.2f, 12) }
        part(0, 0x5a6f80) { at(0f, -34f, 0f) { lathe(listOf(0f to 0f, 6f to 0f, 3f to 2f, 1f to 14f, 0f to 14f), 16) } }
    }
}
