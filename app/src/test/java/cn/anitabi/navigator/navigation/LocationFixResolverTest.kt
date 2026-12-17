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
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Synthetic fixes on virtual time: these check the selection policy, not real receivers. */
@OptIn(ExperimentalCoroutinesApi::class)
class LocationFixResolverTest {
    private val precise = LocationPermissionState(approximate = true, precise = true)
    private val approximate = LocationPermissionState(approximate = true, precise = false)

    @Test fun recentCachedFixAnswersWithoutAskingAnyProvider() = runTest {
        val source = FakeSource(cached = mapOf(NETWORK to sample(NETWORK, accuracy = 30.0, age = 10_000)))
        val fix = resolveCurrentFix(source, precise, false, 30_000, 5_000.0)
        assertEquals(NETWORK, fix.kind)
        assertTrue(source.requested.isEmpty())
    }

    @Test fun cachedFixesAreRankedByAccuracyWidenedByAge() = runTest {
        val source = FakeSource(cached = mapOf(
            GPS to sample(GPS, accuracy = 5.0, age = 55_000),
            NETWORK to sample(NETWORK, accuracy = 40.0, age = 5_000),
        ))
        assertEquals(NETWORK, resolveCurrentFix(source, precise, false, 60_000, 5_000.0).kind)
    }

    @Test fun passiveCacheCountsEvenThoughItIsNeverRequested() = runTest {
        val source = FakeSource(cached = mapOf(PASSIVE to sample(PASSIVE, accuracy = 25.0, age = 1_000)))
        assertEquals(PASSIVE, resolveCurrentFix(source, approximate, false, 30_000, 5_000.0).kind)
        assertFalse(PASSIVE in source.requested)
    }

    @Test fun cacheOlderThanAMinuteMakesWayForAFreshRequest() = runTest {
        val source = FakeSource(
            cached = mapOf(NETWORK to sample(NETWORK, accuracy = 20.0, age = 61_000)),
            current = mapOf(NETWORK to { sample(NETWORK, accuracy = 20.0) }),
        )
        resolveCurrentFix(source, precise, false, Long.MAX_VALUE, Double.MAX_VALUE)
        assertTrue(NETWORK in source.requested)
    }

    @Test fun preciseFirstFixWinsAndCancelsSlowerProviders() = runTest {
        val source = FakeSource(current = mapOf(
            FUSED to { awaitCancellation() },
            NETWORK to { delay(500); sample(NETWORK, accuracy = 20.0) },
            GPS to { awaitCancellation() },
        ))
        val fix = resolveCurrentFix(source, precise, false, 30_000, 5_000.0)
        assertEquals(NETWORK, fix.kind)
        assertEquals(500, currentTime)
        assertEquals(setOf(FUSED, GPS), source.cancelled.toSet())
    }

    @Test fun coarseFirstFixWaitsBrieflyForAPreciseOne() = runTest {
        val source = FakeSource(current = mapOf(
            FUSED to { awaitCancellation() },
            NETWORK to { delay(100); sample(NETWORK, accuracy = 800.0) },
            GPS to { delay(1_500); sample(GPS, accuracy = 8.0) },
        ))
        val fix = resolveCurrentFix(source, precise, false, 30_000, 5_000.0)
        assertEquals(GPS, fix.kind)
        assertEquals(1_500, currentTime)
        assertEquals(listOf(FUSED), source.cancelled)
    }

    @Test fun coarseFixIsKeptWhenNothingBetterArrivesInTheGracePeriod() = runTest {
        val source = FakeSource(current = mapOf(
            NETWORK to { delay(100); sample(NETWORK, accuracy = 800.0) },
            GPS to { awaitCancellation() },
        ))
        val fix = resolveCurrentFix(source, precise, false, 30_000, 5_000.0)
        assertEquals(NETWORK, fix.kind)
        assertEquals(100 + BETTER_FIX_GRACE_MILLIS, currentTime)
        assertTrue(GPS in source.cancelled)
    }

    @Test fun oneProviderRefusingDoesNotEndTheRace() = runTest {
        val source = FakeSource(current = mapOf(
            FUSED to { throw SecurityException("denied for this provider") },
            NETWORK to { delay(300); sample(NETWORK, accuracy = 35.0) },
        ))
        assertEquals(NETWORK, resolveCurrentFix(source, approximate, false, 30_000, 5_000.0).kind)
    }

    @Test fun unqualifiedFixesAreIgnoredAndNoFixIsUnavailable() = runTest {
        val source = FakeSource(current = mapOf(
            FUSED to { null },
            NETWORK to { sample(NETWORK, accuracy = 500.0) },
            GPS to { sample(GPS, accuracy = 10.0, age = 31_000) },
        ))
        try {
            resolveCurrentFix(source, precise, true, 30_000, 100.0)
            fail("Expected no qualified fix")
        } catch (expected: LocationUnavailableException) {
            assertFalse(expected is LocationServicesDisabledException)
        }
    }

    @Test fun switchedOffServicesAreReportedAsSuch() = runTest {
        val source = FakeSource(enabled = false)
        try {
            resolveCurrentFix(source, precise, false, 30_000, 5_000.0)
            fail("Expected services to be off")
        } catch (_: LocationServicesDisabledException) {
            assertTrue(source.requested.isEmpty())
        }
    }

    @Test fun noPermissionAndStrictPreciseRequestsStillRequirePermission() = runTest {
        val none = LocationPermissionState(approximate = false, precise = false)
        listOf(none to false, approximate to true).forEach { (permission, requirePrecise) ->
            try {
                resolveCurrentFix(FakeSource(), permission, requirePrecise, 30_000, 100.0)
                fail("Expected a permission failure for $permission")
            } catch (_: MissingLocationPermissionException) {
                // Expected.
            }
        }
    }

    @Test fun approximateGrantAsksOnlyForNonSatelliteProviders() = runTest {
        val source = FakeSource(current = mapOf(NETWORK to { sample(NETWORK, accuracy = 40.0) }))
        resolveCurrentFix(source, approximate, false, 30_000, 5_000.0)
        assertEquals(false, source.requestedFine)
        assertFalse(GPS in source.requested)
    }

    @Test fun recentFixNeverRequestsAProvider() = runTest {
        val source = FakeSource(current = mapOf(NETWORK to { sample(NETWORK, accuracy = 20.0) }))
        assertNull(resolveRecentFix(source, precise, 120_000, 5_000.0))
        assertTrue(source.requested.isEmpty())
    }

    @Test fun cancellingTheCallerCancelsEveryRequest() = runTest {
        val source = FakeSource(current = mapOf(FUSED to { awaitCancellation() }, NETWORK to { awaitCancellation() }))
        val job = launch { resolveCurrentFix(source, approximate, false, 30_000, 5_000.0) }
        runCurrent()
        job.cancel()
        runCurrent()
        assertEquals(setOf(FUSED, NETWORK), source.cancelled.toSet())
    }

    private fun sample(kind: LocationSourceKind, accuracy: Double, age: Long = 0) = LocationSample(
        kind = kind, coordinate = GeoPoint(35.0, 139.0), accuracyMeters = accuracy,
        ageMillis = age, capturedAtEpochMillis = 0, elapsedRealtimeMillis = 0,
    )

    private class FakeSource(
        private val enabled: Boolean = true,
        private val cached: Map<LocationSourceKind, LocationSample> = emptyMap(),
        private val current: Map<LocationSourceKind, suspend () -> LocationSample?> = emptyMap(),
    ) : PlatformLocationSource {
        val requested = mutableListOf<LocationSourceKind>()
        val cancelled = mutableListOf<LocationSourceKind>()
        var requestedFine: Boolean? = null

        override fun locationEnabled(): Boolean = enabled
        override fun hasProvider(kind: LocationSourceKind): Boolean = true
        override fun providerEnabled(kind: LocationSourceKind): Boolean = true
        override fun requestable(fine: Boolean): List<LocationSourceKind> {
            requestedFine = fine
            return if (fine) listOf(FUSED, NETWORK, GPS) else listOf(FUSED, NETWORK)
        }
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
}
