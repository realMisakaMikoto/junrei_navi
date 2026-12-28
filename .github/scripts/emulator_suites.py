#!/usr/bin/env python3
"""Build the emulator matrix from one ordered test list for both Android versions."""

import json

# Android 8, Android 17, selector. Keep recovery and GPS on the navigation runner.
# On Android 17 the home screen alone takes about 100s. Split off the app flows
# and two planner tests so all three runners finish at about the same time.
TESTS = [
    ("ui", "ui", "cn.anitabi.navigator.ui.home.MapHomeScreenTest"),
    ("ui", "ui", "cn.anitabi.navigator.ui.home.SearchLayerUiTest"),
    ("ui", "ui", "cn.anitabi.navigator.ui.home.HomeCardTest"),
    ("ui", "ui", "cn.anitabi.navigator.ui.home.AmapLocationQuestionTest"),
    ("ui", "ui", "cn.anitabi.navigator.ui.sheet.SheetScaffoldTest"),
    ("ui", "flows", "cn.anitabi.navigator.ui.planner.StopOrderInstrumentedTest"),
    ("ui", "ui", "cn.anitabi.navigator.ui.discovery.PictureInstrumentedTest"),
    ("ui", "flows", "cn.anitabi.navigator.ui.design.LargeTextInstrumentedTest"),
    ("ui", "flows", "cn.anitabi.navigator.ui.discovery.DiscoveryViewportToolbarLayoutInstrumentedTest"),
    ("ui", "ui", "cn.anitabi.navigator.ui.UiRedesignContractTest"),
    ("ui", "flows", "cn.anitabi.navigator.ui.OpenPageTest"),
    ("ui", "flows", "cn.anitabi.navigator.ui.settings.LocationCheckScreenTest"),
    ("ui", "flows", "cn.anitabi.navigator.ui.settings.RouteServiceScreenTest"),
    ("ui", "flows", "cn.anitabi.navigator.security.ApiKeyStoreTest"),
    ("ui", "flows", "cn.anitabi.navigator.security.AppSettingsStoreMigrationTest"),
    ("ui", "flows", "cn.anitabi.navigator.ui.AppShellInstrumentedTest"),
    ("ui", "flows", "cn.anitabi.navigator.ui.FrontendRemainingFlowsTest"),
    ("ui", "flows", "cn.anitabi.navigator.ui.trips.SavedTripsUiTest"),
    ("ui", "flows", "cn.anitabi.navigator.data.journal.FieldJournalInstrumentedTest"),
    ("ui", "flows", "cn.anitabi.navigator.ui.navigation.TransitProgressInstrumentedTest"),
    ("navigation", "flows", "cn.anitabi.navigator.ui.planner.PlannerSettingsUiTest"),
    ("navigation", "flows", "cn.anitabi.navigator.ui.planner.PermissionQuestionTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.planner.MissedRideUiTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.planner.TimeQuestionUiTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.onboarding.WelcomeQuestionTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.DiscoveryStartupInstrumentedTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.TransitPresentationInstrumentedTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.navigation.NavigationScreenTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.navigation.NavigationOverlayTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.navigation.FloatingGuidanceInstrumentedTest#guidanceRequestsACompactLiveNotificationOnSupportedSystems"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.navigation.TurnBannerTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.navigation.TripStopListTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.navigation.ExternalTripSettingsTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.navigation.FutureStopsEditorTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.map.MapMessageTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.navigation.HandoffPageTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.navigation.AppIntentsInstrumentedTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.ui.discovery.map.DiscoveryAvatarArtworkInstrumentedTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.data.repository.PlannerDraftCompletionInstrumentedTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.data.local.AnitabiDatabaseMigrationTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.data.images.AppImageLoaderTraceInstrumentedTest"),
    ("navigation", "navigation", "cn.anitabi.navigator.data.images.CoverSheetInstrumentedTest"),
]


def matrix():
    if len({selector for _, _, selector in TESTS}) != len(TESTS):
        raise ValueError("Duplicate instrumentation selector")
    jobs = []
    for index, (device, platform, suites) in enumerate([
        ("android-8-api-26", "26", ("ui", "navigation")),
        ("android-17-api-37", "37.0", ("ui", "flows", "navigation")),
    ]):
        groups = {suite: [] for suite in suites}
        for row in TESTS:
            groups[row[index]].append(row[2])  # An unknown group must fail, not drop a test.
        for suite, tests in groups.items():
            if not tests:
                raise ValueError(f"No tests for {device} {suite}")
            jobs.append({
                "device": device,
                "image": f"system-images;android-{platform};google_apis;x86_64",
                "suite": suite,
                "classes": ",".join(tests),
            })
    return {"include": jobs}


if __name__ == "__main__":
    print(json.dumps(matrix()))
