package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.navigation.LocationSourceKind.FUSED
import cn.anitabi.navigator.navigation.LocationSourceKind.GPS
import cn.anitabi.navigator.navigation.LocationSourceKind.NETWORK
import cn.anitabi.navigator.navigation.LocationSourceKind.PASSIVE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import cn.anitabi.navigator.navigation.location.BaiduAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic providers on virtual time: these check what the report records, not real receivers. */
@OptIn(ExperimentalCoroutinesApi::class)
class LocationCheckTest {
    private val precise = LocationPermissionState(approximate = true, precise = true)
    private val approximate = LocationPermissionState(approximate = true, precise = false)
    private val none = LocationPermissionState(approximate = false, precise = false)
    private val device = LocationCheckDevice(apiLevel = 34, manufacturer = "Acme", model = "Test Phone")

    @Test fun everySourceAppearsInTheReport() = runTest {
        val report = check(FakeSource())
        assertEquals(listOf(FUSED, NETWORK, GPS, PASSIVE), report.sources.map { it.kind })
        listOf("FUSED", "NETWORK", "GPS", "PASSIVE").forEach { name -> assertTrue(name, name in report.details()) }
    }

    @Test fun oneStuckSourceDoesNotHoldUpTheOthers() = runTest {
        val source = FakeSource(current = mapOf(
            FUSED to { awaitCancellation() },
            NETWORK to { delay(300); sample(NETWORK, accuracy = 20.0) },
            GPS to { delay(1_500); sample(GPS, accuracy = 8.0) },
        ))
        val report = check(source)
        assertEquals(LOCATION_CHECK_TIMEOUT_MILLIS, currentTime)
        assertEquals(LocationCheckAnswer.TimedOut(LOCATION_CHECK_TIMEOUT_MILLIS), report.answer(FUSED))
        assertEquals(LocationCheckAnswer.Fix(accuracyMeters = 20.0, ageMillis = 0, tookMillis = 300), report.answer(NETWORK))
        assertEquals(LocationCheckAnswer.Fix(accuracyMeters = 8.0, ageMillis = 0, tookMillis = 1_500), report.answer(GPS))
        assertEquals(listOf(FUSED), source.cancelled)
    }

    @Test fun theReportNeverCarriesACoordinate() = runTest {
        val source = FakeSource(
            cached = LOCATION_CHECK_KINDS.associateWith { sample(it, accuracy = 20.0, age = 5_000) },
            current = mapOf(
                FUSED to { sample(FUSED, accuracy = 20.0) },
                NETWORK to { sample(NETWORK, accuracy = 20.0) },
                GPS to { sample(GPS, accuracy = 8.0) },
            ),
        )
        val report = check(source)
        assertEquals(LocationCheckConclusion.NETWORK_WORKS, report.conclusion())
        // FAKE_COORDINATE is 43.0621, 141.3544; no other number in this report uses those digit groups.
        listOf(report.details(), report.toString()).forEach { text ->
            listOf("43", "0621", "141", "3544").forEach { digits -> assertFalse("$digits in $text", digits in text) }
        }
    }

    @Test fun cachedFixesAreRecordedAndPassiveIsNeverAsked() = runTest {
        val source = FakeSource(cached = mapOf(
            GPS to sample(GPS, accuracy = 4.0, age = 185_000),
            PASSIVE to sample(PASSIVE, accuracy = 12.0, age = 18_000),
        ))
        val report = check(source)
        assertNull(report.source(NETWORK).cache)
        assertEquals(LocationCheckCache(ageMillis = 185_000, accuracyMeters = 4.0), report.source(GPS).cache)
        assertEquals(LocationCheckCache(ageMillis = 18_000, accuracyMeters = 12.0), report.source(PASSIVE).cache)
        assertEquals(LocationCheckAnswer.NotAsked(LocationCheckSkip.CACHE_ONLY), report.answer(PASSIVE))
        assertEquals(setOf(FUSED, NETWORK, GPS), source.requested.toSet())
    }

    @Test fun aSourceThatAnswersWithNothingIsToldApartFromOneThatNeverAnswers() = runTest {
        val source = FakeSource(current = mapOf(NETWORK to { delay(400); null }, GPS to { awaitCancellation() }))
        val report = check(source)
        assertEquals(LocationCheckAnswer.NoFix(tookMillis = 400), report.answer(NETWORK))
        assertEquals(LocationCheckAnswer.TimedOut(LOCATION_CHECK_TIMEOUT_MILLIS), report.answer(GPS))
    }

    @Test fun aSourceThatThrowsIsRecordedAndTheOthersStillAnswer() = runTest {
        val source = FakeSource(current = mapOf(
            FUSED to { delay(50); throw SecurityException("denied near 43.0621, 141.3544") },
            NETWORK to { delay(300); sample(NETWORK, accuracy = 35.0) },
        ))
        val report = check(source)
        assertEquals(LocationCheckAnswer.Failed(error = "SecurityException", tookMillis = 50), report.answer(FUSED))
        assertTrue(report.answer(NETWORK) is LocationCheckAnswer.Fix)
        assertFalse("0621" in report.details())
    }

    @Test fun withoutPermissionNothingIsAsked() = runTest {
        val source = FakeSource()
        val report = check(source, none)
        assertTrue(source.requested.isEmpty())
        listOf(FUSED, NETWORK, GPS).forEach { kind ->
            assertEquals(LocationCheckAnswer.NotAsked(LocationCheckSkip.NO_PERMISSION), report.answer(kind))
        }
        assertEquals(LocationCheckConclusion.NO_PERMISSION, report.conclusion())
        assertEquals(0, currentTime)
    }

    @Test fun approximatePermissionLeavesTheSatellitesOut() = runTest {
        val source = FakeSource(current = mapOf(FUSED to { sample(FUSED, accuracy = 2_000.0) }, NETWORK to { null }))
        val report = check(source, approximate)
        assertEquals(LocationCheckAnswer.NotAsked(LocationCheckSkip.NEEDS_PRECISE_PERMISSION), report.answer(GPS))
        assertFalse(GPS in source.requested)
        // The fused fix may have come from satellites, so it does not show that the network locates.
        assertEquals(LocationCheckConclusion.APPROXIMATE_ONLY, report.conclusion())
    }

    @Test fun missingAndSwitchedOffSourcesAreNotAsked() = runTest {
        val source = FakeSource(missing = setOf(FUSED), off = setOf(NETWORK), current = mapOf(GPS to { sample(GPS, accuracy = 6.0) }))
        val report = check(source)
        assertEquals(LocationCheckAnswer.NotAsked(LocationCheckSkip.MISSING), report.answer(FUSED))
        assertEquals(LocationCheckAnswer.NotAsked(LocationCheckSkip.SWITCHED_OFF), report.answer(NETWORK))
        assertFalse(report.source(FUSED).exists)
        assertTrue(report.source(NETWORK).exists)
        assertFalse(report.source(NETWORK).enabled)
        assertEquals(listOf(GPS), source.requested)
        assertEquals(LocationCheckConclusion.SATELLITE_ONLY, report.conclusion())
    }

    @Test fun cancellingTheCheckCancelsEveryRequest() = runTest {
        val source = FakeSource(current = LOCATION_CHECK_KINDS.associateWith { suspend { awaitCancellation() } })
        val job = launch { check(source) }
        runCurrent()
        job.cancel()
        runCurrent()
        assertEquals(setOf(FUSED, NETWORK, GPS), source.cancelled.toSet())
    }

    @Test fun switchedOffLocationIsTheConclusionBeforeAnySource() = runTest {
        val source = FakeSource(enabled = false, off = setOf(FUSED, NETWORK, GPS, PASSIVE))
        val report = check(source)
        assertFalse(report.locationEnabled)
        assertTrue(source.requested.isEmpty())
        assertEquals(LocationCheckConclusion.LOCATION_OFF, report.conclusion())
    }

    @Test fun aNetworkFixMeansLocatingWorksWithoutSatellites() = runTest {
        val source = FakeSource(current = mapOf(NETWORK to { sample(NETWORK, accuracy = 40.0) }, GPS to { sample(GPS, accuracy = 5.0) }))
        assertEquals(LocationCheckConclusion.NETWORK_WORKS, check(source).conclusion())
    }

    @Test fun aFusedFixCountsForTheNetworkOnlyWhenTheSatellitesFoundNothing() = runTest {
        val underground = FakeSource(current = mapOf(FUSED to { sample(FUSED, accuracy = 60.0) }, GPS to { null }))
        assertEquals(LocationCheckConclusion.NETWORK_WORKS, check(underground).conclusion())
        val openSky = FakeSource(current = mapOf(FUSED to { sample(FUSED, accuracy = 6.0) }, GPS to { sample(GPS, accuracy = 5.0) }))
        assertEquals(LocationCheckConclusion.SATELLITE_ONLY, check(openSky).conclusion())
    }

    @Test fun anOldAnswerDoesNotShowThatLocatingWorksHere() = runTest {
        val stale = LOCATION_CHECK_FRESH_FIX_MILLIS + 1
        val source = FakeSource(current = mapOf(
            FUSED to { sample(FUSED, accuracy = 30.0, age = stale) },
            NETWORK to { sample(NETWORK, accuracy = 30.0, age = stale) },
        ))
        val report = check(source)
        assertEquals(LocationCheckConclusion.NOTHING, report.conclusion())
        assertEquals(LocationCheckAnswer.Fix(accuracyMeters = 30.0, ageMillis = stale, tookMillis = 0), report.answer(NETWORK))
    }

    @Test fun detailsGiveOneBlockPerSource() = runTest {
        val source = FakeSource(
            missing = setOf(FUSED),
            cached = mapOf(
                GPS to sample(GPS, accuracy = 4.0, age = 185_000),
                PASSIVE to sample(PASSIVE, accuracy = Double.POSITIVE_INFINITY, age = 3 * 60 * 60 * 1_000L),
            ),
            current = mapOf(NETWORK to { delay(1_200); sample(NETWORK, accuracy = 15.4, age = 1_000) }, GPS to { awaitCancellation() }),
        )
        assertEquals(
            """
            设备：Acme Test Phone，Android API 34
            系统定位：开
            定位权限：精确

            FUSED（存在：否，开启：否）
              缓存：没有
              本次：没有请求：这台手机没有这个来源

            NETWORK（存在：是，开启：是）
              缓存：没有
              本次：拿到位置，精度 15 米，1 秒前取得，用时 1.2 秒

            GPS（存在：是，开启：是）
              缓存：3 分钟前，精度 4 米
              本次：等了 20.0 秒没有结果

            PASSIVE（存在：是，开启：是）
              缓存：3 小时前，精度未知
              本次：不请求，只看缓存
            """.trimIndent(),
            check(source).details(),
        )
    }

    @Test fun theOtherLocationServicesAreListedWhenTheCallerLooked() = runTest {
        val plain = check(FakeSource())

        assertFalse("百度" in plain.details())
        val details = plain.copy(
            services = LocationServicesCheck(googleAvailable = true, baidu = BaiduLocationCheck.Running(BaiduAnswer(errorCode = 0, type = 5, accuracyMeters = 35.0, isRepeated = false))),
        ).details()
        assertTrue(details, "Google 融合定位：可用" in details)
        assertTrue(details, "百度定位：运行中，拿到位置" in details)
    }

    @Test fun aBaiduFailureKeepsItsCodeSoAKeyMismatchCanBeTold() = runTest {
        val report = check(FakeSource())
        fun baiduLine(state: BaiduLocationCheck) = report
            .copy(services = LocationServicesCheck(googleAvailable = false, baidu = state))
            .details().lines().single { it.startsWith("百度定位：") }

        assertEquals("百度定位：运行中，出错 7", baiduLine(BaiduLocationCheck.Running(BaiduAnswer(errorCode = 7, type = 0, accuracyMeters = null, isRepeated = false))))
        for (code in listOf(62, 63, 167, 505, 506)) {
            val line = baiduLine(BaiduLocationCheck.Running(BaiduAnswer(code, code, null, false)))
            assertTrue(line, code.toString() in line && "拿到位置" !in line)
        }
        val invalid = BaiduAnswer(0, 161, 40.0, false, discarded = true)
        assertEquals("百度定位：位置过期或无效，已忽略", baiduLine(BaiduLocationCheck.Running(invalid)))
        assertEquals("百度定位：运行中，还没有结果", baiduLine(BaiduLocationCheck.Running(last = null)))
        assertEquals("百度定位：这个安装包没有带", baiduLine(BaiduLocationCheck.NoKey))
        assertEquals("百度定位：还没有问过是否使用", baiduLine(BaiduLocationCheck.NotAsked))
        assertEquals("百度定位：已选择不用", baiduLine(BaiduLocationCheck.Declined))
        assertEquals("百度定位：已同意，只在中国大陆运行，现在没有运行", baiduLine(BaiduLocationCheck.Idle))
        assertEquals("百度定位：已同意，没能启动", baiduLine(BaiduLocationCheck.StartFailed))
    }

    private suspend fun TestScope.check(
        source: PlatformLocationSource,
        permission: LocationPermissionState = precise,
    ): LocationCheckReport = runLocationCheck(source, permission, device, elapsedMillis = { currentTime })

    private fun LocationCheckReport.source(kind: LocationSourceKind) = sources.single { it.kind == kind }

    private fun LocationCheckReport.answer(kind: LocationSourceKind) = source(kind).answer

    private fun sample(kind: LocationSourceKind, accuracy: Double, age: Long = 0) = LocationSample(
        kind = kind, coordinate = FAKE_COORDINATE, accuracyMeters = accuracy,
        ageMillis = age, capturedAtEpochMillis = 0, elapsedRealtimeMillis = 0,
    )

    private class FakeSource(
        private val enabled: Boolean = true,
        private val missing: Set<LocationSourceKind> = emptySet(),
        private val off: Set<LocationSourceKind> = emptySet(),
        private val cached: Map<LocationSourceKind, LocationSample> = emptyMap(),
        private val current: Map<LocationSourceKind, suspend () -> LocationSample?> = emptyMap(),
    ) : PlatformLocationSource {
        val requested = mutableListOf<LocationSourceKind>()
        val cancelled = mutableListOf<LocationSourceKind>()

        override fun locationEnabled(): Boolean = enabled
        override fun hasProvider(kind: LocationSourceKind): Boolean = kind !in missing
        override fun providerEnabled(kind: LocationSourceKind): Boolean = kind !in missing && kind !in off
        override fun requestable(fine: Boolean): List<LocationSourceKind> =
            listOf(FUSED, NETWORK, GPS).filter { hasProvider(it) && providerEnabled(it) && (fine || it != GPS) }
        override fun lastKnown(kind: LocationSourceKind): LocationSample? = cached[kind]
        override suspend fun current(kind: LocationSourceKind): LocationSample? {
            requested += kind
            return try {
                current[kind]?.invoke()
            } catch (cancelled: CancellationException) {
                this.cancelled += kind
                throw cancelled
            }
        }
    }

    private companion object {
        val FAKE_COORDINATE = GeoPoint(43.0621, 141.3544)
    }
}
