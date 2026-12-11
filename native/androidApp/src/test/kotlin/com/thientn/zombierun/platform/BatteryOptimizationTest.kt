package com.thientn.zombierun.platform

import android.app.Application
import android.content.Intent
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowBuild

/** Nhận diện hãng và danh sách trang cài đặt pin (luôn có đường lùi về trang hệ thống / thông tin app). */
@RunWith(RobolectricTestRunner::class)
class BatteryOptimizationTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    private fun oemFor(manufacturer: String, brand: String = manufacturer): OemFamily {
        ShadowBuild.setManufacturer(manufacturer)
        ShadowBuild.setBrand(brand)
        return BatteryOptimization.oem()
    }

    @Test
    fun detectsOemFamilies() {
        assertEquals(OemFamily.XIAOMI, oemFor("Xiaomi"))
        assertEquals(OemFamily.XIAOMI, oemFor("Xiaomi", "Redmi"))
        assertEquals(OemFamily.XIAOMI, oemFor("POCO"))
        assertEquals(OemFamily.SAMSUNG, oemFor("samsung"))
        assertEquals(OemFamily.OPPO, oemFor("OPPO"))
        assertEquals(OemFamily.OPPO, oemFor("realme"))
        assertEquals(OemFamily.OPPO, oemFor("OnePlus"))
        assertEquals(OemFamily.VIVO, oemFor("vivo"))
        assertEquals(OemFamily.HUAWEI, oemFor("HUAWEI"))
        assertEquals(OemFamily.HUAWEI, oemFor("HONOR"))
        assertEquals(OemFamily.OTHER, oemFor("Google"))
    }

    @Test
    fun everyFamilyEndsWithSystemFallbacks() {
        for (f in OemFamily.entries) {
            val list = BatteryOptimization.candidateIntents(app, f)
            assertTrue(f.name, list.size >= 2)
            assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, list[list.size - 2].action)
            val details: Intent = list.last()
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, details.action)
            assertEquals(app.packageName, details.data!!.schemeSpecificPart)
        }
        assertEquals(2, BatteryOptimization.candidateIntents(app, OemFamily.OTHER).size)
        assertEquals(3, BatteryOptimization.candidateIntents(app, OemFamily.SAMSUNG).size)
    }

    @Test
    fun ignoringBatteryOptimizationsDoesNotCrash() {
        // Robolectric mặc định: chưa được miễn tối ưu pin.
        assertEquals(false, BatteryOptimization.isIgnoringBatteryOptimizations(app))
    }
}
