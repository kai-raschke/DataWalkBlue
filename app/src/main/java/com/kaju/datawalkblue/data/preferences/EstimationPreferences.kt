package com.kaju.datawalkblue.data.preferences

import android.content.Context
import android.content.SharedPreferences
import com.kaju.datawalkblue.util.EstimatorMode

class EstimationPreferences(context: Context) {
    private val sharedPreferences: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var estimatorMode: EstimatorMode
        get() {
            val raw = sharedPreferences.getString(KEY_ESTIMATOR_MODE, EstimatorMode.EKF.name)
            return runCatching { EstimatorMode.valueOf(raw ?: EstimatorMode.EKF.name) }
                .getOrDefault(EstimatorMode.EKF)
        }
        set(value) {
            sharedPreferences.edit()
                .putString(KEY_ESTIMATOR_MODE, value.name)
                .apply()
        }

    companion object {
        private const val PREFS_NAME = "datawalk_prefs"
        private const val KEY_ESTIMATOR_MODE = "estimator_mode"
    }
}

