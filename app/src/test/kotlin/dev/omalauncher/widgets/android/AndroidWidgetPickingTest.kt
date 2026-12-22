package dev.omalauncher.widgets.android

import android.appwidget.AppWidgetProviderInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidWidgetPickingTest {
    private val weather = listOf("Погода", "Погода и часы", "Время и температура", "com.example.weather")

    @Test
    fun aWidgetItsAppHidesFromPickersIsNotOffered() {
        val visible = AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE or AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL
        assertTrue(AndroidWidgets.offersItself(visible))
        assertFalse(AndroidWidgets.offersItself(visible or AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER))
    }

    @Test
    fun searchReadsTheAppTheNameAndTheDescription() {
        for (query in listOf("погода", "ЧАСЫ", "температура", "example.weather", "погода температура", " погода ", "")) {
            assertTrue(query, AndroidWidgets.matches(query, weather))
        }
        assertFalse(AndroidWidgets.matches("погода календарь", weather))
    }
}
