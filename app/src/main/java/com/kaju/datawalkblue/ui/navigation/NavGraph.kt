package com.kaju.datawalkblue.ui.navigation

sealed class Screen(val route: String) {
    object Consent : Screen("consent")
    object Home : Screen("home")
    object WalkSetup : Screen("walk_setup")
    object Map : Screen("map")
    object VectorMap : Screen("vector_map")
    object Devices : Screen("devices")
    object History : Screen("history")
    object Replay : Screen("replay/{sessionId}") {
        fun createRoute(sessionId: Long): String = "replay/$sessionId"
    }
    object Settings : Screen("settings")
    object Calibration : Screen("calibration")
    object CalibrationWizard : Screen("calibration_wizard")
}
