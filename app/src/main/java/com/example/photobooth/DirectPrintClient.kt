package com.example.photobooth

import android.graphics.Bitmap
import android.graphics.pdf.PdfDocument
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

data class PrintSubmission(
    val endpointPath: String,
    val documentFormat: String,
    val jobId: Int?,
)

object DirectPrintClient {
    private val nextRequestId = AtomicInteger(1)

    fun submit(bitmap: Bitmap, printerConfig: PrinterConfig, copies: Int = 1): PrintSubmission {
        val jpegPayload = bitmap.toJpegBytes()
        val pdfPayload = bitmap.toPdfBytes(printerConfig.paperWidthMm, printerConfig.paperHeightMm)

        val discoveryErrors = mutableListOf<String>()
        val endpoints = printerConfig.pathCandidates.mapNotNull { candidate ->
            try {
                val response = callIpp(
                    printerConfig = printerConfig,
                    path = candidate,
                    body = buildGetPrinterAttributesRequest(printerConfig, candidate),
                )
                if (!response.isSuccessful) {
                    discoveryErrors += "$candidate: ipp-status=${response.statusCode}"
                    null
                } else {
                    DiscoveredEndpoint(
                        path = candidate,
                        documentFormats = response.attributes["document-format-supported"].orEmpty().map { it.lowercase() },
                        media = response.attributes["media-supported"].orEmpty().map { it.lowercase() },
                    )
                }
            } catch (exception: Exception) {
                discoveryErrors += "$candidate: ${exception.message ?: "request failed"}"
                null
            }
        }

        val preferredEndpoint = endpoints.firstOrNull()
        val preferredFormats = when {
            preferredEndpoint?.documentFormats?.isNotEmpty() == true -> preferredEndpoint.documentFormats
            printerConfig.advertisedDocumentFormats.isNotEmpty() -> printerConfig.advertisedDocumentFormats
            else -> emptyList()
        }
        val payloads = when {
            preferredFormats.contains("image/jpeg") -> listOf(
                PrintPayload("image/jpeg", jpegPayload),
                PrintPayload("application/pdf", pdfPayload),
            )
            preferredFormats.contains("application/pdf") -> listOf(
                PrintPayload("application/pdf", pdfPayload),
                PrintPayload("image/jpeg", jpegPayload),
            )
            else -> listOf(
                PrintPayload("image/jpeg", jpegPayload),
                PrintPayload("application/pdf", pdfPayload),
            )
        }

        val candidatePaths = if (endpoints.isNotEmpty()) {
            endpoints.map { it.path }
        } else {
            printerConfig.pathCandidates
        }

        val printErrors = mutableListOf<String>()
        for (path in candidatePaths) {
            val endpoint = endpoints.firstOrNull { it.path == path }
            for (payload in payloads) {
                for (mediaKeyword in selectMediaKeywords(endpoint?.media.orEmpty())) {
                    try {
                        val body = buildPrintJobRequest(
                            printerConfig = printerConfig,
                            path = path,
                            payload = payload,
                            mediaKeyword = mediaKeyword,
                            copies = copies.coerceIn(1, 4),
                        )
                        val response = callIpp(printerConfig, path, body)
                        if (response.isSuccessful) {
                            val jobId = response.attributes["job-id"]?.firstOrNull()?.toIntOrNull()
                            return PrintSubmission(
                                endpointPath = path,
                                documentFormat = payload.documentFormat,
                                jobId = jobId,
                            )
                        }
                        printErrors += "$path ${payload.documentFormat}: ipp-status=${response.statusCode}"
                    } catch (exception: Exception) {
                        printErrors += "$path ${payload.documentFormat}: ${exception.message ?: "request failed"}"
                    }
                }
            }
        }

        val details = (discoveryErrors + printErrors).joinToString(separator = " | ")
        throw IllegalStateException(
            if (details.isBlank()) {
                "No working IPP endpoint found for ${printerConfig.host}"
            } else {
                "Direct print failed: $details"
            },
        )
    }

    private fun callIpp(
        printerConfig: PrinterConfig,
        path: String,
        body: ByteArray,
    ): IppResponse {
        val normalizedPath = normalizePath(path)
        val url = URL("http://${printerConfig.host}:${printerConfig.port}$normalizedPath")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 4_000
            readTimeout = 10_000
            doOutput = true
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Content-Type", "application/ipp")
            setRequestProperty("Accept", "application/ipp")
            setFixedLengthStreamingMode(body.size)
        }

        try {
            connection.outputStream.use { output ->
                output.write(body)
            }

            val responseCode = connection.responseCode
            val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
            val responseBytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            if (responseCode !in 200..299) {
                throw IllegalStateException("http-status=$responseCode")
            }
            return parseIppResponse(responseBytes)
        } finally {
            connection.disconnect()
        }
    }

    private fun buildGetPrinterAttributesRequest(
        printerConfig: PrinterConfig,
        path: String,
    ): ByteArray {
        return IppRequestWriter(operationId = 0x000B, requestId = nextRequestId.getAndIncrement()).apply {
            beginOperationAttributes()
            writeString(tag = 0x47, name = "attributes-charset", value = "utf-8")
            writeString(tag = 0x48, name = "attributes-natural-language", value = "en")
            writeString(tag = 0x45, name = "printer-uri", value = printerUri(printerConfig, path))
            writeString(tag = 0x42, name = "requesting-user-name", value = "photobooth")
            writeStrings(
                tag = 0x44,
                name = "requested-attributes",
                values = listOf(
                    "printer-uri-supported",
                    "document-format-supported",
                    "media-supported",
                ),
            )
            endAttributes()
        }.toByteArray()
    }

    private fun buildPrintJobRequest(
        printerConfig: PrinterConfig,
        path: String,
        payload: PrintPayload,
        mediaKeyword: String?,
        copies: Int,
    ): ByteArray {
        return IppRequestWriter(operationId = 0x0002, requestId = nextRequestId.getAndIncrement()).apply {
            beginOperationAttributes()
            writeString(tag = 0x47, name = "attributes-charset", value = "utf-8")
            writeString(tag = 0x48, name = "attributes-natural-language", value = "en")
            writeString(tag = 0x45, name = "printer-uri", value = printerUri(printerConfig, path))
            writeString(tag = 0x42, name = "requesting-user-name", value = "photobooth")
            writeString(tag = 0x42, name = "job-name", value = "photobooth-strip")
            writeString(tag = 0x49, name = "document-format", value = payload.documentFormat)
            writeBoolean(name = "ipp-attribute-fidelity", value = false)
            writeString(tag = 0x44, name = "print-scaling", value = "fill")

            mediaKeyword?.let {
                writeString(tag = 0x44, name = "media", value = mediaKeyword)
            }

            writeString(tag = 0x44, name = "print-color-mode", value = "color")
            writeInteger(name = "copies", value = copies)
            endAttributes()
            appendDocument(payload.bytes)
        }.toByteArray()
    }

    private fun selectMediaKeywords(mediaSupported: List<String>): List<String> {
        if (mediaSupported.isEmpty()) {
            return listOf("na_index-4x6_4x6in_borderless", "na_index-4x6_4x6in")
        }

        val candidates = buildList {
            addAll(
                mediaSupported.filter { value ->
                    value == "na_index-4x6_4x6in_borderless" ||
                        value == "na_4x6_4x6in_borderless" ||
                        (value.contains("borderless") && value.contains("4x6"))
                },
            )
            addAll(
                mediaSupported.filter { value ->
                    value == "na_index-4x6_4x6in" || value == "na_4x6_4x6in"
                },
            )
            addAll(
                mediaSupported.filter { value ->
                    "4x6" in value || "4_6" in value || "101.6x152.4" in value || "102x152" in value
                },
            )
        }

        return candidates.distinct()
    }

    private fun parseIppResponse(bytes: ByteArray): IppResponse {
        require(bytes.size >= 8) { "IPP response too short" }

        var position = 0
        position += 2 // version
        val statusCode = bytes.readUnsignedShort(position)
        position += 2
        position += 4 // request-id

        val attributes = linkedMapOf<String, MutableList<String>>()
        var currentName = ""

        while (position < bytes.size) {
            val tag = bytes[position].toInt() and 0xFF
            position += 1

            if (tag == 0x03) {
                break
            }

            if (tag <= 0x0F) {
                currentName = ""
                continue
            }

            val nameLength = bytes.readUnsignedShort(position)
            position += 2
            val name = if (nameLength > 0) {
                bytes.copyOfRange(position, position + nameLength).toString(StandardCharsets.UTF_8).also {
                    currentName = it
                }
            } else {
                currentName
            }
            position += nameLength

            val valueLength = bytes.readUnsignedShort(position)
            position += 2
            val valueBytes = bytes.copyOfRange(position, position + valueLength)
            position += valueLength

            val decoded = decodeValue(tag, valueBytes)
            attributes.getOrPut(name) { mutableListOf() }.add(decoded)
        }

        return IppResponse(statusCode = statusCode, attributes = attributes)
    }

    private fun decodeValue(tag: Int, valueBytes: ByteArray): String {
        return when (tag) {
            0x21, 0x23 -> valueBytes.readInt(0).toString()
            0x22 -> if (valueBytes.firstOrNull() == 0.toByte()) "false" else "true"
            else -> valueBytes.toString(StandardCharsets.UTF_8)
        }
    }

    private fun printerUri(printerConfig: PrinterConfig, path: String): String {
        return "ipp://${printerConfig.host}:${printerConfig.port}${normalizePath(path)}"
    }

    private fun normalizePath(path: String): String {
        return if (path.startsWith("/")) path else "/$path"
    }

    private fun ByteArray.readUnsignedShort(offset: Int): Int {
        return ((this[offset].toInt() and 0xFF) shl 8) or (this[offset + 1].toInt() and 0xFF)
    }

    private fun ByteArray.readInt(offset: Int): Int {
        return ((this[offset].toInt() and 0xFF) shl 24) or
            ((this[offset + 1].toInt() and 0xFF) shl 16) or
            ((this[offset + 2].toInt() and 0xFF) shl 8) or
            (this[offset + 3].toInt() and 0xFF)
    }

    private fun Bitmap.toJpegBytes(): ByteArray {
        return ByteArrayOutputStream().use { stream ->
            compress(Bitmap.CompressFormat.JPEG, 98, stream)
            stream.toByteArray()
        }
    }

    private fun Bitmap.toPdfBytes(widthMm: Int, heightMm: Int): ByteArray {
        val widthPoints = (widthMm / 25.4f * 72f).toInt()
        val heightPoints = (heightMm / 25.4f * 72f).toInt()
        val document = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(widthPoints, heightPoints, 1).create()
        val page = document.startPage(pageInfo)
        val bounds = android.graphics.Rect(0, 0, pageInfo.pageWidth, pageInfo.pageHeight)
        page.canvas.drawBitmap(this, null, bounds, null)
        document.finishPage(page)

        return ByteArrayOutputStream().use { stream ->
            document.writeTo(stream)
            document.close()
            stream.toByteArray()
        }
    }

    private data class DiscoveredEndpoint(
        val path: String,
        val documentFormats: List<String>,
        val media: List<String>,
    )

    private data class PrintPayload(
        val documentFormat: String,
        val bytes: ByteArray,
    )

    private data class IppResponse(
        val statusCode: Int,
        val attributes: Map<String, List<String>>,
    ) {
        val isSuccessful: Boolean
            get() = statusCode in 0x0000..0x00FF
    }

    private class IppRequestWriter(
        operationId: Int,
        requestId: Int,
    ) {
        private val output = ByteArrayOutputStream()
        private val data = DataOutputStream(output)

        init {
            data.writeByte(0x01)
            data.writeByte(0x01)
            data.writeShort(operationId)
            data.writeInt(requestId)
        }

        fun beginOperationAttributes() {
            data.writeByte(0x01)
        }

        fun writeString(tag: Int, name: String, value: String) {
            writeValue(tag, name, value.toByteArray(StandardCharsets.UTF_8))
        }

        fun writeStrings(tag: Int, name: String, values: List<String>) {
            values.forEachIndexed { index, value ->
                writeValue(
                    tag = tag,
                    name = if (index == 0) name else "",
                    valueBytes = value.toByteArray(StandardCharsets.UTF_8),
                )
            }
        }

        fun writeBoolean(name: String, value: Boolean) {
            writeValue(tag = 0x22, name = name, valueBytes = byteArrayOf(if (value) 0x01.toByte() else 0x00.toByte()))
        }

        fun writeInteger(name: String, value: Int) {
            val bytes = ByteArrayOutputStream().use { stream ->
                DataOutputStream(stream).use { it.writeInt(value) }
                stream.toByteArray()
            }
            writeValue(tag = 0x21, name = name, valueBytes = bytes)
        }

        fun endAttributes() {
            data.writeByte(0x03)
        }

        fun appendDocument(documentBytes: ByteArray) {
            output.write(documentBytes)
        }

        fun toByteArray(): ByteArray = output.toByteArray()

        private fun writeValue(tag: Int, name: String, valueBytes: ByteArray) {
            data.writeByte(tag)
            val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
            data.writeShort(nameBytes.size)
            data.write(nameBytes)
            data.writeShort(valueBytes.size)
            data.write(valueBytes)
        }
    }
}
