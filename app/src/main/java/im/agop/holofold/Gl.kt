package im.agop.holofold

import android.opengl.GLES30.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Mesh(data: FloatArray) {
    private val count = data.size / 6
    private val vao: Int
    private val vbo: Int

    init {
        val a = IntArray(1)
        glGenVertexArrays(1, a, 0); vao = a[0]
        glGenBuffers(1, a, 0); vbo = a[0]
        glBindVertexArray(vao)
        glBindBuffer(GL_ARRAY_BUFFER, vbo)
        val fb = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(data).position(0)
        glBufferData(GL_ARRAY_BUFFER, data.size * 4, fb, GL_STATIC_DRAW)
        glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_FLOAT, false, 24, 0)
        glEnableVertexAttribArray(1); glVertexAttribPointer(1, 3, GL_FLOAT, false, 24, 12)
        glBindVertexArray(0)
    }

    fun draw() { glBindVertexArray(vao); glDrawArrays(GL_TRIANGLES, 0, count) }
    fun delete() { glDeleteBuffers(1, intArrayOf(vbo), 0); glDeleteVertexArrays(1, intArrayOf(vao), 0) }
}

class Program(vs: String, fs: String) {
    private val id: Int
    private val loc = HashMap<String, Int>()

    init {
        val v = compile(GL_VERTEX_SHADER, vs); val f = compile(GL_FRAGMENT_SHADER, fs)
        id = glCreateProgram(); glAttachShader(id, v); glAttachShader(id, f); glLinkProgram(id)
        val ok = IntArray(1); glGetProgramiv(id, GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("link: " + glGetProgramInfoLog(id))
    }

    private fun compile(type: Int, src: String): Int {
        val s = glCreateShader(type); glShaderSource(s, src); glCompileShader(s)
        val ok = IntArray(1); glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("shader: " + glGetShaderInfoLog(s))
        return s
    }

    private fun u(n: String) = loc.getOrPut(n) { glGetUniformLocation(id, n) }
    fun use() = glUseProgram(id)
    fun mat(n: String, m: FloatArray) = glUniformMatrix4fv(u(n), 1, false, m, 0)
    fun f(n: String, x: Float) = glUniform1f(u(n), x)
    fun i(n: String, x: Int) = glUniform1i(u(n), x)
    fun f2(n: String, x: Float, y: Float) = glUniform2f(u(n), x, y)
    fun f3(n: String, x: Float, y: Float, z: Float) = glUniform3f(u(n), x, y, z)
    fun v3(n: String, v: V3) = glUniform3f(u(n), v.x, v.y, v.z)
}

object Shaders {
    const val VS = """#version 300 es
layout(location=0) in vec3 aPos;
layout(location=1) in vec3 aNor;
uniform mat4 uVP; uniform mat4 uM;
out vec3 vW; out vec3 vN;
void main(){
  vec4 w = uM * vec4(aPos, 1.0);
  vW = w.xyz; vN = mat3(uM) * aNor;
  gl_Position = uVP * w;
}"""

    const val FS_LIT = """#version 300 es
precision highp float;
in vec3 vW; in vec3 vN; out vec4 o;
uniform vec3 uColor; uniform float uEmit; uniform vec3 uEye; uniform float uTime; uniform vec3 uWallN;
void main(){
  if (vW.y < -0.5 || dot(vW, uWallN) < -0.5) discard;   // never poke through wall or floor
  vec3 n = normalize(vN);
  vec3 v = normalize(uEye - vW);
  if (dot(n, v) < 0.0) n = -n;
  vec3 L = normalize(vec3(-0.45, 0.8, 0.5));
  float dif = max(dot(n, L), 0.0);
  float spec = pow(max(dot(reflect(-L, n), v), 0.0), 24.0);
  float rim = pow(1.0 - max(dot(n, v), 0.0), 2.5);
  float scan = 0.93 + 0.07 * sin(vW.y * 1.6 - uTime * 5.0);
  vec3 c = uColor * (0.42 + 0.75 * dif) + vec3(0.9) * spec * 0.35 + vec3(0.3, 0.85, 1.0) * rim * 0.6;
  c = mix(c, uColor * 1.4, uEmit);
  o = vec4(c * scan, 1.0);
}"""

    const val FS_DECAL = """#version 300 es
precision highp float;
in vec3 vW; in vec3 vN; out vec4 o;
uniform int uMode; uniform vec2 uC; uniform float uR; uniform float uTime; uniform vec3 uWallN;
void main(){
  if (dot(vW, uWallN) < 0.0) discard;
  vec2 q = vW.xz - uC;
  float d = length(q) / uR;
  if (uMode == 0) {
    o = vec4(0.0, 0.0, 0.0, (1.0 - smoothstep(0.15, 1.0, d)) * 0.8);
  } else {
    float band = smoothstep(0.93, 0.97, d) * (1.0 - smoothstep(1.03, 1.07, d));
    float ang = atan(q.y, q.x) / 6.2831853 + 0.5;
    float arc = step(fract(ang - uTime * 0.12), 0.3);
    o = vec4(0.35, 0.85, 1.0, band * (0.25 + 0.6 * arc));
  }
}"""

    const val VS_FULL = """#version 300 es
void main(){
  vec2 p = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
  gl_Position = vec4(p, 0.0, 1.0);
}"""

    /** Dot grid drawn straight on the glass: it lies on the screen planes, so no projection needed. */
    const val FS_DOTS = """#version 300 es
precision highp float;
out vec4 o;
uniform vec2 uRes; uniform float uFold; uniform float uSp;
void main(){
  vec2 q = vec2(gl_FragCoord.x - uRes.x * 0.5, gl_FragCoord.y - uFold);
  vec2 g = (fract(q / uSp + 0.5) - 0.5) * uSp;
  float a = 1.0 - smoothstep(uSp * 0.09, uSp * 0.14, length(g));
  vec3 bg = gl_FragCoord.y < uFold ? vec3(0.055, 0.06, 0.075) : vec3(0.0);
  o = vec4(mix(bg, vec3(0.6, 0.72, 1.0), a * 0.6), 1.0);
}"""
}
