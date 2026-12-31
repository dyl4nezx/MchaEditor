package com.dylnezx.matcha.animator.engine.model3d

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class ObjPart(
    val name: String,
    val triCount: Int,
    val materialName: String? = null
)

class ObjMesh(
    val triCount: Int,
    val vertexCount: Int,
    val positions: FloatArray, // triCount * 9 (x,y,z * 3)
    val uvs: FloatArray,       // triCount * 6 (u,v * 3)
    val normals: FloatArray,   // triCount * 9 (nx,ny,nz * 3)
    val hasUvs: Boolean,
    val meshHash: Int,
    val parts: List<ObjPart> = listOf(ObjPart("default", triCount)),
    val triPartIndices: IntArray = IntArray(triCount)
)

object ObjParser {
    private const val TAG = "ObjParser"
    private const val MAX_TRIANGLES = 120_000

    private data class RawPartKey(
        val objName: String?,
        val groupName: String?,
        val materialName: String?
    )

    fun parse(text: String): ObjMesh {
        return parse(text.byteInputStream())
    }

    fun parse(inputStream: InputStream): ObjMesh {
        val rawPositions = ArrayList<Float>(1024)
        val rawUvs = ArrayList<Float>(1024)
        val rawNormals = ArrayList<Float>(1024)

        val triPos = ArrayList<Float>(2048)
        val triUv = ArrayList<Float>(1536)
        val triNorm = ArrayList<Float>(2048)
        val triRawPart = ArrayList<Int>(512)

        val rawPartKeys = ArrayList<RawPartKey>()
        val rawPartLookup = HashMap<RawPartKey, Int>()
        var currentObjName: String? = null
        var currentGroupName: String? = null
        var currentMaterialName: String? = null

        var anyUvProvided = false
        var triCount = 0

        fun activeRawPartIndex(): Int {
            val key = RawPartKey(currentObjName, currentGroupName, currentMaterialName)
            return rawPartLookup.getOrPut(key) {
                val idx = rawPartKeys.size
                rawPartKeys.add(key)
                idx
            }
        }

        BufferedReader(InputStreamReader(inputStream)).use { reader ->
            var line: String? = reader.readLine()
            while (line != null) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    line = reader.readLine()
                    continue
                }

                when {
                    trimmed.startsWith("o ") || trimmed.startsWith("o\t") -> {
                        val name = trimmed.substring(1).trim()
                        currentObjName = name.takeIf { it.isNotEmpty() }
                        currentGroupName = null
                    }
                    trimmed.startsWith("g ") || trimmed.startsWith("g\t") -> {
                        val rawName = trimmed.substring(1).trim().replace(Regex("\\s+"), " ")
                        currentGroupName = if (rawName.isEmpty() || rawName.equals("off", ignoreCase = true)) {
                            null
                        } else {
                            rawName
                        }
                    }
                    trimmed.startsWith("usemtl ") || trimmed.startsWith("usemtl\t") -> {
                        val matName = trimmed.substring(6).trim()
                        currentMaterialName = matName.takeIf { it.isNotEmpty() }
                    }
                    trimmed.startsWith("v ") || trimmed.startsWith("v\t") -> {
                        val parts = trimmed.split(Regex("\\s+"))
                        if (parts.size >= 4) {
                            rawPositions.add(parts[1].toFloatOrNull() ?: 0f)
                            rawPositions.add(parts[2].toFloatOrNull() ?: 0f)
                            rawPositions.add(parts[3].toFloatOrNull() ?: 0f)
                        }
                    }
                    trimmed.startsWith("vt ") || trimmed.startsWith("vt\t") -> {
                        val parts = trimmed.split(Regex("\\s+"))
                        if (parts.size >= 3) {
                            rawUvs.add(parts[1].toFloatOrNull() ?: 0f)
                            rawUvs.add(parts[2].toFloatOrNull() ?: 0f)
                            anyUvProvided = true
                        }
                    }
                    trimmed.startsWith("vn ") || trimmed.startsWith("vn\t") -> {
                        val parts = trimmed.split(Regex("\\s+"))
                        if (parts.size >= 4) {
                            val nx = parts[1].toFloatOrNull() ?: 0f
                            val ny = parts[2].toFloatOrNull() ?: 0f
                            val nz = parts[3].toFloatOrNull() ?: 1f
                            val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
                            rawNormals.add(nx / len)
                            rawNormals.add(ny / len)
                            rawNormals.add(nz / len)
                        }
                    }
                    trimmed.startsWith("f ") || trimmed.startsWith("f\t") -> {
                        if (triCount < MAX_TRIANGLES) {
                            val parts = trimmed.split(Regex("\\s+"))
                            if (parts.size >= 4) {
                                val vCount = rawPositions.size / 3
                                val vtCount = rawUvs.size / 2
                                val vnCount = rawNormals.size / 3

                                val faceVerts = IntArray(parts.size - 1)
                                val faceUvs = IntArray(parts.size - 1)
                                val faceNorms = IntArray(parts.size - 1)
                                var validFace = true

                                for (k in 1 until parts.size) {
                                    val tokens = parts[k].split("/")
                                    val vRaw = tokens[0].toIntOrNull()
                                    if (vRaw == null || vRaw == 0) {
                                        validFace = false
                                        break
                                    }
                                    val vIdx = if (vRaw > 0) vRaw - 1 else vCount + vRaw
                                    if (vIdx < 0 || vIdx >= vCount) {
                                        validFace = false
                                        break
                                    }
                                    faceVerts[k - 1] = vIdx

                                    val vtRaw = tokens.getOrNull(1)?.toIntOrNull()
                                    faceUvs[k - 1] = if (vtRaw != null && vtRaw != 0) {
                                        val idx = if (vtRaw > 0) vtRaw - 1 else vtCount + vtRaw
                                        if (idx in 0 until vtCount) idx else -1
                                    } else -1

                                    val vnRaw = tokens.getOrNull(2)?.toIntOrNull()
                                    faceNorms[k - 1] = if (vnRaw != null && vnRaw != 0) {
                                        val idx = if (vnRaw > 0) vnRaw - 1 else vnCount + vnRaw
                                        if (idx in 0 until vnCount) idx else -1
                                    } else -1
                                }

                                if (validFace) {
                                    val partIdx = activeRawPartIndex()
                                    // Fan triangulation for triangles, quads, and n-gons
                                    for (i in 1 until faceVerts.size - 1) {
                                        if (triCount >= MAX_TRIANGLES) break
                                        val i0 = faceVerts[0]
                                        val i1 = faceVerts[i]
                                        val i2 = faceVerts[i + 1]

                                        val x0 = rawPositions[i0 * 3]
                                        val y0 = rawPositions[i0 * 3 + 1]
                                        val z0 = rawPositions[i0 * 3 + 2]
                                        val x1 = rawPositions[i1 * 3]
                                        val y1 = rawPositions[i1 * 3 + 1]
                                        val z1 = rawPositions[i1 * 3 + 2]
                                        val x2 = rawPositions[i2 * 3]
                                        val y2 = rawPositions[i2 * 3 + 1]
                                        val z2 = rawPositions[i2 * 3 + 2]

                                        triPos.add(x0); triPos.add(y0); triPos.add(z0)
                                        triPos.add(x1); triPos.add(y1); triPos.add(z1)
                                        triPos.add(x2); triPos.add(y2); triPos.add(z2)

                                        // UVs (or planar fallback later)
                                        val uIndices = intArrayOf(faceUvs[0], faceUvs[i], faceUvs[i + 1])
                                        for (uvIdx in uIndices) {
                                            if (uvIdx >= 0) {
                                                triUv.add(rawUvs[uvIdx * 2])
                                                triUv.add(rawUvs[uvIdx * 2 + 1])
                                            } else {
                                                triUv.add(Float.NaN)
                                                triUv.add(Float.NaN)
                                            }
                                        }

                                        // Normals (compute face normal fallback if missing)
                                        val n0 = faceNorms[0]
                                        val n1 = faceNorms[i]
                                        val n2 = faceNorms[i + 1]
                                        if (n0 >= 0 && n1 >= 0 && n2 >= 0) {
                                            triNorm.add(rawNormals[n0 * 3]); triNorm.add(rawNormals[n0 * 3 + 1]); triNorm.add(rawNormals[n0 * 3 + 2])
                                            triNorm.add(rawNormals[n1 * 3]); triNorm.add(rawNormals[n1 * 3 + 1]); triNorm.add(rawNormals[n1 * 3 + 2])
                                            triNorm.add(rawNormals[n2 * 3]); triNorm.add(rawNormals[n2 * 3 + 1]); triNorm.add(rawNormals[n2 * 3 + 2])
                                        } else {
                                            val ux = x1 - x0; val uy = y1 - y0; val uz = z1 - z0
                                            val vx = x2 - x0; val vy = y2 - y0; val vz = z2 - z0
                                            val fnx = uy * vz - uz * vy
                                            val fny = uz * vx - ux * vz
                                            val fnz = ux * vy - uy * vx
                                            val flen = sqrt(fnx * fnx + fny * fny + fnz * fnz).coerceAtLeast(1e-6f)
                                            val nx = fnx / flen
                                            val ny = fny / flen
                                            val nz = fnz / flen
                                            triNorm.add(nx); triNorm.add(ny); triNorm.add(nz)
                                            triNorm.add(nx); triNorm.add(ny); triNorm.add(nz)
                                            triNorm.add(nx); triNorm.add(ny); triNorm.add(nz)
                                        }
                                        triRawPart.add(partIdx)
                                        triCount++
                                    }
                                }
                            }
                        }
                    }
                }
                line = reader.readLine()
            }
        }

        if (triCount == 0) {
            throw IllegalArgumentException("OBJ file contains no valid faces or geometry")
        }

        // Resolve human-readable unique part names from non-empty (obj, group, material) buckets
        val rawPartCounts = IntArray(rawPartKeys.size)
        for (i in 0 until triRawPart.size) {
            rawPartCounts[triRawPart[i]]++
        }

        val primaryByRaw = Array(rawPartKeys.size) { idx ->
            val k = rawPartKeys[idx]
            k.groupName ?: k.objName ?: k.materialName ?: "default"
        }
        val matsByPrimary = HashMap<String, MutableSet<String>>()
        val objsByGroup = HashMap<String, MutableSet<String>>()
        for (idx in rawPartKeys.indices) {
            if (rawPartCounts[idx] <= 0) continue
            val k = rawPartKeys[idx]
            val primary = primaryByRaw[idx]
            k.materialName?.let { matsByPrimary.getOrPut(primary) { LinkedHashSet() }.add(it) }
            if (k.groupName != null && k.objName != null) {
                objsByGroup.getOrPut(k.groupName) { LinkedHashSet() }.add(k.objName)
            }
        }

        val resolvedNames = Array(rawPartKeys.size) { idx ->
            val k = rawPartKeys[idx]
            val primary = primaryByRaw[idx]
            val base = if (k.groupName != null && k.objName != null && (objsByGroup[k.groupName]?.size ?: 0) > 1) {
                "${k.objName} / ${k.groupName}"
            } else {
                primary
            }
            val matSet = matsByPrimary[primary]
            if (k.materialName != null && matSet != null && matSet.size > 1 && base != k.materialName) {
                "$base / ${k.materialName}"
            } else {
                base
            }
        }

        val finalPartLookup = LinkedHashMap<String, Int>()
        val finalPartCounts = ArrayList<Int>()
        val finalPartMaterials = ArrayList<String?>()
        val rawToFinalPart = IntArray(rawPartKeys.size)
        for (idx in rawPartKeys.indices) {
            if (rawPartCounts[idx] <= 0) continue
            val name = resolvedNames[idx]
            val finalIdx = finalPartLookup.getOrPut(name) {
                finalPartCounts.add(0)
                finalPartMaterials.add(rawPartKeys[idx].materialName)
                finalPartCounts.size - 1
            }
            rawToFinalPart[idx] = finalIdx
            finalPartCounts[finalIdx] += rawPartCounts[idx]
            if (finalPartMaterials[finalIdx] == null && rawPartKeys[idx].materialName != null) {
                finalPartMaterials[finalIdx] = rawPartKeys[idx].materialName
            }
        }

        val partsList = finalPartLookup.entries.map { (name, fIdx) ->
            ObjPart(name = name, triCount = finalPartCounts[fIdx], materialName = finalPartMaterials[fIdx])
        }
        val triPartIndices = IntArray(triCount) { i -> rawToFinalPart[triRawPart[i]] }

        // Normalize bounding box to [-1, 1] centered at origin
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (i in 0 until triPos.size step 3) {
            val x = triPos[i]; val y = triPos[i + 1]; val z = triPos[i + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        val halfExtent = max(max(maxX - minX, maxY - minY), maxZ - minZ).coerceAtLeast(1e-5f) * 0.5f
        val invScale = 1f / halfExtent

        val posArray = FloatArray(triPos.size)
        for (i in 0 until triPos.size step 3) {
            posArray[i] = (triPos[i] - cx) * invScale
            posArray[i + 1] = (triPos[i + 1] - cy) * invScale
            posArray[i + 2] = (triPos[i + 2] - cz) * invScale
        }

        val uvArray = FloatArray(triUv.size)
        for (i in 0 until triUv.size step 2) {
            if (triUv[i].isNaN()) {
                // Planar UV fallback from normalized X/Y
                val vBase = (i / 2) * 3
                uvArray[i] = (posArray[vBase] + 1f) * 0.5f
                uvArray[i + 1] = (posArray[vBase + 1] + 1f) * 0.5f
            } else {
                uvArray[i] = triUv[i]
                uvArray[i + 1] = triUv[i + 1]
            }
        }

        val normArray = triNorm.toFloatArray()
        val hash = ((triCount * 31 + posArray.contentHashCode()) * 31 + partsList.hashCode()) * 31 +
            triPartIndices.contentHashCode()
        Log.d(TAG, "Parsed OBJ: $triCount triangles, ${rawPositions.size / 3} vertices, ${partsList.size} parts, hasUvs=$anyUvProvided")

        return ObjMesh(
            triCount = triCount,
            vertexCount = rawPositions.size / 3,
            positions = posArray,
            uvs = uvArray,
            normals = normArray,
            hasUvs = anyUvProvided,
            meshHash = hash,
            parts = partsList,
            triPartIndices = triPartIndices
        )
    }
}

object BuiltInObjPresets {
    fun getPresetObjText(presetUri: String): String? {
        return when (presetUri) {
            "preset://cube" -> CUBE_OBJ
            "preset://pyramid" -> PYRAMID_OBJ
            "preset://diamond" -> OCTAHEDRON_OBJ
            "preset://torus" -> generateTorusObj(1.0f, 0.42f, 24, 16)
            "preset://sphere" -> generateSphereObj(1.0f, 20, 14)
            else -> null
        }
    }

    fun getPresetDisplayName(presetUri: String): String {
        return when (presetUri) {
            "preset://cube" -> "3D Cube"
            "preset://pyramid" -> "3D Pyramid"
            "preset://diamond" -> "3D Diamond"
            "preset://torus" -> "3D Torus"
            "preset://sphere" -> "3D Sphere"
            else -> "3D Model"
        }
    }

    private const val CUBE_OBJ = """
# MatchaAnimate Cube
v -1 -1  1
v  1 -1  1
v  1  1  1
v -1  1  1
v -1 -1 -1
v  1 -1 -1
v  1  1 -1
v -1  1 -1
vt 0 0
vt 1 0
vt 1 1
vt 0 1
vn  0  0  1
vn  0  0 -1
vn  0  1  0
vn  0 -1  0
vn  1  0  0
vn -1  0  0
f 1/1/1 2/2/1 3/3/1 4/4/1
f 6/1/2 5/2/2 8/3/2 7/4/2
f 4/1/3 3/2/3 7/3/3 8/4/3
f 5/1/4 6/2/4 2/3/4 1/4/4
f 2/1/5 6/2/5 7/3/5 3/4/5
f 5/1/6 1/2/6 4/3/6 8/4/6
"""

    private const val PYRAMID_OBJ = """
# MatchaAnimate Pyramid
v  0  1  0
v -1 -1  1
v  1 -1  1
v  1 -1 -1
v -1 -1 -1
vt 0.5 1.0
vt 0.0 0.0
vt 1.0 0.0
vt 0.0 1.0
vt 1.0 1.0
f 1/1 2/2 3/3
f 1/1 3/2 4/3
f 1/1 4/2 5/3
f 1/1 5/2 2/3
f 5/4 4/5 3/3 2/2
"""

    private const val OCTAHEDRON_OBJ = """
# MatchaAnimate Diamond Octahedron
v  0  1.2  0
v  0 -1.2  0
v  1  0  0
v -1  0  0
v  0  0  1
v  0  0 -1
vt 0.5 1.0
vt 0.0 0.0
vt 1.0 0.0
f 1/1 5/2 3/3
f 1/1 3/2 6/3
f 1/1 6/2 4/3
f 1/1 4/2 5/3
f 2/1 3/2 5/3
f 2/1 6/2 3/3
f 2/1 4/2 6/3
f 2/1 5/2 4/3
"""

    private fun generateTorusObj(majorR: Float, minorR: Float, segMajor: Int, segMinor: Int): String {
        val sb = StringBuilder()
        for (i in 0..segMajor) {
            val u = i.toFloat() / segMajor
            val theta = u * 2f * PI.toFloat()
            val cosT = cos(theta)
            val sinT = sin(theta)
            for (j in 0..segMinor) {
                val v = j.toFloat() / segMinor
                val phi = v * 2f * PI.toFloat()
                val cosP = cos(phi)
                val sinP = sin(phi)
                val x = (majorR + minorR * cosP) * cosT
                val y = minorR * sinP
                val z = (majorR + minorR * cosP) * sinT
                sb.append("v $x $y $z\n")
                sb.append("vt $u $v\n")
                val nx = cosP * cosT
                val ny = sinP
                val nz = cosP * sinT
                sb.append("vn $nx $ny $nz\n")
            }
        }
        val stride = segMinor + 1
        for (i in 0 until segMajor) {
            for (j in 0 until segMinor) {
                val a = i * stride + j + 1
                val b = (i + 1) * stride + j + 1
                val c = (i + 1) * stride + (j + 1) + 1
                val d = i * stride + (j + 1) + 1
                sb.append("f $a/$a/$a $b/$b/$b $c/$c/$c $d/$d/$d\n")
            }
        }
        return sb.toString()
    }

    private fun generateSphereObj(radius: Float, slices: Int, stacks: Int): String {
        val sb = StringBuilder()
        for (i in 0..stacks) {
            val v = i.toFloat() / stacks
            val phi = v * PI.toFloat()
            val sinPhi = sin(phi)
            val cosPhi = cos(phi)
            for (j in 0..slices) {
                val u = j.toFloat() / slices
                val theta = u * 2f * PI.toFloat()
                val x = cos(theta) * sinPhi
                val y = cosPhi
                val z = sin(theta) * sinPhi
                sb.append("v ${x * radius} ${y * radius} ${z * radius}\n")
                sb.append("vt $u ${1f - v}\n")
                sb.append("vn $x $y $z\n")
            }
        }
        val stride = slices + 1
        for (i in 0 until stacks) {
            for (j in 0 until slices) {
                val a = i * stride + j + 1
                val b = (i + 1) * stride + j + 1
                val c = (i + 1) * stride + (j + 1) + 1
                val d = i * stride + (j + 1) + 1
                sb.append("f $a/$a/$a $b/$b/$b $c/$c/$c $d/$d/$d\n")
            }
        }
        return sb.toString()
    }
}

object ObjMeshCache {
    private const val TAG = "ObjMeshCache"
    private val cache = ConcurrentHashMap<String, ObjMesh>()
    private val failedUris = ConcurrentHashMap<String, Boolean>()

    fun getMesh(context: Context?, uriString: String): ObjMesh? {
        if (uriString.isBlank() || uriString.startsWith("missing_")) return null
        cache[uriString]?.let { return it }
        if (failedUris.containsKey(uriString)) return null

        return try {
            val mesh = if (uriString.startsWith("preset://")) {
                val text = BuiltInObjPresets.getPresetObjText(uriString)
                    ?: throw IllegalArgumentException("Unknown 3D preset: $uriString")
                ObjParser.parse(text)
            } else if (uriString.startsWith("file://")) {
                val file = File(Uri.parse(uriString).path ?: "")
                file.inputStream().use { ObjParser.parse(it) }
            } else {
                val ctx = context ?: return null
                ctx.contentResolver.openInputStream(Uri.parse(uriString))?.use { ObjParser.parse(it) }
                    ?: throw IllegalStateException("Could not open OBJ stream for $uriString")
            }
            cache[uriString] = mesh
            mesh
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load OBJ mesh: $uriString", e)
            failedUris[uriString] = true
            null
        }
    }

    fun invalidate(uriString: String) {
        cache.remove(uriString)
        failedUris.remove(uriString)
    }

    fun copyObjToInternalStorage(context: Context, sourceUri: Uri, layerId: String): Pair<String, ObjMesh> {
        val dir = File(context.filesDir, "models_3d").apply { mkdirs() }
        val destFile = File(dir, "${layerId}_${System.currentTimeMillis()}.obj")
        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            destFile.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("Unable to read selected .obj file")

        val mesh = destFile.inputStream().use { ObjParser.parse(it) }
        val fileUri = Uri.fromFile(destFile).toString()
        cache[fileUri] = mesh
        return fileUri to mesh
    }
}
