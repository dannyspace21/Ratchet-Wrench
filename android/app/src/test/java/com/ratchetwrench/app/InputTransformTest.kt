// The mileage box's display transformation (needs the Compose text classes, so it runs in Gradle's test task, not the quick JVM script).
package com.ratchetwrench.app

import androidx.compose.ui.text.AnnotatedString
import com.ratchetwrench.app.ui.ThousandsTransformation
import org.junit.Assert.assertEquals
import org.junit.Test

class InputTransformTest {
    @Test fun theMileageBoxShowsCommasAndKeepsTheCursorSensible() {
        val r = ThousandsTransformation.filter(AnnotatedString("200000"))
        assertEquals("200,000", r.text.text)
        assertEquals(7, r.offsetMapping.originalToTransformed(6))   // the end stays the end
        assertEquals(1, r.offsetMapping.originalToTransformed(1))
        assertEquals(5, r.offsetMapping.originalToTransformed(4))   // after "200," + the first digit of the group
        assertEquals(6, r.offsetMapping.transformedToOriginal(7))
        assertEquals("12", ThousandsTransformation.filter(AnnotatedString("12")).text.text)
    }
}
