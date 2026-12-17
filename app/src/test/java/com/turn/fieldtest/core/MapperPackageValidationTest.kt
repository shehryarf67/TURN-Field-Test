package com.turn.fieldtest.core

import com.turn.fieldtest.data.repository.MapperPackage
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File

/** Bad map files fail with a plain message, never a raw exception. */
class MapperPackageValidationTest {
    // A fixed floor: listFiles() order differs between Windows and Linux.
    private val source = File("src/main/assets/mapper/C-F4.json").readText()

    /** Every floor the app offers under "Add a bundled floor" must load, with every destination reachable. */
    private fun bundledFloors() =
        File("src/main/assets/mapper").listFiles()!!.filter { it.extension == "json" && !it.name.endsWith("-links.json") }.sortedBy { it.name }

    /** Several bundled floors keep a few points on no path; standing near one must route exactly as if it were not there. */
    @Test fun loosePointsOnBundledFloorsDoNotChangeRouteStarts() {
        var checked = 0
        bundledFloors().forEach { f ->
            val pkg = MapperPackage.parse(f.readText())
            val graph = pkg.graph
            val onPaths = pkg.edges.flatMap { listOf(it.from, it.to) }.toSet()
            val loose = pkg.nodes.filter { it.id !in onPaths }
            val withoutLoose = NavigationGraph(graph.floor, pkg.nodes - loose.toSet(), pkg.edges)
            val destination = pkg.places.first().nodeId
            loose.forEach { n ->
                listOf(0.0, 0.1, -0.1, 0.25, -0.25).flatMap { d -> listOf(MetricPoint(n.point.x + d, n.point.y), MetricPoint(n.point.x, n.point.y + d)) }
                    .distinct().filter { graph.floor.isWalkable(it) }.forEach { p ->
                        assertEquals(withoutLoose.route(p, destination), graph.route(p, destination), "${f.name} near ${n.id}")
                        checked++
                    }
            }
        }
        assertTrue(checked > 0, "The bundled floors were expected to keep some loose points")
    }

    @Test fun everyBundledFloorLoads() {
        val files = bundledFloors()
        assertEquals(14, files.size)
        val failures = files.mapNotNull { f -> runCatching { MapperPackage.parse(f.readText()) }.exceptionOrNull()?.let { "${f.name}: ${it.message}" } }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun edit(change: (MutableMap<String, JsonElement>) -> Unit): String =
        JsonObject(Json.parseToJsonElement(source).jsonObject.toMutableMap().also(change)).toString()

    @Test fun theShippedFileStillParses() { assertNotNull(MapperPackage.parse(source)) }

    @Test fun aBlankOrOverlongNameIsRejected() {
        assertTrue(assertThrows(IllegalArgumentException::class.java) { MapperPackage.parse(edit { it["name"] = JsonPrimitive("  ") }) }.message!!.contains("name"))
        assertThrows(IllegalArgumentException::class.java) { MapperPackage.parse(edit { it["name"] = JsonPrimitive("x".repeat(121)) }) }
    }

    @Test fun aMissingKeyNamesTheKey() {
        val e = assertThrows(IllegalArgumentException::class.java) { MapperPackage.parse(edit { it.remove("revision") }) }
        assertTrue(e.message!!.contains("revision"), e.message)
    }

    @Test fun garbageIsAFriendlyError() {
        val e = assertThrows(IllegalArgumentException::class.java) { MapperPackage.parse("not json") }
        assertTrue(e.message!!.contains("not a valid TURN map"), e.message)
    }
}
