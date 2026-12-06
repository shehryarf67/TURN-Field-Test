package com.turn.fieldtest.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RoomTypeTest {
    @Test fun namesAreGuessedIntoTypes() {
        assertEquals(RoomType.LOUNGE, RoomType.guess("TV Lounge"))
        assertEquals(RoomType.WASHROOM, RoomType.guess("Washroom 1"))
        assertEquals(RoomType.BEDROOM, RoomType.guess("Master bedroom"))
        assertEquals(RoomType.OTHER, RoomType.guess("Room 4"))
    }
    @Test fun aSavedKindWinsButGenericKindsFallBackToTheName() {
        assertEquals(RoomType.KITCHEN, RoomType.of("KITCHEN", "Room 1"))
        assertEquals(RoomType.STAIRS, RoomType.of("stairs", "Back way"))
        assertEquals(RoomType.BEDROOM, RoomType.of("ROOM", "Guest bedroom"))
        assertEquals(RoomType.OTHER, RoomType.of("ROOM", "Room 2"))
        assertEquals(RoomType.CLASSROOM, RoomType.of("OTHER", "Classroom 3"))
    }
    @Test fun suggestedNamesCountExistingRoomsOfTheSameType() {
        assertEquals("Bedroom", RoomType.suggestName(RoomType.BEDROOM, emptyList()))
        assertEquals("Bedroom 2", RoomType.suggestName(RoomType.BEDROOM, listOf("Bedroom", "Kitchen")))
        assertEquals("Bedroom 3", RoomType.suggestName(RoomType.BEDROOM, listOf("Bedroom", "Bedroom 2")))
        assertEquals("Room 3", RoomType.suggestName(RoomType.OTHER, listOf("A", "B")))
    }
    @Test fun fromKindIgnoresUnknownKinds() {
        assertNull(RoomType.fromKind("ROOM")); assertNull(RoomType.fromKind(null)); assertEquals(RoomType.LIFT, RoomType.fromKind(" lift "))
    }
}
