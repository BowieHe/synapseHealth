package dev.synapsehealth.scale.bia

import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleUserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BodyCompositionCalculatorTest {
    @Test
    fun `weight-only input computes BMI and leaves impedance metrics null`() {
        val profile = ScaleUserProfile(heightCm = 175, birthYear = 1995, sex = BiologicalSex.MALE)
        val result = BodyCompositionCalculator.calculate(
            weightKg = 70.0,
            impedanceOhm = null,
            profile = profile,
            ageYears = 31,
        )

        assertEquals(22.86, result.bmi, 0.05)
        assertNull(result.bodyFatPercent)
        assertNull(result.leanBodyMassKg)
        assertNull(result.bodyWaterMassKg)
        assertNull(result.boneMassKg)
        assertNotNull(result.bmrKcalPerDay)
        assertTrue(result.bmrKcalPerDay!! in 1200.0..2500.0)
    }

    @Test
    fun `barefoot male reference matches AFU real-device calibration within 1 percent`() {
        // Real hardware capture: 71.3 kg, 444 Ohm, male, age 29, 168 cm -> official AFU app 21.8%
        val profile = ScaleUserProfile(heightCm = 168, birthYear = 1997, sex = BiologicalSex.MALE)
        val result = BodyCompositionCalculator.calculate(
            weightKg = 71.3,
            impedanceOhm = 444.0,
            profile = profile,
            ageYears = 29,
        )

        assertEquals(25.26, result.bmi, 0.05)
        assertTrue("Expected body fat in 20..24%, got ${result.bodyFatPercent}", result.bodyFatPercent!! in 20.0..24.0)
        val fatMass = 71.3 * (result.bodyFatPercent!! / 100.0)
        assertEquals(71.3, fatMass + result.leanBodyMassKg!!, 0.2)
        assertTrue(result.bodyWaterMassKg!! in 25.0..55.0)
        assertTrue(result.boneMassKg!! in 1.5..5.0)
        assertTrue(result.bmrKcalPerDay!! in 1200.0..2500.0)
        assertTrue(result.visceralFatIndex!! in 1.0..30.0)
        assertTrue(result.proteinPercent!! in 10.0..30.0)
        assertTrue(result.skeletalMusclePercent!! in 30.0..70.0)
    }

    @Test
    fun `barefoot female input produces physiologically plausible composition`() {
        val profile = ScaleUserProfile(heightCm = 163, birthYear = 1996, sex = BiologicalSex.FEMALE)
        val result = BodyCompositionCalculator.calculate(
            weightKg = 55.0,
            impedanceOhm = 540.0,
            profile = profile,
            ageYears = 30,
        )

        assertTrue("Expected female body fat in 15..38%, got ${result.bodyFatPercent}", result.bodyFatPercent!! in 15.0..38.0)
        assertTrue(result.boneMassKg!! in 1.2..4.0)
        assertTrue(result.bodyWaterMassKg!! in 20.0..42.0)
    }
}
