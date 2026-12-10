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
fun Geo.at(ox: Float, oy: Float, oz: Float, rx: Float = 0f, ry: Float = 0f, rz: Float = 0f, block: Geo.() -> Unit) {
    val sub = Geo().apply(block).toArray()
    var i = 0
    while (i < sub.size) {
        val p = rot(V3(sub[i], sub[i + 1], sub[i + 2]), rx, ry, rz)
        val n = rot(V3(sub[i + 3], sub[i + 4], sub[i + 5]), rx, ry, rz)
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
    val NAMES = listOf("Робот", "Ракета", "Ёлка", "Гриб", "Пингвин", "Кристалл", "Домик", "Планета")

    fun build(): List<Model> = listOf(robot(), rocket(), tree(), mushroom(), penguin(), crystal(), house(), planet())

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
