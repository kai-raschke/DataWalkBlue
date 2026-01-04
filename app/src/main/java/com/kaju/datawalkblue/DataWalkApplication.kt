package com.kaju.datawalkblue

import android.app.Application
import com.kaju.datawalkblue.data.DataWalkDatabase
import com.kaju.datawalkblue.data.repository.DataWalkRepository
import com.kaju.datawalkblue.util.DeviceIdHasher
import com.kaju.datawalkblue.util.OuiVendorLookup

class DataWalkApplication : Application() {
    
    val database by lazy { DataWalkDatabase.getDatabase(this) }
    
    val repository by lazy {
        DataWalkRepository(
            database.locationDao(),
            database.deviceDetectionDao(),
            database.obstacleDao(),
            database.walkSessionDao()
        )
    }
    
    override fun onCreate() {
        super.onCreate()
        DeviceIdHasher.initialize(this)
        OuiVendorLookup.preload(this)
    }
}
