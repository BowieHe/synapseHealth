package dev.synapsehealth.scale.api

import dev.synapsehealth.scale.drivers.AfuA1Driver
import dev.synapsehealth.scale.drivers.AfuB1Driver
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleDriverRegistryTest {
    @Test
    fun `identifies Alibaba AFU A1 and B1 scales unambiguously`() {
        val registry = ScaleDriverRegistry.defaultRegistry()

        val a1 = registry.identify(ScaleScanPacket("AFU-WL-TZ-A1", "D0:5C:00:12:15:05"))
        assertTrue(a1 is AfuA1Driver)

        val b1 = registry.identify(
            ScaleScanPacket(
                "AFU-BH-TZ-B1",
                "11:22:33:44:55:66",
                serviceUuids = setOf(ScaleDriverRegistry.uuid16(0xFC50)),
            ),
        )
        assertTrue(b1 is AfuB1Driver)

        assertNull(registry.identify(ScaleScanPacket("Unknown Device", "00:11:22:33:44:55")))
    }
}
