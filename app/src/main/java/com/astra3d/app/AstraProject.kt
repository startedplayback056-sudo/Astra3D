package com.astra3d.app

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Editable object record used by the mobile editor and the GLB snapshot writer. */
data class StudioObject(
    val id: Int,
    val name: String,
    val kind: Int,
    val positionX: Float = 0f,
    val positionY: Float = 0f,
    val positionZ: Float = 0f,
    val rotationX: Float = 0f,
    val rotationY: Float = 0f,
    val rotationZ: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val scaleZ: Float = 1f
)

data class AstraProjectSnapshot(
    val projectName: String,
    val objects: List<StudioObject>,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    val colorA: Float,
    val metallic: Float,
    val roughness: Float,
    val textureBase64: String?,
    val textureMimeType: String?,
    val textureName: String,
    val autoRotate: Boolean,
    val videoResolution: String,
    val videoFps: Int,
    val videoDuration: Float
)

/** Versioned JSON-based native project container. Texture data remains embedded for portability. */
object AstraProjectCodec {
    const val MAX_PROJECT_BYTES = 48 * 1024 * 1024
    private const val SCHEMA_VERSION = 1
    private const val MAX_TEXTURE_BYTES = 32 * 1024 * 1024

    fun encode(snapshot: AstraProjectSnapshot): String {
        require(snapshot.objects.isNotEmpty()) { "Project must contain at least one object." }
        require(snapshot.objects.size <= 1000) { "Project cannot contain more than 1000 objects." }
        val nodes = JSONArray()
        snapshot.objects.forEach { item ->
            nodes.put(JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("kind", item.kind)
                put("position", JSONArray().put(item.positionX.toDouble()).put(item.positionY.toDouble()).put(item.positionZ.toDouble()))
                put("rotationEuler", JSONArray().put(item.rotationX.toDouble()).put(item.rotationY.toDouble()).put(item.rotationZ.toDouble()))
                put("scale", JSONArray().put(item.scaleX.toDouble()).put(item.scaleY.toDouble()).put(item.scaleZ.toDouble()))
            })
        }
        val material = JSONObject().apply {
            put("baseColor", JSONArray().put(snapshot.colorR.toDouble()).put(snapshot.colorG.toDouble()).put(snapshot.colorB.toDouble()).put(snapshot.colorA.toDouble()))
            put("metallic", snapshot.metallic.toDouble())
            put("roughness", snapshot.roughness.toDouble())
            put("textureName", snapshot.textureName)
            if (!snapshot.textureBase64.isNullOrBlank() && !snapshot.textureMimeType.isNullOrBlank()) {
                put("baseColorTextureBase64", snapshot.textureBase64)
                put("baseColorTextureMimeType", snapshot.textureMimeType)
            }
        }
        return JSONObject().apply {
            put("format", "astra3d-project")
            put("schemaVersion", SCHEMA_VERSION)
            put("applicationVersion", "0.4.0")
            put("projectName", snapshot.projectName)
            put("objects", nodes)
            put("material", material)
            put("preview", JSONObject().apply {
                put("autoRotate", snapshot.autoRotate)
                put("videoResolution", snapshot.videoResolution)
                put("videoFps", snapshot.videoFps)
                put("videoDuration", snapshot.videoDuration.toDouble())
            })
        }.toString(2)
    }

    fun decode(input: InputStream): AstraProjectSnapshot {
        val output = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(chunk)
            if (count < 0) break
            if (count == 0) continue
            total += count
            require(total <= MAX_PROJECT_BYTES) { "Project file exceeds 48 MiB." }
            output.write(chunk, 0, count)
        }
        return decode(String(output.toByteArray(), Charsets.UTF_8))
    }

    fun validateTexture(bytes: ByteArray, mimeType: String) {
        require(bytes.isNotEmpty() && bytes.size <= MAX_TEXTURE_BYTES) { "Texture must be between 1 byte and 32 MiB." }
        val isPng = bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        )
        val isJpeg = bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        require((mimeType == "image/png" && isPng) || (mimeType == "image/jpeg" && isJpeg)) {
            "Texture bytes do not match the declared PNG/JPEG type."
        }
    }

    fun decode(source: String): AstraProjectSnapshot {
        require(source.toByteArray(Charsets.UTF_8).size <= MAX_PROJECT_BYTES) { "Project file exceeds 48 MiB." }
        val root = JSONObject(source)
        require(root.optString("format") == "astra3d-project") { "This is not an Astra3D project file." }
        require(root.optInt("schemaVersion", -1) == SCHEMA_VERSION) { "Unsupported Astra3D project version." }
        val sourceNodes = root.optJSONArray("objects") ?: error("Project has no object list.")
        require(sourceNodes.length() in 1..1000) { "Project must contain between 1 and 1000 objects." }
        val usedIds = HashSet<Int>()
        val objects = ArrayList<StudioObject>(sourceNodes.length())
        for (index in 0 until sourceNodes.length()) {
            val item = sourceNodes.getJSONObject(index)
            val id = item.optInt("id", index + 1)
            require(id in 1..1_000_000_000 && usedIds.add(id)) { "Object IDs must be positive, bounded, and unique." }
            val name = item.optString("name", "Object ${index + 1}").trim().take(64)
            require(name.isNotEmpty()) { "Object ${index + 1} has an empty name." }
            val kind = item.optInt("kind", 0)
            require(kind in 0..2) { "Object '$name' has an unsupported primitive type." }
            val position = item.optJSONArray("position") ?: JSONArray()
            val rotation = item.optJSONArray("rotationEuler") ?: JSONArray()
            val scale = item.optJSONArray("scale") ?: JSONArray()
            val p = float3(position, 0f, 0f, 0f, "position")
            val r = float3(rotation, 0f, 0f, 0f, "rotation")
            val s = float3(scale, 1f, 1f, 1f, "scale")
            require(s.all { it in 0.01f..100f }) { "Object '$name' has an invalid scale." }
            require(r.all { kotlin.math.abs(it) <= 360000f }) { "Object '$name' rotation is out of range." }
            objects += StudioObject(id, name, kind, p[0], p[1], p[2], r[0], r[1], r[2], s[0], s[1], s[2])
        }

        val material = root.optJSONObject("material") ?: JSONObject()
        val color = material.optJSONArray("baseColor") ?: JSONArray()
        val rgba = float4(color, 0.82f, 0.90f, 0.86f, 1f)
        require(rgba.all { it in 0f..1f }) { "Material color values must be between 0 and 1." }
        val metallicRaw = material.optDouble("metallic", 0.05).toFloat()
        val roughnessRaw = material.optDouble("roughness", 0.62).toFloat()
        require(metallicRaw.isFinite() && roughnessRaw.isFinite()) { "Material factors must be finite numbers." }
        val metallic = metallicRaw.coerceIn(0f, 1f)
        val roughness = roughnessRaw.coerceIn(0f, 1f)
        val texture = material.optString("baseColorTextureBase64").takeIf { it.isNotBlank() }
        val textureMime = material.optString("baseColorTextureMimeType").takeIf { it.isNotBlank() }
        if (texture != null) {
            require(textureMime == "image/png" || textureMime == "image/jpeg") { "Texture MIME type must be PNG or JPEG." }
            require(texture.length <= 45 * 1024 * 1024) { "Embedded texture is too large." }
            val decoded = try { Base64.getDecoder().decode(texture) } catch (_: IllegalArgumentException) {
                error("Embedded texture data is invalid.")
            }
            validateTexture(decoded, textureMime!!)
        }
        val preview = root.optJSONObject("preview") ?: JSONObject()
        val resolution = preview.optString("videoResolution", "720p").let { if (it == "1080p") it else "720p" }
        val fps = preview.optInt("videoFps", 30).let { if (it in listOf(24, 30, 60)) it else 30 }
        val durationRaw = preview.optDouble("videoDuration", 5.0).toFloat()
        require(durationRaw.isFinite()) { "Video duration must be a finite number." }
        val duration = durationRaw.coerceIn(3f, 20f)
        return AstraProjectSnapshot(
            projectName = root.optString("projectName", "Untitled Project").trim().ifBlank { "Untitled Project" }.take(80),
            objects = objects,
            colorR = rgba[0], colorG = rgba[1], colorB = rgba[2], colorA = rgba[3],
            metallic = metallic, roughness = roughness,
            textureBase64 = texture, textureMimeType = textureMime,
            textureName = material.optString("textureName", "Imported Texture").take(128),
            autoRotate = preview.optBoolean("autoRotate", false),
            videoResolution = resolution, videoFps = fps, videoDuration = duration
        )
    }

    private fun float3(array: JSONArray, x: Float, y: Float, z: Float, label: String): FloatArray {
        val values = floatArrayOf(
            array.optDouble(0, x.toDouble()).toFloat(),
            array.optDouble(1, y.toDouble()).toFloat(),
            array.optDouble(2, z.toDouble()).toFloat()
        )
        require(values.all { it.isFinite() && kotlin.math.abs(it) <= 100000f }) { "Invalid $label values." }
        return values
    }

    private fun float4(array: JSONArray, x: Float, y: Float, z: Float, w: Float): FloatArray {
        val values = floatArrayOf(
            array.optDouble(0, x.toDouble()).toFloat(),
            array.optDouble(1, y.toDouble()).toFloat(),
            array.optDouble(2, z.toDouble()).toFloat(),
            array.optDouble(3, w.toDouble()).toFloat()
        )
        require(values.all { it.isFinite() }) { "Invalid material color." }
        return values
    }
}
