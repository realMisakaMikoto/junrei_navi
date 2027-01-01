package cn.anitabi.navigator.ui.basemap

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.core.navigation.RouteLine
import cn.anitabi.navigator.data.discovery.*
import cn.anitabi.navigator.navigation.CurrentLocationProvider
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.discovery.DiscoveryLocationFix
import cn.anitabi.navigator.ui.discovery.DiscoveryLocationSource
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult

/** TEST_ONLY. These geometries, images and distances are authored examples. No downloaded results. */
internal object StudyData : DiscoverySource, DiscoveryCache, CurrentLocationProvider, DiscoveryLocationSource {
    private const val VERSION = "offline-pages-v1"
    private const val WALK = 91001L
    private const val ABROAD = 91002L
    val work = Anime(WALK, "弄堂散步", imageUrl = "/points/test-only/cover-a.png")
    private val other = Anime(ABROAD, "海边小站", imageUrl = "/points/test-only/cover-b.png")
    private val route = SampleScene.walk.flatMap { it.points }.distinct()
    private fun shot(id: String, name: String, at: GeoPoint, subject: Long = WALK, image: Boolean = true) =
        DiscoveryPoint(subject, id, at, name = name, imageUrl = "/points/test-only/$id.png".takeIf { image },
            detailsVersion = VERSION, imageMetadataVersion = DISCOVERY_IMAGE_METADATA_VERSION)
    val shanghai = listOf(
        shot("west", "西口", route.first()),
        shot("lane-a", "田子坊 · 南窗", SampleScene.stop.coordinate),
        shot("lane-b", "田子坊 · 北窗", SampleScene.stop.coordinate),
        shot("turn", "巷口", route[route.lastIndex - 1], image = false),
        shot("end", "东口", route.last()),
    )
    val points = shanghai.map { it.toPilgrimagePoint() }
    private val overseas = SampleScene.destinations.entries.drop(1).mapIndexed { index, (name, camera) ->
        shot("far-$index", name, camera.center, ABROAD)
    }
    override fun read() = DiscoverySnapshot(
        VERSION, 1, 100,
        listOf(DiscoverySubject(work, "上海", "#18766D", shanghai.map { it.id }, center = SampleScene.stop.coordinate),
            DiscoverySubject(other, "沼津", "#B24F4C", overseas.map { it.id }, center = overseas.first().coordinate)),
        shanghai + overseas, setOf(0), setOf(WALK, ABROAD), System.currentTimeMillis(), true,
    )
    override fun write(snapshot: DiscoverySnapshot) = Unit
    override suspend fun index(cacheToken: String): Nothing = error("No remote catalogue in the lab")
    override suspend fun page(page: Int, cacheToken: String): Nothing = error("No remote pages in the lab")
    override suspend fun subject(subjectId: Long): Nothing = error("All details are local")
    override suspend fun currentLocation() = SampleScene.stop.coordinate
    // The actual Locate button runs the same cached/fresh path as a phone. This build has
    // no permission to read a position. The synthetic refinement is inside its accuracy disc.
    override suspend fun recentFix() = DiscoveryLocationFix(currentLocation(), 900.0, ageMillis = 8_000L)
    override suspend fun freshFix() = DiscoveryLocationFix(
        currentLocation().let { it.copy(longitude = it.longitude + .0003) }, 2600.0,
    )

    fun plan(mode: TravelMode = TravelMode.WALK): TourPlan {
        val legs = points.zipWithNext().mapIndexed { index, (from, to) ->
            val start = route.indexOf(from.coordinate)
            val end = route.indexOf(to.coordinate)
            val geometry = route.subList(start, end + 1)
            val ride = mode == TravelMode.TRANSIT && index == 2
            val kind = if (mode == TravelMode.TRANSIT && !ride) TravelMode.WALK else mode
            val distance = if (geometry.size < 2) 0.0 else RouteLine(geometry).lengthMeters
            TourLeg(from.coordinate, to.coordinate, kind, geometry,
                listOf(RouteStep("沿示意街道前行", distance, distance, from.coordinate)), distance, distance, "TEST_ONLY",
                destinationPointId = to.id, transit = if (!ride) null else TransitLegDetails(
                    "BUS", "示例 1 号线", "#C7493A", departureStop = from.name, arrivalStop = to.name, stopCount = 1,
                ))
        }
        return TourPlan("offline-$mode", work, points, points, legs, mode, RouteObjective.FASTEST, EndPolicy.OPEN,
            legs.sumOf(TourLeg::durationSeconds), listOf("自建示意路线"), initialStart = points.first().coordinate)
    }

    /** Only the user's explicit advance control moves the synthetic journey. */
    fun guidance(plan: TourPlan, step: Int): NavigationRuntimeState {
        if (plan.legs.size == 1) {
            val leg = plan.legs.single()
            val line = RouteLine(leg.geometry)
            val distance = line.lengthMeters * step.coerceIn(0, 6) / 7.0
            val at = requireNotNull(line.pointAt(distance))
            val progress = NavigationProgress(plan.id, legIndex = 0, state = NavigationState.NAVIGATING,
                completedPointIds = setOf(plan.orderedPoints.first().id))
            val left = line.lengthMeters - distance
            return NavigationRuntimeState(plan, progress, at, "模拟步行", left, currentTargetDistanceMeters = left,
                isRunning = true, routePosition = line.firstPassage(at, distance))
        }
        val index = if (step < 3) 0 else if (step < 5) 2 else 3
        val leg = plan.legs[index]
        val at = leg.geometry[when (index) { 0 -> step + 1; 2 -> step - 3; else -> step - 5 }.coerceIn(leg.geometry.indices)]
        val progress = NavigationProgress(plan.id, legIndex = index, state = NavigationState.NAVIGATING,
            completedPointIds = points.take(index + 1).mapTo(mutableSetOf()) { it.id })
        val position = RouteLine(leg.geometry).firstPassage(at, 0.0)
        return NavigationRuntimeState(plan, progress, at, "沿示意街道前行", plan.legs.drop(index).sumOf { it.distanceMeters },
            currentTargetDistanceMeters = leg.distanceMeters, isRunning = true, currentLocationAccuracyMeters = 16.0,
            routePosition = position)
    }
}

/** Intercept every image request in memory, including covers and full-screen originals. */
internal fun studyImages(context: Context): ImageLoader {
    val pictures = List(4) { index ->
        createBitmap(400, 240).apply {
            val canvas = Canvas(this)
            canvas.drawColor(0xffdce8df.toInt())
            val ink = Paint(Paint.ANTI_ALIAS_FLAG)
            ink.color = 0xffe4a96c.toInt()
            canvas.drawCircle(70f + index * 80f, 65f, 31f, ink)
            ink.color = 0xff40776f.toInt()
            for (n in 0..5) {
                val x = 68f * n
                val y = 90f + ((n + index) % 3) * 20
                canvas.drawRect(x, y, x + 66, 240f, ink)
                ink.color = 0xffebdec5.toInt()
                canvas.drawRect(x + 15, y + 17, x + 52, y + 42, ink)
                ink.color = 0xff40776f.toInt()
            }
        }.asImage()
    }
    return ImageLoader.Builder(context).components {
        add(object : Interceptor {
            override suspend fun intercept(chain: Interceptor.Chain): SuccessResult {
                val key = chain.request.data.toString().substringBefore('?')
                return SuccessResult(pictures[key.hashCode().mod(pictures.size)], chain.request, DataSource.MEMORY)
            }
        })
    }.build()
}
