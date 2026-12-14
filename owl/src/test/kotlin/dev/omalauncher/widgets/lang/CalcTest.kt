package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CalcTest {
    @Test fun basicArithmeticAndPrecedence() {
        assertEquals("14", Calc.evaluate("2 + 3 * 4")?.text)
        assertEquals("20", Calc.evaluate("(2 + 3) * 4")?.text)
        assertEquals("1024", Calc.evaluate("2^10")?.text)
        assertEquals("12", Calc.evaluate("sqrt(144)")?.text)
        assertEquals("30", Calc.evaluate("15% of 200")?.text)
        assertEquals("7", Calc.evaluate("= 3 + 4")?.text)
    }

    @Test fun bareNumbersAndTextReturnNull() {
        assertNull(Calc.evaluate("42"))
        assertNull(Calc.evaluate("calendar"))
        assertNull(Calc.evaluate("1 / 0"))
        assertNull(Calc.evaluate("10 km to kg"))
        assertNull(Calc.evaluate("a".repeat(250)))
    }

    @Test fun unitConversions() {
        val temp = Calc.evaluate("72 f in c")
        assertNotNull(temp)
        assertEquals(22.222222, temp!!.value, 1e-4)
        assertEquals("°C", temp.unit)

        val dist = Calc.evaluate("10 km to mi")
        assertNotNull(dist)
        assertEquals(6.213712, dist!!.value, 1e-4)
        assertEquals("mi", dist.unit)

        val data = Calc.evaluate("2 GiB in MiB")
        assertNotNull(data)
        assertEquals("2048 MiB", data!!.text)

        val time = Calc.evaluate("1.5 h to min")
        assertNotNull(time)
        assertEquals("90 min", time!!.text)
    }
}
