package com.example.photobooth

import android.content.Context
import org.json.JSONObject

data class PrinterConfig(
    val host: String,
    val port: Int,
    val pathCandidates: List<String>,
    val paperWidthMm: Int,
    val paperHeightMm: Int,
    val advertisedDocumentFormats: List<String> = emptyList(),
) {
    companion object {
        private const val PRINTER_CONFIG_FILE = "printer_config.json"

        fun load(context: Context): PrinterConfig {
            val json = runCatching {
                context.assets.open(PRINTER_CONFIG_FILE).bufferedReader().use { it.readText() }
            }.getOrNull()

            return if (json.isNullOrBlank()) {
                default()
            } else {
                fromJson(JSONObject(json))
            }
        }

        private fun fromJson(root: JSONObject): PrinterConfig {
            val paths = root.optJSONArray("pathCandidates")?.let { array ->
                buildList(array.length()) {
                    for (index in 0 until array.length()) {
                        add(array.getString(index))
                    }
                }
            }.orEmpty().ifEmpty { default().pathCandidates }

            return PrinterConfig(
                host = root.optString("host", default().host),
                port = root.optInt("port", default().port),
                pathCandidates = paths,
                paperWidthMm = root.optInt("paperWidthMm", default().paperWidthMm),
                paperHeightMm = root.optInt("paperHeightMm", default().paperHeightMm),
            )
        }

        private fun default(): PrinterConfig {
            return PrinterConfig(
                host = "192.168.1.100",
                port = 631,
                pathCandidates = listOf(
                    "/ipp/print",
                    "/ipp/port1",
                    "/ipp/printer",
                    "/ipp",
                    "/",
                ),
                paperWidthMm = 102,
                paperHeightMm = 152,
            )
        }
    }
}
