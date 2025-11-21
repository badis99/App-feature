package com.example.myapplication

import android.content.res.AssetManager
import android.opengl.GLES20
import android.opengl.Matrix
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer

class GltfModel(private val primitives: List<PrimitiveInstance>, val aabb: Aabb) {

    data class Aabb(val min: FloatArray, val max: FloatArray) {
        val sizeX: Float get() = max[0] - min[0]
        val sizeY: Float get() = max[1] - min[1]
        val sizeZ: Float get() = max[2] - min[2]
    }

    class Primitive(
        val vbo: Int,
        val nbo: Int?,
        val ibo: Int?,
        val indexCount: Int,
        val drawMode: Int
    )

    data class PrimitiveInstance(
        val primitive: Primitive,
        val nodeMatrix: FloatArray
    )

    fun draw(vpMatrix: FloatArray, modelMatrix: FloatArray, color: FloatArray, program: Int) {
        val aPosition = GLES20.glGetAttribLocation(program, "aPosition")
        val uMVP = GLES20.glGetUniformLocation(program, "uMVP")
        val uColor = GLES20.glGetUniformLocation(program, "uColor")

        GLES20.glUseProgram(program)
        GLES20.glUniform4fv(uColor, 1, color, 0)

        val m = FloatArray(16)
        val mvp = FloatArray(16)

        for (inst in primitives) {
            Matrix.multiplyMM(m, 0, modelMatrix, 0, inst.nodeMatrix, 0)
            Matrix.multiplyMM(mvp, 0, vpMatrix, 0, m, 0)
            GLES20.glUniformMatrix4fv(uMVP, 1, false, mvp, 0)

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, inst.primitive.vbo)
            GLES20.glEnableVertexAttribArray(aPosition)
            GLES20.glVertexAttribPointer(aPosition, 3, GLES20.GL_FLOAT, false, 3 * 4, 0)

            if (inst.primitive.ibo != null) {
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, inst.primitive.ibo)
                GLES20.glDrawElements(inst.primitive.drawMode, inst.primitive.indexCount, GLES20.GL_UNSIGNED_SHORT, 0)
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
            } else {
                GLES20.glDrawArrays(inst.primitive.drawMode, 0, inst.primitive.indexCount)
            }

            GLES20.glDisableVertexAttribArray(aPosition)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }
    }

    fun drawLitColor(
        vpMatrix: FloatArray,
        modelMatrix: FloatArray,
        color: FloatArray,
        program: Int,
        lightDir: FloatArray,
        ambient: Float
    ) {
        val aPosition = GLES20.glGetAttribLocation(program, "aPosition")
        val aNormal = GLES20.glGetAttribLocation(program, "aNormal")
        val uMVP = GLES20.glGetUniformLocation(program, "uMVP")
        val uModel = GLES20.glGetUniformLocation(program, "uModel")
        val uColor = GLES20.glGetUniformLocation(program, "uColor")
        val uLightDir = GLES20.glGetUniformLocation(program, "uLightDir")
        val uAmbient = GLES20.glGetUniformLocation(program, "uAmbient")

        GLES20.glUseProgram(program)
        GLES20.glUniform4fv(uColor, 1, color, 0)
        GLES20.glUniform3fv(uLightDir, 1, lightDir, 0)
        GLES20.glUniform1f(uAmbient, ambient)

        val m = FloatArray(16)
        val mvp = FloatArray(16)

        for (inst in primitives) {
            android.opengl.Matrix.multiplyMM(m, 0, modelMatrix, 0, inst.nodeMatrix, 0)
            android.opengl.Matrix.multiplyMM(mvp, 0, vpMatrix, 0, m, 0)
            GLES20.glUniformMatrix4fv(uMVP, 1, false, mvp, 0)
            GLES20.glUniformMatrix4fv(uModel, 1, false, m, 0)

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, inst.primitive.vbo)
            GLES20.glEnableVertexAttribArray(aPosition)
            GLES20.glVertexAttribPointer(aPosition, 3, GLES20.GL_FLOAT, false, 3 * 4, 0)

            if (inst.primitive.nbo != null) {
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, inst.primitive.nbo!!)
                GLES20.glEnableVertexAttribArray(aNormal)
                GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 3 * 4, 0)
            } else {
                GLES20.glDisableVertexAttribArray(aNormal)
                GLES20.glVertexAttrib3f(aNormal, 0f, 1f, 0f)
            }

            if (inst.primitive.ibo != null) {
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, inst.primitive.ibo)
                GLES20.glDrawElements(inst.primitive.drawMode, inst.primitive.indexCount, GLES20.GL_UNSIGNED_SHORT, 0)
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
            } else {
                GLES20.glDrawArrays(inst.primitive.drawMode, 0, inst.primitive.indexCount)
            }

            GLES20.glDisableVertexAttribArray(aPosition)
            if (inst.primitive.nbo != null) {
                GLES20.glDisableVertexAttribArray(aNormal)
            }
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }
    }

    companion object {
        fun loadFromAsset(assets: AssetManager, path: String): GltfModel {
            assets.open(path).use { input ->
                val bytes = input.readBytes()
                val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val magic = buf.int
                val version = buf.int
                val length = buf.int
                if (magic != 0x46546C67) throw IllegalArgumentException("Not a GLB file")
                if (version != 2) throw IllegalArgumentException("Only GLB 2.0 supported")

                val jsonChunkLength = buf.int
                val jsonChunkType = buf.int
                if (jsonChunkType != 0x4E4F534A) throw IllegalArgumentException("First chunk must be JSON")
                val jsonBytes = ByteArray(jsonChunkLength)
                buf.get(jsonBytes)
                val jsonPad = (4 - (jsonChunkLength % 4)) % 4
                buf.position(buf.position() + jsonPad)

                var binChunkData: ByteBuffer? = null
                if (buf.remaining() >= 8) {
                    val binChunkLength = buf.int
                    val binChunkType = buf.int
                    if (binChunkType == 0x004E4942) {
                        val binBytes = ByteArray(binChunkLength)
                        buf.get(binBytes)
                        binChunkData = ByteBuffer.wrap(binBytes).order(ByteOrder.LITTLE_ENDIAN)
                        val binPad = (4 - (binChunkLength % 4)) % 4
                        if (binPad > 0 && buf.remaining() >= binPad) buf.position(buf.position() + binPad)
                    }
                }

                val json = JSONObject(String(jsonBytes))
                return buildFromJson(json, binChunkData ?: ByteBuffer.allocate(0))
            }
        }

        private fun buildFromJson(json: JSONObject, bin: ByteBuffer): GltfModel {
            val buffers = json.optJSONArray("buffers") ?: JSONArray()
            val bufferViews = json.optJSONArray("bufferViews") ?: JSONArray()
            val accessors = json.optJSONArray("accessors") ?: JSONArray()
            val meshes = json.optJSONArray("meshes") ?: JSONArray()
            val nodes = json.optJSONArray("nodes") ?: JSONArray()
            val scenes = json.optJSONArray("scenes") ?: JSONArray()
            val sceneIndex = json.optInt("scene", 0)

            data class AccessorData(val buffer: ByteBuffer, val componentType: Int, val type: String, val count: Int, val stride: Int)

            fun getAccessorData(accIndex: Int): AccessorData {
                val acc = accessors.getJSONObject(accIndex)
                val bvIndex = acc.getInt("bufferView")
                val componentType = acc.getInt("componentType")
                val type = acc.getString("type")
                val count = acc.getInt("count")
                val accByteOffset = acc.optInt("byteOffset", 0)
                val bv = bufferViews.getJSONObject(bvIndex)
                val bvByteOffset = bv.optInt("byteOffset", 0)
                val bvByteStride = bv.optInt("byteStride", 0)
                val byteOffset = bvByteOffset + accByteOffset
                val byteLength = when (type) {
                    "SCALAR" -> compSize(componentType) * 1 * count
                    "VEC2" -> compSize(componentType) * 2 * count
                    "VEC3" -> compSize(componentType) * 3 * count
                    "VEC4" -> compSize(componentType) * 4 * count
                    "MAT4" -> compSize(componentType) * 16 * count
                    else -> throw IllegalArgumentException("Unsupported accessor type $type")
                }

                val slice = sliceBuffer(bin, byteOffset, byteLength)
                return AccessorData(slice, componentType, type, count, if (bvByteStride == 0) elemSize(componentType, type) else bvByteStride)
            }

            fun toFloat3Array(ad: AccessorData): FloatArray {
                if (ad.componentType != 5126 || ad.type != "VEC3") {
                    throw IllegalArgumentException("POSITION must be FLOAT VEC3")
                }
                val out = FloatArray(ad.count * 3)
                val b = ad.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                var ofs = 0
                for (i in 0 until ad.count) {
                    val base = i * ad.stride
                    b.position(base)
                    out[ofs++] = b.float
                    out[ofs++] = b.float
                    out[ofs++] = b.float
                }
                return out
            }

            fun toShortIndexArray(ad: AccessorData): ShortArray {
                val out = ShortArray(ad.count)
                val b = ad.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                when (ad.componentType) {
                    5123 -> {
                        val sb = b.asShortBuffer()
                        sb.get(out)
                    }
                    5125 -> {
                        val ib = b.asIntBuffer()
                        for (i in 0 until ad.count) {
                            val v = ib.get(i)
                            if (v !in 0..65535) throw IllegalArgumentException("Indices too large for GLES2")
                            out[i] = v.toShort()
                        }
                    }
                    5121 -> {
                        for (i in 0 until ad.count) {
                            out[i] = (b.get(i).toInt() and 0xFF).toShort()
                        }
                    }
                    else -> throw IllegalArgumentException("Unsupported index component type ${ad.componentType}")
                }
                return out
            }

            fun toFloat3ArrayOrNull(ad: AccessorData?): FloatArray? {
                if (ad == null) return null
                if (ad.componentType != 5126 || ad.type != "VEC3") return null
                val out = FloatArray(ad.count * 3)
                val b = ad.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                var ofs = 0
                for (i in 0 until ad.count) {
                    val base = i * ad.stride
                    b.position(base)
                    out[ofs++] = b.float
                    out[ofs++] = b.float
                    out[ofs++] = b.float
                }
                return out
            }

            fun makeVbo(positions: FloatArray): Int {
                val buffers = IntArray(1)
                GLES20.glGenBuffers(1, buffers, 0)
                val vbo = buffers[0]
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
                val fb: FloatBuffer = ByteBuffer.allocateDirect(positions.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                fb.put(positions).position(0)
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, positions.size * 4, fb, GLES20.GL_STATIC_DRAW)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
                return vbo
            }

            fun makeNbo(normals: FloatArray): Int {
                val buffers = IntArray(1)
                GLES20.glGenBuffers(1, buffers, 0)
                val nbo = buffers[0]
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, nbo)
                val fb: FloatBuffer = ByteBuffer.allocateDirect(normals.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                fb.put(normals).position(0)
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, normals.size * 4, fb, GLES20.GL_STATIC_DRAW)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
                return nbo
            }

            fun makeIbo(indices: ShortArray): Int {
                val buffers = IntArray(1)
                GLES20.glGenBuffers(1, buffers, 0)
                val ibo = buffers[0]
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ibo)
                val sb: ShortBuffer = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
                sb.put(indices).position(0)
                GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, indices.size * 2, sb, GLES20.GL_STATIC_DRAW)
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
                return ibo
            }

            fun updateAabb(aabb: FloatArray, positions: FloatArray) {
                for (i in positions.indices step 3) {
                    val x = positions[i]
                    val y = positions[i + 1]
                    val z = positions[i + 2]
                    if (x < aabb[0]) aabb[0] = x
                    if (y < aabb[1]) aabb[1] = y
                    if (z < aabb[2]) aabb[2] = z
                    if (x > aabb[3]) aabb[3] = x
                    if (y > aabb[4]) aabb[4] = y
                    if (z > aabb[5]) aabb[5] = z
                }
            }

            val primitiveInstances = mutableListOf<PrimitiveInstance>()
            val aabb6 = floatArrayOf(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY)

            fun computeLocalAabb(positions: FloatArray): FloatArray {
                val out = floatArrayOf(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                    Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY)
                for (i in positions.indices step 3) {
                    val x = positions[i]
                    val y = positions[i + 1]
                    val z = positions[i + 2]
                    if (x < out[0]) out[0] = x
                    if (y < out[1]) out[1] = y
                    if (z < out[2]) out[2] = z
                    if (x > out[3]) out[3] = x
                    if (y > out[4]) out[4] = y
                    if (z > out[5]) out[5] = z
                }
                return out
            }

            fun loadPrimitive(meshIndex: Int, primIndex: Int): Pair<Primitive, FloatArray> {
                val mesh = meshes.getJSONObject(meshIndex)
                val prim = mesh.getJSONArray("primitives").getJSONObject(primIndex)
                val mode = prim.optInt("mode", 4)
                if (mode != 4) throw IllegalArgumentException("Only TRIANGLES supported")
                val attrs = prim.getJSONObject("attributes")
                val posAccIndex = attrs.getInt("POSITION")
                val posData = getAccessorData(posAccIndex)
                val positions = toFloat3Array(posData)
                val nrmAccIndex = if (attrs.has("NORMAL")) attrs.getInt("NORMAL") else -1
                val normals = if (nrmAccIndex >= 0) toFloat3ArrayOrNull(getAccessorData(nrmAccIndex)) else null

                val vbo = makeVbo(positions)
                val nbo = normals?.let { makeNbo(it) }

                val ibo: Int?
                val indexCount: Int
                if (prim.has("indices")) {
                    val idxAcc = getAccessorData(prim.getInt("indices"))
                    val shortIdx = toShortIndexArray(idxAcc)
                    ibo = makeIbo(shortIdx)
                    indexCount = shortIdx.size
                } else {
                    ibo = null
                    indexCount = posData.count
                }

                val p = Primitive(vbo, nbo, ibo, indexCount, GLES20.GL_TRIANGLES)
                val localAabb = computeLocalAabb(positions)
                return Pair(p, localAabb)
            }

            fun traverse(nodeIndex: Int, parentMatrix: FloatArray) {
                val node = nodes.getJSONObject(nodeIndex)
                val local = FloatArray(16)
                if (node.has("matrix")) {
                    val arr = node.getJSONArray("matrix")
                    for (i in 0 until 16) local[i] = arr.getDouble(i).toFloat()
                } else {
                    val t = if (node.has("translation")) node.getJSONArray("translation") else JSONArray(listOf(0,0,0))
                    val r = if (node.has("rotation")) node.getJSONArray("rotation") else JSONArray(listOf(0,0,0,1))
                    val s = if (node.has("scale")) node.getJSONArray("scale") else JSONArray(listOf(1,1,1))
                    val tx = t.optDouble(0, 0.0).toFloat()
                    val ty = t.optDouble(1, 0.0).toFloat()
                    val tz = t.optDouble(2, 0.0).toFloat()
                    val qx = r.optDouble(0, 0.0).toFloat()
                    val qy = r.optDouble(1, 0.0).toFloat()
                    val qz = r.optDouble(2, 0.0).toFloat()
                    val qw = r.optDouble(3, 1.0).toFloat()
                    val sx = s.optDouble(0, 1.0).toFloat()
                    val sy = s.optDouble(1, 1.0).toFloat()
                    val sz = s.optDouble(2, 1.0).toFloat()
                    val rot = FloatArray(16)
                    quatToMatrix(rot, qx, qy, qz, qw)
                    val scl = FloatArray(16)
                    Matrix.setIdentityM(scl, 0)
                    scl[0] = sx; scl[5] = sy; scl[10] = sz
                    val trs = FloatArray(16)
                    Matrix.multiplyMM(trs, 0, rot, 0, scl, 0)
                    Matrix.setIdentityM(local, 0)
                    System.arraycopy(trs, 0, local, 0, 16)
                    local[12] = tx
                    local[13] = ty
                    local[14] = tz
                }
                val world = FloatArray(16)
                Matrix.multiplyMM(world, 0, parentMatrix, 0, local, 0)

                if (node.has("mesh")) {
                    val meshIndex = node.getInt("mesh")
                    val mesh = meshes.getJSONObject(meshIndex)
                    val prims = mesh.getJSONArray("primitives")
                    for (pi in 0 until prims.length()) {
                        val pair = loadPrimitive(meshIndex, pi)
                        val prim = pair.first
                        val localAabb = pair.second
                        primitiveInstances.add(PrimitiveInstance(prim, world))
                        aabb6[0] = minOf(aabb6[0], localAabb[0])
                        aabb6[1] = minOf(aabb6[1], localAabb[1])
                        aabb6[2] = minOf(aabb6[2], localAabb[2])
                        aabb6[3] = maxOf(aabb6[3], localAabb[3])
                        aabb6[4] = maxOf(aabb6[4], localAabb[4])
                        aabb6[5] = maxOf(aabb6[5], localAabb[5])
                    }
                }

                if (node.has("children")) {
                    val children = node.getJSONArray("children")
                    for (i in 0 until children.length()) {
                        traverse(children.getInt(i), world)
                    }
                }
            }

            val scene = scenes.getJSONObject(sceneIndex)
            val roots = scene.getJSONArray("nodes")
            val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
            for (i in 0 until roots.length()) {
                traverse(roots.getInt(i), identity)
            }

            val min = floatArrayOf(aabb6[0], aabb6[1], aabb6[2])
            val max = floatArrayOf(aabb6[3], aabb6[4], aabb6[5])
            return GltfModel(primitiveInstances, Aabb(min, max))
        }

        private fun compSize(componentType: Int): Int = when (componentType) {
            5120, 5121 -> 1
            5122, 5123 -> 2
            5125, 5126 -> 4
            else -> throw IllegalArgumentException("Unknown component type $componentType")
        }

        private fun elemSize(componentType: Int, type: String): Int {
            val numComp = when (type) {
                "SCALAR" -> 1
                "VEC2" -> 2
                "VEC3" -> 3
                "VEC4" -> 4
                "MAT4" -> 16
                else -> throw IllegalArgumentException("Unsupported accessor type $type")
            }
            return compSize(componentType) * numComp
        }

        private fun sliceBuffer(buffer: ByteBuffer, start: Int, length: Int): ByteBuffer {
            val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            dup.position(start)
            dup.limit(start + length)
            return dup.slice().order(ByteOrder.LITTLE_ENDIAN)
        }

        private fun quatToMatrix(out: FloatArray, x: Float, y: Float, z: Float, w: Float) {
            val xx = x * x
            val yy = y * y
            val zz = z * z
            val xy = x * y
            val xz = x * z
            val yz = y * z
            val wx = w * x
            val wy = w * y
            val wz = w * z

            out[0] = 1f - 2f * (yy + zz)
            out[1] = 2f * (xy + wz)
            out[2] = 2f * (xz - wy)
            out[3] = 0f

            out[4] = 2f * (xy - wz)
            out[5] = 1f - 2f * (xx + zz)
            out[6] = 2f * (yz + wx)
            out[7] = 0f

            out[8] = 2f * (xz + wy)
            out[9] = 2f * (yz - wx)
            out[10] = 1f - 2f * (xx + yy)
            out[11] = 0f

            out[12] = 0f
            out[13] = 0f
            out[14] = 0f
            out[15] = 1f
        }
    }
}
