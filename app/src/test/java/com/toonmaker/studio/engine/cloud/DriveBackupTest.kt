package com.toonmaker.studio.engine.cloud

import com.toonmaker.studio.data.ProjectEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class DriveBackupTest {
    @Test fun projectJsonRoundTrips() {
        val p = ProjectEntity("p_1", "Trip", 1, 2, "content://media/1", 12_000, 1080, 1920, "{\"a\":1}", "{\"m1\":\"file:///x.mp4\"}", null, null, true)
        assertEquals(p, DriveBackup.fromJson(DriveBackup.toJson(p)))
        val q = p.copy(analysisJson = "{\"media_id\":\"m0\"}")
        assertEquals(q, DriveBackup.fromJson(DriveBackup.toJson(q)))
    }
}
