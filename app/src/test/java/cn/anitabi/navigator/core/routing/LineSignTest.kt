package cn.anitabi.navigator.core.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A line is named so that someone who has never been there finds it. */
class LineSignTest {
    @Test
    fun `the letters of a railway line stand beside its name`() {
        assertEquals("JY 山手線", lineOnSigns("JY", "山手線"))
        assertEquals("M 丸ノ内線", lineOnSigns("M", "丸ノ内線"))
        assertEquals("the name has them already", "RER A", lineOnSigns("A", "RER A"))
    }

    @Test
    fun `any other short name is what the user looks for`() {
        assertEquals("渋66", lineOnSigns("渋66", "渋谷駅前 阿佐ヶ谷駅前"))
        assertEquals("7", lineOnSigns("7", "Synthetic Avenue Local"))
        assertEquals("Red", lineOnSigns("Red", "Red Line"))
    }

    @Test
    fun `whichever name there is will do`() {
        assertEquals("JY", lineOnSigns("JY", null))
        assertEquals("JY", lineOnSigns("JY", " "))
        assertEquals("山手線", lineOnSigns(null, "山手線"))
        assertEquals("山手線", lineOnSigns("", "山手線"))
        assertNull(lineOnSigns(null, null))
        assertNull(lineOnSigns(" ", ""))
    }
}
