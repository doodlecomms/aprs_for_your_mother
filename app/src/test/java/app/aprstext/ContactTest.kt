package app.aprstext

import app.aprstext.data.Contact
import app.aprstext.ui.kindOf
import app.aprstext.ui.waysTo
import org.junit.Assert.assertEquals
import org.junit.Test

class ContactTest {
    private val list = listOf(Contact("@5550001111", "Sam"), Contact("N0AAA-15", "sam"), Contact("N0BBB-15", "Alex"))

    @Test fun `one name is one person, radio first`() {
        assertEquals(listOf("N0AAA-15", "@5550001111"), waysTo("@5550001111", list))
        assertEquals(listOf("N0AAA-15", "@5550001111"), waysTo("N0AAA-15", list))
        assertEquals(listOf("N0BBB-15"), waysTo("N0BBB-15", list))
        assertEquals(listOf("N0CCC"), waysTo("N0CCC", list))
    }

    @Test fun `every private chat says what it is`() {
        assertEquals(listOf("Radio", "Cell phone", null, null), listOf("N0AAA-15", "@5550001111", "ALL", "SMS").map(::kindOf))
    }
}
