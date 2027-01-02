package cn.anitabi.navigator

import android.content.Context
import cn.anitabi.navigator.data.local.AnitabiDatabase
import cn.anitabi.navigator.data.auth.officialTokenProvider
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.data.network.anitabi.AnitabiApi
import cn.anitabi.navigator.data.network.backend.BackendApi
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.backend.PlaceSearch
import cn.anitabi.navigator.data.network.backend.SourcePolicy
import cn.anitabi.navigator.data.network.baidu.AndroidBaiduInitializer
import cn.anitabi.navigator.data.network.baidu.BaiduAndroidSearch
import cn.anitabi.navigator.data.network.baidu.BaiduPurposeConsent
import cn.anitabi.navigator.data.network.baidu.BaiduSdkSession
import cn.anitabi.navigator.data.network.baidu.BaiduUse
import cn.anitabi.navigator.data.network.baidu.BaiduPlaces
import cn.anitabi.navigator.data.network.baidu.BaiduRouteConsent
import cn.anitabi.navigator.data.network.baidu.BaiduSdkRoutesApi
import cn.anitabi.navigator.data.network.chelaile.BUS_HOST
import cn.anitabi.navigator.data.network.chelaile.ChelaileArrivals
import cn.anitabi.navigator.data.network.chelaile.ChelaileWeb
import cn.anitabi.navigator.data.network.web.MapHttp
import cn.anitabi.navigator.data.network.web.MapLimit
import cn.anitabi.navigator.data.network.backend.OwnServerRoutesApi
import cn.anitabi.navigator.data.network.backend.RoutesApi
import cn.anitabi.navigator.data.network.backend.SelectedRoutesApi
import cn.anitabi.navigator.data.network.backend.SelectedTransitLiveApi
import cn.anitabi.navigator.data.network.backend.TransitLiveApi
import cn.anitabi.navigator.data.network.backend.createOwnServerHttpClient
import cn.anitabi.navigator.data.network.backend.createRouteServerHttpClient
import cn.anitabi.navigator.data.network.bangumi.BangumiApi
import cn.anitabi.navigator.data.network.direct.DirectRoutesApi
import cn.anitabi.navigator.data.network.direct.GoogleRoutesClient
import cn.anitabi.navigator.data.network.direct.PreferencesUsageStore
import cn.anitabi.navigator.data.network.direct.ProviderHttp
import cn.anitabi.navigator.data.network.direct.ProviderKeyCheck
import cn.anitabi.navigator.data.network.direct.ProviderUsageMeter
import cn.anitabi.navigator.data.network.direct.TransitousClient
import cn.anitabi.navigator.data.network.isPhoneOffline
import cn.anitabi.navigator.data.repository.PilgrimageRepository
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.data.repository.observePlannerDraftImages
import cn.anitabi.navigator.data.repository.observeTripLooks
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.core.routing.BackendRoadRoutingProvider
import cn.anitabi.navigator.core.routing.BackendTransitJourneyProvider
import cn.anitabi.navigator.core.routing.ChineseLineColors
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.region.FailClosedTerritoryClassifier
import cn.anitabi.navigator.security.ApiKeyStore
import cn.anitabi.navigator.security.AppSettingsStore
import cn.anitabi.navigator.telemetry.telemetryRuntime
import cn.anitabi.navigator.telemetry.TelemetryConsentController
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.NavigationRuntime
import cn.anitabi.navigator.data.discovery.DiscoveryRepository
import cn.anitabi.navigator.data.discovery.DiscoveryCache
import cn.anitabi.navigator.data.discovery.DiscoverySource
import cn.anitabi.navigator.data.discovery.FileDiscoveryCache
import cn.anitabi.navigator.data.discovery.HttpDiscoverySource
import cn.anitabi.navigator.data.series.BangumiSeriesSource
import cn.anitabi.navigator.data.series.FileSeriesCache
import cn.anitabi.navigator.data.series.SeriesLookup
import cn.anitabi.navigator.data.series.SeriesRepository
import cn.anitabi.navigator.ui.discovery.DiscoveryPreferences
import cn.anitabi.navigator.ui.settings.KeyDesk
import cn.anitabi.navigator.ui.settings.StoredKeyDesk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient

class AppContainer internal constructor(
    context: Context,
    classifyTerritoryOverride: ((GeoPoint) -> TerritoryRegion?)?,
    regionDataVersionOverride: (() -> String?)?,
    discoverySourceOverride: DiscoverySource? = null,
    discoveryCacheOverride: DiscoveryCache? = null,
    roadProviderOverride: cn.anitabi.navigator.core.routing.RoadRoutingProvider? = null,
    transitProviderOverride: cn.anitabi.navigator.core.routing.TransitJourneyProvider? = null,
    plannerDraftRepositoryOverride: cn.anitabi.navigator.data.repository.PlannerDraftRepository? = null,
    seriesLookupOverride: SeriesLookup? = null,
) {
    constructor(context: Context) : this(
        context = context,
        classifyTerritoryOverride = null,
        regionDataVersionOverride = null,
    )

    private val appContext = context.applicationContext
    internal val coverSheets by lazy {
        if (discoverySourceOverride == null && appContext is AnitabiApplication) {
            cn.anitabi.navigator.data.images.CoverSheetStore({ appContext.browsingImages })
        } else null
    }
    val discoveryTrace = (appContext as? AnitabiApplication)?.discoveryDiagnostics?.trace
        ?: cn.anitabi.navigator.data.discovery.DiscoveryLoadTrace()
    private val containerSpan = discoveryTrace.begin(cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase.APP_CONTAINER_INIT)
    private val json = ApiHttpClient.defaultJson
    private val database = AnitabiDatabase.create(context)
    val appSettingsStore = AppSettingsStore(context)
    // The normal Application applies consent on startup. Isolated offline UI tests have no Firebase project.
    val telemetryConsentController by lazy {
        TelemetryConsentController(store = appSettingsStore, runtime = telemetryRuntime(appContext))
    }
    internal val liveLocation = cn.anitabi.navigator.navigation.location.LiveLocation(
        context = appContext,
        consentStore = appSettingsStore,
        // Asked long after construction, when the classifier below exists.
        classify = { point -> territoryClassifier.classify(point) },
    )
    val locationProvider = AndroidLocationProvider(context, tracker = liveLocation.tracker)
    val territoryClassifier = run {
        val span = discoveryTrace.begin(cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase.REGION_ASSET_READ)
        try {
            FailClosedTerritoryClassifier.load { assetPath -> appContext.assets.open(assetPath) }.also { classifier ->
                val unavailable = classifier.metadata == null
                discoveryTrace.end(span,
                    if (unavailable) cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome.FAILED else cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome.OBSERVED,
                    if (unavailable) cn.anitabi.navigator.data.discovery.DiscoveryLoadError.REGION_UNAVAILABLE else null)
            }
        } catch (failure: Throwable) {
            discoveryTrace.end(span, cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome.FAILED,
                cn.anitabi.navigator.data.discovery.DiscoveryLoadError.REGION_UNAVAILABLE)
            throw failure
        }
    }
    private val classifyTerritory = classifyTerritoryOverride ?: territoryClassifier::classify
    private val regionDataVersion = regionDataVersionOverride ?: { territoryClassifier.metadata?.version }
    private val httpClient = ApiHttpClient(
        userAgentInterceptor = createAppUserAgentInterceptor(),
        json = json,
    )

    private val ownServerHttpClient by lazy { createOwnServerHttpClient(createAppUserAgentInterceptor(), json) }

    val bangumiApi = BangumiApi(httpClient, json)
    val discoveryPreferences = DiscoveryPreferences(appContext)
    val discoveryRepository = DiscoveryRepository(
        source = discoverySourceOverride ?: HttpDiscoverySource(createAppUserAgentInterceptor(), trace = discoveryTrace),
        cache = discoveryCacheOverride ?: FileDiscoveryCache(appContext.cacheDir, trace = discoveryTrace),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        trace = discoveryTrace,
    )
    internal val placeGuide = cn.anitabi.navigator.data.places.PlaceGuide { appContext.assets.open("places/$it") }
    internal val offlineLibrary by lazy { cn.anitabi.navigator.data.offline.OfflineLibrary(appContext, discoveryRepository) }
    internal val journal by lazy { cn.anitabi.navigator.data.journal.JournalStore(java.io.File(appContext.filesDir, "journal")) }
    val seriesLookup: SeriesLookup = seriesLookupOverride
        ?: SeriesRepository(BangumiSeriesSource(bangumiApi), FileSeriesCache(appContext.cacheDir))
    val pilgrimageRepository = PilgrimageRepository(
        api = AnitabiApi(httpClient),
        cacheDao = database.pilgrimageCacheDao(),
        json = json,
    )
    val tourRepository = TourRepository(
        dao = database.tourPlanDao(),
        json = json,
        classifyTerritory = classifyTerritory,
        regionDataVersion = regionDataVersion,
        decoding = Dispatchers.Default,
    )
    val plannerDraftRepository = plannerDraftRepositoryOverride ?: cn.anitabi.navigator.data.repository.PlannerDraftRepository(
        cn.anitabi.navigator.data.repository.FilePlannerDraftStorage(java.io.File(appContext.filesDir, "planner-draft")),
        isTourComplete = { id -> tourRepository.get(id)?.storedTour?.navigationState?.isOver == true },
    )
    // A journey can be previewed, rerouted or repeated without ever taking ownership of the map selection.
    // Keep only the active preview for Android's back-stack restoration. It can be recreated from the trip.
    internal val routePreviewDrafts by lazy {
        cn.anitabi.navigator.data.repository.PlannerDraftRepository(
            cn.anitabi.navigator.data.repository.FilePlannerDraftStorage(java.io.File(appContext.cacheDir, "route-preview")),
            isTourComplete = { id -> tourRepository.get(id)?.storedTour?.navigationState?.isOver == true },
        )
    }
    /** The user's own keys and the code of their own server. Most people have none of them. */
    val apiKeyStore = ApiKeyStore(appContext)
    private val providerUsage = ProviderUsageMeter(
        PreferencesUsageStore(appContext.getSharedPreferences(PreferencesUsageStore.PREFERENCES_NAME, Context.MODE_PRIVATE)),
    )
    private val providerHttp = ProviderHttp.create(createAppUserAgentInterceptor())
    private val googleRoutes = GoogleRoutesClient(providerHttp, apiKeyStore, providerUsage)
    private val ownServerRoutes = OwnServerRoutesApi(apiKeyStore) { code ->
        BackendApi(
            httpClient = ownServerHttpClient,
            tokenProvider = { code.accessCode },
            json = json,
            baseUrl = code.address,
            regionDataVersion = regionDataVersion,
            declaresProvider = true,
        )
    }
    /** Policy, renewal and route requests can reuse one TLS connection to the official host. */
    private val officialConnections by lazy { ConnectionPool() }
    private val officialTokenProvider by lazy {
        officialTokenProvider(appContext, createAppUserAgentInterceptor(), connections = officialConnections)
    }
    private val officialHttp by lazy {
        createRouteServerHttpClient(
            createAppUserAgentInterceptor(), json, OkHttpClient.Builder().connectionPool(officialConnections),
        )
    }
    private fun officialApi() = BackendApi(
        httpClient = officialHttp,
        tokenProvider = officialTokenProvider,
        timing = if (BuildConfig.DEBUG) { stage, millis, ok ->
            android.util.Log.d("RouteTiming", "$stage ms=$millis ok=$ok")
        } else null,
        json = json,
        regionDataVersion = regionDataVersion,
    )

    private val source = appSettingsStore.routeSourceChanges
    private fun isOfficial() = source.value == RouteSource.OFFICIAL
    private val policyApi by lazy { officialApi() }
    internal val sourcePolicy by lazy {
        SourcePolicy(
            appContext.getSharedPreferences("official_sources", Context.MODE_PRIVATE),
            load = { if (classifyTerritoryOverride == null) policyApi.policy().clientSources else null },
        )
    }
    internal val baiduSdk: BaiduSdkSession = BaiduSdkSession(AndroidBaiduInitializer(appContext), ::baiduPermitted)
    private fun baiduPermitted(use: BaiduUse): Boolean = BuildConfig.BAIDU_API_KEY_CONFIGURED && when (use) {
        BaiduUse.ROUTE -> baiduRouteConsent.agreed.value == true
        BaiduUse.STREET -> BuildConfig.BUILD_TYPE == "basemapLive" &&
            baiduStreetConsent.agreed.value == true
    }
    internal val baiduStreetConsent by lazy {
        check(BuildConfig.APPLICATION_ID == "cn.anitabi.navigator.baidutest")
        BaiduPurposeConsent(
            appSettingsStore.baiduStreetConsent(), appSettingsStore::setBaiduStreetConsent,
            { baiduSdk.withdraw(BaiduUse.STREET) }, dispatcher = kotlinx.coroutines.Dispatchers.Main.immediate,
        )
    }
    private val baiduSearch = BaiduAndroidSearch(
        baiduSdk,
        status = if (BuildConfig.DEBUG && BuildConfig.BUILD_TYPE != "basemapLive") { status ->
            if (status.startsWith("auth=") || status.startsWith("readyMs=") || status.startsWith("result=")) {
                android.util.Log.d("RouteTiming", "baidu $status")
            }
        } else null,
    )
    // A one-shot walk in the live lab neither reads nor writes any previous routing choice.
    internal val baiduRouteConsent = if (BuildConfig.BUILD_TYPE == "basemapLive") BaiduRouteConsent(
        null, { true }, baiduSearch::withdraw, dispatcher = kotlinx.coroutines.Dispatchers.Main.immediate,
    ) else BaiduRouteConsent(
        appSettingsStore.baiduRouteConsent(), appSettingsStore::setBaiduRouteConsent, baiduSearch::withdraw,
        dispatcher = kotlinx.coroutines.Dispatchers.Main.immediate,
    )
    private fun mapLimit(name: String, perSecond: Int, daily: Int) = MapLimit(
        perSecond, daily, usage = appContext.getSharedPreferences("map_usage_$name", Context.MODE_PRIVATE),
    )

    private val baiduPlaces by lazy {
        BaiduPlaces(
            classifyTerritory,
            active = { isOfficial() && sourcePolicy.current.baiduPlaces }, limit = mapLimit("places", 1, 60),
        )
    }
    internal val placeSearch = PlaceSearch(
        source = appSettingsStore::routeSource,
        baidu = { term, page -> baiduPlaces.find(term, page) },
        sourceChanges = source,
        client = ::officialApi,
    )
    private val routesApi: RoutesApi = SelectedRoutesApi(
        source = appSettingsStore::routeSource,
        sourceChanges = source,
        classify = classifyTerritory,
        domestic = BaiduSdkRoutesApi(
            regionDataVersion, BuildConfig.BAIDU_API_KEY_CONFIGURED, baiduRouteConsent, baiduSearch::request,
        ),
        official = ::officialApi,
        ownKeys = {
            DirectRoutesApi(googleRoutes, TransitousClient(providerHttp, providerUsage), regionDataVersion)
        },
        ownServer = { ownServerRoutes },
    )
    internal val roadDirections by lazy { BackendRoadRoutingProvider(routesApi) }
    val transitLiveApi: TransitLiveApi = SelectedTransitLiveApi(
        source = appSettingsStore::routeSource,
        official = {
            val active = { isOfficial() && sourcePolicy.current.chelaile }
            val http = MapHttp(createAppUserAgentInterceptor(), BUS_HOST, 2L * 1024 * 1024, false)
            ChelaileArrivals(ChelaileWeb(http, limit = mapLimit("arrivals", 2, 600), active = active), classifyTerritory, active)
        },
    )
    /** Everything the page for the route service can do. */
    val keyDesk: KeyDesk = StoredKeyDesk(
        store = apiKeyStore,
        settings = appSettingsStore,
        usage = providerUsage,
        keyCheck = ProviderKeyCheck(providerHttp, apiKeyStore, googleRoutes),
        ownServer = ownServerRoutes,
    )
    /** Checks GitHub for a newer release whenever the app comes to the foreground; see [cn.anitabi.navigator.update.AppUpdater]. */
    val appUpdater = cn.anitabi.navigator.update.createAppUpdater(appContext)
    private val chineseLineColors by lazy { ChineseLineColors.load { assetPath -> appContext.assets.open(assetPath) } }
    val tourPlanner = TourPlanner(
        roadProvider = roadProviderOverride ?: roadDirections,
        transitProvider = transitProviderOverride ?: BackendTransitJourneyProvider(
            routesApi,
            chineseLines = { chineseLineColors },
        ),
        classifyTerritory = classifyTerritory,
        regionDataVersion = regionDataVersion,
    )

    /** Asked by view models, which live longer than the activity that makes them. */
    fun isOffline(): Boolean = isPhoneOffline(appContext)

    init {
        val localScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        placeGuide.prepare(localScope)
        observePlannerDraftImages(plannerDraftRepository, discoveryRepository, localScope)
        observeTripLooks(
            plannerDraftRepository, tourRepository, localScope,
            tripInHand = NavigationRuntime.state.map { it.idInHand }.distinctUntilChanged(),
            isInHand = { id -> NavigationRuntime.state.value.idInHand == id },
        )
        localScope.launch {
            combine(
                plannerDraftRepository.state.map { it.draft?.generatedTourId }.distinctUntilChanged(),
                tourRepository.persistedChanges,
            ) { id, _ -> id }.collect { id ->
                if (id != null) {
                    try {
                        tourRepository.get(id)?.storedTour?.navigationState?.let { state ->
                            // Serial collection lets the durable tombstone finish after it clears the link.
                            plannerDraftRepository.completeGeneratedTour(id, state)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // A failed local read preserves the draft; startup also reconciles persisted status.
                    }
                }
            }
        }
        discoveryTrace.end(containerSpan)
    }

    companion object {
        const val PROJECT_CONTACT = "https://github.com/realMisakaMikoto"
    }
}

internal fun createAppUserAgentInterceptor(): UserAgentInterceptor = UserAgentInterceptor(
    appName = "AnitabiNavigator",
    appVersion = BuildConfig.VERSION_NAME,
    contact = AppContainer.PROJECT_CONTACT,
)
