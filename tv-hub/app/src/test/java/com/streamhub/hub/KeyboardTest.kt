package com.streamhub.hub

import org.junit.Assert.*
import org.junit.Test

class KeyboardTest {
    @Test fun everyPageFillsTheSameGrid() {
        for (page in KeyPage.entries) assertEquals(40, page.keys.length)
        val keys = KeyPage.entries.joinToString("") { it.keys }
        for (c in "áéíóúãõâêôç0123456789./:?&=+@%#_") assertTrue(c in keys)
    }

    @Test fun editsInTheMiddleAndKeepsAccents() {
        val input = KeyboardInput("aco").move(-1).erase().put("çã", 20)
        assertEquals("ação", input.text)
        assertEquals(3, input.cursor)
        assertEquals("ação!", input.move(1).put("!", 20).text)
    }

    @Test fun respectsBoundsAndPastedUnicode() {
        assertEquals(KeyboardInput(), KeyboardInput().move(-1).move(1).erase())
        assertEquals("a", KeyboardInput("a").put("🍿", 2).text)
        val input = KeyboardInput().put("TV🍿\r\n", 20)
        assertEquals("TV", input.erase().text)
        assertEquals("TV🍿", input.text)
        assertEquals(2, input.move(-1).cursor)
        assertEquals("TV🍿", input.put("X", 4).text)
    }
}
