package dev.synapsehealth.data.local

import android.content.Context
import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleDriverConfig
import dev.synapsehealth.scale.api.ScaleUserProfile

data class RememberedScaleDevice(
    val macAddress: String,
    val name: String,
    val driverId: String,
)

class ScaleProfileStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun readProfile(): ScaleUserProfile? {
        val height = prefs.getInt(KEY_HEIGHT_CM, 0)
        val birthYear = prefs.getInt(KEY_BIRTH_YEAR, 0)
        val sexName = prefs.getString(KEY_SEX, null) ?: return null
        if (height !in 90..240 || birthYear !in 1900..2025) return null
        val sex = runCatching { BiologicalSex.valueOf(sexName) }.getOrNull() ?: return null
        return ScaleUserProfile(heightCm = height, birthYear = birthYear, sex = sex)
    }

    fun saveProfile(profile: ScaleUserProfile) {
        prefs.edit()
            .putInt(KEY_HEIGHT_CM, profile.heightCm.coerceIn(90, 240))
            .putInt(KEY_BIRTH_YEAR, profile.birthYear.coerceIn(1900, 2025))
            .putString(KEY_SEX, profile.sex.name)
            .apply()
    }

    fun readRememberedDevice(): RememberedScaleDevice? {
        val mac = prefs.getString(KEY_DEVICE_MAC, null)?.takeIf { it.isNotBlank() } ?: return null
        val name = prefs.getString(KEY_DEVICE_NAME, null).orEmpty()
        val driverId = prefs.getString(KEY_DEVICE_DRIVER_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        return RememberedScaleDevice(macAddress = mac, name = name, driverId = driverId)
    }

    fun saveRememberedDevice(device: RememberedScaleDevice) {
        prefs.edit()
            .putString(KEY_DEVICE_MAC, device.macAddress)
            .putString(KEY_DEVICE_NAME, device.name)
            .putString(KEY_DEVICE_DRIVER_ID, device.driverId)
            .apply()
    }

    fun clearRememberedDevice() {
        prefs.edit()
            .remove(KEY_DEVICE_MAC)
            .remove(KEY_DEVICE_NAME)
            .remove(KEY_DEVICE_DRIVER_ID)
            .apply()
    }

    fun readSelectedDriverId(): String? =
        prefs.getString(KEY_SELECTED_DRIVER_ID, null)?.takeIf { it.isNotBlank() }

    fun saveSelectedDriverId(driverId: String?) {
        val clean = driverId?.trim()?.takeIf { it.isNotEmpty() }
        prefs.edit().apply {
            if (clean == null) remove(KEY_SELECTED_DRIVER_ID) else putString(KEY_SELECTED_DRIVER_ID, clean)
        }.apply()
    }

    fun readDriverConfig(): ScaleDriverConfig =
        ScaleDriverConfig(
            bindKeyHex = prefs.getString(KEY_S400_BIND_KEY, null)?.takeIf { it.isNotBlank() },
            preferredDriverId = readSelectedDriverId(),
        )

    fun saveS400BindKey(bindKeyHex: String?) {
        val clean = bindKeyHex?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        prefs.edit().apply {
            if (clean == null) remove(KEY_S400_BIND_KEY) else putString(KEY_S400_BIND_KEY, clean)
        }.apply()
    }

    fun reserveVersion(): Long {
        val next = prefs.getLong(KEY_HC_VERSION, 0L) + 1L
        prefs.edit().putLong(KEY_HC_VERSION, next).apply()
        return next
    }

    companion object {
        private const val PREFS_NAME = "scale_profile_store"
        private const val KEY_HEIGHT_CM = "height_cm"
        private const val KEY_BIRTH_YEAR = "birth_year"
        private const val KEY_SEX = "sex"
        private const val KEY_DEVICE_MAC = "device_mac"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_DEVICE_DRIVER_ID = "device_driver_id"
        private const val KEY_S400_BIND_KEY = "s400_bind_key"
        private const val KEY_SELECTED_DRIVER_ID = "selected_driver_id"
        private const val KEY_HC_VERSION = "hc_version"
    }
}
