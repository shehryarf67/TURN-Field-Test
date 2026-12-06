package com.turn.fieldtest.mapper.data

import android.content.Context
import android.graphics.*
import androidx.room.withTransaction
import com.turn.fieldtest.data.local.*
import com.turn.fieldtest.mapper.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import java.io.File
import kotlin.math.*

class ScanRepository(private val db: TurnDatabase,private val context: Context) {
    companion object { val json=Json { encodeDefaults=true; ignoreUnknownKeys=false } }
    suspend fun save(doc: ScanDocument) = db.withTransaction {
        require(doc.points().size<=2000 && doc.poses.size<=4000 && doc.walls.size<=300) { "Draft size limit reached; save a new section" }
        require(doc.version==1 && doc.rooms.size<=100 && doc.doors.size<=300 && doc.segments.size<=100) {"Unsupported or oversized scan draft"}
        require(db.floorPlanDao().getFloor(doc.floorId)?.venueId==doc.venueId) { "Draft belongs to another project" }
        db.scanDraftDao().save(ScanDraftEntity(doc.id,doc.floorId,json.encodeToString(doc),doc.status,doc.updatedAt))
    }
    suspend fun load(id: String) = db.scanDraftDao().get(id)?.let { row->
        json.decodeFromString<ScanDocument>(row.documentJson).also {doc->require(doc.id==row.id && doc.floorId==row.floorId && doc.version==1 && db.floorPlanDao().getFloor(row.floorId)?.venueId==doc.venueId) {"Scan ownership/version is invalid"}}
    }
    suspend fun drafts(floor: String) = db.scanDraftDao().forFloor(floor)
    /** Opens the saved floor's draft, recovering a lost publication link from matching saved rooms. */
    suspend fun draftPublishedTo(floor: String): ScanDocument? = db.withTransaction {
        val plans = db.floorPlanDao()
        val target = plans.getFloor(floor) ?: return@withTransaction null
        val published = db.scanDraftDao().referencingFloor(floor)
            .mapNotNull { runCatching { json.decodeFromString<ScanDocument>(it.documentJson) }.getOrNull() }
            .filter { it.publishedFloorId == floor && it.version == 1 }
            .maxByOrNull { it.updatedAt }
        if (published != null) return@withTransaction published.copy(floorId = floor, venueId = target.venueId)

        val navigation = db.navigationDao()
        val places = navigation.destinations(floor).filter { it.notes?.startsWith(WALK_MAPPER_DRAFT_NOTE_PREFIX) == true }
        val provenance = places.map { it.notes }.distinct().singleOrNull() ?: return@withTransaction null
        if (navigation.floorsPublishedWithNotes(provenance) != listOf(floor)) return@withTransaction null
        val draft = load(provenance.removePrefix(WALK_MAPPER_DRAFT_NOTE_PREFIX)) ?: return@withTransaction null
        if (draft.publishedFloorId != null || draft.rooms.isEmpty() ||
            places.map { it.id }.toSet() != draft.rooms.map { "POI-$floor-${it.id}" }.toSet()
        ) return@withTransaction null

        val regions = plans.observeWalkableRegions(floor).first().associateBy { it.id }
        if (regions.size != draft.rooms.size) return@withTransaction null
        val outlines = draft.rooms.map { room ->
            val region = regions["REGION-$floor-${room.id}"] ?: return@withTransaction null
            val points = json.decodeFromString<List<P2>>(region.polygonJson)
            if (points.size != room.corners.size || points.isEmpty()) return@withTransaction null
            room.corners.map { it.p }.zip(points)
        }
        // Publishing translates the draft into a positive map frame. Infer that translation and
        // check every corner before using it, so relinking cannot shift existing map coordinates.
        val (raw, saved) = outlines.first().first()
        val transform = Alignment(tx = saved.x - raw.x, ty = saved.y - raw.y)
        if (outlines.flatten().any { (point, mapped) -> transform.apply(point).distance(mapped) > 0.001 }) {
            return@withTransaction null
        }
        draft.copy(floorId = floor, venueId = target.venueId, publishedFloorId = floor,
            publishedVenueId = target.venueId, publicationTransform = transform, buildingName = null,
            updatedAt = System.currentTimeMillis()).also { save(it) }
    }
    /** Current name of the building a saved map was published to. */
    suspend fun venueName(venueId: String): String? = db.venueDao().get(venueId)?.name
    suspend fun deleteDraft(id: String, floor: String) { db.scanDraftDao().deleteForFloor(id,floor) }

    /**
     * Where a save goes. The floor this map was saved to before, if it still exists (it may have moved building);
     * else the floor being mapped, when it is a mapper floor or still empty; else null, meaning a new building.
     */
    private suspend fun targetFloor(doc: ScanDocument): FloorEntity? {
        val plans=db.floorPlanDao()
        doc.publishedFloorId?.let { id -> plans.getFloor(id)?.let { return it } }
        val source=plans.getFloor(doc.floorId) ?: return null
        val mapperOwned=db.venueDao().get(source.venueId)?.notes?.startsWith("Walk Mapper revision of")==true
        return source.takeIf { mapperOwned || plans.contentCount(it.id)==0 }
    }

    /**
     * Saves the map as a floor plan. Saving again updates the same floor in place (same floor, same building, same
     * place ids), so nothing is duplicated; only an imported floor is copied into a new building the first time.
     */
    suspend fun publish(doc: ScanDocument): String {
        val target=targetFloor(doc)
        val floorId=target?.id ?: "FL-${scanId()}"
        val keep=if(target!=null && target.id==doc.publishedFloorId) doc.publicationTransform else null
        val generated=withContext(Dispatchers.Default) { ScanGeometry.generate(doc,floorId,keep) }
        val now=System.currentTimeMillis()
        val image=withContext(Dispatchers.IO) { render(generated,"$floorId-$now") }
        val newVenueId=if(target==null) "VEN-${scanId()}" else null
        val newAsset=FloorPlanAssetEntity(id="ASSET-$floorId",floorId=floorId,contentUri=android.net.Uri.fromFile(image.first).toString(),
            mimeType="image/png",pixelWidth=image.second.first,pixelHeight=image.second.second,metresPerPixel=generated.width/image.second.first,importedAtEpochMillis=now)
        var oldImage: String?=null
        try {
            db.withTransaction {
                val plans=db.floorPlanDao(); val nav=db.navigationDao()
                val sourceFloor=requireNotNull(plans.getFloor(doc.floorId)) {"Source floor unavailable"}
                require(sourceFloor.venueId==doc.venueId) {"Source project unavailable"}
                val typedName=doc.buildingName?.trim()?.ifBlank { null }?.take(120)
                val warnings=ScanGeometry.issues(doc).filterNot {it.blocking}.map {it.message}.toMutableList()
                val venueId: String
                if(target==null) {
                    venueId=newVenueId!!
                    db.venueDao().upsert(VenueEntity(venueId,typedName ?: "My building",notes="Walk Mapper revision of ${doc.venueId}/${doc.floorId}; draft ${doc.id}",createdAtEpochMillis=now,updatedAtEpochMillis=now))
                    val mappedFloor=FloorEntity(id=floorId,venueId=venueId,name=doc.name.trim().ifBlank { "Mapped floor" },levelNumber=sourceFloor.levelNumber,
                        widthMetres=generated.width,heightMetres=generated.height,createdAtEpochMillis=now,updatedAtEpochMillis=now)
                    plans.upsertFloor(mappedFloor)
                    check(plans.getFloor(floorId)==mappedFloor) {"New floor insertion was not retained"}
                } else {
                    val current=requireNotNull(plans.getFloor(floorId)) {"The saved floor is no longer available"}
                    venueId=current.venueId
                    val venue=requireNotNull(db.venueDao().get(venueId)) {"The building is no longer available"}
                    if(typedName!=null && typedName!=venue.name) db.venueDao().upsert(venue.copy(name=typedName,updatedAtEpochMillis=now))
                    plans.upsertFloor(current.copy(widthMetres=generated.width,heightMetres=generated.height,updatedAtEpochMillis=now))
                    oldImage=plans.observeAsset(floorId).first()?.contentUri
                    plans.deleteWallsForFloor(floorId); plans.deleteRegionsForFloor(floorId)
                    nav.clearEdges(floorId); nav.clearNodes(floorId); nav.clearDestinationsWithPrefix(floorId,"POI-$floorId-")
                    if(keep!=null && generated.transform!=keep) {
                        val dx=generated.transform.tx-keep.tx; val dy=generated.transform.ty-keep.ty
                        plans.shiftReferencePoints(floorId,dx,dy); plans.shiftQrAnchors(floorId,dx,dy); plans.shiftCheckpoints(floorId,dx,dy)
                        plans.shiftTransitionStarts(floorId,dx,dy); plans.shiftTransitionEnds(floorId,dx,dy)
                        db.magneticDao().clearCells(floorId)
                        plans.clearFrameAlignment(floorId)
                        plans.floorsWithAlignment().filter { com.turn.fieldtest.core.FloorAlignment.fromJsonOrNull(it.frameAlignmentJson)?.toFloorId==floorId }.forEach { plans.clearFrameAlignment(it.id) }
                        warnings.add("The map grew past its old edge, so everything on this floor shifted a little. Saved test points, QR codes and floor links were moved with it, but the magnetic map and any floor alignment were cleared — check them again.")
                    }
                }
                plans.upsertAsset(newAsset)
                generated.document.rooms.forEach { r -> plans.upsertWalkableRegion(WalkableRegionEntity(
                    "REGION-$floorId-${r.id}",floorId,r.name,json.encodeToString(r.corners.map { it.p }),updatedAtEpochMillis=now)) }
                generated.floor.walls.forEachIndexed { i,w -> plans.upsertWall(WallSegmentEntity(
                    "WALL-$floorId-$i",floorId,w.start.x,w.start.y,w.end.x,w.end.y)) }
                val idMap=generated.nodes.associate { it.id to "$floorId:${it.id}" }
                val pois=generated.document.rooms.map { r -> val n=generated.nodes.first { it.poiId==r.id }
                    PointOfInterestEntity("POI-$floorId-${r.id}",floorId,r.name,placeKind(r),n.point.x,n.point.y,
                        WALK_MAPPER_DRAFT_NOTE_PREFIX + doc.id) }
                nav.saveDestinations(pois)
                nav.saveNodes(generated.nodes.map { NavigationNodeEntity(idMap.getValue(it.id),floorId,it.point.x,it.point.y,it.poiId?.let { p->"POI-$floorId-$p" }) })
                nav.saveEdges(generated.edges.map { NavigationEdgeEntity("$floorId:${it.id}",floorId,idMap.getValue(it.from),idMap.getValue(it.to),it.distanceMetres) })
                val linked=generated.nodes.firstOrNull()?.let {first->
                    val reached=mutableSetOf(first.id); var changed=true
                    while(changed) {changed=false; generated.edges.forEach {e->if(e.from in reached || e.to in reached) {if(reached.add(e.from)) changed=true; if(reached.add(e.to)) changed=true}}}
                    reached.size==generated.nodes.size
                } ?: false
                if(!linked) warnings.add("Path proposals are disconnected. Complete safe paths in Map Setup before navigating.")
                save(doc.copy(publishedVenueId=venueId,publishedFloorId=floorId,publicationTransform=generated.transform,status=if(linked) "PUBLISHED" else "PUBLISHED_REVIEW_PATHS",publicationIssues=warnings,updatedAt=now))
            }
            oldImage?.let { uri -> withContext(Dispatchers.IO) {
                runCatching { android.net.Uri.parse(uri).path?.let(::File)?.takeIf { it.parentFile==image.first.parentFile && it!=image.first }?.delete() }
            } }
            return floorId
        } catch (e: Exception) { withContext(Dispatchers.IO) { image.first.delete() }; throw e }
    }

    /** The kind a room is published under: its chosen type, or a guess from its name for rooms mapped before types. */
    private fun placeKind(r: ScanRoom) = (com.turn.fieldtest.core.RoomType.fromKind(r.type) ?: com.turn.fieldtest.core.RoomType.guess(r.name)).name

    private fun render(g: GeneratedScan,id: String): Pair<File,Pair<Int,Int>> {
        val ppm=minOf(100.0,4096/g.width,4096/g.height,sqrt(6_000_000.0/(g.width*g.height)))
        val w=ceil(g.width*ppm).toInt().coerceAtLeast(1); val h=ceil(g.height*ppm).toInt().coerceAtLeast(1)
        val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val target=File(context.filesDir,"walk-mapper/$id.png"); target.parentFile!!.mkdirs()
        try {
            val canvas=Canvas(bitmap); canvas.drawColor(Color.rgb(244,247,250))
            fun x(p: P2)=(p.x/g.width*w).toFloat()
            fun y(p: P2)=((1-p.y/g.height)*h).toFloat()
            val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            g.document.rooms.forEach { r ->
                val path=Path(); r.corners.forEachIndexed { i,p->if(i==0) path.moveTo(x(p.p),y(p.p)) else path.lineTo(x(p.p),y(p.p)) }; path.close()
                paint.style=Paint.Style.FILL; paint.color=Color.rgb(222,234,240); canvas.drawPath(path,paint)
                val c=ScanGeometry.interior(com.turn.fieldtest.core.MetricPolygon(r.corners.map { it.p.metric() }))
                paint.color=Color.rgb(24,51,71); paint.textSize=(ppm*0.18).toFloat().coerceIn(10f,24f); paint.textAlign=Paint.Align.CENTER
                canvas.drawText(r.name.take(36),x(P2(c.x,c.y)),y(P2(c.x,c.y)),paint)
            }
            paint.style=Paint.Style.STROKE; paint.strokeWidth=(ppm*0.055).toFloat().coerceAtLeast(2f); paint.color=Color.rgb(15,31,46)
            g.floor.walls.forEach { a->canvas.drawLine(x(P2(a.start.x,a.start.y)),y(P2(a.start.x,a.start.y)),x(P2(a.end.x,a.end.y)),y(P2(a.end.x,a.end.y)),paint) }
            paint.style=Paint.Style.FILL; paint.textSize=12f; paint.textAlign=Paint.Align.LEFT; paint.color=Color.DKGRAY
            canvas.drawText("Guided metric map · verify dimensions",8f,16f,paint)
            if(g.width>=1.5) { val p=P2(0.15,0.12); canvas.drawLine(x(p),y(p),x(p.copy(x=1.15)),y(p),paint); canvas.drawText("1 m",x(p),y(p)-4,paint) }
            target.outputStream().use { require(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) { "PNG generation failed" } }
            return target to (w to h)
        } catch(e: Exception) { target.delete(); throw e } finally { bitmap.recycle() }
    }
}
