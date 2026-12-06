package com.turn.fieldtest.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.turn.fieldtest.core.*
import com.turn.fieldtest.data.local.TurnDatabase
import com.turn.fieldtest.data.local.AggregatedWifiFingerprintEntity
import com.turn.fieldtest.data.local.SurveySessionEntity
import com.turn.fieldtest.data.repository.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** All seven bundled C block floors imported into one building, then linked by the C block landing table. */
@RunWith(AndroidJUnit4::class)
class CBlockLinkPersistenceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "turn-cblock-test-${UUID.randomUUID()}.db"
    private var db: TurnDatabase? = null
    private val images = mutableListOf<File>()
    @After fun clean() { db?.close(); context.deleteDatabase(name); images.forEach { it.delete() } }

    private fun text(asset: String) = context.assets.open(asset).bufferedReader().use { it.readText() }

    private suspend fun cBlock(database: TurnDatabase, floors: List<String>): String {
        val importer = MapperImporter(database, context)
        var venue: String? = null
        floors.forEach { f ->
            val t = text("mapper/$f.json")
            val c = importer.install(MapperPackage.parse(t), t, replaceExisting = false, intoVenueId = venue)
            venue = c.venueId
            ProjectRepository(database).load(c).asset?.contentUri?.let { images += File(android.net.Uri.parse(it).path!!) }
        }
        return venue!!
    }

    @Test fun linksBothStaircasesAndTheLiftOnceAndSetsStoreyHeights() = runBlocking {
        val database = TurnDatabase.build(context, name).also { db = it }
        val venue = cBlock(database, listOf("C-F3", "C-B1", "C-GF", "C-F1", "C-F2", "C-F4", "C-F5"))
        val table = CBlockLinkTable.parse(text(CBlockLinks.ASSET))
        val repo = ConnectorRepository(database)
        val first = repo.linkCBlock(venue, table, 10L)
        assertEquals(emptyList<String>(), first.problems)
        assertEquals(7, first.cBlockFloors); assertEquals(33, first.created); assertEquals(25, first.estimated); assertTrue(first.heightsSet)
        val links = repo.connectors(venue)
        assertEquals(12, links.count { it.kind == ConnectorKind.STAIRS }); assertEquals(21, links.count { it.kind == ConnectorKind.LIFT })
        // Every link is used for tracking at once; estimated ones keep their note and a wider area.
        assertEquals(33, links.count { it.entity.verifiedOnSite })
        assertEquals(25, links.count { it.entity.activationRadiusMetres == CBlockLinks.ESTIMATED_RADIUS_METRES })
        val floors = database.floorPlanDao().observeFloors(venue).first()
        floors.forEach { assertEquals(it.levelNumber * 3.81, it.elevationMetres!!, 1e-9) }
        // Idempotent: a second run adds nothing and leaves the heights alone.
        val second = repo.linkCBlock(venue, table, 20L)
        assertEquals(0, second.created); assertFalse(second.heightsSet); assertEquals(0, second.upgraded)
        assertEquals(33, repo.connectors(venue).size)
        // Confirming an estimated link on site drops its note.
        val estimated = repo.connectors(venue).first { CBlockLinks.isEstimated(it.entity.label) }
        repo.setVerified(estimated.entity.id, true)
        assertEquals(CBlockLinks.confirmedLabel(estimated.entity.label), repo.connectors(venue).first { it.entity.id == estimated.entity.id }.entity.label)
    }

    @Test fun cloudImportKeepsSurveyedFloorsAndRoutesAfterOfflineReopen() = runBlocking {
        var database = TurnDatabase.build(context, name).also { db = it }
        val venue = cBlock(database, listOf("C-F3", "C-F4"))
        val table = CBlockLinkTable.parse(text(CBlockLinks.ASSET))
        ConnectorRepository(database).linkCBlock(venue, table, 10L)
        val priorLinks = ConnectorRepository(database).connectors(venue)
        val thirdId = database.floorPlanDao().observeFloors(venue).first().single { it.name == "C-F3" }.id
        val third = ProjectRepository(database).load(ProjectContext(venue, thirdId))
        val point = third.points.first()
        val survey = SurveySessionEntity("survey", venue, thirdId, point.id, point.xMetres, point.yMetres,
            "test", "test", "35", "1", dataMode = "REAL_DEVICE", startedAtEpochMillis = 11L)
        val fingerprint = AggregatedWifiFingerprintEntity("fingerprint", point.id, survey.id, "aa:bb",
            -55.0, -55.0, 0.0, -55, -55, 1, 1, 1, 1.0, calculatedAtEpochMillis = 12L)
        database.surveyDao().upsertSession(survey)
        database.surveyDao().upsertAggregatedFingerprints(listOf(fingerprint))
        fun download(name: String, level: Int): DownloadedFloor {
            val bytes = text("mapper/$name.json").encodeToByteArray()
            val id = name.lowercase(java.util.Locale.ROOT)
            return validateCatalogueFloor(CatalogueFloor(id, level, 2, "maps/c-block/$id/v2.json",
                sha256(bytes), bytes.size, frameChanged = true), bytes)
        }
        val added = CBlockDownloadInstaller(database, context).install(
            listOf(download("C-F3", 3), download("C-F4", 4), download("C-F5", 5)), venue)
        val imported = added.single()
        ProjectRepository(database).load(imported).asset?.contentUri?.let { images += File(android.net.Uri.parse(it).path!!) }
        assertTrue(CBlockDownloadInstaller(database, context).install(listOf(download("C-F5", 5)), venue).isEmpty())
        database.close()
        database = TurnDatabase.build(context, name).also { db = it }
        val projects = ProjectRepository(database)
        val after = projects.load(third.context, persistRepairs = false)
        assertEquals(third.floor, after.floor)
        assertEquals(third.nodes, after.nodes)
        assertEquals(third.edges, after.edges)
        assertEquals(third.points, after.points)
        assertEquals(listOf(fingerprint), database.surveyDao().aggregatedFingerprintsForSession(survey.id))
        val restoredLinks = ConnectorRepository(database).connectors(venue)
        assertEquals(priorLinks, restoredLinks)
        val fourth = projects.load(ProjectContext(venue,
            database.floorPlanDao().observeFloors(venue).first().single { it.name == "C-F4" }.id))
        val building = assembleSessionBuilding(after, listOf(fourth), restoredLinks, true, false)
        val graphs = building.floorMaps.mapValues { (id, saved) ->
            NavigationGraph(building.metricMap.floors.getValue(id), saved.nodes.map { it.core() }, saved.edges.map { it.core() })
        }
        val start = graphs.getValue(thirdId).nodes.first().point
        val destination = graphs.getValue(fourth.floor.id).nodes.first { it.poiId != null }.id
        val route = MultiFloorRouter(graphs, building.topology).route(thirdId, start, fourth.floor.id, destination)
        assertTrue(route is MultiFloorRouteResult.Found && route.route.crossesFloors)
        assertEquals(5, projects.load(imported, persistRepairs = false).floor.levelNumber)
    }

    @Test fun linksSavedUncheckedByAnEarlierVersionAreUpgraded() = runBlocking {
        val database = TurnDatabase.build(context, name).also { db = it }
        val venue = cBlock(database, listOf("C-F3", "C-F4"))
        val table = CBlockLinkTable.parse(text(CBlockLinks.ASSET))
        val repo = ConnectorRepository(database)
        repo.linkCBlock(venue, table, 10L)
        // What the earlier linker saved: estimated links unchecked at 2 m.
        repo.connectors(venue).forEach { database.floorPlanDao().upsertTransition(it.entity.copy(verifiedOnSite = false, activationRadiusMetres = 2.0)) }
        // Linking again never re-checks a link (it may have been unticked on purpose); only the one-time upgrade does.
        assertEquals(0, repo.linkCBlock(venue, table, 20L).upgraded)
        assertTrue(repo.connectors(venue).none { it.entity.verifiedOnSite })
        assertEquals(3, repo.upgradeCBlockLinks(venue, table))
        val links = repo.connectors(venue)
        assertTrue(links.all { it.entity.verifiedOnSite })
        assertEquals(2.0, links.single { it.entity.label == "West stairs" }.entity.activationRadiusMetres, 0.0)
        assertEquals(4.0, links.single { it.entity.label.startsWith("Lift") }.entity.activationRadiusMetres, 0.0)
        assertEquals(0, repo.upgradeCBlockLinks(venue, table))
    }

    @Test fun aPartialBlockLinksWhatIsThereAndKeepsHandMadeLinks() = runBlocking {
        val database = TurnDatabase.build(context, name).also { db = it }
        val venue = cBlock(database, listOf("C-F3", "C-F4"))
        val table = CBlockLinkTable.parse(text(CBlockLinks.ASSET))
        val repo = ConnectorRepository(database)
        val floors = database.floorPlanDao().observeFloors(venue).first().associateBy { it.name }
        // A hand-made east staircase at the same landings is kept and not doubled.
        repo.save(ConnectorDraft(ConnectorKind.STAIRS, floors.getValue("C-F3").id, table.landing("C-F3", CBlockConnector.EAST_STAIRS)!!.point,
            floors.getValue("C-F4").id, table.landing("C-F4", CBlockConnector.EAST_STAIRS)!!.point, "Stairs 2", 15.0), true, false, true)
        val result = repo.linkCBlock(venue, table, 10L)
        assertEquals(2, result.created)
        assertEquals(setOf("Stairs 2", "West stairs", "Lift" + CBlockLinks.ESTIMATED_SUFFIX), repo.connectors(venue).map { it.entity.label }.toSet())
        assertFalse(CBlockLinks.complete(floors.values.map { CBlockFloor(it.id, it.name, it.levelNumber) }, table))
    }
}
