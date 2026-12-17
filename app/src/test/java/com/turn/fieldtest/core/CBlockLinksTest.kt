package com.turn.fieldtest.core

import com.turn.fieldtest.data.repository.MapperPackage
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File

class CBlockLinksTest {
    private val names = listOf("C-B1", "C-GF", "C-F1", "C-F2", "C-F3", "C-F4", "C-F5")
    private val table = CBlockLinkTable.parse(File("src/main/assets/${CBlockLinks.ASSET}").readText())
    private val packages = names.associateWith { MapperPackage.parse(File("src/main/assets/mapper/$it.json").readText()) }
    private val floors = names.map { n -> packages.getValue(n).let { CBlockFloor("id-$n", n, it.level, it.source) } }
    private val maps = floors.associate { f -> f.floorId to packages.getValue(f.name).let { MapFloor(f.floorId, it.regions, it.walls) } }
    private val levels = floors.associate { it.floorId to it.level }

    @Test fun everyCBlockFloorPackageImports() {
        // C-F2 used to carry two orphan nodes 10-17 cm outside walkable space, so it could not be imported at all.
        names.forEach { n -> assertDoesNotThrow({ MapperPackage.parse(File("src/main/assets/mapper/$n.json").readText()) }, n) }
        assertEquals(72, packages.getValue("C-F2").nodes.size)
    }

    /**
     * Step-free from each floor's stairs landing to a room on every other floor, so by lift. The C-GF lift landing sits
     * on a point that had no path (6.9 m from the corridor), and the C-F2 one on a point 0.9 m from its corridor.
     */
    @Test fun theLiftTakesStepFreeRoutesBetweenEveryPairOfFloors() {
        val links = CBlockLinks.plan(floors, table, emptyList()).mapIndexed { i, p ->
            val d = p.draft
            FloorLinkInput("link-$i", d.kind, d.fromFloorId, d.from, d.toFloorId, d.to, d.activationRadiusMetres,
                bidirectional = true, enabled = true, verifiedOnSite = true, d.travelTimeSeconds, d.label, p.accessible)
        }
        val graphs = floors.associate { f ->
            val pkg = packages.getValue(f.name)
            f.floorId to NavigationGraph(maps.getValue(f.floorId), pkg.nodes.map { it.copy(floorId = f.floorId) }, pkg.edges)
        }
        val failures = floors.flatMap { from ->
            val router = MultiFloorRouter(graphs, FloorTopologyBuilder.build(from.floorId, maps, levels, links, false).topology, floors = maps)
            val start = packages.getValue(from.name).anchors.first()
            floors.filter { it != from }.mapNotNull { to ->
                val room = packages.getValue(to.name).places.first().nodeId
                router.route(from.floorId, start, to.floorId, room, stepFreeOnly = true)
                    .takeUnless { it is MultiFloorRouteResult.Found }?.let { "${from.name} -> ${to.name}: $it" }
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test fun tableCoversEveryFloorWithBothStairsAndTheLiftAtTheRightLevel() {
        assertEquals(names.toSet(), table.levels.keys)
        names.forEach { n ->
            assertEquals(packages.getValue(n).level, table.levels[n], n)
            CBlockConnector.entries.forEach { c -> assertNotNull(table.landing(n, c), "$n ${c.label}") }
        }
        assertEquals(3.81, table.storeyMetres); assertEquals(0.15, table.storeySigmaMetres)
    }

    @Test fun everyLandingIsWalkableAndRealOnesSitOnAMapperAnchor() {
        names.forEach { n ->
            val p = packages.getValue(n)
            val map = MapFloor(n, p.regions, p.walls)
            table.landings.getValue(n).forEach { l ->
                assertTrue(map.isWalkable(l.point), "$n ${l.connector.label} at ${l.point} must be walkable")
                assertTrue(p.nodes.any { it.point.distanceTo(l.point) < 0.05 }, "$n ${l.connector.label} snaps to a navigation node")
                if (!l.estimated) assertTrue(p.anchors.any { it.distanceTo(l.point) < 0.05 }, "$n ${l.connector.label} is a mapper landing")
            }
            // Separate connectors on one floor do not share a spot.
            val pts = table.landings.getValue(n).map { it.point }
            pts.forEachIndexed { i, a -> pts.drop(i + 1).forEach { b -> assertTrue(a.distanceTo(b) > 2.0, "$n landings $a and $b too close") } }
        }
    }

    @Test fun plansBothStaircasesBetweenNeighboursAndTheLiftBetweenEveryPair() {
        val plan = CBlockLinks.plan(floors, table, emptyList())
        assertEquals(33, plan.size)
        val stairs = plan.filter { it.draft.kind == ConnectorKind.STAIRS }
        val lift = plan.filter { it.draft.kind == ConnectorKind.LIFT }
        assertEquals(12, stairs.size); assertEquals(21, lift.size)
        stairs.forEach { assertEquals(1, kotlin.math.abs(levels.getValue(it.draft.toFloorId) - levels.getValue(it.draft.fromFloorId))) }
        assertEquals(6, stairs.count { it.draft.label.startsWith("East stairs") })
        assertEquals(6, stairs.count { it.draft.label.startsWith("West stairs") })
        assertTrue(stairs.none { it.accessible }); assertTrue(lift.all { it.accessible })
        assertEquals(21, lift.map { setOf(it.draft.fromFloorId, it.draft.toFloorId) }.distinct().size)
        assertTrue(plan.all { it.draft.activationRadiusMetres == (if (it.estimated) 4.0 else 2.0) && it.draft.label.length <= 60 })
        // Lift travel time scales with the floors ridden.
        assertEquals(6 * 25.0, lift.single { levels[it.draft.fromFloorId] == -1 && levels[it.draft.toFloorId] == 5 }.draft.travelTimeSeconds)
    }

    @Test fun everyLinkIsSavedCheckedAndEstimatedLandingsKeepTheirLabel() {
        val plan = CBlockLinks.plan(floors, table, emptyList())
        plan.forEach { p ->
            assertEquals(p.estimated, p.draft.label.endsWith(CBlockLinks.ESTIMATED_SUFFIX), p.draft.label)
            assertTrue(p.verifiedOnSite, p.draft.label)
        }
        // East stairs are real on every floor; west stairs only F3-F4; the lift only B1-F5.
        assertTrue(plan.filter { it.draft.label.startsWith("East stairs") }.none { it.estimated })
        assertEquals(1, plan.count { it.draft.label == "West stairs" })
        assertEquals(1, plan.count { it.draft.label == "Lift" })
        assertEquals(25, plan.count { it.estimated })
    }

    @Test fun everyPlannedLinkPassesTheConnectorRules() {
        CBlockLinks.plan(floors, table, emptyList()).forEach { p ->
            val d = p.draft
            assertEquals(emptyList<String>(), ConnectorRules.problems(d, maps[d.fromFloorId], maps[d.toFloorId], levels[d.fromFloorId], levels[d.toFloorId]), d.label)
        }
    }

    @Test fun runningTwiceAddsNothingAndExistingLinksInEitherDirectionCount() {
        val first = CBlockLinks.plan(floors, table, emptyList()).map { it.draft }
        assertTrue(CBlockLinks.plan(floors, table, first).isEmpty())
        val reversed = first.take(5).map { it.copy(fromFloorId = it.toFloorId, from = it.to, toFloorId = it.fromFloorId, to = it.from, label = "Mine") }
        assertEquals(28, CBlockLinks.plan(floors, table, reversed).size)
        // A link the user moved on site (more than 2 m) and checked keeps its name prefix: still not re-created.
        val moved = first.map { it.copy(from = MetricPoint(it.from.x + 5.0, it.from.y), label = it.label.substringBefore(" (")) }
        assertTrue(CBlockLinks.plan(floors, table, moved).isEmpty())
    }

    @Test fun partialBuildingsLinkOnlyTheFloorsPresentAndSkipOtherFloors() {
        val some = floors.filter { it.name in setOf("C-F3", "C-F4", "C-F5") } + CBlockFloor("other", "Lobby", 9)
        val plan = CBlockLinks.plan(some, table, emptyList())
        assertEquals(4 + 3, plan.size)
        assertTrue(plan.none { it.draft.fromFloorId == "other" || it.draft.toFloorId == "other" })
        assertFalse(CBlockLinks.complete(some, table)); assertTrue(CBlockLinks.complete(floors, table))
        // Stairs need neighbouring levels: F3 and F5 alone get the lift only.
        assertEquals(listOf(ConnectorKind.LIFT), CBlockLinks.plan(some.filter { it.name != "C-F4" }, table, emptyList()).map { it.draft.kind })
    }

    @Test fun recognisesCBlockFloorsByPackageOrNameButNotAtAnotherLevel() {
        assertTrue(CBlockLinks.isCBlockFloor("Third", "fast-isb-C-F3"))
        assertTrue(CBlockLinks.isCBlockFloor("c-gf", null))
        assertFalse(CBlockLinks.isCBlockFloor("B-GF", "fast-isb-B-GF"))
        assertNull(CBlockLinks.tableName(CBlockFloor("x", "C-F3", 7), table))
        assertEquals("C-F3", CBlockLinks.tableName(CBlockFloor("x", "Renamed", 3, "fast-isb-C-F3"), table))
        assertEquals("fast-isb-C-B1", CBlockLinks.mapperVenueId(File("src/main/assets/mapper/C-B1.json").readText()))
    }

    @Test fun heightsAreLevelTimesStoreyWithUncertaintyGrowingWithStoreys() {
        val e = CBlockLinks.elevations(floors, table)
        assertEquals(-3.81, e.getValue("id-C-B1"), 1e-9); assertEquals(0.0, e.getValue("id-C-GF")); assertEquals(19.05, e.getValue("id-C-F5"), 1e-9)
        assertNull(FloorElevations.validationError(levels, e))
        val s = CBlockLinks.elevationSigmas(floors, table)
        assertEquals(0.0, s.getValue("id-C-GF")); assertEquals(0.15, s.getValue("id-C-B1"), 1e-9)
        assertEquals(kotlin.math.sqrt(4.0) * 0.15, s.getValue("id-C-F4"), 1e-9)
    }

    @Test fun earlierUncheckedAutoLinksAreUpgradedButHandNamedLinksAreNot() {
        val estimated = "Lift" + CBlockLinks.ESTIMATED_SUFFIX
        assertEquals(true to 4.0, CBlockLinks.upgrade(estimated, ConnectorKind.LIFT, verifiedOnSite = false, radiusMetres = 2.0))
        assertEquals(true to 2.0, CBlockLinks.upgrade("East stairs", ConnectorKind.STAIRS, false, 2.0))
        assertEquals(true to 4.0, CBlockLinks.upgrade("West stairs" + CBlockLinks.ESTIMATED_SUFFIX, ConnectorKind.STAIRS, true, 2.0))
        assertNull(CBlockLinks.upgrade("East stairs", ConnectorKind.STAIRS, true, 2.0), "already up to date")
        assertNull(CBlockLinks.upgrade("Stairs 2", ConnectorKind.STAIRS, false, 2.0), "named by hand")
        assertNull(CBlockLinks.upgrade("Lift", ConnectorKind.STAIRS, false, 2.0), "another kind")
        assertEquals("Lift", CBlockLinks.confirmedLabel(estimated))
        assertTrue(CBlockLinks.isEstimated(estimated)); assertFalse(CBlockLinks.isEstimated("Lift"))
    }

    @Test fun missingCBlockHeightsAreFilledAndSetOnesKept() {
        val none = floors.associate { it.floorId to null as Double? }
        assertEquals(CBlockLinks.elevations(floors, table), CBlockLinks.missingHeights(floors, table, none))
        val some = none + ("id-C-GF" to 0.1)
        val filled = requireNotNull(CBlockLinks.missingHeights(floors, table, some))
        assertEquals(0.1, filled.getValue("id-C-GF")); assertEquals(19.05, filled.getValue("id-C-F5")!!, 1e-9)
        assertNull(CBlockLinks.missingHeights(floors, table, CBlockLinks.elevations(floors, table)), "nothing missing")
        // With a non-C floor without a height the filled set is incomplete, which the repository refuses to save.
        val withLobby = floors + CBlockFloor("lobby", "Lobby", 9)
        val partial = requireNotNull(CBlockLinks.missingHeights(withLobby, table, none + ("lobby" to null)))
        assertNotNull(FloorElevations.validationError(levels + ("lobby" to 9), partial))
    }
}
