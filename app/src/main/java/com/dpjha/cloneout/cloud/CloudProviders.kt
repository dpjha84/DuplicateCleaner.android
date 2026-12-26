package com.dpjha.cloneout.cloud

import android.content.Context
import com.dpjha.cloneout.BuildConfig
import com.dpjha.cloneout.cloud.drive.DriveProvider

/** The storage providers this build offers, in the order they are shown. */
object CloudProviders {
    fun all(context: Context): List<CloudProvider> = listOfNotNull(
        if (BuildConfig.DRIVE_ENABLED) DriveProvider(context.applicationContext) else null
    )
}
