package cn.anitabi.navigator.ui

/**
 * Every test tag the UI exposes, in one place. Instrumented tests, CI dump checks
 * and measurement scripts match these strings, so a value here only changes
 * together with its callers.
 */
object TestTags {
    // v0.3 card and home
    const val SHEET = "sheet"
    const val SHEET_HANDLE = "sheet-handle"
    const val HOME = "home-screen"
    const val HOME_SEARCH = "home-search"
    const val HOME_MENU = "home-menu"
    const val SEARCH_FIELD = "search-field"
    const val MAP_LOCATE = "map-locate"
    const val MAP_LAYERS = "map-layers"
    const val TRIP_PILL = "trip-pill"
    const val TRIP_PLAN = "trip-plan"
    const val TRIP_CLEAR = "trip-clear"
    const val AMAP_CONSENT = "amap-consent"
    const val SETTINGS = "settings-screen"
    const val SHEET_CLOSE = "sheet-close"
    const val SHEET_LIST = "sheet-list"
    const val MAP_COMPASS = "map-compass"
    const val MAP_RETRY = "map-retry"
    const val BANGUMI_SEARCH = "bangumi-search"
    const val WORK_ADD_ALL = "work-add-all"
    const val WORK_ALL_POINTS = "work-all-points"
    const val HOME_TRIPS = "home-trips"

    // Kept from v0.2 because existing tests and scripts use them.
    const val DISCOVERY_SCREEN = "discovery-screen"
    const val DISCOVERY_MAP = "discovery-map"
    const val MAP_HANDOFF_COVER = "map-handoff-cover"
    const val DISCOVERY_SEARCH = "discovery-search"
    const val DISCOVERY_PANEL = "discovery-panel"
    const val DISCOVERY_PANEL_LIST = "discovery-panel-list"
    const val DISCOVERY_PLAN = "discovery-plan"
    const val DISCOVERY_POINT_SELECT = "discovery-point-select"
    const val DISCOVERY_MAP_LIST_TOGGLE = "discovery-map-list-toggle"
    const val ROUTE_PREVIEW_DETAILS = "route-preview-details"
    const val NAVIGATION_CONTROL_PANEL = "navigation-control-panel"
    const val PLANNER_SETTINGS = "planner-settings-screen"
    const val PLANNER_OPEN_GOOGLE_MAPS_ROUTE = "planner-open-google-maps-route"
    const val PLANNER_NO_ROUTE_DETAILS_SHEET = "planner-no-route-details-sheet"
    const val PLANNER_NO_ROUTE_DETAILS_ACTION = "planner-no-route-details-action"
    const val PLANNER_USE_AMAP_EXTERNAL_FALLBACK = "planner-use-amap-external-fallback"
    const val PLANNER_AMAP_FALLBACK_NOTICE = "planner-amap-fallback-notice"
    const val PLANNER_GOOGLE_MAPS_LAUNCH_ERROR = "planner-google-maps-launch-error"
    const val FAILED_SEGMENT_ORIGIN = "failed-segment-origin"
    const val FAILED_SEGMENT_DESTINATION = "failed-segment-destination"
    const val APPEARANCE_SETTINGS = "appearance-settings"
    const val ONBOARDING_START = "onboarding-start"
    const val ONBOARDING_SKIP = "onboarding-skip"
    const val SETTINGS_CONTENT = "settings-content"

    fun subjectFilter(id: Long) = "subject-filter-$id"
    fun plannerMode(name: String) = "planner-mode-$name"
    fun workChip(id: Long) = "work-chip-$id"
    fun pointRow(id: String) = "point-row-$id"
    fun thumb(id: String) = "thumb-$id"
}
