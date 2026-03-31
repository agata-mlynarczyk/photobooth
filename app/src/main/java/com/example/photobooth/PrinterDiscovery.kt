package com.example.photobooth

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.charset.StandardCharsets
import kotlin.coroutines.resume

object PrinterDiscovery {
    suspend fun resolve(context: Context, printerConfig: PrinterConfig): PrinterConfig {
        val discovered = discoverIppService(context, printerConfig.host) ?: return printerConfig

        val advertisedPath = discovered.resourcePath?.let(::normalizePath)
        val mergedPaths = buildList {
            if (!advertisedPath.isNullOrBlank()) {
                add(advertisedPath)
            }
            addAll(printerConfig.pathCandidates.filterNot { it == advertisedPath })
        }

        return printerConfig.copy(
            port = discovered.port,
            pathCandidates = mergedPaths,
            advertisedDocumentFormats = discovered.documentFormats,
        )
    }

    private suspend fun discoverIppService(
        context: Context,
        targetHost: String,
    ): DiscoveredPrinter? = suspendCancellableCoroutine { continuation ->
        val manager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
        val serviceTypes = listOf("_ipp._tcp.", "_ipps._tcp.")
        var resumed = false
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()

        fun finish(result: DiscoveredPrinter?) {
            if (resumed) {
                return
            }
            resumed = true
            listeners.forEach { listener ->
                runCatching { manager.stopServiceDiscovery(listener) }
            }
            continuation.resume(result)
        }

        fun resolveCandidate(serviceInfo: NsdServiceInfo) {
            manager.resolveService(
                serviceInfo,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit

                    override fun onServiceResolved(resolvedServiceInfo: NsdServiceInfo) {
                        val hostAddress = resolvedServiceInfo.host?.hostAddress ?: return
                        if (hostAddress != targetHost) {
                            return
                        }

                        val attributes = resolvedServiceInfo.attributes
                        val resourcePath = attributes["rp"]?.toString(StandardCharsets.UTF_8)
                        val documentFormats = attributes["pdl"]
                            ?.toString(StandardCharsets.UTF_8)
                            ?.split(",")
                            ?.map { it.trim().lowercase() }
                            ?.filter { it.isNotBlank() }
                            .orEmpty()

                        finish(
                            DiscoveredPrinter(
                                port = resolvedServiceInfo.port,
                                resourcePath = resourcePath,
                                documentFormats = documentFormats,
                            ),
                        )
                    }
                },
            )
        }

        serviceTypes.forEach { serviceType ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) = Unit

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

                override fun onDiscoveryStopped(serviceType: String) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    resolveCandidate(serviceInfo)
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            }

            listeners += listener
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }

        continuation.invokeOnCancellation {
            if (!resumed) {
                resumed = true
                listeners.forEach { listener ->
                    runCatching { manager.stopServiceDiscovery(listener) }
                }
            }
        }

        android.os.Handler(context.mainLooper).postDelayed({
            finish(null)
        }, 3_500)
    }

    private fun normalizePath(path: String): String {
        return if (path.startsWith("/")) path else "/$path"
    }

    private data class DiscoveredPrinter(
        val port: Int,
        val resourcePath: String?,
        val documentFormats: List<String>,
    )
}
