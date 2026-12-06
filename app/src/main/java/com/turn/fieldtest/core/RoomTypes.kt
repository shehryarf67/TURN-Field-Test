package com.turn.fieldtest.core

/**
 * What kind of place a room is. The AR mapper stores it on each room and publishes it as the place's `kind`, so the
 * Explore screen can offer one shortcut per type (Bedrooms, Washrooms, …) and show a matching icon. Places saved before
 * types existed (kind "ROOM" or anything unknown) are typed from their name instead.
 */
enum class RoomType(val label: String, val plural: String, private val keywords: List<String>) {
    BEDROOM("Bedroom", "Bedrooms", listOf("bed")),
    WASHROOM("Washroom", "Washrooms", listOf("wash", "toilet", "bath", "wc", "wr")),
    KITCHEN("Kitchen", "Kitchens", listOf("kitchen")),
    LOUNGE("Lounge", "Lounges", listOf("lounge", "living", "tv", "drawing", "sitting")),
    DINING("Dining room", "Dining", listOf("dining")),
    STORE("Store room", "Stores", listOf("store", "closet", "pantry")),
    HALLWAY("Hallway", "Hallways", listOf("hallway", "corridor", "passage", "lobby", "entrance")),
    STAIRS("Stairs", "Stairs", listOf("stair")),
    LIFT("Lift", "Lifts", listOf("lift", "elevator")),
    OFFICE("Office", "Offices", listOf("office", "study")),
    CLASSROOM("Classroom", "Classrooms", listOf("class")),
    LAB("Lab", "Labs", listOf("lab")),
    OTHER("Other room", "Other", emptyList());

    fun matches(name: String): Boolean = name.lowercase().let { n -> keywords.any { n.contains(it) } }

    companion object {
        /** The types offered when naming a room in the mapper, most common at home first. */
        val choices = listOf(BEDROOM, WASHROOM, KITCHEN, LOUNGE, DINING, STORE, HALLWAY, STAIRS, LIFT, OFFICE, CLASSROOM, LAB, OTHER)

        /** A saved kind, if it names a type ("ROOM", blank or unknown give null). */
        fun fromKind(kind: String?): RoomType? = entries.firstOrNull { it.name == kind?.trim()?.uppercase() }

        /** Best guess from a name alone; [OTHER] when nothing matches. */
        fun guess(name: String): RoomType = entries.firstOrNull { it != OTHER && it.matches(name) } ?: OTHER

        /** The type of a saved place: its kind when that is a type, otherwise guessed from its name. */
        fun of(kind: String?, name: String): RoomType = fromKind(kind)?.takeIf { it != OTHER } ?: guess(name)

        /** A first name for a new room of [type]: "Bedroom 2" when "Bedroom 1" exists, "Kitchen" for the first kitchen. */
        fun suggestName(type: RoomType, existing: List<String>): String {
            if (type == OTHER) return "Room ${existing.size + 1}"
            val same = existing.count { guess(it) == type }
            return if (same == 0) type.label else "${type.label} ${same + 1}"
        }
    }
}
