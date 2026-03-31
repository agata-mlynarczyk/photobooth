package com.example.photobooth

import android.content.Context
import android.graphics.Color
import androidx.annotation.ColorInt
import org.json.JSONArray
import org.json.JSONObject

data class PhotoSlot(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

data class FrameSpec(
    val outputWidth: Int,
    val outputHeight: Int,
    @ColorInt val backgroundColor: Int,
    val overlayAsset: String?,
    val backgroundAsset: String?,
    val slots: List<PhotoSlot>,
) {
    companion object {
        private const val FRAME_SPEC_FILE = "frame_spec.json"

        fun load(context: Context): FrameSpec {
            val assetManager = context.assets
            val json = runCatching {
                assetManager.open(FRAME_SPEC_FILE).bufferedReader().use { it.readText() }
            }.getOrNull()

            return if (json.isNullOrBlank()) {
                default()
            } else {
                fromJson(JSONObject(json))
            }
        }

        private fun fromJson(root: JSONObject): FrameSpec {
            val outputWidth = root.optInt("outputWidth", 1800)
            val outputHeight = root.optInt("outputHeight", 2400)
            val backgroundColor = Color.parseColor(root.optString("backgroundColor", "#FFF7F0"))
            val overlayAsset = root.optString("overlayAsset").ifBlank { null }
            val backgroundAsset = root.optString("backgroundAsset").ifBlank { null }
            val slots = root.optJSONArray("slots")?.toSlots() ?: default().slots

            return FrameSpec(
                outputWidth = outputWidth,
                outputHeight = outputHeight,
                backgroundColor = backgroundColor,
                overlayAsset = overlayAsset,
                backgroundAsset = backgroundAsset,
                slots = slots,
            )
        }

        private fun JSONArray.toSlots(): List<PhotoSlot> {
            return buildList(length()) {
                for (index in 0 until length()) {
                    val slot = getJSONObject(index)
                    add(
                        PhotoSlot(
                            x = slot.getInt("x"),
                            y = slot.getInt("y"),
                            width = slot.getInt("width"),
                            height = slot.getInt("height"),
                        ),
                    )
                }
            }
        }

        fun default(): FrameSpec {
            return FrameSpec(
                outputWidth = 1224,
                outputHeight = 1836,
                backgroundColor = Color.parseColor("#FFF7F0"),
                overlayAsset = null,
                backgroundAsset = null,
                slots = listOf(
                    PhotoSlot(x = 68, y = 67, width = 511, height = 712),
                    PhotoSlot(x = 646, y = 67, width = 511, height = 712),
                    PhotoSlot(x = 67, y = 847, width = 511, height = 712),
                    PhotoSlot(x = 645, y = 847, width = 511, height = 712),
                ),
            )
        }
    }
}
