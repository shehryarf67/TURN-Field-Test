package com.turn.fieldtest.data.repository

import android.content.Context
import com.turn.fieldtest.data.local.TurnDatabase
import kotlinx.coroutines.flow.first

/** Cloud downloads can fill gaps in a building. An installed floor is never replaced. */
internal class CBlockDownloadInstaller(private val database: TurnDatabase, context: Context) {
    private val importer = MapperImporter(database, context)

    suspend fun install(floors: List<DownloadedFloor>, intoVenueId: String?): List<ProjectContext> {
        var venueId = intoVenueId
        val installed = mutableListOf<ProjectContext>()
        for (download in floors) {
            val existing = venueId?.let { database.floorPlanDao().observeFloors(it).first() }.orEmpty()
            if (existing.any { it.levelNumber == download.map.level ||
                    it.name.equals(download.map.floorId, ignoreCase = true) }) continue
            val project = importer.install(download.map, download.source, replaceExisting = false, intoVenueId = venueId)
            installed += project
            venueId = project.venueId
        }
        return installed
    }
}
