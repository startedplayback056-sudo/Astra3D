package com.astra3d.app

import org.json.JSONArray
import org.json.JSONObject

/** Minimal scene-only snapshot passed to the Rust undo/redo history service. */
data class EditorHistorySnapshot(
    val objects: List<StudioObject>,
    val selectedId: Int
)

object EditorHistoryCodec {
    fun encode(objects: List<StudioObject>, selectedId: Int): String {
        val values = JSONArray()
        objects.forEach { item ->
            values.put(JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("kind", item.kind)
                put("positionX", item.positionX.toDouble())
                put("positionY", item.positionY.toDouble())
                put("positionZ", item.positionZ.toDouble())
                put("rotationX", item.rotationX.toDouble())
                put("rotationY", item.rotationY.toDouble())
                put("rotationZ", item.rotationZ.toDouble())
                put("scaleX", item.scaleX.toDouble())
                put("scaleY", item.scaleY.toDouble())
                put("scaleZ", item.scaleZ.toDouble())
            })
        }
        return JSONObject().put("selectedId", selectedId).put("objects", values).toString()
    }

    fun decode(source: String): EditorHistorySnapshot {
        val root = JSONObject(source)
        val values = root.getJSONArray("objects")
        require(values.length() in 1..1000) { "Invalid scene history snapshot." }
        val objects = ArrayList<StudioObject>(values.length())
        for (index in 0 until values.length()) {
            val item = values.getJSONObject(index)
            objects += StudioObject(
                id = item.getInt("id"),
                name = item.getString("name"),
                kind = item.getInt("kind"),
                positionX = item.optDouble("positionX", 0.0).toFloat(),
                positionY = item.optDouble("positionY", 0.0).toFloat(),
                positionZ = item.optDouble("positionZ", 0.0).toFloat(),
                rotationX = item.optDouble("rotationX", 0.0).toFloat(),
                rotationY = item.optDouble("rotationY", 0.0).toFloat(),
                rotationZ = item.optDouble("rotationZ", 0.0).toFloat(),
                scaleX = item.optDouble("scaleX", 1.0).toFloat(),
                scaleY = item.optDouble("scaleY", 1.0).toFloat(),
                scaleZ = item.optDouble("scaleZ", 1.0).toFloat()
            )
        }
        val selected = root.optInt("selectedId", objects.first().id)
        return EditorHistorySnapshot(objects, selected)
    }
}
