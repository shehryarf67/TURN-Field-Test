package com.turn.fieldtest.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.turn.fieldtest.core.*
import com.turn.fieldtest.data.local.TurnDatabase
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
        assertEquals(8, links.count { it.entity.verifiedOnSite })
        val floors = database.floorPlanDao().observeFloors(venue).first()
        floors.forEach { assertEquals(it.levelNumber * 3.81, it.elevationMetres!!, 1e-9) }
        // Idempotent: a second run adds nothing and leaves the heights alone.
        val second = repo.linkCBlock(venue, table, 20L)
        assertEquals(0, second.created); assertFalse(second.heightsSet)
        assertEquals(33, repo.connectors(venue).size)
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
