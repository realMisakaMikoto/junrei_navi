package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.network.OwnServerProblem
import cn.anitabi.navigator.security.KeyService
import cn.anitabi.navigator.ui.copy.KeyCopy
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationFailureMessageTest {
    @Test
    fun `a used up shared quota says when it comes back and that nothing is charged`() {
        assertEquals(
            "大家共用的路线查询次数用完了，暂时无法开始；最晚下个月初恢复，不会产生费用",
            navigationFailureMessage(ApiException.QuotaExhausted()),
        )
    }

    @Test
    fun `trouble with the user's own key or server says so`() {
        assertEquals(KeyCopy.QUOTA_GOOGLE, navigationFailureMessage(ApiException.QuotaExhausted(MapProvider.GOOGLE)))
        assertEquals(
            "还没有填写高德 Key，请到设置的“路线服务”里填写",
            navigationFailureMessage(ApiException.KeyMissing(KeyService.AMAP)),
        )
        assertEquals(
            "Google Key 不对或已作废，请重新粘贴",
            navigationFailureMessage(ApiException.KeyRejected(KeyService.GOOGLE, KeyProblem.INVALID)),
        )
        assertEquals(
            "连不上你的服务器，请检查网络和服务器是否在运行",
            navigationFailureMessage(ApiException.OwnServer(OwnServerProblem.UNREACHABLE, MapProvider.GOOGLE)),
        )
    }

    @Test
    fun `network error does not expose the exception message`() {
        assertEquals(
            "无法连接路线服务，请检查网络后重试",
            navigationFailureMessage(ApiException.Network(IOException("private network detail"))),
        )
    }

    @Test
    fun `upstream failure is not described as missing transit coverage`() {
        assertEquals(
            "路线服务暂时不可用，请稍后再试",
            navigationFailureMessage(ApiException.UpstreamUnavailable()),
        )
    }

    @Test
    fun `failed navigation becomes resumable instead of remaining in progress`() {
        val progress = NavigationProgress(
            tourId = "tour",
            legIndex = 3,
            state = NavigationState.NAVIGATING,
            offRouteSinceEpochMillis = 123L,
        )

        val resumable = requireNotNull(resumableProgressAfterFailure(progress))

        assertEquals(NavigationState.PLANNED, resumable.state)
        assertEquals(3, resumable.legIndex)
        assertNull(resumable.offRouteSinceEpochMillis)
    }

    @Test
    fun `completed navigation is never reopened after a later failure`() {
        val progress = NavigationProgress(tourId = "tour", state = NavigationState.COMPLETED)

        assertNull(resumableProgressAfterFailure(progress))
    }

    @Test
    fun `failure recovery never copies progress from another tour`() {
        val oldProgress = NavigationProgress(
            tourId = "old-tour",
            legIndex = 3,
            completedPointIds = setOf("old-stop"),
            state = NavigationState.NAVIGATING,
        )

        assertNull(
            resumableProgressForTourAfterFailure(
                tourId = "new-tour",
                engineProgress = oldProgress,
                runtimeProgress = oldProgress,
            ),
        )
    }

    @Test
    fun `failure state replaces the plan and clears stale progress from another tour`() {
        val oldPlan = emptyPlan("old-tour")
        val currentPlan = emptyPlan("new-tour")
        val oldProgress = NavigationProgress(
            tourId = oldPlan.id,
            legIndex = 3,
            state = NavigationState.NAVIGATING,
        )

        val result = navigationRuntimeAfterFailure(
            previous = NavigationRuntimeState(plan = oldPlan, progress = oldProgress, isRunning = true),
            currentPlan = currentPlan,
            progress = null,
            message = "failed",
        )

        assertEquals(currentPlan, result.plan)
        assertNull(result.progress)
        assertEquals("failed", result.errorMessage)
        assertEquals(false, result.isRunning)
    }

    @Test
    fun `superseded cleanup still persists rollback without stopping the new service`() = runBlocking {
        var persisted = false
        var stopped = false

        completeNavigationCleanup(
            expectedGeneration = 1L,
            currentGeneration = { 2L },
            persistRollback = { persisted = true },
            stopService = { stopped = true },
        )

        assertEquals(true, persisted)
        assertEquals(false, stopped)
    }

    private fun emptyPlan(id: String) = TourPlan(
        id = id,
        anime = Anime(subjectId = 1, name = "Test"),
        selectedPoints = emptyList(),
        orderedPoints = emptyList(),
        legs = emptyList(),
        mode = TravelMode.WALK,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 0.0,
        attribution = emptyList(),
    )
}
