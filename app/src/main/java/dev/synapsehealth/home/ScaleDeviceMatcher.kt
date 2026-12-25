package dev.synapsehealth.home

/**
 * Framework-free scale identification contract. Matchers should rely on
 * service UUIDs, advertised names or manufacturer/service-data signatures;
 * MAC address is only an optional Android-specific acceleration hint.
 */
data class ScaleBroadcastPacket(
    val deviceName: String,
    val serviceUuids: Set<String> = emptySet(),
    val serviceData: Map<String, List<Byte>> = emptyMap(),
    val manufacturerData: Map<Int, List<Byte>> = emptyMap(),
    val macAddressHint: String? = null,
)

interface ScaleDeviceMatcher {
    fun identify(packet: ScaleBroadcastPacket): String?
}

object DefaultScaleDeviceMatcher : ScaleDeviceMatcher {
    private const val SERVICE_181B = "0000181b-0000-1000-8000-00805f9b34fb"
    private const val SERVICE_181D = "0000181d-0000-1000-8000-00805f9b34fb"
    private const val SERVICE_FFB0 = "0000ffb0-0000-1000-8000-00805f9b34fb"
    private const val SERVICE_27AC = "000027ac-0000-1000-8000-00805f9b34fb"
    private const val SERVICE_FC50 = "0000fc50-0000-1000-8000-00805f9b34fb"

    override fun identify(packet: ScaleBroadcastPacket): String? {
        val name = packet.deviceName.trim().uppercase()
        val uuids = packet.serviceUuids.map { it.lowercase() }.toSet()
        val serviceKeys = packet.serviceData.keys.map { it.lowercase() }.toSet()
        val serviceDataSize181B = packet.serviceData.entries
            .firstOrNull { it.key.equals(SERVICE_181B, ignoreCase = true) }
            ?.value?.size

        if (name.contains("S400") || name.contains("XMTZC14HM")) return "xiaomi.s400"

        if (name.startsWith("MI_SCALE") || name.startsWith("MI SCALE") ||
            name.contains("MIBFS") || name.contains("MIBCS") ||
            name.startsWith("XMTZC01") || name.startsWith("XMTZC02") ||
            name.startsWith("XMTZC04") || name.startsWith("XMTZC05") ||
            SERVICE_181D in uuids || SERVICE_181D in serviceKeys ||
            serviceDataSize181B == 13 ||
            SERVICE_181B in uuids
        ) {
            return "xiaomi.mi-scale"
        }

        if (name.startsWith("AFU-WL")) return "afu.wl-tz-a1"

        if (name.contains("AFU") && SERVICE_FC50 in uuids) return "afu.bh-tz-b1"

        if (SERVICE_FFB0 in uuids || SERVICE_27AC in serviceKeys || SERVICE_27AC in uuids) {
            return "afu.wl-tz-a1"
        }
        return null
    }
}
