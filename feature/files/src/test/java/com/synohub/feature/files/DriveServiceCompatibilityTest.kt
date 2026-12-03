package com.synohub.feature.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveServiceCompatibilityTest {
    @Test fun metadataUpdateDoesNotDisableExistingWorkingDrive() {
        assertFalse(CloudPkgStatus("4.2.10-4", "running").requiresDriveInstall())
        assertFalse(CloudPkgStatus("4.2.10-5", "running").requiresDriveInstall())
        assertFalse(CloudPkgStatus("4.2.10-6", "running").requiresDriveInstall())
        assertTrue(CloudPkgStatus("4.2.10-3", "running").requiresDriveInstall())
        assertTrue(CloudPkgStatus("4.2.10-5", "stopped").requiresDriveInstall())
        assertTrue(CloudPkgStatus().requiresDriveInstall())
    }
}
