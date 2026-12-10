package im.agop.holofold

import java.io.InputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class V3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = V3(x * s, y * s, z * s)
    fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    fun cross(o: V3) = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun len() = sqrt(dot(this))
    fun norm(): V3 { val l = len(); return if (l > 1e-9f) this * (1f / l) else this }
}

class FloatList {
    var a = FloatArray(1024); private set
    var size = 0; private set
    fun add(x: Float) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = x }
    operator fun get(i: Int) = a[i]
}

/** Interleaved triangle soup: pos.xyz + normal.xyz per vertex. Units: millimetres. */
class Geo {
    private val f = FloatList()

    fun vtx(p: V3, n: V3) { f.add(p.x); f.add(p.y); f.add(p.z); f.add(n.x); f.add(n.y); f.add(n.z) }
    fun tri(a: V3, b: V3, c: V3, n: V3) { vtx(a, n); vtx(b, n); vtx(c, n) }
    fun quad(p0: V3, p1: V3, p2: V3, p3: V3, n: V3) { tri(p0, p1, p2, n); tri(p0, p2, p3, n) }

    /** Box with centre (cx, cz), bottom at y0. */
    fun box(cx: Float, y0: Float, cz: Float, w: Float, h: Float, d: Float) {
        val x0 = cx - w / 2; val x1 = cx + w / 2; val y1 = y0 + h; val z0 = cz - d / 2; val z1 = cz + d / 2
        quad(V3(x0, y0, z1), V3(x1, y0, z1), V3(x1, y1, z1), V3(x0, y1, z1), V3(0f, 0f, 1f))
        quad(V3(x0, y0, z0), V3(x0, y1, z0), V3(x1, y1, z0), V3(x1, y0, z0), V3(0f, 0f, -1f))
        quad(V3(x1, y0, z0), V3(x1, y1, z0), V3(x1, y1, z1), V3(x1, y0, z1), V3(1f, 0f, 0f))
        quad(V3(x0, y0, z0), V3(x0, y0, z1), V3(x0, y1, z1), V3(x0, y1, z0), V3(-1f, 0f, 0f))
        quad(V3(x0, y1, z0), V3(x0, y1, z1), V3(x1, y1, z1), V3(x1, y1, z0), V3(0f, 1f, 0f))
        quad(V3(x0, y0, z0), V3(x1, y0, z0), V3(x1, y0, z1), V3(x0, y0, z1), V3(0f, -1f, 0f))
    }

    fun sphere(cx: Float, cy: Float, cz: Float, r: Float, seg: Int = 16) {
        val c = V3(cx, cy, cz)
        fun pt(i: Int, j: Int): V3 {
            val th = PI * i / seg; val ph = 2 * PI * j / (seg * 2)
            return V3((sin(th) * cos(ph)).toFloat(), cos(th).toFloat(), (sin(th) * sin(ph)).toFloat())
        }
        for (i in 0 until seg) for (j in 0 until seg * 2) {
            val n0 = pt(i, j); val n1 = pt(i + 1, j); val n2 = pt(i + 1, j + 1); val n3 = pt(i, j + 1)
            vtx(c + n0 * r, n0); vtx(c + n1 * r, n1); vtx(c + n2 * r, n2)
            vtx(c + n0 * r, n0); vtx(c + n2 * r, n2); vtx(c + n3 * r, n3)
        }
    }

    fun cylinder(cx: Float, y0: Float, cz: Float, r: Float, h: Float, seg: Int = 16) {
        val up = V3(0f, 1f, 0f)
        for (j in 0 until seg) {
            val a0 = 2 * PI * j / seg; val a1 = 2 * PI * (j + 1) / seg
            val n0 = V3(cos(a0).toFloat(), 0f, sin(a0).toFloat()); val n1 = V3(cos(a1).toFloat(), 0f, sin(a1).toFloat())
            val b0 = V3(cx, y0, cz) + n0 * r; val b1 = V3(cx, y0, cz) + n1 * r
            val t0 = b0 + up * h; val t1 = b1 + up * h
            vtx(b0, n0); vtx(b1, n1); vtx(t1, n1); vtx(b0, n0); vtx(t1, n1); vtx(t0, n0)
            tri(V3(cx, y0 + h, cz), t1, t0, up)
        }
    }

    fun toArray(): FloatArray = f.a.copyOf(f.size)
}

/** Minimal Wavefront OBJ reader. Output is normalised: standing on y=0, centred, height = targetH mm. */
object ObjLoader {
    private val WS = Regex("\\s+")

    fun load(input: InputStream, zUp: Boolean, targetH: Float = 58f): FloatArray {
        val v = FloatList(); val vn = FloatList()
        val tris = ArrayList<IntArray>()
        fun addVec(list: FloatList, p: List<String>) {
            var x = p[0].toFloat(); var y = p[1].toFloat(); var z = p[2].toFloat()
            if (zUp) { val t = y; y = z; z = -t }
            list.add(x); list.add(y); list.add(z)
        }
        input.bufferedReader().forEachLine { raw ->
            val line = raw.trim()
            when {
                line.startsWith("v ") -> addVec(v, line.substring(2).trim().split(WS))
                line.startsWith("vn ") -> addVec(vn, line.substring(3).trim().split(WS))
                line.startsWith("f ") -> {
                    val tok = line.substring(2).trim().split(WS)
                    val vc = v.size / 3; val nc = vn.size / 3
                    val vi = IntArray(tok.size); val ni = IntArray(tok.size)
                    tok.forEachIndexed { k, s ->
                        val q = s.split('/')
                        vi[k] = idx(q[0], vc)
                        ni[k] = if (q.size >= 3 && q[2].isNotEmpty()) idx(q[2], nc) else -1
                    }
                    for (k in 1 until tok.size - 1) tris.add(intArrayOf(vi[0], vi[k], vi[k + 1], ni[0], ni[k], ni[k + 1]))
                }
            }
        }
        require(tris.isNotEmpty()) { "В файле нет полигонов" }

        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (t in tris) for (k in 0..2) {
            val i = t[k] * 3
            minX = minOf(minX, v[i]); maxX = maxOf(maxX, v[i])
            minY = minOf(minY, v[i + 1]); maxY = maxOf(maxY, v[i + 1])
            minZ = minOf(minZ, v[i + 2]); maxZ = maxOf(maxZ, v[i + 2])
        }
        val sc = targetH / max(maxY - minY, 1e-6f)
        val cx = (minX + maxX) / 2; val cz = (minZ + maxZ) / 2
        fun p(i: Int) = V3((v[i * 3] - cx) * sc, (v[i * 3 + 1] - minY) * sc, (v[i * 3 + 2] - cz) * sc)
        fun n(i: Int) = V3(vn[i * 3], vn[i * 3 + 1], vn[i * 3 + 2]).norm()

        val out = Geo()
        for (t in tris) {
            val a = p(t[0]); val b = p(t[1]); val c = p(t[2])
            if (t[3] >= 0 && t[4] >= 0 && t[5] >= 0) {
                out.vtx(a, n(t[3])); out.vtx(b, n(t[4])); out.vtx(c, n(t[5]))
            } else out.tri(a, b, c, (b - a).cross(c - a).norm())
        }
        return out.toArray()
    }

    private fun idx(s: String, count: Int): Int { val i = s.toInt(); return if (i < 0) count + i else i - 1 }
}
